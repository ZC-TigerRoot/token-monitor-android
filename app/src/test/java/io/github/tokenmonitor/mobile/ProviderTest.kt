package io.github.tokenmonitor.mobile

import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.network.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.InputStream
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList

internal data class Query(val url: String, val headers: Map<String, String>, val body: String? = null, val type: String = "")
internal class Fixtures(private val reply: (Query) -> String) : Transport {
    val calls = CopyOnWriteArrayList<Query>()
    override fun <T : Any> events(url: String, headers: Map<String, String>, decode: (InputStream) -> T) =
        kotlinx.coroutines.flow.emptyFlow<T>()
    override suspend fun post(url: String, body: String, headers: Map<String, String>, contentType: String): kotlinx.serialization.json.JsonObject {
        val query = Query(url, headers, body, contentType)
        calls += query
        return reply(query).byteInputStream().use { parse(it) }
    }
    override suspend fun <T> get(url: String, headers: Map<String, String>, maxBytes: Long, read: (InputStream) -> T): T {
        val query = Query(url, headers)
        calls += query
        return reply(query).byteInputStream().use(read)
    }
}

class ProviderTest {
    private val now = Instant.parse("2026-02-18T08:00:00Z").toEpochMilli()
    private val end = Instant.parse("2026-02-19T09:00:00Z").toEpochMilli()
    private fun source(service: Service) = Source(service, secret = "test-only",
        url = if (service.hasUrl) "https://relay.example/v1/" else "",
        accountId = if (service in setOf(Service.GLM_TEAM, Service.DEVIN)) "org-abc" else "",
        projectId = if (service == Service.GLM_TEAM) "project-1" else "")

    private fun read(source: Source, reply: (Query) -> String): Snapshot = runBlocking {
        Gateway(Fixtures(reply)) { now }.fetch(source, null)
    }

    private fun inspect(service: Service, url: String, response: String): Account =
        read(source(service)) {
            assertEquals(url, it.url)
            assertEquals("Bearer test-only", it.headers["Authorization"])
            response
        }.accounts.single()

    private fun Window.expectLeft(value: Double) =
        assertEquals(value, requireNotNull(percentLeft), 0.000001)

    @Test fun codexDurationFeatureCreditsAndHeaders() {
        val account = read(source(Service.CODEX).copy(accountId = "acct-42", name = "家用")) {
            assertEquals("https://chatgpt.com/backend-api/wham/usage", it.url)
            assertEquals("Bearer test-only", it.headers["Authorization"])
            assertEquals("acct-42", it.headers["ChatGPT-Account-Id"])
            """{"plan_type":"plus","rate_limit":{
              "primary_window":{"used_percent":24.5,"limit_window_seconds":18000,"reset_at":${end / 1000}},
              "secondary_window":{"used_percent":100,"limit_window_seconds":604800}},
              "additional_rate_limits":[{"metered_feature":"custom","limit_name":"Spark",
              "rate_limit":{"primary_window":{"used_percent":7}}}],
              "credits":{"has_credits":true,"balance":"0"}}"""
        }.accounts.single()
        assertEquals("家用", account.label)
        assertEquals("Plus", account.plan)
        assertEquals(listOf("5 小时", "每周", "Spark · 当前时段", "积分"), account.windows.map { it.name })
        account.windows[0].expectLeft(75.5)
        assertEquals(end, account.windows[0].resetsAt)
        account.windows[1].expectLeft(0.0)
        assertEquals(0.0, account.windows.last().remaining)
    }

