package io.github.tokenmonitor.mobile

import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.network.CodexResets
import io.github.tokenmonitor.mobile.network.Problem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class CodexResetsTest {
    private fun at(iso: String) = Instant.parse(iso).toEpochMilli()
    private val now = at("2026-12-31T06:00:00Z")
    private val inactive = """{"data":{"scheduled_reset":null,"active_watch":null}}"""

    private suspend fun read(data: String) = CodexResets(Fixtures { """{"data":$data}""" }) { now }.fetch()

    @Test fun anonymousStatusReadKeepsOnlyScheduleAndLatestReset() = runBlocking {
        val transport = Fixtures {
            """{"data":{
                "latest_reset":{"announced_at":"2026-12-30T01:37:03.000Z","reset_type":"banked"},
                "scheduled_reset":{"status":"scheduled","reset_type":"regular",
                    "announced_at":"2026-12-31T04:13:28Z","scheduled_for":"2027-01-01T08:00:00Z",
                    "text":"untrusted post","source":{"url":"https://example.org/untrusted"}},
                "active_watch":null,"stats":{"total":83}
            },"meta":{"api_version":"v1"}}"""
        }
        val result = CodexResets(transport) { now }.fetch()
        assertEquals(Query("https://codex-resets.com/api/v1/status", emptyMap()), transport.calls.single())
        val schedule = result.nextAt(now) as NextReset.Scheduled
        val target = at("2027-01-01T08:00:00Z")
        assertEquals(target, schedule.at)
        assertEquals(ResetType.REGULAR, schedule.type)
        assertTrue(result.nextAt(target + 1) is NextReset.Scheduled)
        assertEquals(at("2026-12-30T01:37:03Z"), result.latestAt)
        assertEquals(ResetType.BANKED, result.latestType)
        assertFalse(result.toString().contains("untrusted"))
    }

    @Test fun scheduleWithoutTimeStillOverridesWatchAndRejectsUnknownTypes() = runBlocking {
        val result = read("""{"scheduled_reset":{"status":"scheduled","scheduled_for":null,"reset_type":"unknown"},
            "active_watch":{"level":"strong","reset_chance_percent":90},
            "latest_reset":{"announced_at":"2026-12-30T01:37:03Z","reset_type":"unknown"}}""")
        val schedule = result.nextAt(now) as NextReset.Scheduled
        assertNull(schedule.at)
        assertNull(schedule.type)
        assertNull(result.latestType)
    }

    @Test fun noSignalIsNotAResetAndDoesNotHideTheLastOne() = runBlocking {
        val result = read("""{"latest_reset":{"announced_at":"2026-12-30T01:37:03Z"},"active_watch":null}""")
        assertNull(result.nextAt(now))
        assertEquals(at("2026-12-30T01:37:03Z"), result.latestAt)
        assertNull(read("""{"active_watch":{"active":false,"reset_chance_percent":70}}""").nextAt(now))
    }

    @Test fun strongWatchNeedsNoChanceAndItsExpiryIsNotAPrediction() = runBlocking {
        var clock = now
        var response = """{"data":{"active_watch":{"level":"strong","reset_chance_percent":null,
            "expires_at":"2026-12-31T06:05:00Z"}}}"""
        val transport = Fixtures { response }
        val client = CodexResets(transport) { clock }
        val result = client.fetch()
        val watch = result.nextAt(clock) as NextReset.Watch
        val expiry = now + 300_000
        assertNull(watch.predictedAt)
        assertNull(watch.chancePercent)
        assertEquals(expiry, watch.expiresAt)
        response = inactive
        clock = expiry - 1
        assertTrue(client.fetch().nextAt(clock) is NextReset.Watch)
        clock = expiry
        assertNull(result.nextAt(clock))
        assertNull(client.fetch().nextAt(clock))
        assertEquals(2, transport.calls.size)
    }

    @Test fun percentagesAndRatiosUseDifferentScalesAndBounds() = runBlocking {
        suspend fun watch(field: String, value: Number) = read("""{"active_watch":{"level":"strong",
            "$field":$value,"predicted_at":"2026-12-31T07:00:00Z"}}""").nextAt(now) as NextReset.Watch
        val signal = watch("reset_chance_percent", 75.25)
        assertEquals(now + 3_600_000, signal.predictedAt)
        assertEquals(75.25, signal.chancePercent)
        assertEquals(0.0, watch("reset_chance_percent", 0).chancePercent)
        assertEquals(100.0, watch("reset_chance_percent", 100).chancePercent)
        assertEquals(75.0, watch("probability", 0.75).chancePercent)
        assertNull(watch("reset_chance_percent", 101).chancePercent)
        assertNull(watch("probability", -0.1).chancePercent)
        assertNull(watch("probability", 1.01).chancePercent)
    }

    @Test fun cacheLivesFifteenMinutesUnlessManuallyRefreshed() = runBlocking {
        var clock = now
        val transport = Fixtures { inactive }
        val client = CodexResets(transport) { clock }
        client.fetch()
        clock += 900_000 - 1
        client.fetch()
        assertEquals(1, transport.calls.size)
        clock++
        client.fetch()
        assertEquals(2, transport.calls.size)
        client.fetch(force = true)
        assertEquals(3, transport.calls.size)
    }

    @Test fun failedRefreshMarksTheSummaryStaleAndDoesNotExtendTheWatch() = runBlocking {
        var clock = now
        var response: String? = """{"data":{"active_watch":{"level":"strong","expires_at":"2026-12-31T06:00:15Z"}}}"""
        val transport = Fixtures { response ?: throw java.io.IOException("private text") }
        val client = CodexResets(transport) { clock }
        assertFalse(client.fetch().stale)
        response = null
        val fallback = client.fetch(force = true)
        assertTrue(fallback.stale)
        assertFalse(fallback.toString().contains("private text"))
        assertTrue(fallback.nextAt(clock) is NextReset.Watch)
        clock += 15_000
        assertNull(fallback.nextAt(clock))
        response = inactive
        assertFalse(client.fetch().stale)
        assertEquals(3, transport.calls.size)
    }

    @Test fun unexpectedResponsesAreNotTreatedAsNoSignal() {
        for (body in listOf("{}", "not json", """{"data":{"message":"private text"}}""",
            """{"active_watch":{"level":"strong","expires_at":"bad timestamp"}}""")) {
            val error = assertThrows(Problem::class.java) {
                runBlocking { CodexResets(Fixtures { body }).fetch() }
            }
            assertFalse(error.description.contains("private text"))
        }
    }

    @Test fun publicErrorsDoNotPromptForCredentialsAndCancellationPropagates() {
        val error = assertThrows(Problem::class.java) {
            runBlocking { CodexResets(Fixtures { throw Problem("请检查密钥", 403) }).fetch() }
        }
        assertEquals(403, error.status)
        assertFalse(error.description.contains("密钥"))
        assertThrows(CancellationException::class.java) {
            runBlocking { CodexResets(Fixtures { throw CancellationException() }).fetch() }
        }
    }
}
