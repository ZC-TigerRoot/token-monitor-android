package io.github.tokenmonitor.mobile

import io.github.tokenmonitor.mobile.data.Repository
import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.network.*
import io.github.tokenmonitor.mobile.widget.WidgetData
import kotlinx.coroutines.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth

class HubDetailsTest {
    private val now = Instant.parse("2026-04-05T08:00:00Z").toEpochMilli()
    private val hub = Source(Service.HUB, url = "https://demo.example/proxy/api/stats", secret = "fixture-secret")
    private val row = """{"client":"claude","sessionId":"unique-session","title":"private-heading",
        "projectLabel":"internal-project","messageCount":14,"turnEnded":false,"lastUsedAt":$now,
        "totalTokens":1200,"inputTokens":100,"outputTokens":400,"cacheReadTokens":500,"cacheWriteTokens":200,
        "contextTokens":62500,"contextWindow":250000,"reasoningEffort":"high","reasoningTokens":250,
        "timedOutputTokens":300,"timedDurationMs":3000,"promptCache":{"observedAt":$now,"ttlSeconds":300},
        "messages":["do-not-copy"],"models":{"model-z":1200}}"""
    private val payload = """{
        "periods":{"today":{"totalTokens":1200,"outputTokens":400,"cacheReadTokens":500,"cacheWriteTokens":200,
           "unpricedTokens":100,"modelUnpricedTokens":{"model-z":100},"models":{"model-z":1200},
           "projects":{"private-key":{"tokens":1200,"label":"internal-project","costUsd":1.25}},
           "sessions":{"unique-session":$row}},
           "month":{"totalTokens":2000,"sessions":{"unique-session":$row}},
           "allTime":{"totalTokens":2400,"sessions":{"bogus":$row}}},
        "devices":[{"deviceId":"pc","hostname":"Example host","periods":{"today":{"sessions":{"unique-session":$row}}},
           "clientHealth":{"clients":{"claude":{"overall":"attention","collection":{"state":"failed",
              "syncDetailCode":"permission-denied"},"source":{"checkedCount":2,"detectedCount":1}}}}}],
        "deviceCount":2,"subscriptionsUpdatedAt":"2026-04-05",
        "limits":{"providers":[{"provider":"thirdparty","adapterId":"sub2api","sourceDeviceId":"pc",
          "status":"ok","workspaceKind":"personal","accountKey":"private-account-key","accountEmail":"secret@example.org",
          "usageSummary":{"requests":23,"standardCost":4.25,"actualCost":2.25,"averageDurationMs":678},
          "resetCredits":{"availableCount":2,"expirations":["2027-01-05"],"grants":[{"label":"Extra",
            "resetsLeft":2,"resetsTotal":4,"usableNow":true,"clears":["weekly"]}]},
          "balance":{"amount":10,"currency":"USD","giftBalance":8,"cashBalance":2,"searchSpend":1.2,
            "fetchSpend":0.3,"quotaGroup":"PrivateGroup","tranches":[{"amount":4,"expiresAt":"2027-02-10"}]}}]}
        }"""

    @Test fun keysAndPrivateRowsNeverEnterStorageAndWidgetProjectionIsExplicit() {
        val snapshot = Hub.stats(payload.byteInputStream(), hub, now)
        val usage = requireNotNull(snapshot.hub)
        val stats = requireNotNull(usage.privateData)
        assertEquals(1, stats.periods.getValue("today").sessions.size)
        assertEquals(1, stats.periods.getValue("month").sessions.size)
        assertTrue(stats.periods.getValue("allTime").sessions.isEmpty())
        assertEquals("internal-project", stats.periods.getValue("today").projects.single().label)
        val session = usage.tasks!!.single().session!!
        assertEquals(25.0, session.contextPercent)
        assertEquals(100.0, session.timing?.perSecond)
        assertEquals(62.5, session.parts?.hitPercent)
        assertEquals(250L, session.parts?.reasoning)
        assertEquals(1L, session.cacheRemaining(now + 299999))
        assertNull(session.cacheRemaining(now + 300000))
        assertNull(session.cacheRemaining(now - 1))
        assertNull(session.copy(client = "codex").cacheRemaining(now))
        assertEquals(100L, usage.today.parts?.input)
        assertEquals(100L, usage.today.models.single().unpriced)
        assertEquals("permission-denied", usage.devices.single().info?.checks?.single()?.issue)
        val info = snapshot.accounts.single().info!!
        assertEquals("Example host", info.origin)
        assertEquals(8.0, info.gift)
        assertEquals(2.0, info.cash)
        assertEquals(1.2, info.search)
        assertEquals(0.3, info.fetch)
        assertEquals(4.0, info.lots.single().amount, 0.0)
        assertEquals(23L, info.usage?.requests)
        assertEquals(2.25, info.usage?.actualCost)
        assertEquals(678.0, info.usage?.durationMs)
        assertEquals(true, info.credits?.grants?.single()?.usable)
        val cache = Json.encodeToString(snapshot)
        for (word in listOf("internal-project","private-heading","unique-session","private-key","secret@example.org","do-not-copy"))
            assertFalse(word, cache.contains(word))
        val restored = Json.decodeFromString<Snapshot>(cache)
        assertNull(restored.hub?.privateData)
        assertNull(restored.hub?.tasks)
        assertEquals(snapshot.accounts, restored.accounts)
        val saved = Saved(listOf(Connection(hub, snapshot)))
        assertNull(WidgetData.from(saved, now).contextPercent)
        val optIn = saved.copy(widgetContext = true)
        val projected = WidgetData.from(optIn, now)
        assertEquals(25.0, projected.contextPercent)
        assertNull(WidgetData.from(optIn, now + 600001L).contextPercent)
        for (word in listOf("Example host", "private-heading", "private-account-key", "PrivateGroup", "model-z"))
            assertFalse(Json.encodeToString(projected).contains(word))
    }

