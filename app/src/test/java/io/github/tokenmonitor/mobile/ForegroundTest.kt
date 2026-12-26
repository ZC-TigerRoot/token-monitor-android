package io.github.tokenmonitor.mobile

import io.github.tokenmonitor.mobile.data.Repository
import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.network.Fetcher
import io.github.tokenmonitor.mobile.network.Problem
import kotlinx.coroutines.*
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class ForegroundTest {
    private val hub = Source(Service.HUB, url = "https://hub.example", secret = "hub-test")
    private val direct = Source(Service.DEEPSEEK, secret = "direct-test")
    private val start = 1_800_000_000_000L

    @Test fun legacyDataAndIndependentCadencesAndDisable() = runBlocking {
        val old = Json.decodeFromString<Saved>("""{"intervalMinutes":60}""")
        assertEquals(HUB_PUSH, old.hubSeconds)
        assertEquals(300, old.directSeconds)
        val memory = InMemory(old)
        val hubs = AtomicInteger()
        val providers = AtomicInteger()
        val repo = Repository(memory, Fetcher { source, _ ->
            if (source.service.isHub) hubs.incrementAndGet() else providers.incrementAndGet()
            Snapshot(start)
        })
        repo.connect(hub)
        repo.connect(direct)
        repo.foregroundInterval(true, 5)
        repo.foregroundInterval(false, 30)
        assertTrue(runCatching { repo.foregroundInterval(true, 1) }.isFailure)
        assertTrue(runCatching { repo.foregroundInterval(false, 5) }.isFailure)
        assertTrue(runCatching { repo.schedule(5) }.isFailure)
        for (seconds in 1..30) repo.refresh(foregroundAt = start + seconds * 1000)
        assertEquals(7, hubs.get())
        assertEquals(2, providers.get())
        repo.foregroundInterval(true, 0)
        repo.foregroundInterval(false, 0)
        repo.refresh(foregroundAt = start + 90_000)
        assertEquals(7, hubs.get())
        assertEquals(2, providers.get())
        repo.refresh()
        assertEquals(8, hubs.get())
        assertEquals(3, providers.get())
        assertEquals(60, memory.saved.intervalMinutes)
    }

    @Test fun slowProviderCannotBlockHubAndRateLimitsBackOff() = runBlocking {
        val began = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val hubs = AtomicInteger()
        val providers = AtomicInteger()
        val repo = Repository(InMemory(), Fetcher { source, previous ->
            if (source.service.isHub) {
                if (hubs.incrementAndGet() == 3) throw Problem("limited", 429)
            } else {
                providers.incrementAndGet()
                if (previous != null) {
                    began.complete(Unit)
                    finish.await()
                }
            }
            Snapshot(start)
        })
        repo.connect(hub)
        repo.connect(direct)
        repo.foregroundInterval(true, 5)
        repo.foregroundInterval(false, 30)
        withTimeout(5000) {
            val job = launch { repo.refresh(foregroundAt = start + 30_000) }
            began.await()
            while (hub.id in repo.ui.value.busy) yield()
            repo.refresh(foregroundAt = start + 35_000)
            assertEquals(3, hubs.get())
            assertEquals("limited", repo.ui.value.saved.server?.error)
            repo.refresh(foregroundAt = start + 150_000)
            assertEquals(3, hubs.get())
            assertEquals(2, providers.get())
            repo.refresh(foregroundAt = start + 155_000)
            assertEquals(4, hubs.get())
            assertEquals("", repo.ui.value.saved.server?.error)
            finish.complete(Unit)
            job.join()
            assertTrue(repo.ui.value.busy.isEmpty())
        }
    }
}
