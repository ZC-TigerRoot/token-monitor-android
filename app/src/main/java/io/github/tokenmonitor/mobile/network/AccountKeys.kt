package io.github.tokenmonitor.mobile.network

import io.github.tokenmonitor.mobile.model.*
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okio.ByteString.Companion.encodeUtf8
import java.util.Base64

// Token Monitor src/shared/hashKey.js. Include the final NUL, even for an empty optional field.
internal fun hubKey(vararg parts: String): String {
    if (parts.any { '\u0000' in it }) return ""
    val bytes = parts.joinToString(separator = "\u0000", postfix = "\u0000").encodeUtf8()
    return "sha256:" + bytes.sha256().hex()
}

// Only a display hint for a connection whose authenticated quota query succeeded.
internal fun tokenClaims(token: String?): JsonObject? {
    val part = token?.split('.', limit = 3)?.takeIf { it.size == 3 }?.get(1) ?: return null
    return runCatching { wireJson.parseToJsonElement(Base64.getUrlDecoder().decode(part).decodeToString()).obj() }.getOrNull()
}

internal fun JsonObject.codexEmail() = listOfNotNull(this, child("https://api.openai.com/profile"),
    child("https://api.openai.com/auth"), child("account")).firstNotNullOfOrNull {
    it["email"].string()?.takeIf(String::isNotBlank)
}

internal fun codexKey(email: String?, workspace: String): String {
    val user = email.orEmpty().trim().lowercase()
    val id = workspace.trim().lowercase()
    if (!user.contains('@') || user.any { it <= ' ' || it in "*•" } || id.isEmpty()) return ""
    return hubKey("codex", user, id)
}

internal fun Source.codexProfileKey(usage: JsonObject? = null): String {
    val claims = tokenClaims(secret)
    val reported = usage?.text("account_id", "chatgpt_account_id", "accountId").orEmpty()
        .ifBlank { usage?.child("account")?.text("account_id", "id").orEmpty() }
    val claimed = claims?.child("https://api.openai.com/auth")?.text("chatgpt_account_id").orEmpty()
        .ifBlank { claims?.text("chatgpt_account_id").orEmpty() }
    // An explicit workspace can override the token default. In that case require the usage response to agree.
    val workspace = reported.ifBlank { claimed }.ifBlank { accountId }
    if (accountId.isNotBlank() && !workspace.equals(accountId, true)) return ""
    val reportedEmail = usage?.codexEmail()
    val tokenEmail = claims?.codexEmail()
    if (reportedEmail != null && tokenEmail != null && !reportedEmail.equals(tokenEmail, true)) return ""
    val email = reportedEmail ?: tokenEmail ?: return oauthAccountKey
    return codexKey(email, workspace)
}

internal fun Source.hermesProfileKey(body: JsonObject): String {
    val claims = tokenClaims(secret)
    val user = claims?.get("sub").string().orEmpty()
    val org = claims?.get("org_id").string().orEmpty().ifBlank {
        body.child("organisation")?.get("id").string().orEmpty()
    }
    val email = body.child("user")?.get("email").string().orEmpty().lowercase()
    return when {
        user.isNotEmpty() -> hubKey("hermes", user, org)
        '@' in email -> hubKey("hermes", "email", email, org)
        else -> ""
    }
}

internal fun Source.sub2ApiProfileKey(body: JsonObject): String {
    val id = body.child("data")?.get("id").string().orEmpty()
    if (!id.matches(Regex("[0-9]{1,20}")) || id.all { it == '0' }) return ""
    return hubKey("thirdparty", "sub2api", url.removeSuffix("/v1"), id.trimStart('0'))
}

/** Derive credential keys in memory before redaction. Never send these to the Hub or store them as pins. */
internal fun Source.comparisonKeys(profileKey: String?): Map<String, MatchKind> = buildMap {
    // CodingPass user IDs identify local Cookie renewals, not Hub plugin instances.
    if (secret.isBlank() || service.isHub || service == Service.CODINGPASS) return@buildMap
    val provider = service.provider
    val profile = profileKey ?: if (service == Service.CODEX) codexProfileKey() else ""
    if (profile.isNotBlank()) put(profile, MatchKind.ACCOUNT)
    val credential = when (service) {
        Service.DEEPSEEK, Service.OPENROUTER, Service.KIMI, Service.GLM,
        Service.MINIMAX, Service.MINIMAX_PAYG, Service.CLINE, Service.FACTORY,
        Service.COPILOT -> hubKey(provider, secret)
        Service.OLLAMA -> hubKey(provider, "api-key:$secret")
        Service.OPENCODE_GO -> hubKey(provider, "go-api:" + secret.encodeUtf8().sha256().hex())
        Service.DEVIN -> hubKey(provider, secret, accountId)
        Service.NEW_API_TOKEN -> hubKey(provider, "newapi-token", url.removeSuffix("/v1"), secret)
        Service.NEW_API_ACCOUNT -> hubKey(provider, "newapi-account", url.removeSuffix("/v1"), accountId, secret)
        Service.CUSTOM -> {
            val endpoint = url.toHttpUrlOrNull() ?: return@buildMap
            val origin = endpoint.newBuilder().encodedPath("/").build().toString().removeSuffix("/")
            hubKey(provider, "custom", origin, endpoint.encodedPath, if (mapping.apiKeyHeader) "x-api-key" else "bearer", secret)
        }
        Service.GLM_TEAM -> {
            if (accountId.isNotBlank() && projectId.isNotBlank())
                put(hubKey(provider, accountId, projectId), MatchKind.POOL)
            return@buildMap
        }
        else -> return@buildMap
    }
    if (credential.isNotBlank()) put(credential, MatchKind.CREDENTIAL)
}
