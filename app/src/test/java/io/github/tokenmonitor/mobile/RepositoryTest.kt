package io.github.tokenmonitor.mobile

import io.github.tokenmonitor.mobile.data.*
import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.network.*
import io.github.tokenmonitor.mobile.widget.WidgetData
import io.github.tokenmonitor.mobile.widget.WidgetSlot
import io.github.tokenmonitor.mobile.widget.WidgetCache
import kotlinx.coroutines.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger

class RepositoryTest {
    private val source = Source(Service.CUSTOM, name = "工作", url = "https://example.org/quota", secret = "secret123")
    private val now = day(0)
    private fun day(offset: Long) = LocalDate.of(2026, 1, 21).plusDays(offset).atTime(12, 0)
        .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private fun snapshot(source: Source, time: Long = now, value: Double = 35.0) = Snapshot(
        time, accounts = listOf(Account(source.id, source.service.provider, source.service.title, label = source.name,
            windows = listOf(Window("余额", remaining = value, currency = "CNY", metric = Metric.CREDITS)),
            updated = time))
    )

    @Test fun authenticatedSaveRedactionReuseAndChangedDestination() {
        val memory = InMemory()
        val calls = mutableListOf<Source>()
        val exported = mutableListOf<Saved>()
        val repo = Repository(memory, Fetcher { src, _ ->
            calls.add(src)
            if (src.secret != source.secret) throw Problem("错误凭据", 401)
            snapshot(src)
        }, { exported.add(it) })
        runBlocking {
            repo.connect(source)
            val previous = repo.ui.value.saved.connections.single()
            assertEquals(source, memory.saved.connections.single().source)
            assertEquals("", previous.source.secret)
            assertFalse(Json.encodeToString(exported).contains(source.secret))
            val first = Pin(source.id, "余额")
            repo.pin(first)
            repo.connect(previous.source.copy(name = "别名"))
            assertEquals(first, repo.ui.value.saved.pin)
            assertEquals(source.secret, calls.last().secret)
            for (change in listOf(previous.source.copy(url = "https://other.example/quota"),
                previous.source.copy(mapping = Mapping(apiKeyHeader = true)))) {
                assertTrue(runCatching { repo.connect(change) }.exceptionOrNull() is Problem)
            }
            assertEquals(2, calls.size)
            assertTrue(runCatching { repo.connect(previous.source.copy(secret = "wrong")) }.exceptionOrNull() is Problem)
            assertEquals("别名", memory.saved.connections.single().source.name)
            assertEquals(first, memory.saved.pin)
            val projected = Json.encodeToString(WidgetData.from(repo.ui.value.saved, now))
            for (s in listOf(source.secret, "别名", source.url, source.id)) assertFalse(projected.contains(s))
        }
    }

    @Test fun failuresKeepOnlyLastGoodSnapshotAndDoNotBlockOthers() {
        val memory = InMemory()
        var failing = false
        var version = now
        val repo = Repository(memory, Fetcher { src, _ ->
            if (failing && src.id == source.id) throw IOException("rejected ${src.secret}")
            snapshot(src, version)
        })
        val second = source.copy(id = "personal")
        runBlocking {
            repo.connect(source)
            repo.connect(second)
            repo.pin(Pin(source.id, "余额"))
            failing = true
            version = day(1)
            repo.refresh()
            val saved = repo.ui.value.saved
            assertEquals(now, saved.connections.first().snapshot?.fetchedAt)
            assertEquals(version, saved.connections.last().snapshot?.fetchedAt)
            assertTrue(saved.readings.first().cached)
            assertFalse(saved.readings.last().cached)
            assertFalse(saved.connections.first().error.contains(source.secret))
            assertTrue(saved.selected(version)!!.entry.cached)
            assertEquals("personal", saved.copy(pin = null).selected(version)?.entry?.account?.id)
            repo.remove(source.id)
            assertNull(repo.ui.value.saved.pin)
            repo.schedule(60)
            assertEquals(60, memory.saved.intervalMinutes)
            repo.reset()
            assertEquals(Saved(), memory.saved)
            assertTrue(repo.ui.value.saved.connections.isEmpty())
        }
    }