    @Test fun claudeReadsBothExtraSpendFormatsAndIsoResets() {
        val account = read(source(Service.CLAUDE)) {
            assertEquals("https://api.anthropic.com/api/oauth/usage?cedar_ember=1", it.url)
            assertEquals("oauth-2025-04-20", it.headers["anthropic-beta"])
            assertEquals("Bearer test-only", it.headers["Authorization"])
            """{"five_hour":{"utilization":27,"resets_at":"2026-02-19T09:00:00+00:00"},
            "seven_day":{"utilization":8},"seven_day_sonnet":{"utilization":50},
            "limits":[{"kind":"weekly_scoped","scope":{"model":{"display_name":"Sonnet"}},"used_percent":50}],
            "spend":{"enabled":true,"used":{"amount_minor":620,"exponent":2,"currency":"usd"},
            "limit":{"amount_minor":2000,"exponent":2}}}"""
        }.accounts.single()
        assertEquals(4, account.windows.size)
        account.windows.first().expectLeft(73.0)
        assertEquals(end, account.windows.first().resetsAt)
        with(account.windows.last()) {
            assertEquals("USD", currency)
            assertEquals(6.2, used)
            assertEquals(20.0, limit)
            assertEquals(Metric.SPEND, metric)
            assertEquals(31.0, meterValue)
        }
        val older = read(source(Service.CLAUDE)) {
            """{"extra_usage":{"is_enabled":true,"used_credits":550,"monthly_limit":1000}}"""
        }.accounts.single().windows.single()
        assertEquals(5.5, older.used)
        older.expectLeft(45.0)
    }

    @Test fun copilotMonthlyAndUnlimitedAreIndependent() {
        val account = read(source(Service.COPILOT)) {
            assertEquals("https://api.github.com/copilot_internal/user", it.url)
            assertEquals("token test-only", it.headers["Authorization"])
            assertTrue(it.headers.containsKey("Editor-Version"))
            """{"copilot_plan":"pro","quota_reset_date":"2026-03-01","quota_snapshots":{
              "premium_interactions":{"entitlement":300,"remaining":145},
              "chat":{"unlimited":true,"remaining":0}}}"""
        }.accounts.single()
        account.windows[0].expectLeft(145.0 / 3)
        assertEquals(Instant.parse("2026-03-01T00:00:00Z").toEpochMilli(), account.windows[0].resetsAt)
        assertTrue(account.windows[1].unlimited)
        assertNull(account.windows[1].resetsAt)
    }

    @Test fun kimiWindowOrderRatiosAndMilliseconds() {
        val actual = inspect(Service.KIMI, "https://api.kimi.com/coding/v1/usages", """
            {"data":{"limits":[
              {"window":{"timeUnit":"WEEK","duration":1},"detail":{"remaining":20,"limit":100}},
              {"window":{"timeUnit":"HOUR","duration":5},"detail":{"used":"25","limit":"100","resetTime":$end}}],
              "usages":{"limit_month_total":{"used_ratio":0.76}}}}
        """).windows
        assertEquals(listOf("5 小时", "每周", "每月"), actual.map { it.name })
        actual[0].expectLeft(75.0)
        assertEquals(end, actual[0].resetsAt)
        actual[1].expectLeft(20.0)
        actual[2].expectLeft(24.0)
    }

    @Test fun ollamaSessionPercentIsAlreadyRemaining() {
        val result = inspect(Service.OLLAMA, "https://ollama.com/api/balance", """
          {"included":{"allowance_usd":40,"balance_usd":3,"session":{"remaining_percent":7},
                       "weekly":{"remaining_percent":75}},"purchased":{"balance_usd":0}}
        """).windows
        assertEquals(3, result.size)
        result[0].expectLeft(7.0)
        result[1].expectLeft(75.0)
        assertEquals(0.0, result.last().remaining)
    }

    @Test fun deepSeekNeverAddsCurrencies() {
        val actual = inspect(Service.DEEPSEEK, "https://api.deepseek.com/user/balance",
            """{"is_available":true,"balance_infos":[{"currency":"CNY","total_balance":"8.05"},
                {"currency":"USD","total_balance":"0.00"}]}""").windows.single()
        assertEquals(8.05, actual.remaining)
        assertEquals("CNY", actual.currency)
        assertEquals("¥8.05", actual.headline())
    }

