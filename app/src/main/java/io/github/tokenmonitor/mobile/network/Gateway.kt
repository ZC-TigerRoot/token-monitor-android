package io.github.tokenmonitor.mobile.network

import io.github.tokenmonitor.mobile.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import java.net.URLEncoder
import java.time.ZoneId

internal fun interface Fetcher {
    suspend fun fetch(source: Source, previous: Snapshot?): Snapshot
    suspend fun live(source: Source, previous: Snapshot?) = fetch(source, previous)
    fun oauth(): ChatGptOAuth = throw Problem("当前环境不支持 ChatGPT 登录")
    fun events(source: Source): Flow<Snapshot> = emptyFlow()
    fun hubReader(source: Source): HubReader = throw Problem("当前连接不支持 Hub 明细")
}

internal class Gateway(
    private val transport: Transport = HttpTransport(),
    private val now: () -> Long = System::currentTimeMillis,
) : Fetcher {
    override fun oauth() = ChatGptOAuth(transport, now)
    override fun hubReader(source: Source) = HubReader(transport, source)

    override fun events(source: Source): Flow<Snapshot> {
        if (!source.service.isHub || source.publicStats) return emptyFlow()
        val hub = source.normalized()
        return transport.events(hub.baseUrl + "/api/stats/stream", mapOf("Authorization" to "Bearer ${hub.secret}")) {
            Hub.event(it, hub, now())
        }
    }

    override suspend fun live(source: Source, previous: Snapshot?): Snapshot {
        if (!source.service.isHub) return fetch(source, previous)
        return Hub.fetch(transport, source.normalized(), previous?.hub, now(), foreground = true)
    }

    override suspend fun fetch(source: Source, previous: Snapshot?): Snapshot {
        val selected = source.normalized()
        val instant = now()
        if (selected.service.isHub) return Hub.fetch(transport, selected, previous?.hub, instant)

        val result = Direct(transport, selected, instant).query(previous)
        val account = Account(
            id = selected.id,
            provider = selected.service.provider,
            title = selected.service.title,
            label = selected.name,
            plan = result.plan,
            windows = result.windows.filter { it.meaningful },
            spend = result.spend,
            updated = instant,
            info = result.info,
            profileKey = result.profileKey,
        )
        val planNotice = result.notice.isNotBlank() &&
            (selected.service == Service.CODINGPASS || selected.service == Service.VERCEL_TOKEN_PASS)
        if (!account.hasReading && !planNotice)
            throw Problem("接口未返回可识别的额度，请检查套餐、密钥类型或字段映射")
        return Snapshot(instant, accounts = listOf(account), notice = result.notice)
    }
}

