package io.github.tokenmonitor.mobile.model

import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

internal enum class RadarKind(val label: String) { RESET("额度重置"), CARD("重置卡发放"), POSITIVE("相关信号") }
internal enum class RadarStatus { CANDIDATE, SCHEDULED, COMPLETED }

internal data class RadarEvent(
    val id: String,
    val kind: RadarKind,
    val status: RadarStatus,
    val publishedAt: Long,
    val text: String,
    val translation: String = "",
    val resetAt: Long? = null,
    val occurrenceId: String = id,
    val postUrl: String? = null,
)

internal data class RadarTime(val at: Long, val label: String)

internal data class RadarForecast(
    val times: List<RadarTime>,
    val confirmed: List<RadarEvent>,
    val gapCount: Int,
    val signal: RadarEvent? = null,
)

/** Public events only. These estimates must never change an account window or trigger a recovery alert.
 * Adapted from zack6116/obsidian-whenreset (MIT, see licenses/WhenReset-MIT.txt).
 */
internal class ResetRadar(events: List<RadarEvent>, val syncedAt: Long?, val syncOk: Boolean) {
    val events = events.sortedByDescending { it.publishedAt }.distinctBy { it.id }

    fun forecast(now: Long): RadarForecast {
        val visible = events.filter { it.publishedAt <= now && it.kind != RadarKind.POSITIVE }
        val completed = mutableSetOf<String>()
        val confirmed = visible.filter { it.status == RadarStatus.COMPLETED && completed.add(it.occurrenceId) }
        val gaps = confirmed.zipWithNext { newer, older -> newer.publishedAt - older.publishedAt }.filter { it > 0 }
        val latest = confirmed.firstOrNull()?.publishedAt

        val upcoming = visible.filter { it.status == RadarStatus.SCHEDULED && it.occurrenceId !in completed &&
            it.resetAt != null && it.resetAt > now }.minByOrNull { it.resetAt!! }
        upcoming?.resetAt?.let { at ->
            return RadarForecast(listOf(RadarTime(at, "预告时间")), confirmed, gaps.size, upcoming)
        }

        for (signal in visible) {
            if (now - signal.publishedAt >= 7 * 86_400_000L || latest != null && signal.publishedAt <= latest) break
            if (signal.status != RadarStatus.CANDIDATE || signal.occurrenceId in completed || !action.containsMatchIn(signal.text)) continue
            val hint = weekday.find(signal.text)?.value ?: continue
            val day = DayOfWeek.entries.firstOrNull { it.name.equals(hint, ignoreCase = true) } ?: continue
            val date = signal.publishedAt.localDate(pacific).with(TemporalAdjusters.nextOrSame(day))
            val end = date.plusDays(1).atStartOfDay(pacific).toInstant().toEpochMilli()
            if (end <= now) continue
            // A weekday hint is not a promise. Match past post times in Pacific time, including DST.
            val slots = confirmed.filter { it.kind == RadarKind.RESET }.mapNotNull { event ->
                val past = Instant.ofEpochMilli(event.publishedAt).atZone(pacific)
                if (past.dayOfWeek != day) return@mapNotNull null
                date.atTime(past.hour, past.minute).atZone(pacific).toInstant().toEpochMilli().takeIf { it > now }
            }.distinct().sorted().take(2).map { RadarTime(it, "同星期参考") }
            return RadarForecast(slots + RadarTime(end, "信号窗口截止"), confirmed, gaps.size, signal)
        }

        // Condition on the time already spent waiting. Percentiles are not probabilities.
        if (latest == null || gaps.size < 5) return RadarForecast(emptyList(), confirmed, gaps.size)
        val remaining = gaps.filter { it > now - latest }.sorted()
        val times = if (remaining.isEmpty()) emptyList() else listOf(25, 50, 75).map { p ->
            RadarTime(latest + remaining[(remaining.lastIndex * p) / 100], "第 $p 分位")
        }.distinctBy { it.at }
        return RadarForecast(times, confirmed, gaps.size)
    }

    private companion object {
        val pacific = ZoneId.of("America/Los_Angeles")
        val action = Regex("coming|land|ship|drop|release|reset", RegexOption.IGNORE_CASE)
        val weekday = Regex("\\b(Sunday|Monday|Tuesday|Wednesday|Thursday|Friday|Saturday)\\b", RegexOption.IGNORE_CASE)
    }
}