    @Test fun openRouterHandlesOrdinaryManagementAndMixedKeys() {
        val key = """{"data":{"limit_reset":"weekly","limit":50,"include_byok_in_limit":true,
            "usage":55,"usage_weekly":10.5,"byok_usage_weekly":2,"usage_daily":0}}"""
        val credits = """{"data":{"total_credits":98.5,"total_usage":80.5}}"""
        val all = read(source(Service.OPENROUTER)) {
            when (it.url) {
                "https://openrouter.ai/api/v1/key" -> key
                "https://openrouter.ai/api/v1/credits" -> credits
                else -> error("wrong route")
            }
        }.accounts.single()
        all.windows.first().expectLeft(75.0)
        assertEquals(37.5, all.windows.first().remaining)
        assertEquals(18.0, all.windows.last().remaining)
        assertEquals(0.0, all.spend?.today)
        val ordinary = read(source(Service.OPENROUTER)) {
            if (it.url.endsWith("/key")) key else throw Problem("模拟权限不足", 403)
        }
        assertTrue(ordinary.notice.isNotBlank())
        assertEquals(1, ordinary.accounts.single().windows.size)
        val manage = read(source(Service.OPENROUTER)) {
            if (it.url.endsWith("/credits")) credits else throw Problem("模拟权限不足", 401)
        }
        assertEquals(18.0, manage.accounts.single().windows.single().remaining)
    }

    @Test fun glmPreservesRegionAndUsesMorePreciseCounts() {
        val actual = read(source(Service.GLM).copy(international = true)) {
            assertTrue(it.url.startsWith("https://api.z.ai/"))
            when {
                it.url.endsWith("/api/monitor/usage/quota/limit") ->
                    """{"data":{"planName":"Pro","limits":[{"type":"TOKENS_LIMIT","unit":3,
                        "number":5,"usage":100,"remaining":75,"percentage":20,"currentValue":25},
                        {"type":"TIME_LIMIT","percentage":0}]}}"""
                it.url.endsWith("/api/biz/account/query-customer-account-report") -> """{"data":{"availableBalance":7.1}}"""
                else -> error("wrong route")
            }
        }.accounts.single()
        assertEquals("Pro", actual.plan)
        assertEquals("5 小时", actual.windows[0].name)
        actual.windows[0].expectLeft(75.0)
        actual.windows[1].expectLeft(100.0)
        assertEquals("USD", actual.windows.last().currency)
    }

    @Test fun glmTeamUsesSelectedPoolAndDoesNotRequestPersonalBalance() {
        val team = source(Service.GLM_TEAM)
        val actual = read(team) {
            assertEquals("https://open.bigmodel.cn/api/monitor/usage/quota/limit?type=2", it.url)
            assertEquals(mapOf("Authorization" to "Bearer test-only", "bigmodel-organization" to "org-abc",
                "bigmodel-project" to "project-1"), it.headers)
            """{"data":{"limits":[{"type":"TIME_LIMIT","unit":5,"number":1,"remaining":3,"usage":10},
               {"type":"CREDIT_LIMIT","unit":6,"number":1,"currentValue":72,"usage":100},
               {"type":"TOKENS_LIMIT","unit":3,"number":5,"percentage":7}]}}"""
        }.accounts.single()
        assertEquals("Team", actual.plan)
        assertEquals(listOf("5 小时", "每周", "MCP · 每月"), actual.windows.map { it.name })
        actual.windows[0].expectLeft(93.0)
        actual.windows[1].expectLeft(28.0)
        actual.windows[2].expectLeft(30.0)
        for (bad in listOf(team.copy(projectId = ""), team.copy(accountId = "a\nb"), team.copy(projectId = "??"))) {
            assertTrue(runCatching { bad.normalized() }.exceptionOrNull() is Problem)
        }
        assertFalse(team.copy(projectId = "other").sameDestination(team))
    }

    @Test fun devinInternalOrganizationAndCurrentPercentageBoundary() {
        val account = read(source(Service.DEVIN)) {
            assertEquals("https://app.devin.ai/api/org-abc/billing/quota/usage", it.url)
            assertEquals("org-abc", it.headers["x-cog-org-id"])
            assertEquals("Bearer test-only", it.headers["Authorization"])
            """{"daily_percentage":1,"daily_reset_at":$end,"weekly_percentage":0.65,"overage_balance_cents":125}"""
        }.accounts.single()
        assertEquals(3, account.windows.size)
        account.windows[0].expectLeft(99.0)
        assertEquals(end, account.windows[0].resetsAt)
        account.windows[1].expectLeft(35.0)
        assertEquals(1.25, account.windows[2].remaining)
        assertEquals("USD", account.windows[2].currency)
    }

