package io.github.tokenmonitor.mobile

import io.github.tokenmonitor.mobile.data.Repository
import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.network.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class StreamTest {
    private val now = 1_800_000_000_000L
    private val source = Source(Service.HUB, url = "https://hub.example", secret = "hub-test")
    private val cached = Snapshot(now, HubUsage(Usage(42), days = listOf(Day("2026-01-01", Usage(11))),
        date = now.localDate().toString(), historyFetchedAt = now, historyRevision = "saved"))

    @Test fun readsMultilineSseSkipsHeartbeatsAndBoundsWholeFrames() {
        val buffer = Buffer().writeUtf8(": hb\r\n\r\nevent: snapshot\r\ndata: {\"n\":\r\ndata: 3}\r\n\r\ndata: second\n\n")
        val messages = mutableListOf<String>()
        readEvents(buffer) { messages += it.readBytes().decodeToString().replace("\r", ""); true }
        assertEquals(listOf("{\"n\":\n3}", "second"), messages)
        val tooLarge = Buffer().writeUtf8("data: 123456\ndata: 12345678\n\n")
        assertThrows(Problem::class.java) { readEvents(tooLarge, maxBytes = 14) { true } }
    }

    @Test fun onlyAuthenticatedHubsOpenTheStreamAndRedirectsAreRejected() = runBlocking {
        MockWebServer().use { server ->
            val link = source.copy(url = "http://127.0.0.1:${server.port}/tm", allowPrivateHttp = true)
            val events = """event: snapshot
                |data: {"type":"stats","stats":{"periods":{"today":{"totalTokens":187}}}}
                |
                |
            """.trimMargin()
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(events))
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/other"))
            val gateway = Gateway()
            assertTrue(gateway.events(link.copy(publicStats = true)).toList().isEmpty())
            assertTrue(gateway.events(Source(Service.CODEX)).toList().isEmpty())
            assertEquals(187L, withTimeout(5000) { gateway.events(link).first() }.hub?.today?.tokens)
            val request = server.takeRequest()
            assertEquals("/tm/api/stats/stream", request.path)
            assertEquals("Bearer hub-test", request.getHeader("Authorization"))
            assertEquals("text/event-stream", request.getHeader("Accept"))
            val issue = runCatching { gateway.events(link).first() }.exceptionOrNull()
            assertEquals(302, (issue as Problem).status)
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun pushPreservesFullHistoryThenFallsBackWithoutLeakingAnOldTask() = runBlocking {
        val finished = CompletableDeferred<Unit>()
        val pulls = AtomicInteger()
        val push = Snapshot(now + 1000, HubUsage(Usage(100), date = cached.hub!!.date, historyRevision = "new",
            tasks = listOf(LiveTask("codex", "sample", "model", "", 10, TaskStatus.RUNNING, now, now + 30_000))))
        val repo = Repository(InMemory(), object : Fetcher {
            override suspend fun fetch(source: Source, previous: Snapshot?): Snapshot {
                pulls.incrementAndGet()
                return cached
            }
            override fun events(source: Source) = flow {
                emit(push)
                finished.await()
                throw Problem("interrupted")
            }
        })
        repo.connect(source)
        withTimeout(5000) {
            val job = launch { repo.watchHub() }
            val live = repo.ui.first { it.streaming && it.saved.hub?.today?.tokens == 100L }
            assertEquals("saved", live.saved.hub?.historyRevision)
            assertEquals(cached.hub!!.days, live.saved.hub?.days)
            assertEquals(1, live.saved.visibleTasks(now + 5000).size)
            repo.refresh(foregroundAt = now + 10_000)
            assertEquals(1, pulls.get())
            finished.complete(Unit)
            repo.ui.first { !it.streaming }
            repo.refresh(foregroundAt = now + 11_000)
            assertEquals(2, pulls.get())
            assertTrue(repo.ui.value.saved.visibleTasks(now + 11_000).isEmpty())
            job.cancelAndJoin()
        }
    }
}
