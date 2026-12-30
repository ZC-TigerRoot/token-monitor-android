package io.github.tokenmonitor.mobile

import io.github.tokenmonitor.mobile.data.Repository
import io.github.tokenmonitor.mobile.data.forDisplay
import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.network.Fetcher
import io.github.tokenmonitor.mobile.network.Gateway
import io.github.tokenmonitor.mobile.network.codexKey
import io.github.tokenmonitor.mobile.widget.WidgetData
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId

class MonitorRulesTest {
    private val now = LocalDate.of(2026, 12, 30).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val src = Source(Service.CODEX, "phone", secret = "private-key")
    private val hub = Source(Service.HUB, "desktop", secret = "private-hub")
    private val config = MonitorOptions(alerts = AlertSettings(enabled = true))
    private val reset = now + 3_600_000L

    private fun quota(left: Double, at: Long = now, end: Long? = reset, id: String = src.id) =
        Account(id, "codex", "Codex", label = "sensitive", plan = "Plus", updated = at,
            windows = listOf(Window("5 小时", left, resetsAt = end)))

    private fun saved(account: Account, memory: AlertMemory = AlertMemory(), time: Long = account.updated!!) =
        Saved(listOf(Connection(src, Snapshot(time, accounts = listOf(account)))), options = config, alerts = memory)

    @Test fun thresholdCrossingsAreDurableAndRecoverOnlyWithANewReading() {
        var memory = AlertMemory()
        fun tick(left: Double, time: Long, end: Long = reset): List<Signal> {
            val result = saved(quota(left, time, end), memory).evaluate(time, src.id)
            memory = Json.decodeFromString(Json.encodeToString(result.state))
            return result.events
        }
        assertTrue(tick(88.0, now).isEmpty())
        assertEquals("剩余 20%", tick(20.0, now + 1).single().body.substringBefore(" · "))
        assertTrue(tick(18.0, now + 2).isEmpty())
        assertTrue(tick(19.0, now + 3).isEmpty())
        assertEquals(1, tick(4.0, now + 4).size)
        assertTrue(tick(4.0, now + 5).isEmpty())
        assertTrue(tick(0.0, now + 1).isEmpty())
        assertEquals(1, tick(0.0, now + 6).size)
        assertTrue(tick(0.0, now + 7).isEmpty())
        assertTrue(tick(0.0, reset + 1).isEmpty())
        val recovery = tick(98.0, reset + 2, reset + 3_600_000)
        assertTrue(recovery.single().title.contains("恢复"))
        assertFalse(recovery.toString().contains("sensitive"))
        assertTrue(tick(98.0, reset + 3, reset + 3_600_000).isEmpty())
        assertEquals(1, tick(16.0, reset + 4, reset + 3_600_000).size)
    }

    @Test fun ignoreCacheOldObservationsUnknownIdentitiesAndExpenses() {
        val low = quota(2.0)
        val w = low.windows.first()
        for (account in listOf(low.copy(identified = false), low.copy(stale = true), low.copy(status = "unauthorized"),
            low.copy(updated = now + 3000), low.copy(updated = now - 4_000_000), low.copy(windows = listOf(w, w)),
            low.copy(windows = listOf(w.copy(metric = Metric.SPEND))), low.copy(windows = listOf(w.copy(unlimited = true))))) {
            assertTrue(saved(account, time = now).evaluate(now, src.id).events.isEmpty())
        }
        assertTrue(saved(low).evaluate(now, "unrelated").events.isEmpty())
        assertTrue(saved(low).copy(options = MonitorOptions()).evaluate(now, src.id).events.isEmpty())
        assertTrue(saved(low).copy(connections = saved(low).connections.map { it.copy(error = "network") })
            .evaluate(now, src.id).events.isEmpty())
        val custom = config.copy(alerts = config.alerts.copy(levels = listOf(1)))
        assertTrue(saved(low).copy(options = custom).evaluate(now, src.id).events.isEmpty())
        assertEquals(listOf(30, 7, 1), parseThresholds("1， 7 30,7"))
        for (bad in listOf("", "0", "100", "2,-1", "20 foo", "1,2,3,4,5,6,7")) assertNull(parseThresholds(bad))
    }