    @Test fun devinSlugRoutesLegacyQuotasAndPrivacyFlags() {
        val team = source(Service.DEVIN).copy(accountId = "my-team")
        val actual = read(team) {
            assertNull(it.headers["x-cog-org-id"])
            if (it.url == "https://app.devin.ai/api/org/my-team/billing/quota/usage") throw Problem("test", 404)
            assertEquals("https://app.devin.ai/api/my-team/billing/quota/usage", it.url)
            """{"hide_daily_quota":true,"daily_percentage":0,"quota":{"weekly":{"used":6,"total":8}}}"""
        }.accounts.single()
        actual.windows.single().expectLeft(25.0)
        assertEquals("每周", actual.windows.single().name)
        for (invalid in listOf("", "../admin", "org/foo", "a?b")) {
            assertTrue(runCatching { team.copy(accountId = invalid).normalized() }.exceptionOrNull() is Problem)
        }
        val balanceOnly = read(team) {
            """{"has_quota_allocation":false,"daily_percentage":23,"weekly_percentage":12,"overage_balance":0}"""
        }
        assertEquals(0.0, balanceOnly.accounts.single().windows.single().remaining)
        var calls = 0
        val error = runCatching { read(team) { calls++; throw Problem("test", 403) } }.exceptionOrNull()
        assertEquals(403, (error as Problem).status)
        assertEquals(1, calls)
    }

    @Test fun miniMaxFallsBackWithinRegionOnlyAndSkipsInactiveWeeklyWindow() {
        val http = Fixtures {
            when (it.url) {
                "https://api.minimaxi.com/v1/token_plan/remains" -> throw Problem("旧版", 404)
                "https://api.minimaxi.com/v1/api/openplatform/coding_plan/remains" ->
                    """{"base_resp":{"status_code":0},"data":{"model_remains":[{"model_name":"general",
                        "current_interval_remaining_percent":56,"current_weekly_remaining_percent":100,
                        "current_weekly_status":3,"end_time":$end}]}}"""
                else -> error("wrong route")
            }
        }
        val actual = runBlocking { Gateway(http) { now }.fetch(source(Service.MINIMAX), null) }
        assertEquals(2, http.calls.size)
        val single = actual.accounts.single().windows.single()
        single.expectLeft(56.0)
        assertEquals(end, single.resetsAt)
        val money = read(source(Service.MINIMAX_PAYG).copy(international = true)) {
            assertEquals("https://api.minimax.io/account/query_balance", it.url)
            """{"available_amount":22.20,"base_resp":{"status_code":0}}"""
        }
        assertEquals("USD", money.accounts.single().windows.single().currency)
    }

    @Test fun newApiTokenHonorsConversionAndUnlimited() {
        val token = source(Service.NEW_API_TOKEN)
        for (unlimited in listOf(true, false)) {
            val actual = read(token) {
                when (it.url) {
                    "https://relay.example/api/status" -> {
                        assertTrue(it.headers.isEmpty())
                        """{"data":{"quota_per_unit":10}}"""
                    }
                    "https://relay.example/api/usage/token/" -> {
                        assertEquals("Bearer test-only", it.headers["Authorization"])
                        """{"data":{"unlimited_quota":$unlimited,"total_available":80,"total_used":20,"expires_at":$end}}"""
                    }
                    else -> error("wrong route")
                }
            }.accounts.single().windows.single()
            assertEquals(unlimited, actual.unlimited)
            assertEquals(if (unlimited) null else 8.0, actual.remaining)
            assertEquals("expiry", actual.boundary)
        }
    }

    @Test fun newApiAccountCanReadWithoutOptionalSpending() {
        val actual = read(source(Service.NEW_API_ACCOUNT).copy(accountId = "808")) {
            when (it.url) {
                "https://relay.example/api/status" -> """{"data":{"enable_data_export":false}}"""
                "https://relay.example/api/user/self" -> {
                    assertEquals("808", it.headers["New-Api-User"])
                    """{"success":true,"data":{"quota":2400000,"used_quota":600000}}"""
                }
                else -> error("data export disabled")
            }
        }
        val a = actual.accounts.single()
        assertEquals(4.8, a.windows.single().remaining)
        assertEquals(1.2, a.spend?.lifetime)
        assertNull(a.spend?.today)
        assertTrue(actual.notice.contains("500,000"))
    }