    @Test fun refreshNeverRecreatesRemovedConnectionOrOverwritesNewConfig() {
        for (remove in listOf(false, true)) {
            val memory = InMemory()
            val started = CompletableDeferred<Unit>()
            val resume = CompletableDeferred<Unit>()
            val count = AtomicInteger()
            val repo = Repository(memory, Fetcher { src, previous ->
                count.incrementAndGet()
                if (previous != null) {
                    started.complete(Unit)
                    resume.await()
                    snapshot(src, day(1), 10.0)
                } else snapshot(src)
            })
            runBlocking {
                withTimeout(8_000) {
                    repo.connect(source)
                    val job = launch { repo.refresh() }
                    started.await()
                    repo.refresh()
                    assertEquals(2, count.get())
                    if (remove) repo.remove(source.id) else repo.connect(source.copy(name = "renamed"))
                    resume.complete(Unit)
                    job.join()
                    assertTrue(repo.ui.value.busy.isEmpty())
                    if (remove) assertTrue(memory.saved.connections.isEmpty())
                    else {
                        assertEquals("renamed", memory.saved.connections.single().source.name)
                        assertEquals(now, memory.saved.connections.single().snapshot?.fetchedAt)
                    }
                }
            }
        }
    }

    @Test fun cancellationReleasesLocksWithoutTreatingCancellationAsNetworkFailure() {
        val memory = InMemory()
        val started = CompletableDeferred<Unit>()
        var hold = true
        val repo = Repository(memory, Fetcher { src, previous ->
            if (previous != null && hold) {
                started.complete(Unit)
                awaitCancellation()
            }
            snapshot(src)
        })
        runBlocking {
            withTimeout(8000) {
                repo.connect(source)
                val job = launch { repo.refresh() }
                started.await()
                job.cancelAndJoin()
                assertTrue(repo.ui.value.busy.isEmpty())
                assertTrue(memory.saved.connections.single().error.isEmpty())
                hold = false
                repo.refresh()
                assertTrue(memory.saved.connections.single().error.isEmpty())
            }
        }
    }

    @Test fun failedStorageRemainsLockedUntilRetryOrExplicitReset() {
        var broken = true
        val storage = object : Storage {
            override fun read() = if (broken) throw IOException("locked") else Saved(intervalMinutes = 180)
            override fun write(value: Saved) = throw IOException("no space")
            override fun clear() { broken = false }
        }
        val repo = Repository(storage, Fetcher { src, _ -> snapshot(src) })
        runBlocking {
            repo.load()
            assertTrue(repo.ui.value.locked)
            assertTrue(runCatching { repo.connect(source) }.exceptionOrNull() is Problem)
            broken = false
            repo.retryLoad()
            assertFalse(repo.ui.value.locked)
            assertEquals(180, repo.ui.value.saved.intervalMinutes)
            assertTrue(runCatching { repo.connect(source) }.exceptionOrNull() is Problem)
            assertTrue(repo.ui.value.saved.connections.isEmpty())
            repo.reset()
            assertEquals(Saved(), repo.ui.value.saved)
        }
    }

    @Test fun temporaryGapPreservesRecentRecordsUntilTheyAgeOut() {
        val first = Connection(source, snapshot(source)).withRecordsFrom(null)
        val gap = Connection(source, Snapshot(day(1))).withRecordsFrom(first)
        assertEquals(first.records, gap.records)
        assertTrue(gap.snapshot!!.accounts.isEmpty())
        val returned = Connection(source, snapshot(source, day(2))).withRecordsFrom(gap)
        assertEquals(listOf(day(2), day(0)), returned.records.getValue(source.id).map { it.observedAt })
        val expired = Connection(source, Snapshot(day(16))).withRecordsFrom(returned)
        assertTrue(expired.records.isEmpty())
    }

    @Test fun glmTeamHistorySurvivesKeyRotationButNotChangingProject() = runBlocking {
        val memory = InMemory()
        val team = Source(Service.GLM_TEAM, accountId = "org-ab", projectId = "one", secret = "first")
        var offset = 0L
        val repo = Repository(memory, Fetcher { src, _ -> snapshot(src, day(offset++)) }, {})
        repo.connect(team)
        repo.connect(team.copy(secret = "next"))
        assertEquals(2, memory.saved.connections.single().records.getValue(team.id).size)
        assertTrue(runCatching { repo.connect(team.copy(projectId = "two", secret = "")) }.exceptionOrNull() is Problem)
        repo.connect(team.copy(projectId = "two", secret = "new"))
        assertEquals(1, memory.saved.connections.single().records.getValue(team.id).size)
    }

