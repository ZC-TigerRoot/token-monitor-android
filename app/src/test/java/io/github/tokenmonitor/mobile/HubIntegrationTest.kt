package io.github.tokenmonitor.mobile

import io.github.tokenmonitor.mobile.data.forDisplay
import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.network.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class HubIntegrationTest {
    private fun compareQuota(source: Source, snapshot: Snapshot): List<Reading> {
        val local = Source(Service.CODEX, id = "phone", secret = "demo", accountId = "work-01")
        val key = Source(Service.DEEPSEEK, id = "api", secret = "example-only")
        val codex = Account(local.id, "codex", "Codex", profileKey = codexKey("member@example.org", local.accountId))
        val deepSeek = Account(key.id, "deepseek", "DeepSeek")
        return Saved(listOf(Connection(source, snapshot),
            Connection(local, Snapshot(snapshot.fetchedAt, accounts = listOf(codex))),
            Connection(key, Snapshot(snapshot.fetchedAt, accounts = listOf(deepSeek))))).forDisplay().readings
    }

    @Test fun readsPrivateReportsAndVersionedPagesFromBothUpstreamServers() {
        assumeTrue("Run with the test fixture", System.getenv("RUN_HUB_TEST") == "1")
        runBlocking {
            for (port in listOf(17329, 17330)) {
                val source = Source(Service.HUB, url = "http://127.0.0.1:$port",
                    secret = "local-test-only", allowPrivateHttp = true)
                val gateway = Gateway()
                val snapshot = gateway.fetch(source, null)
                val hub = requireNotNull(snapshot.hub)
                val extra = requireNotNull(hub.privateData)
                val reader = gateway.hubReader(source)
                val device = hub.devices.first { it.id == "notebook" }
                assertEquals("0.114.0", device.info?.agent)
                assertEquals("active", device.info?.checks?.single()?.state)
                assertEquals(2, extra.deviceAccounts.getValue("notebook").size)
                assertEquals(60.0, hub.today.timing?.perSecond)
                assertEquals(54000.0, hub.today.timing?.perMinute)
                assertEquals("gpt-5.4", hub.today.clientModels["codex"]?.single()?.name)
                assertEquals(4, extra.periods.getValue("month").sessions.size)
                assertEquals(4, extra.periods.getValue("today").sessions.size)
                assertEquals(1_240_000L, extra.periods.getValue("today").projects.single().usage.tokens)
                assertEquals(25.0, hub.tasks?.first()?.session?.contextPercent)
                assertEquals(2L, snapshot.accounts.first { it.provider == "codex" }.info?.credits?.count)
                assertTrue(hub.months.size >= 2)
                assertEquals(38L, hub.summary?.activeDays)
                assertEquals(14L, hub.days[1].messages)
                assertEquals(1600L, hub.days[1].usage.output)
                assertEquals(400L, hub.days[1].usage.cacheWrite)
                assertEquals("demo-model", hub.preferences.aliases["alias-a"])
                assertEquals(0.0, hub.preferences.pricing.single().input)
                assertEquals("Work", hub.preferences.present(snapshot.accounts).first { it.provider == "codex" }.label)
                val compared = compareQuota(source, snapshot)
                assertEquals(2, compared.count { it.account.match?.kind == MatchKind.ACCOUNT })
                assertEquals(2, compared.count { it.account.match?.kind == MatchKind.CREDENTIAL })
                assertEquals("Work", compared.single { it.account.id == "phone" }.account.match?.peer)
                assertEquals(2L, reader.status().count)
                assertEquals(38, reader.histories().getValue("notebook").days.size)
                assertEquals(2000L, reader.subscriptions(hub.preferences).entries.single().plans.single().minor)
                val projects = extra.projectRevisions.flatMap { (id, rev) -> reader.projects(id, rev) }
                assertTrue(extra.canRecoverProjects)
                assertEquals(186_000_000L, mergeProjects(projects).single().usage.tokens)
                val revision = extra.rangeRevisions.getValue("notebook")
                for (name in listOf("week", "last7", "last30", hub.date)) {
                    val detail = reader.range(device, revision, name)
                    assertEquals(924530L, detail.usage.tokens)
                    assertEquals("Workspace", detail.details.projects.single().label)
                    assertEquals(2, detail.details.sessions.size)
                }
                assertEquals(0L, reader.range(device, revision, "yesterday").usage.tokens)
            }
        }
    }

    @Test fun readsUpstreamHubAndReplacesLaggingToday() {
        assumeTrue("Start tools/fixture-hub.cjs and set RUN_HUB_TEST=1", System.getenv("RUN_HUB_TEST") == "1")
        val source = Source(Service.HUB, url = "http://127.0.0.1:17329/api/stats/",
            secret = "local-test-only", allowPrivateHttp = true)
        val gateway = Gateway()
        runBlocking {
            val report = gateway.fetch(source, null)
            val hub = requireNotNull(report.hub)
            assertEquals(1_240_000L, hub.today.tokens)
            assertEquals(8.92, requireNotNull(hub.today.cost), 0.001)
            assertEquals(22_320_000L, hub.month?.tokens)
            assertEquals(186_000_000L, hub.allTime?.tokens)
            assertEquals(38, hub.days.size)
            assertEquals(620_000L, hub.days.first().usage.tokens)
            assertEquals(1_240_000L, hub.calendar().first().usage.tokens)
            assertEquals(2, hub.days.first().usage.clients.size)
            assertEquals(2, hub.devices.size)
            val tasks = requireNotNull(hub.tasks)
            assertEquals(2, tasks.size)
            assertEquals(TaskStatus.WAITING, tasks.single { it.device == "MacBook Pro" }.status)
            assertEquals(TaskStatus.RUNNING, tasks.single { it.device == "Studio" }.status)
            assertEquals(924530L, tasks.single { it.client == "codex" }.tokens)
            val pushed = withTimeout(8000) { gateway.events(source).first() }
            assertEquals(hub.today, pushed.hub?.today)
            assertEquals(2, pushed.hub?.tasks?.size)
            assertEquals(3, report.accounts.size)
            assertEquals(73.0, report.accounts.single { it.provider == "codex" }.windows.first().percentLeft)
            assertEquals(38.24, report.accounts.single { it.provider == "deepseek" }.windows.single().remaining)
            val error = runCatching { gateway.fetch(source.copy(secret = "invalid"), null) }.exceptionOrNull()
            assertTrue(error is Problem && error.status in listOf(401, 403))
        }
    }

    @Test fun readsUpstreamWorkerBothAuthenticatedAndPublic() {
        assumeTrue("Start tools/fixture-hub.cjs and set RUN_HUB_TEST=1", System.getenv("RUN_HUB_TEST") == "1")
        val source = Source(Service.HUB, url = "http://127.0.0.1:17330", secret = "local-test-only", allowPrivateHttp = true)
        val gateway = Gateway()
        runBlocking {
            val full = gateway.fetch(source, null)
            val summary = requireNotNull(full.hub)
            assertEquals(1_240_000L, summary.today.tokens)
            assertEquals(38, summary.days.size)
            assertEquals(2, summary.devices.size)
            assertEquals(2, summary.tasks?.size)
            val pushed = withTimeout(8000) { gateway.events(source).first() }
            assertEquals(summary.today, pushed.hub?.today)
            assertEquals(2, pushed.hub?.tasks?.size)
            assertTrue(full.accounts.all { it.identified })
            val public = gateway.fetch(source.copy(publicStats = true, secret = ""), null)
            val preview = requireNotNull(public.hub)
            assertEquals(summary.today.tokens, preview.today.tokens)
            assertEquals(summary.today.cost, preview.today.cost)
            assertEquals(30, preview.days.size)
            assertTrue(preview.devices.isEmpty())
            assertNull(preview.tasks)
            assertNull(preview.privateData)
            assertEquals(2, preview.deviceCount)
            assertTrue(preview.months.isNotEmpty())
            assertEquals(HubPreferences(), preview.preferences)
            assertEquals(3, public.accounts.size)
            assertTrue(public.accounts.none { it.identified || it.label.isNotBlank() })
            assertTrue(compareQuota(source.copy(publicStats = true, secret = ""), public).none { it.account.match != null })
            val denied = runCatching { gateway.fetch(source.copy(secret = "denied"), null) }.exceptionOrNull()
            assertTrue(denied is Problem && denied.status == 401)
        }
    }
}