    @Test fun sub2ApiKeepsBalanceWhenOptionalCallFails() {
        val account = read(source(Service.SUB2API)) {
            assertTrue(it.url.startsWith("https://relay.example/api/v1/"))
            when {
                it.url.endsWith("/auth/me") -> """{"code":0,"data":{"balance":0}}"""
                it.url.endsWith("/usage/dashboard/stats") -> """{"code":0,"data":{"total_actual_cost":5.87}}"""
                it.url.contains("/usage/stats?period=month&timezone=") -> throw Problem("模拟不可用", 503)
                else -> error("wrong route")
            }
        }.accounts.single()
        assertEquals(0.0, account.windows.single().remaining)
        assertNull(account.spend?.month)
        assertEquals(5.87, account.spend?.lifetime)
    }

    @Test fun customUsesExactPathHeaderDivisorAndArrayIndex() {
        val account = read(source(Service.CUSTOM).copy(
            url = "https://relay.example/account/balance/",
            mapping = Mapping("funds.0.balance", "funds.0.consumed", "funds.0.cap", 100.0, "CNY", true),
        )) {
            assertEquals("https://relay.example/account/balance/", it.url)
            assertEquals(mapOf("X-API-Key" to "test-only"), it.headers)
            """{"funds":[{"balance":"798","cap":1000,"consumed":202}]}"""
        }.accounts.single()
        val value = account.windows.single()
        assertEquals(7.98, value.remaining)
        value.expectLeft(79.8)
        assertEquals(2.02, account.spend?.lifetime)
    }

    @Test fun openCodeUsesReportedPercentWithoutInventingMoney() {
        val rows = inspect(Service.OPENCODE_GO, "https://opencode.ai/zen/go/v1/usage",
            """{"usage":{"rolling":{"percent":40},"weekly":{"status":"rate-limited"},
                "monthly":{"percent":13,"resetsAt":"2026-02-19T09:00:00Z"}}}""").windows
        rows[0].expectLeft(60.0)
        rows[1].expectLeft(0.0)
        assertEquals(end, rows[2].resetsAt)
        assertTrue(rows.all { it.limit == null && it.used == null })
        assertTrue(runCatching { read(source(Service.OPENCODE_GO)) {
            """{"usage":{"weekly":{"percent":2}}}"""
        } }.exceptionOrNull() is Problem)
    }

    @Test fun hermesConvertsBasisPointsAndFallsBackToMonthlyGrant() {
        val url = "https://portal.nousresearch.com/api/oauth/account"
        val gauges = inspect(Service.HERMES, url,
            """{"usage_window":{"gauges":[{"id":"day","scope":"all","used_bp":5400},
                {"id":"day","scope":"all","used_bp":9900},{"id":"week","scope":"all","used_bp":-8},
                {"id":"top_tier","scope":"top_tier","used_bp":3200}]},
                "paid_service_access":{"purchased_credits_remaining":2}}""")
        assertEquals(3, gauges.windows.size)
        gauges.windows.first().expectLeft(46.0)
        assertEquals("大型模型", gauges.windows[1].name)
        assertEquals(2.0, gauges.windows[2].remaining)
        val legacy = inspect(Service.HERMES, url, """{"subscription":{"monthly_credits":25,"credits_remaining":12.5},
            "paid_service_access":{"total_usable_credits":35}}""")
        legacy.windows.first().expectLeft(50.0)
        assertEquals(35.0, legacy.windows.last().remaining)
    }

    @Test fun clineSeparatesMonthlySpendAndCreditsAndExcludesFreeTier() {
        val result = read(source(Service.CLINE)) {
            assertTrue(it.url.startsWith("https://api.cline.bot/api/v1/users/"))
            when {
                it.url.endsWith("/me/plan/usage-limits") ->
                    """{"success":true,"data":{"limits":[{"type":"weekly","percentUsed":21}]}}"""
                it.url.endsWith("/me") -> """{"success":true,"data":{"id":"user_7"}}"""
                it.url.endsWith("/user_7/balance") -> """{"success":true,"data":{"balance":500000}}"""
                it.url.contains("/user_7/usages/daily?startDate=2026-02-01") -> """
                    {"success":true,"data":{"items":[{"costUsd":227000000,"aiModelName":"m"},
                    {"costUsd":990000000,"aiModelName":"cline-free/kimi"},{"costUsd":55000000,"aiModelTypeName":"CLINE-FREE"}]}}
                    """
                else -> error("wrong route")
            }
        }.accounts.single()
        result.windows.first().expectLeft(79.0)
        assertEquals(0.5, result.windows.last().remaining)
        assertEquals(2.27, result.spend?.month)
    }