    @Test fun publicStatsDiscardPersonalFieldsEvenIfReturnedAndMakeNoPrivateRequests() {
        val public = hub.copy(publicStats = true)
        val snapshot = Hub.stats(payload.byteInputStream(), public, now)
        assertNull(snapshot.hub?.privateData)
        assertTrue(snapshot.hub!!.devices.isEmpty())
        assertEquals(2, snapshot.hub?.deviceCount)
        assertNull(snapshot.accounts.single().info?.usage)
        val raw = Json.encodeToString(snapshot)
        for (word in listOf("internal-project","private-heading","private-account-key","PrivateGroup","Example host"))
            assertFalse(word, raw.contains(word))
        val http = Fixtures { error("Should not reach the network") }
        assertThrows(Problem::class.java) { Gateway(http).hubReader(public) }
        assertTrue(http.calls.isEmpty())
    }

    @Test fun historyCarriesComponentsAndDoesNotInventAZeroForUnavailableSamples() {
        val json = """{"summary":{"activeDaysComplete":false},"dailyTotals":[{"date":"2024-03-01","tokens":499}],
            "daily":[{"date":"2026-01-02","tokens":500,"messages":12,"activeTimeMs":156000,
            "cacheReadTokens":250,"cacheWriteTokens":50,"outputTokens":100,"tokenComponentsAvailable":true,
            "perModel":{"abc":{"tokens":500,"cacheReadTokens":250,"unclassifiedTokens":80}}},
            {"date":"2026-01-03","tokens":500,"cacheReadTokens":0,"outputTokens":0,"tokenComponentsAvailable":false},
            {"date":"2026-01-04","tokens":400,"outputTokens":100,"cacheWriteTokens":10,
            "cacheReadTokens":90,"unclassifiedTokens":30,"tokenComponentsAvailable":false}]}"""
        val rows = Hub.history(json.byteInputStream())
        assertEquals(3, rows.size)
        assertEquals(12L, rows.last().messages)
        assertEquals(50L, rows.last().usage.cacheWrite)
        assertEquals(100L, rows.last().usage.parts?.input)
        assertEquals(170L, rows.last().usage.models.single().parts?.input)
        assertEquals(500L, rows[1].usage.unclassified)
        assertNull(rows[1].usage.output)
        assertEquals(170L, rows.first().usage.parts?.input)
        val m = HistoryReport(rows).monthly()
        assertEquals(1400L, m.single().usage.tokens)
        assertNull(m.single().activeMs)
        assertEquals(3L, rows.activity(LocalDate.parse("2026-01-04")).currentStreak)
        assertEquals(0L, rows.activity(LocalDate.parse("2026-01-05")).currentStreak)
    }

