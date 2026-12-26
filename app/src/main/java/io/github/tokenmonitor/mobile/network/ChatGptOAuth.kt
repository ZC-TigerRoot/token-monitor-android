package io.github.tokenmonitor.mobile.network

import io.github.tokenmonitor.mobile.model.Service
import io.github.tokenmonitor.mobile.model.Snapshot
import io.github.tokenmonitor.mobile.model.Source
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.UnknownHostException
import java.net.URLEncoder
import java.util.Base64

/** Codex device authorization. All endpoints are fixed, including the page opened in the system browser. */
internal class ChatGptOAuth(
    private val http: Transport,
    private val now: () -> Long = System::currentTimeMillis,
    private val pause: suspend (Long) -> Unit = { delay(it) },
) {
    companion object {
        private const val AUTH_HOST = "auth.openai.com"
        private const val ISSUER = "https://$AUTH_HOST"
        private const val DEVICES = "$ISSUER/api/accounts/deviceauth"
        private const val TOKEN = "$ISSUER/oauth/token"
        private const val CLIENT_ID = "app_EMoamEEZ73f0CkXaXp7hrann"
        private val DNS_BACKOFF_MS = longArrayOf(2_000, 4_000, 8_000)
        const val LOGIN_PAGE = "$ISSUER/codex/device"
    }

    private fun JsonObject.field(key: String): String? = (get(key) as? JsonPrimitive)
        ?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() && it.length <= 16384 }
    private fun invalid(): Nothing = throw Problem("ChatGPT 授权响应无效，请重新登录")

    enum class Step(val action: String, val host: String = AUTH_HOST) {
        CODE("申请设备码"), POLL("等待授权"), EXCHANGE("完成授权"), USAGE("验证额度", "chatgpt.com"),
    }

    class Session(
        val awaitVisible: suspend () -> Unit = {},
        val progress: (step: Step, retrying: Boolean) -> Unit = { _, _ -> },
        val retryUsage: suspend (message: String) -> Boolean = { false },
    )

    // Only poll and usage can be repeated. Never replay an authorization code or a rotating token.
    private suspend fun <T> request(
        session: Session, step: Step, interval: Long = 0, send: suspend () -> T,
    ): T {
        var retries = 0
        session.progress(step, false)
        while (true) {
            session.awaitVisible()
            try {
                return send()
            } catch (_: UnknownHostException) {
                if ((step == Step.POLL || step == Step.USAGE) && retries < DNS_BACKOFF_MS.size) {
                    session.progress(step, true)
                    pause(maxOf(interval, DNS_BACKOFF_MS[retries++]))
                    continue
                }
                val message = "${step.action}时无法解析 ${step.host}，请检查 Token Monitor 的网络、DNS 或代理设置"
                if (step != Step.USAGE || !session.retryUsage(message)) throw Problem(message)
                session.progress(step, false)
            }
        }
    }

    suspend fun verifyUsage(session: Session, fetch: suspend () -> Snapshot): Snapshot =
        request(session, Step.USAGE, send = fetch)

    suspend fun login(draft: Source, session: Session = Session(), showCode: (String) -> Unit): Source {
        require(draft.service == Service.CODEX)
        val start = request(session, Step.CODE) {
            http.post("$DEVICES/usercode", buildJsonObject { put("client_id", CLIENT_ID) }.toString())
        }
        val code = (start.field("user_code") ?: start.field("usercode"))
            ?.takeIf { it.matches(Regex("[A-Za-z0-9-]{4,32}")) } ?: invalid()
        val deviceId = start.field("device_auth_id") ?: invalid()
        val interval = (start.num("interval")?.toLong() ?: 5L).coerceIn(1, 900) * 1000
        val timeout = (start.num("expires_in")?.toLong() ?: 900L).coerceIn(1, 900) * 1000
        val body = buildJsonObject { put("device_auth_id", deviceId); put("user_code", code) }.toString()
        showCode(code)
        val approval = withTimeoutOrNull(timeout) {
            var response: JsonObject? = null
            while (response == null) {
                pause(interval)
                try {
                    response = request(session, Step.POLL, interval) { http.post("$DEVICES/token", body) }
                } catch (e: Problem) {
                    // Only these statuses from this one endpoint mean the user is still signing in.
                    if (e.status != 403 && e.status != 404) throw e
                }
            }
            response
        } ?: throw Problem("设备码已过期，请重新登录")
        val form = mapOf(
            "grant_type" to "authorization_code",
            "client_id" to CLIENT_ID,
            "code" to (approval.field("authorization_code") ?: invalid()),
            "code_verifier" to (approval.field("code_verifier") ?: invalid()),
            "redirect_uri" to "$ISSUER/deviceauth/callback",
        ).entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }
        val tokens = request(session, Step.EXCHANGE) {
            http.post(TOKEN, form, contentType = "application/x-www-form-urlencoded")
        }
        return authorized(draft.copy(accountId = "", oauthUserId = "", refreshToken = ""), tokens)
    }

    suspend fun renew(source: Source): Source {
        require(source.service == Service.CODEX && source.codexOAuth)
        if (source.refreshToken.isBlank()) throw Problem("ChatGPT 授权已到期，请重新登录", 401)
        val response = try {
            http.post(TOKEN, buildJsonObject {
                put("client_id", CLIENT_ID)
                put("grant_type", "refresh_token")
                put("refresh_token", source.refreshToken)
            }.toString())
        } catch (e: Problem) {
            if (e.status in listOf(400, 401, 403)) throw Problem("ChatGPT 授权已失效，请重新登录", 401)
            throw e
        }
        return authorized(source, response)
    }

    private fun authorized(source: Source, tokens: JsonObject): Source {
        val access = tokens.field("access_token") ?: invalid()
        val refresh = tokens.field("refresh_token") ?: source.refreshToken
        // Routing and expiry hints from the issuer response only. The authenticated usage
        // endpoint must accept the bearer before a new account can be saved.
        val accessClaims = claims(access)
        val profiles = listOfNotNull(claims(tokens.field("id_token")), accessClaims)
        fun claim(name: String) = profiles.firstNotNullOfOrNull {
            it.child("https://api.openai.com/auth")?.text(name).orEmpty().ifBlank { it.text(name) }.ifEmpty { null }
        }
        val account = claim("chatgpt_account_id") ?: source.accountId
        val user = claim("chatgpt_user_id") ?: source.oauthUserId
        if (source.accountId.isNotEmpty() && account != source.accountId)
            throw Problem("ChatGPT 工作区已变更，请重新登录", 401)
        if (source.oauthUserId.isNotEmpty() && user != source.oauthUserId)
            throw Problem("ChatGPT 用户已变更，请重新登录", 401)
        val expiry = tokens.num("expires_in")?.takeIf { it in 1.0..31_536_000.0 }?.let { now() + (it * 1000).toLong() }
            ?: accessClaims?.time("exp")
        return source.copy(secret = access, accountId = account, oauthUserId = user, codexOAuth = true, refreshToken = refresh,
            expiresAt = expiry).normalized()
    }

    private fun claims(token: String?): JsonObject? {
        val part = token?.split('.', limit = 3)?.takeIf { it.size == 3 }?.get(1) ?: return null
        return runCatching { wireJson.parseToJsonElement(Base64.getUrlDecoder().decode(part).decodeToString()).obj() }.getOrNull()
    }
}