    @Test fun dailyRecordsKeepLastValidObservationAndDoNotInferSpend() {
        var connection: Connection? = null
        for (offset in -17L..0L) {
            val time = day(offset)
            connection = Connection(source, snapshot(source, time)).withRecordsFrom(connection)
        }
        val changed = Connection(source, snapshot(source, now + 30_000L, 45.0)).withRecordsFrom(connection)
        val list = changed.records.getValue(source.id)
        assertEquals(14, list.size)
        assertEquals(45.0, list.first().windows.single().remaining)
        assertNull(list.first().spend)
        assertEquals(day(-13), list.last().observedAt)
        val regressed = Connection(source, snapshot(source, now, 1.0)).withRecordsFrom(changed)
        assertEquals(list, regressed.records[source.id])
        val original = snapshot(source, day(1))
        val a = original.accounts.single()
        for (unusable in listOf(a.copy(stale = true), a.copy(status = "unauthorized"),
            a.copy(windows = listOf(a.windows.single().copy(resetsAt = now))))) {
            val reading = Connection(source, original.copy(accounts = listOf(unusable))).withRecordsFrom(changed)
            assertEquals(13, reading.records.getValue(source.id).size)
            assertEquals(now + 30000, reading.records.getValue(source.id).first().observedAt)
        }
        val anonymous = Connection(source, original.copy(accounts = listOf(a.copy(identified = false)))).withRecordsFrom(changed)
        assertTrue(anonymous.records.isEmpty())
        assertEquals(changed, Json.decodeFromString<Connection>(Json.encodeToString(changed)))
    }

    @Test fun changingCredentialsResetsPinAndDiaryForTheAffectedAccount() {
        val memory = InMemory()
        var time = day(-1)
        val repo = Repository(memory, Fetcher { src, _ -> snapshot(src, time) })
        runBlocking {
            repo.connect(source)
            repo.pin(Pin(source.id, "余额"))
            time = now
            repo.refresh()
            assertEquals(2, memory.saved.connections.single().records.getValue(source.id).size)
            repo.connect(source.copy(secret = "different"))
            assertEquals(1, memory.saved.connections.single().records.getValue(source.id).size)
            assertNull(memory.saved.pin)
        }
    }

    @Test fun perWidgetSelectionFollowsDefaultOnlyWhenRequestedAndDropsRemovedLinks() {
        val memory = InMemory()
        val repo = Repository(memory, Fetcher { src, _ ->
            snapshot(src, now, if (src.id == source.id) 33.0 else 46.0)
        })
        val other = source.copy(id = "other", secret = "different")
        val slots = listOf(WidgetSlot(12, false), WidgetSlot(15, false), WidgetSlot(16, true))
        val ids = slots.map { it.id }.toSet()
        fun cache() = WidgetCache.from(memory.saved, slots, now)
        runBlocking {
            repo.connect(source)
            repo.connect(other)
            repo.pin(Pin(source.id, "余额"))
            repo.pinWidget(12, Pin(other.id, "余额"), ids)
            assertEquals(46.0, cache()[12].window?.remaining)
            assertEquals(33.0, cache()[15].window?.remaining)
            assertEquals(33.0, cache()[16].window?.remaining)
            assertEquals(33.0, cache()[99].window?.remaining)
            assertEquals(cache(), Json.decodeFromString<WidgetCache>(Json.encodeToString(cache())))
            assertFalse(Json.encodeToString(cache()).contains("different"))
            assertTrue(runCatching { repo.pinWidget(0, null, ids) }.isFailure)
            assertTrue(runCatching { repo.pinWidget(16, Pin("invalid", "余额"), ids) }.isFailure)
            repo.pinWidget(12, null, ids)
            assertEquals(33.0, cache()[12].window?.remaining)
            repo.pinWidget(16, Pin(other.id, "余额"), ids)
            repo.remove(other.id)
            assertTrue(memory.saved.widgetPins.isEmpty())
            assertEquals(source.id, memory.saved.pin?.accountId)
        }
    }
}