    @Test fun forecastHonorsScheduleDenominationResetsTopUpsAndMissingSamples() {
        var connection: Connection? = null
        fun tick(left: Double, minutes: Int, end: Long? = reset, plan: String = "Plus"): Reading {
            val at = now + minutes * 60_000L
            val account = quota(left, at, end).copy(plan = plan)
            val link = Connection(src, Snapshot(at, accounts = listOf(account))).withRecordsFrom(connection)
            connection = link
            return Reading(account, link)
        }
        fun Reading.prediction() = forecast(account.windows.single(), observationTime)
        assertNull(tick(41.0, 0).prediction())
        assertNull(tick(35.0, 5).prediction())
        val fast = tick(29.0, 10)
        val forecast = requireNotNull(fast.prediction())
        assertEquals(72.0, forecast.perHour, .0001)
        assertEquals(1_450_000L, forecast.runsOut - fast.observationTime)
        assertTrue(forecast.shortfall!! > 0)
        assertNull(fast.copy(connection = fast.connection.copy(error = "network")).prediction())
        assertNull(fast.forecast(fast.account.windows.single(), reset))
        assertNull(tick(99.0, 15).prediction())
        assertNull(tick(90.0, 20, reset + 300_000).prediction())
        assertNull(tick(89.0, 25, reset + 300_000, "Other").prediction())
        assertNull(tick(87.0, 30, null).prediction())
        assertNull(tick(85.0, 35, null).prediction())
        assertNotNull(tick(83.0, 40, null).prediction())
        assertNull(tick(43.0, 120, null).prediction())
        val result = (121..700).map { tick(43.0 - (it - 120) / 100.0, it, null) }.last()
        assertTrue(result.connection.samples.getValue(src.id).single().points.size <= 73)
        assertEquals(1, result.connection.records.getValue(src.id).size)
    }

    @Test fun worstWindowDrivesOrderingAndAutoWidgetButNeverSubstitutesForPins() {
        val good = quota(80.0)
        val low = quota(97.0, end = now + 15_000, id = "low").copy(windows =
            listOf(Window("5 小时", 97.0, resetsAt = now + 15_000), Window("每周", 2.0)))
        val stale = quota(1.0, id = "stale").copy(stale = true)
        val rows = listOf(good, low, stale).map { Connection(src.copy(id = it.id), Snapshot(now, accounts = listOf(it))) }
        val data = Saved(rows, options = config.copy(attentionWidget = true))
        assertEquals("phone", data.accountGroups(now, order = QuotaOrder.AVAILABLE).first().primary.account.id)
        assertEquals("low", data.accountGroups(now, order = QuotaOrder.RESET).first().primary.account.id)
        assertEquals("stale", data.accountGroups(now, order = QuotaOrder.ISSUE).first().primary.account.id)
        assertEquals(Availability.LOW, data.accountGroups(now)[1].status)
        assertEquals("每周", WidgetData.from(data, now).window?.name)
        assertEquals(80.0, WidgetData.from(data.copy(pin = Pin("phone", "5 小时")), now).window?.percentLeft)
        assertTrue(WidgetData.from(data.copy(pin = Pin("gone", "5 小时")), now).missingPin)
    }

    @Test fun customQuotaOrderSurvivesFilteringAndOnlyRanksStableAccounts() = runBlocking {
        fun remoteId(key: String) = "desktop/codex/$key"
        val rows = listOf("a", "new2", "b", "new1", "temp").map {
            quota(50.0, id = remoteId(it)).copy(identified = it != "temp")
        }
        val options = MonitorOptions(order = QuotaOrder.CUSTOM, customOrder = listOf(
            remoteId("temp"), remoteId("b"), src.id, remoteId("missing"), remoteId("a")))
        val remote = Connection(hub, Snapshot(now, accounts = rows))
        val data = Saved(listOf(remote) + saved(quota(40.0)).connections, options = options)
        fun List<AccountGroup>.ids() = map { it.primary.account.id.substringAfterLast('/') }
        assertEquals(listOf("b", "phone", "a", "new2", "new1", "temp"), data.accountGroups(now).ids())
        val hubOnly = data.readings.filter { it.fromHub }
        assertEquals(listOf("b", "a", "new2", "new1", "temp"), data.accountGroups(now, hubOnly).ids())
        assertEquals(listOf("a", "new2", "b", "new1", "temp", "phone"),
            data.accountGroups(now, order = QuotaOrder.DEFAULT).ids())
        assertEquals(MonitorOptions(order = QuotaOrder.RESET), Json.decodeFromString<MonitorOptions>("""{"order":"RESET"}"""))
        val store = InMemory(Json.decodeFromString<Saved>(Json.encodeToString(data)))
        assertEquals(options, store.saved.options)
        val repo = Repository(store, Fetcher { _, _ -> error("No network") })
        repo.load()
        repo.remove(hub.id)
        assertEquals(listOf(src.id), store.saved.options.customOrder)
    }

