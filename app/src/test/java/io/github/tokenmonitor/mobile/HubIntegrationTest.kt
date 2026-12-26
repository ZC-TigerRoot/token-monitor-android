package io.github.tokenmonitor.mobile

import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.network.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class HubIntegrationTest {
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
            assertEquals(3, public.accounts.size)
            assertTrue(public.accounts.none { it.identified || it.label.isNotBlank() })
            val denied = runCatching { gateway.fetch(source.copy(secret = "denied"), null) }.exceptionOrNull()
            assertTrue(denied is Problem && denied.status == 401)
        }
    }
}