private class Direct(
    private val transport: Transport, private val source: Source, private val now: Long,
) {
    private val bearer = mapOf("Authorization" to "Bearer ${source.secret}")

    private suspend fun request(url: String, headers: Map<String, String> = bearer): JsonObject {
        val body = transport.get(url, headers) { parse<JsonObject>(it) }
        if (body.num("code") in listOf(401.0, 403.0)) throw Problem("认证失败，请检查令牌权限和有效期", 401)
        if (body.flag("success") == false || body.flag("code") == false) throw Problem("接口拒绝请求，请核对密钥类型和权限")
        return body
    }

    suspend fun query(previous: Snapshot?): Quota = when (source.service) {
        Service.HUB -> error("Hub is handled by the aggregate reader")
        Service.CODEX -> {
            val usage = request("https://chatgpt.com/backend-api/wham/usage",
                if (source.accountId.isBlank()) bearer else bearer + ("ChatGPT-Account-Id" to source.accountId))
            Plans.codex(usage).copy(profileKey = source.codexProfileKey(usage))
        }
        Service.CODINGPASS -> CodingPass.query(transport, source.secret,
            previous?.accounts?.singleOrNull { it.id == source.id && it.provider == source.service.provider }?.profileKey)
        Service.VERCEL_TOKEN_PASS -> VercelTokenPass.read(
            request("https://ai-gateway.vercel.sh/v1/credits"), source.monthlyGrant)
        Service.CLAUDE -> Plans.claude(request("https://api.anthropic.com/api/oauth/usage?cedar_ember=1",
            bearer + ("anthropic-beta" to "oauth-2025-04-20")), now)
        Service.COPILOT -> Plans.copilot(request("https://api.github.com/copilot_internal/user", mapOf(
            "Authorization" to "token ${source.secret}",
            "Editor-Version" to "vscode/1.96.2",
            "Editor-Plugin-Version" to "copilot-chat/0.26.7",
            "X-Github-Api-Version" to "2025-04-01",
        )))
        Service.KIMI -> Plans.kimi(request("https://api.kimi.com/coding/v1/usages"))
        Service.OLLAMA -> Plans.ollama(request("https://ollama.com/api/balance"))
        Service.OPENCODE_GO -> Subscriptions.openCode(request("https://opencode.ai/zen/go/v1/usage"))
        Service.HERMES -> {
            val body = request("https://portal.nousresearch.com/api/oauth/account")
            Subscriptions.hermes(body, now).copy(profileKey = source.hermesProfileKey(body))
        }
        Service.CLINE -> Subscriptions.cline(now) { request(it) }
        Service.FACTORY -> Subscriptions.factory(now) { url ->
            request(url, bearer + mapOf(
                "Content-Type" to "application/json", "Origin" to "https://app.factory.ai",
                "Referer" to "https://app.factory.ai/", "x-factory-client" to "web-app",
            ))
        }
        Service.DEEPSEEK -> Wallets.deepSeek(request("https://api.deepseek.com/user/balance"))
        Service.OPENROUTER -> twoQueries(
            "https://openrouter.ai/api/v1/key", "https://openrouter.ai/api/v1/credits", Wallets::openRouter,
        )
        Service.GLM -> {
            val base = if (source.international) "https://api.z.ai" else "https://open.bigmodel.cn"
            twoQueries("$base/api/monitor/usage/quota/limit", "$base/api/biz/account/query-customer-account-report") { quota, money ->
                Plans.glm(quota, money, source.international)
            }
        }
        Service.GLM_TEAM -> {
            val headers = bearer + mapOf("bigmodel-organization" to source.accountId, "bigmodel-project" to source.projectId)
            val data = request("https://open.bigmodel.cn/api/monitor/usage/quota/limit?type=2", headers)
            val result = Plans.glm(data, null, false)
            result.copy(plan = result.plan.ifBlank { "Team" })
        }
        Service.DEVIN -> devin()
        Service.MINIMAX, Service.MINIMAX_PAYG -> miniMax()
        Service.NEW_API_ACCOUNT, Service.NEW_API_TOKEN -> newApi()
        Service.SUB2API -> sub2Api()
        Service.CUSTOM -> Wallets.custom(request(source.url,
            if (source.mapping.apiKeyHeader) mapOf("X-API-Key" to source.secret) else bearer), source.mapping)
    }

    // A management key and an ordinary key may have disjoint permissions.
    private suspend fun twoQueries(first: String, second: String, combine: (JsonObject?, JsonObject?) -> Quota): Quota =
        coroutineScope {
            suspend fun attempt(url: String): Result<JsonObject> = try {
                Result.success(request(url))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            val a = async { attempt(first) }
            val b = async { attempt(second) }
            val one = a.await()
            val two = b.await()
            if (one.isFailure && two.isFailure) throw requireNotNull(one.exceptionOrNull())
            val result = combine(one.getOrNull(), two.getOrNull())
            if (result.windows.isEmpty() && result.spend == null) {
                (one.exceptionOrNull() ?: two.exceptionOrNull())?.let { throw it }
            }
            return@coroutineScope result
        }

    private suspend fun devin(): Quota {
        // The API accepts both internal IDs and team slugs. Neither should select the token's default team.
        val org = source.accountId
        val internalId = org.matches(Regex("org[-_][A-Za-z0-9]+"))
        val headers = if (internalId) bearer + ("x-cog-org-id" to org) else bearer
        val primary = if (internalId) org else "org/$org"
        val legacy = if (internalId) "organizations/$org" else org
        suspend fun usage(path: String) = request("https://app.devin.ai/api/$path/billing/quota/usage", headers)
        val payload = try {
            usage(primary)
        } catch (e: Problem) {
            if (e.status !in setOf(404, 405)) throw e
            usage(legacy)
        }
        return Plans.devin(payload)
    }

    private suspend fun miniMax(): Quota {
        val base = if (source.international) "https://api.minimax.io" else "https://api.minimaxi.com"
        suspend fun read(path: String, wallet: Boolean) = Plans.miniMax(
            request(base + path, bearer + ("Content-Type" to "application/json")), source.international, wallet)
        if (source.service == Service.MINIMAX_PAYG) return read("/account/query_balance", true)
        try {
            val plan = read("/v1/token_plan/remains", false)
            if (plan.windows.isNotEmpty()) return plan
        } catch (e: Problem) {
            if (e.status !in setOf(401, 403, 404, 405)) throw e
        }
        return read("/v1/api/openplatform/coding_plan/remains", false)
    }

    private suspend fun newApi(): Quota = coroutineScope {
        val isAccount = source.service == Service.NEW_API_ACCOUNT
        val base = source.url.removeSuffix("/v1")
        val headers = if (isAccount && source.accountId.isNotEmpty())
            bearer + ("New-Api-User" to source.accountId) else bearer
        val meta = async { optional { withTimeoutOrNull(6000) { request("$base/api/status", emptyMap()) } } }
        val path = if (isAccount) "/api/user/self" else "/api/usage/token/"
        val main = request(base + path, headers)
        val status = meta.await()
        val periods = if (isAccount && status?.child("data")?.flag("enable_data_export") != false) {
            val today = now.localDate()
            val dates = mapOf("today" to today, "week" to today.minusDays(6), "month" to today.withDayOfMonth(1))
            // UTC-hour buckets cannot represent a day whose local midnight falls mid-bucket.
            val starts = dates.mapValues { it.value.atStartOfDay(ZoneId.systemDefault()).toEpochSecond() }
                .filterValues { it % 3600 == 0L }
            val pending = starts.values.distinct().associateWith { start ->
                async {
                    optional {
                        withTimeoutOrNull(8000) {
                            request("$base/api/data/self?start_timestamp=$start&end_timestamp=${now / 1000}&default_time=day", headers)
                        }
                    }
                }
            }
            starts.mapValues { pending.getValue(it.value).await() }
        } else emptyMap()
        Wallets.newApi(isAccount, main, status, periods)
    }

    private suspend fun sub2Api(): Quota = coroutineScope {
        val base = source.url.removeSuffix("/v1") + "/api/v1"
        val me = request("$base/auth/me")
        if (me.num("code") != 0.0 || me.child("data")?.num("balance") == null)
            throw Problem("未返回 Sub2API 账户余额，请检查访问令牌")
        val zone = URLEncoder.encode(ZoneId.systemDefault().id, "UTF-8")
        val month = async { optional { withTimeoutOrNull(8000) { request("$base/usage/stats?period=month&timezone=$zone") } } }
        val all = async { optional { withTimeoutOrNull(8000) { request("$base/usage/dashboard/stats") } } }
        Wallets.sub2api(me, month.await(), all.await()).copy(profileKey = source.sub2ApiProfileKey(me))
    }
}