    @Test fun mergedCustomRankUsesTheEarliestMemberEvenWhenThePrimaryChanges() {
        val identity = codexKey("user@test.invalid", "workspace")
        val desktop = quota(60.0, now - 1, id = "desktop/codex/$identity")
        val other = quota(75.0, id = "desktop/codex/other")
        val remote = Connection(hub, Snapshot(now, accounts = listOf(other, desktop)))
        val direct = Connection(src, Snapshot(now, accounts = listOf(quota(61.0).copy(profileKey = identity))))
        val options = MonitorOptions(mergeAccounts = true, order = QuotaOrder.CUSTOM,
            customOrder = listOf(src.id, other.id, desktop.id))
        fun groups(link: Connection) = Saved(listOf(remote, link), options = options).forDisplay().accountGroups(now)
        val rows = groups(direct)
        assertEquals(listOf(src.id, other.id), rows.map { it.primary.account.id })
        assertEquals(desktop.id, groups(direct.copy(error = "offline")).first().primary.account.id)
        val moved = options.moveQuota(rows, rows.first(), 1)
        assertEquals(listOf(other.id, src.id, desktop.id), moved.customOrder)
        assertEquals(moved, moved.moveQuota(rows, rows.first(), 1))
    }

    @Test fun movingAQuotaKeepsMissingSlotsAndIncludesNewAccounts() {
        val options = MonitorOptions(order = QuotaOrder.CUSTOM, customOrder = listOf("a", "absent", "b"))
        val accounts = listOf("new", "a", "b").map { quota(30.0, id = it) }
        val rows = Saved(listOf(Connection(hub, Snapshot(now, accounts = accounts))), options = options).accountGroups(now)
        val moved = options.moveQuota(rows, rows.last(), -1)
        assertEquals(listOf("a", "absent", "new", "b"), moved.customOrder)
        assertEquals(listOf("new", "absent", "a", "b"), moved.moveQuota(rows, rows.last(), -1).customOrder)
    }

    @Test fun matchedAccountDeduplicatesNoticesAndRefreshesChooseNewestHealthySource() {
        val identity = codexKey("user@test.invalid", "workspace")
        val desktop = quota(12.0, now - 2, id = "desktop/codex/$identity")
        val phone = quota(11.0).copy(profileKey = identity)
        val remote = Connection(hub, Snapshot(now, accounts = listOf(desktop))).withRecordsFrom(null)
        val direct = Connection(src, Snapshot(now, accounts = listOf(phone))).withRecordsFrom(null)
        val raw = Saved(listOf(remote, direct), options = config.copy(mergeAccounts = true))
        val weekly = Window("每周", 1.0)
        val extended = raw.copy(
            connections = listOf(remote.copy(snapshot = Snapshot(now,
                accounts = listOf(desktop.copy(windows = desktop.windows + weekly)))), direct),
            options = raw.options.copy(attentionWidget = true)).forDisplay()
        assertEquals(weekly, extended.accountGroups(now).single().limit)
        assertEquals(weekly, WidgetData.from(extended, now).window)
        assertTrue(extended.evaluate(now, hub.id).events.single().title.contains("每周"))
        assertTrue(extended.evaluate(now, src.id).events.single().title.contains("5 小时"))
        val data = raw.forDisplay()
        val group = data.accountGroups(now).single()
        assertEquals(2, group.readings.size)
        assertEquals(src.id, group.primary.account.id)
        assertEquals(2, data.accountGroups(now, merge = false).size)
        assertTrue(data.evaluate(now, hub.id).events.isEmpty())
        val memory = data.evaluate(now, src.id)
        assertEquals(1, memory.events.size)
        val refreshed = raw.copy(connections = listOf(remote, direct.copy(error = "offline")), alerts = memory.state).forDisplay()
        assertTrue(refreshed.accountGroups(now).single().primary.fromHub)
        assertTrue(refreshed.evaluate(now, hub.id).events.isEmpty())
        assertEquals(2, raw.copy(connections = listOf(remote, direct.copy(snapshot =
            Snapshot(now, accounts = listOf(phone.copy(profileKey = null)))))).forDisplay().accountGroups(now).size)
    }

    @Test fun smallReboundsDoNotRearmLowBandsInTheSameWindow() {
        var state = AlertMemory()
        val counts = listOf(23.0, 9.0, 11.0, 8.0, 5.0, 8.0, 4.0).mapIndexed { i, left ->
            val result = saved(quota(left, now + i), state).evaluate(now + i, src.id)
            state = result.state
            result.events.size
        }
        assertEquals(listOf(0, 1, 0, 0, 1, 0, 0), counts)
    }