    @Test fun aliasesMergeTimingByDurationAndDoNotRepriceOrChangeAccountIdentity() {
        val prefs = HubPreferences(grouping = "duplicates", aliases = mapOf("gpt-5.4" to "Work"),
            accounts = mapOf("codex" to SharedAccounts(mapOf("b" to "Second"), listOf("b", "a"))))
        val models = listOf(Breakdown("openai/gpt-5.4", 1000, 2.0, 30, timing = Timing(1000, 100)),
            Breakdown("gpt-5.4", 500, 1.0, timing = Timing(3000, 200)), Breakdown("vendor/solo", 25))
        val grouped = models.modelNames(prefs).group(models)
        assertEquals(listOf("Work", "vendor/solo"), grouped.map { it.name })
        assertEquals(75.0, grouped.first().timing?.perSecond)
        assertEquals(1500L, grouped.first().tokens)
        assertEquals(3.0, grouped.first().cost)
        assertEquals(30L, grouped.first().unpriced)
        val rows = listOf("a","b").map { Account("s/codex/$it","codex","Codex") }
        assertEquals("Second", prefs.present(rows).first().label)
        assertEquals("s/codex/b", prefs.present(rows).first().id)
        assertEquals("vendor/solo", models.last().name)
    }

    @Test fun anchoredMonthEndsOverrideAndCancellationNeverInventAnotherCharge() {
        fun date(raw: String) = LocalDate.parse(raw)
        val p = PlanPeriod("Plus", 2000, "USD", date("2024-01-31"), 1, true)
        assertEquals(date("2024-02-29"), p.next(date("2024-02-01")))
        assertEquals(date("2024-03-31"), p.next(date("2024-03-01")))
        val moved = p.copy(override = date("2024-03-23"))
        assertEquals(date("2024-02-29"), moved.next(date("2024-02-03")))
        assertEquals(date("2024-04-23"), moved.next(date("2024-04-01")))
        assertNull(p.copy(renew = false).next(date("2024-02-01")))
        assertNull(p.copy(end = date("2024-02-29")).next(date("2024-02-01")))
        assertEquals(date("2026-01-31"), p.copy(stepMonths = 12).next(date("2025-02-28")))
        val doc = wireJson.parseToJsonElement("""{"subscriptions":[
            {"provider":"codex","periods":[{"planName":"A","startDate":"2024-01-31","currency":"USD","amountMinor":1000},
            {"planName":"B","startDate":"2024-02-10","amountMinor":2000,"currency":"USD"}]},
            {"provider":"deepseek","kind":"topup","currency":"CNY",
              "topUps":[{"date":"2024-02-08","amountMinor":5100,"creditAmountMinor":5500}]}]}""").obj()!!
        val ledger = parseLedger(doc, HubPreferences())
        val february = ledger.calendar(YearMonth.of(2024, 2))
        assertEquals(listOf(BillKind.TOP_UP, BillKind.START), february.map { it.kind })
        assertEquals(listOf("CNY","USD"), february.map { it.unit })
        assertEquals(5500L, ledger.entries.last().topUps.single().credit)
    }

    @Test fun privateReadersBoundVersionsAndPageIdentityAndEscapeQueryParameters() {
        val rev = "0".repeat(64)
        val http = Fixtures { call ->
            when {
                call.url.endsWith("health") -> """{"ok":true,"runtime":"node-hub"}"""
                call.url.endsWith("content") -> """{"sessionTitles":{"enabled":true}}"""
                "all-time-projects" in call.url && "page=" !in call.url -> """{"revision":"$rev","pageCount":1}"""
                "all-time-projects" in call.url -> """{"rows":[["x",{"label":"y","tokens":77}]]}"""
                "page=" in call.url -> """{"rows":[["last30","projects","bad",{"tokens":12}]]}"""
                else -> """{"revision":"r 1","ranges":{"last7":{"start":"2026-04-01","end":"2026-04-07",
                    "totals":{"totalTokens":12},"firstPage":0,"pageCount":1,"sessions":0,"projects":1}}}"""
            }
        }
        val client = Gateway(http).hubReader(hub)
        val device = Device("PC", "", false, 0L, emptyMap(), "alpha &?=1")
        runBlocking {
            assertEquals(true, client.status().titles)
            assertTrue(runCatching { client.range(device, "r 1", "last7") }.exceptionOrNull() is Problem)
            assertTrue(runCatching { client.projects(device.id, rev) }.exceptionOrNull() is Problem)
            assertTrue(runCatching { client.range(device, "obsolete", "last7") }.exceptionOrNull() is Problem)
        }
        assertTrue(http.calls.all { it.url.startsWith("https://demo.example/proxy/api/") && it.body == null })
        val queries = http.calls.filter { "deviceId=" in it.url }
        assertTrue(queries.all { "alpha%20%26%3F%3D1" in it.url })
        assertTrue(queries.any { "revision=r%201" in it.url })
        assertTrue(http.calls.first { it.url.endsWith("/health") }.headers.isEmpty())
        assertTrue(http.calls.filterNot { it.url.endsWith("/health") }.all { it.headers["Authorization"] == "Bearer fixture-secret" })
    }

