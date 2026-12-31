package io.github.tokenmonitor.mobile

import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.network.Problem
import io.github.tokenmonitor.mobile.network.WhenReset
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class WhenResetTest {
    private val day = 86_400_000L
    private fun at(iso: String) = Instant.parse(iso).toEpochMilli()
    private val now = at("2026-12-31T04:48:00Z")
    private fun feed(rows: String) = """
        {"version":1,"account":{"username":"thsottiaux"},"sync":{"status":"error",
        "lastSuccessAt":"2026-12-30T23:35:59Z","error":"should-not-be-shown"},"events":[$rows]}
    """.trimIndent()
    private val row = """{"id":"42","type":"reset","status":"completed","publishedAt":"2026-12-27T01:21:52Z",
        "text":"All done","translation":"已完成","sourceUrl":"https://x.com/thsottiaux/status/42"}"""

    @Test fun anonymousGetPreservesSourceFreshnessAndSeparatesSignalsFromCompletions() = runBlocking {
        val transport = Fixtures {
            feed("""$row, $row, {"id":"bad","status":"dismissed"},
                {"id":"note","type":"positive","status":"candidate","publishedAt":"2026-12-31T00:00:00Z",
                 "text":"Friday release","sourceUrl":"https://x.com.example.org/thsottiaux/status/1"},
                {"id":"card","type":"card","status":"candidate","publishedAt":"2026-12-30T02:00:00Z",
                 "text":"Coming soon","suggestedResetAt":"2027-01-02T01:23:00Z"}""")
        }
        val radar = WhenReset.fetch(transport)
        assertEquals(Query("https://whenreset.uk/api/radar.json", emptyMap()), transport.calls.single())
        assertFalse(radar.syncOk)
        assertEquals(at("2026-12-30T23:35:59Z"), radar.syncedAt)
        assertEquals(listOf("note", "card", "42"), radar.events.map { it.id })
        assertNull(radar.events.first().postUrl)
        val result = radar.forecast(now)
        assertTrue(result.times.isEmpty())
        assertEquals("已完成", result.confirmed.single().translation)
        assertEquals("https://x.com/thsottiaux/status/42", result.confirmed.single().postUrl)
    }

    @Test fun malformedFeedDoesNotBecomeAnEmptySuccessfulForecast() {
        val body = feed(row)
        for (bad in listOf(body.replace("thsottiaux", "unknown"), body.replace("\"version\":1", "\"version\":2"),
                body.replace("\"error\"", "\"unknown\""), body.replace("completed", "scheduled"),
                body.replace("2026-12-27T01:21:52Z", "not-a-time"), feed("null"), feed(List(1001) { row }.joinToString()))) {
            val error = assertThrows(Problem::class.java) { runBlocking { WhenReset.fetch(Fixtures { bad }) } }
            assertFalse(error.description.contains("should-not-be-shown"))
        }
        assertTrue(runBlocking { WhenReset.fetch(Fixtures { feed("") }) }.events.isEmpty())
    }

    @Test fun nearestScheduleWinsAndDoesNotTurnIntoAConfirmationAtZero() = runBlocking {
        val radar = WhenReset.fetch(Fixtures {
            feed("""$row,
                {"id":"hint","type":"reset","status":"candidate","publishedAt":"2026-12-30T07:00:00Z",
                 "text":"More resets on Thursday"},
                {"id":"later","type":"reset","status":"scheduled","publishedAt":"2026-12-31T00:00:00Z",
                 "resetAt":"2027-01-02T02:00:00Z"},
                {"id":"first","type":"card","status":"scheduled","publishedAt":"2026-12-30T08:00:00Z",
                 "resetAt":"2027-01-01T04:48:00Z"}""")
        })
        val f = radar.forecast(now)
        assertEquals(RadarKind.CARD, f.signal?.kind)
        assertEquals(now + day, f.times.single().at)
        assertEquals("later", radar.forecast(now + day).signal?.id)
        val after = radar.forecast(now + day * 3)
        assertTrue(after.times.isEmpty())
        assertEquals("42", after.confirmed.single().id)
    }

    @Test fun aCompletedOccurrenceSupersedesAnEarlierScheduleAndRelatedCandidates() {
        val planned = RadarEvent("a", RadarKind.RESET, RadarStatus.SCHEDULED, now - day, "announced",
            resetAt = now + day, occurrenceId = "round1")
        val actual = done("b", now - 1000).copy(occurrenceId = "round1")
        val hint = RadarEvent("c", RadarKind.RESET, RadarStatus.CANDIDATE, now, "Resets coming Friday",
            occurrenceId = "round1")
        val result = ResetRadar(listOf(planned, actual, hint), now, true).forecast(now)
        assertTrue(result.times.isEmpty())
        assertEquals(actual, result.confirmed.single())
    }

    @Test fun publicFeedRejectionNeverPromptsForCredentials() {
        val failure = assertThrows(Problem::class.java) {
            runBlocking { WhenReset.fetch(Fixtures { throw Problem("请检查密钥", 403) }) }
        }
        assertEquals(403, failure.status)
        assertFalse(failure.description.contains("密钥"))
    }

    private fun done(id: String, time: Long) = RadarEvent(id, RadarKind.RESET, RadarStatus.COMPLETED, time, "done")

    @Test fun historyConditionsOnElapsedTimeAndCountsEachConfirmedOccurrenceOnce() {
        // Ordered gaps: 1..7 days, of which only 3..7 are longer than the current wait.
        val rows = listOf(2, 3, 5, 8, 12, 17, 23, 30).map { done("e$it", now - it * day) }
        val card = rows.first().copy(kind = RadarKind.CARD)
        val duplicate = done("older", now - 9 * day).copy(occurrenceId = card.id)
        val radar = ResetRadar(rows.drop(1).reversed() + duplicate + card + done("future", now + day), now, true)
        val f = radar.forecast(now)
        assertEquals(card, f.confirmed.first())
        assertEquals(8, f.confirmed.size)
        assertEquals(7, f.gapCount)
        assertEquals(listOf(2, 3, 4).map { now + it * day }, f.times.map { it.at })
        assertEquals(listOf("第 25 分位", "第 50 分位", "第 75 分位"), f.times.map { it.label })
        assertTrue(ResetRadar(rows.take(5), now, true).forecast(now).times.isEmpty())
    }

    @Test fun repeatedIntervalsCollapseAndWaitingBeyondHistoryDoesNotInventADate() {
        val history = (0..5).map { done("e$it", now - it * 10 * day) }
        val radar = ResetRadar(history, now, true)
        assertEquals(now + 10 * day, radar.forecast(now + day).times.single().at)
        assertTrue(radar.forecast(now + 10 * day).times.isEmpty())
    }

    @Test fun weekdayHintsUsePacificTimeAcrossDaylightSavingAndExpire() {
        val before = at("2026-03-08T05:30:00Z") // Saturday evening in Pacific time
        val hint = RadarEvent("hint", RadarKind.RESET, RadarStatus.CANDIDATE, before, "More resets coming Sunday")
        val prior = done("history", at("2026-03-01T17:12:34Z")) // 09:12 PST
        val radar = ResetRadar(listOf(hint, prior), before, true)
        val result = radar.forecast(before)
        assertEquals(hint, result.signal)
        val cutoff = at("2026-03-09T07:00:00Z")
        assertEquals(listOf(at("2026-03-08T16:12:00Z"), cutoff), result.times.map { it.at })
        assertEquals(cutoff, radar.forecast(cutoff - 1).times.single().at)
        assertTrue(radar.forecast(cutoff).times.isEmpty())
        val confirmed = done("new", before + 1)
        assertTrue(ResetRadar(listOf(confirmed, hint), before, true).forecast(before + 1).times.isEmpty())
    }
}