    @Test fun budgetRenewalAndCreditsAreIndependentAndOnlyNotifyOnce() {
        val rules = config.alerts.copy(dailyBudget = 8.0, monthlyBudget = 1.0, renewals = true)
        val data = Examples.data(now).copy(options = config.copy(alerts = rules))
        val id = data.server!!.source.id
        val ledger = Examples.ledger(now)
        val first = data.evaluate(now, id, ledger)
        assertEquals(2, first.events.count { it.topic == Topic.BUDGET })
        assertTrue(first.events.any { it.title.contains("订阅") })
        assertTrue(first.events.any { it.title.contains("额度即将到期") })
        assertTrue(data.copy(alerts = first.state).evaluate(now + 1, id, ledger).events.isEmpty())
        assertTrue(data.copy(options = data.options.copy(privacy = true)).evaluate(now, id, ledger)
            .events.none { it.body.contains("8.74") })
        assertTrue(data.budgets(now + 86_400_000L).isEmpty())
        val noHub = data.copy(connections = data.connections.filterNot { it.source.service.isHub })
        assertTrue(noHub.budgets(now).isEmpty())
        assertTrue(noHub.evaluate(now, id, ledger).events.none { it.title.contains("订阅") })
    }

    @Test fun longReminderLeadIncludesShortMonthsAndNonRenewingPlans() {
        val date = LocalDate.of(2027, 1, 31)
        val at = date.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val day = date.minusDays(14)
        val ledger = Ledger(listOf(
            SubscriptionEntry("codex", "Codex", "private account",
                listOf(PlanPeriod("Pro", 2000, "USD", day, 1, true)), "USD"),
            SubscriptionEntry("claude", "Claude", "private account",
                listOf(PlanPeriod("Pro", 2000, "USD", day.plusDays(1), 1, false)), "USD"),
        ), null)
        val rules = config.alerts.copy(renewals = true, leadDays = 30)
        val data = Saved(listOf(Connection(hub, Snapshot(at, HubUsage(Usage(1), date = date.toString())))),
            options = config.copy(alerts = rules))
        val first = data.evaluate(at, hub.id, ledger)
        assertEquals(2, first.events.size)
        assertTrue(first.events.all { it.ledger && !it.body.contains("private account") })
        assertTrue(first.events.any { it.title.contains("到期") })
        assertTrue(first.events.any { it.title.contains("续费") })
        assertTrue(data.copy(alerts = first.state).evaluate(at, hub.id, ledger).events.isEmpty())
    }

    @Test fun balanceAlertAndReportedSpendRespectCurrenciesSourceAndPrivacy() {
        val cash = Window("余额", remaining = 12.0, currency = "CNY", metric = Metric.CREDITS)
        val account = quota(80.0).copy(windows = listOf(cash), spend = Spend("CNY", today = 7.0, month = 400.0))
        val wallet = WalletRule("CNY", 6.0, 300.0, listOf(BalanceFloor("余额", "CNY", 15.0)))
        val custom = config.copy(alerts = config.alerts.copy(wallets = mapOf(src.id to wallet)))
        val data = saved(account).copy(options = custom)
        assertEquals(2, data.budgets(now).size)
        assertTrue(data.budgets(now).all { it.limitText.startsWith("¥") })
        assertEquals(Availability.LOW, data.accountGroups(now).single().status)
        assertEquals(true, WidgetData.from(data, now).low)
        val report = data.evaluate(now, src.id)
        assertEquals(3, report.events.size)
        assertEquals(2, report.events.count { it.topic == Topic.BUDGET })
        assertTrue(data.copy(alerts = report.state).evaluate(now, src.id).events.isEmpty())
        val changed = account.copy(updated = now + 1, windows = listOf(cash.copy(remaining = 15.01)))
        val restored = saved(changed, report.state).copy(options = custom).evaluate(now + 1, src.id)
        assertTrue(restored.events.single().title.contains("恢复"))
        val usd = account.copy(windows = listOf(cash.copy(currency = "USD")), spend = Spend("USD", 300.0))
        assertTrue(saved(usd).copy(options = custom).evaluate(now, src.id).events.isEmpty())
        val masked = data.copy(options = custom.copy(privacy = true))
        assertTrue(masked.evaluate(now, src.id).events.none { "¥" in it.body })
        assertTrue(masked.privateView().options.alerts.wallets.isEmpty())
        val store = InMemory(data)
        runBlocking {
            val repo = Repository(store, Fetcher { _, _ -> error("No network") })
            repo.load()
            repo.remove(src.id)
        }
        assertTrue(store.saved.options.alerts.wallets.isEmpty())
    }