    @Test fun cachedSharedSettingsAreReusedUntilTheHubAnnouncesANewVersion() = runBlocking {
        var revision = 1
        val http = Fixtures {
            when {
                it.url.endsWith("/stats") -> """{"periods":{"today":{"totalTokens":5}},"historyRevision":"abc",
                    "syncSettingsRevisions":{"modelAliases":$revision,"customPricing":0}}"""
                it.url.endsWith("/history") -> """{"daily":[],"monthly":[{"month":"2026-04","tokens":5}]}"""
                else -> """{"revision":$revision,"value":{"modelAliasGrouping":"off","modelAliases":{"from":"to-$revision"}}}"""
            }
        }
        val gateway = Gateway(http) { now }
        val first = gateway.fetch(hub, null)
        val second = gateway.fetch(hub, first)
        assertEquals(1, http.calls.count { "/settings/" in it.url })
        revision++
        val third = gateway.fetch(hub, second)
        assertEquals(2, http.calls.count { "/settings/" in it.url })
        assertEquals("to-2", third.hub?.preferences?.aliases?.get("from"))
        assertEquals(5L, third.hub?.months?.single()?.usage?.tokens)
    }

    @Test fun legacyHistoryIsEnrichedEvenWithAnIdenticalUpstreamRevision() = runBlocking {
        val yesterday = now.localDate().minusDays(1).toString()
        val legacy = Snapshot(now, HubUsage(Usage(50), date = now.localDate().toString(), historyFetchedAt = now,
            historyRevision = "same", days = listOf(Day(yesterday, Usage(30)))))
        val http = Fixtures { call ->
            if (call.url.endsWith("history"))
                """{"daily":[{"date":"$yesterday","tokens":30,"cacheReadTokens":12,"cacheWriteTokens":5,"outputTokens":3}],
                    "monthly":[{"month":"${yesterday.take(7)}","tokens":80}]}"""
            else """{"periods":{"today":{"totalTokens":50}},"historyRevision":"same"}"""
        }
        val gateway = Gateway(http) { now }
        val enriched = gateway.live(hub, legacy)
        assertEquals(10L, enriched.hub?.days?.single()?.usage?.parts?.input)
        assertEquals(80L, enriched.hub?.months?.single()?.usage?.tokens)
        gateway.fetch(hub, enriched)
        assertEquals(1, http.calls.count { it.url.endsWith("history") })
    }

    @Test fun optionalProviderDetailsComeFromExistingDirectResponses() {
        fun obj(value: String) = wireJson.parseToJsonElement(value).obj()!!
        val claude = Plans.claude(obj("""{"cedar_ember":{"grants":[
            {"label":"Spring","resets_left":2,"resets_total":5,"ends_at":${now + 1000},"usable_now":true},
            {"label":"Old","resets_left":7,"ends_at":${now - 1000}}]}}"""), now)
        assertEquals(2L, claude.info?.credits?.count)
        assertEquals("Spring", claude.info?.credits?.grants?.single()?.label)
        val codex = Plans.codex(obj("""{"rate_limit_reset_credits":{"available_count":1,"next_expires_at":${now + 1000}}}"""))
        assertEquals(now + 1000, codex.info?.credits?.next)
        val new = Wallets.newApi(true, obj("""{"data":{"request_count":35,"group":"Home","quota":1000}}"""),
            null, emptyMap())
        assertEquals(35L, new.info?.requests)
        assertEquals("Home", new.info?.group)
        val credit = Wallets.sub2api(obj("""{"code":0,"data":{"balance":18}}"""),
            obj("""{"code":0,"data":{"total_requests":100,"total_tokens":1500,"total_cost":12,"total_actual_cost":9}}"""), null)
        assertEquals(100L, credit.info?.usage?.requests)
        assertEquals(12.0, credit.info?.usage?.standardCost)
        assertEquals(9.0, credit.info?.usage?.actualCost)
    }

    @Test fun removingAServerDiscardsAnInFlightFinancialRead() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val data = Saved(connections = listOf(Connection(hub, Snapshot(now))))
        val repo = Repository(InMemory(data), Gateway(Fixtures { """{"subscriptions":[]}""" }))
        repo.load()
        val result = async {
            runCatching { repo.inspect(hub.id) { entered.complete(Unit); resume.await(); subscriptions(HubPreferences()) } }
        }
        entered.await()
        repo.remove(hub.id)
        resume.complete(Unit)
        assertTrue(result.await().exceptionOrNull() is Problem)
        assertNull(repo.ui.value.saved.server)
    }
}