    @Test fun factoryCurrentAndLegacyAreMutuallyExclusive() {
        for (legacy in listOf(true, false)) {
            val account = read(source(Service.FACTORY)) {
                assertEquals("web-app", it.headers["x-factory-client"])
                when (it.url) {
                    "https://api.factory.ai/api/app/auth/me" ->
                        """{"userProfile":{"id":"test"},"organization":{"subscription":{"factoryTier":"Pro"}}}"""
                    "https://api.factory.ai/api/billing/limits" -> if (legacy) throw Problem("legacy", 404) else
                        """{"usesTokenRateLimitsBilling":true,"extraUsageBalanceCents":678,
                            "limits":{"standard":{"fiveHour":{"usedPercent":25,"secondsRemaining":120}},
                            "core":{"weekly":{"usedPercent":0}}}}"""
                    "https://api.factory.ai/api/organization/subscription/usage?useCache=true&userId=test" -> {
                        assertTrue(legacy)
                        """{"usage":{"standard":{"userTokens":2,"totalAllowance":8,"usedRatio":0},
                            "premium":{"usedRatio":0.7}}}"""
                    }
                    else -> error("wrong route")
                }
            }.accounts.single()
            assertEquals(2, account.windows.size)
            assertEquals("Pro", account.plan)
            account.windows.first().expectLeft(75.0)
            if (legacy) account.windows.last().expectLeft(30.0)
            else {
                assertEquals(6.78, account.windows.last().remaining)
                assertEquals(now + 120000, account.windows.first().resetsAt)
            }
        }
    }

    @Test fun unrecognizedResponseNeverBecomesZeroBalance() {
        for (kind in Service.entries.filterNot { it.isHub }) {
            val e = runCatching { read(source(kind)) { "{}" } }.exceptionOrNull()
            assertTrue("$kind should reject empty responses", e is Problem)
        }
        for (row in listOf("""{"success":false,"data":{"balance":4}}""", """{"data":{"balance":"NaN"}}""",
            """{"data":{"balance":"Infinity"}}""", """{"data":{"balance":false}}""")) {
            assertTrue(runCatching { read(source(Service.CUSTOM)) { row } }.exceptionOrNull() is Problem)
        }
    }

    @Test fun newApiRespectsTodayRollingWeekAndCalendarMonth() {
        val today = now.localDate()
        fun start(date: java.time.LocalDate) = date.atStartOfDay(java.time.ZoneId.systemDefault()).toEpochSecond()
        val periods = mapOf(start(today) to 50, start(today.minusDays(6)) to 200, start(today.withDayOfMonth(1)) to 450)
        val actual = read(source(Service.NEW_API_ACCOUNT)) {
            when (it.url.substringBefore('?')) {
                "https://relay.example/api/status" -> """{"data":{"enable_data_export":true,"quota_per_unit":100}}"""
                "https://relay.example/api/user/self" -> """{"data":{"quota":450,"used_quota":1050}}"""
                "https://relay.example/api/data/self" -> {
                    val ts = it.url.substringAfter("start_timestamp=").substringBefore('&').toLong()
                    assertTrue(it.url.contains("end_timestamp=${now / 1000}"))
                    """{"success":true,"data":[{"quota":${periods.getValue(ts)}},{"quota":20}]}"""
                }
                else -> error("wrong route")
            }
        }.accounts.single()
        if (start(today) % 3600 == 0L) {
            assertEquals(0.70, actual.spend?.today)
            assertEquals(2.20, actual.spend?.week)
            assertEquals(4.70, actual.spend?.month)
        } else {
            assertNull(actual.spend?.today)
        }
        assertEquals(10.5, actual.spend?.lifetime)
    }
}