    @Test fun renewalScheduleUsesPrivateHubOnlyAndDoesNotPersistLedgerData() = runBlocking {
        val today = LocalDate.now()
        var rev = "1"
        val fake = Fixtures { request ->
            when {
                request.url.endsWith("/subscriptions") -> """{"subscriptions":[{"provider":"codex",
                    "customAccountName":"private-ledger-label","startDate":"${today.minusDays(5)}",
                    "amountMinor":2000,"currency":"USD","nextRenewalOverride":"${today.plusDays(1)}"}]}"""
                request.url.endsWith("/history") -> """{"daily":[]}"""
                else -> """{"periods":{"today":{"totalTokens":123}},"subscriptionsUpdatedAt":"$rev"}"""
            }
        }
        val memory = InMemory(Saved(options = config))
        val events = mutableListOf<Signal>()
        val repo = Repository(memory, Gateway(fake), { events.addAll(it) }, {})
        val source = hub.copy(url = "https://example.org")
        fun calls() = fake.calls.count { it.url.endsWith("/subscriptions") }
        repo.connect(source)
        repo.refresh()
        assertEquals(0, calls())
        repo.updateOptions { it.copy(alerts = it.alerts.copy(renewals = true)) }
        repo.refresh()
        repo.refresh()
        assertEquals(1, calls())
        assertTrue(events.single().ledger)
        rev = "2"
        repo.refresh()
        assertEquals(2, calls())
        assertEquals(1, events.size)
        assertFalse(Json.encodeToString(memory.saved).contains("private-ledger-label"))
        repo.connect(source.copy(publicStats = true, secret = ""))
        repo.refresh()
        assertEquals(2, calls())
    }

    @Test fun onlyExplicitSessionEndAfterLiveStateCanComplete() {
        val tracker = TaskTracker()
        val data = Examples.data(now).copy(options = config.copy(alerts = config.alerts.copy(running = true, contextLevel = 20)))
        val original = data.hub!!
        fun Saved.change(h: HubUsage): Saved = copy(connections = connections.map { link ->
            if (!link.source.service.isHub) link else link.copy(snapshot = link.snapshot!!.copy(hub = h))
        })
        val events = tracker.observe(data, now)
        assertEquals(4, events.size)
        assertTrue(events.any { it.title.contains("等待输入") })
        assertFalse(events.toString().contains("整理接口"))
        assertTrue(tracker.observe(data, now).isEmpty())
        val idle = data.change(original.copy(tasks = emptyList()))
        assertTrue(tracker.observe(idle, now + 2).isEmpty())
        val completed = original.privateData!!.periods.getValue("today").sessions.map { it.copy(ended = true) }
        val done = data.change(original.copy(tasks = emptyList(), privateData =
            PrivateStats(mapOf("today" to PeriodDetails(sessions = completed)))))
        assertEquals(2, tracker.observe(done, now + 3000).size)
        assertTrue(tracker.observe(done, now + 4000).isEmpty())
        assertTrue(TaskTracker().observe(done, now).isEmpty())
        val pub = data.copy(connections = data.connections.map { it.copy(source = it.source.copy(publicStats = true)) })
        assertTrue(tracker.observe(pub, now).isEmpty())
    }

    @Test fun repositoryDoesNotNotifyOnRestoredCacheOrErrorAndPersistsStateBeforeDispatch() = runBlocking {
        val mem = InMemory(Saved(options = config))
        var offline = false
        val events = mutableListOf<Signal>()
        val fetcher = Fetcher { _, _ ->
            if (offline) throw IOException("test")
            val time = System.currentTimeMillis()
            Snapshot(time, accounts = listOf(quota(7.0, time, time + 60_000)))
        }
        fun repository() = Repository(mem, fetcher, { batch ->
            assertTrue(mem.saved.alerts.limits.isNotEmpty())
            events.addAll(batch)
        }, {})
        repository().connect(src)
        assertEquals(1, events.size)
        assertEquals(1, mem.saved.alerts.limits.size)
        val next = repository()
        next.load()
        next.refresh()
        offline = true
        next.refresh()
        assertEquals(1, events.size)
        next.updateOptions { it.copy(privacy = true) }
        assertEquals("", next.ui.value.saved.readings.first().account.label)
        assertEquals("sensitive", mem.saved.readings.first().account.label)
        next.remove(src.id)
        assertTrue(mem.saved.alerts.limits.isEmpty())
        assertEquals(MonitorOptions(), Json.decodeFromString<Saved>("""{"intervalMinutes":15}""").options)
    }
}
