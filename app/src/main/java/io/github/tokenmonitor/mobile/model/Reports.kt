package io.github.tokenmonitor.mobile.model

import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** Compare equal-length consecutive windows. Never fill a missing day or missing price with zero. */
data class PeriodDelta(val current: Double, val previous: Double) {
    val change: Double? get() = if (previous > 0.0) 100.0 * (current - previous) / previous else null
    val label: String get() = when {
        current == previous -> "持平"
        previous == 0.0 -> "上期为零"
        else -> (if (current > previous) "+" else "−") + percent(abs(requireNotNull(change)))
    }
}

fun List<Day>.comparePeriods(start: LocalDate, end: LocalDate, metric: Int): PeriodDelta? {
    val count = ChronoUnit.DAYS.between(start, end) + 1L
    if (count !in 1..366L) return null
    return compareRanges(start, start.minusDays(count), count.toInt(), metric)
}

private fun List<Day>.compareRanges(start: LocalDate, previous: LocalDate, count: Int, metric: Int): PeriodDelta? {
    val byDate = associateBy { it.date }
    fun sum(first: LocalDate): Double? {
        var total = 0.0
        repeat(count) { i ->
            val day = byDate[first.plusDays(i.toLong()).toString()] ?: return null
            total += when (metric) {
                0 -> day.usage.tokens.toDouble()
                1 -> day.usage.cost?.takeIf { day.usage.unpriced == 0L }
                2 -> day.activeMs?.toDouble()
                3 -> day.messages?.toDouble()
                else -> null
            } ?: return null
        }
        return total
    }
    return PeriodDelta(sum(start) ?: return null, sum(previous) ?: return null)
}

/** A month to date is compared to the same date range one month earlier, excluding unmatched days. */
fun List<Day>.monthDelta(month: YearMonth, today: LocalDate, metric: Int): PeriodDelta? {
    val previous = month.minusMonths(1)
    val length = minOf(month.lengthOfMonth(), previous.lengthOfMonth(),
        if (month == YearMonth.from(today)) today.dayOfMonth else month.lengthOfMonth())
    return compareRanges(month.atDay(1), previous.atDay(1), length, metric)
}

data class MonthlyReport(
    val month: YearMonth,
    val tokens: Long,
    val costLabel: String?,
    val series: List<Long?>,
    val rank: List<Pair<String, Long>>,
    val byModel: Boolean,
    val comparison: String?,
    val sample: Boolean,
    val partial: Boolean,
) {
    val count get() = series.count { it != null }
    val active get() = series.count { it != null && it > 0 }
    val peak get() = series.maxOfOrNull { it ?: 0L } ?: 0L
}

fun Saved.reportMonths(): List<YearMonth> = buildSet {
    hub?.let { h ->
        add(YearMonth.from(LocalDate.parse(h.date)))
        h.days.forEach { add(YearMonth.parse(it.date.take(7))) }
        h.months.forEach { add(YearMonth.parse(it.month)) }
    }
    connections.forEach { link -> link.records.values.flatten().forEach { add(YearMonth.parse(it.date.take(7))) } }
}.sortedDescending()

fun Saved.monthlyReport(month: YearMonth, today: LocalDate, demo: Boolean): MonthlyReport? {
    val h = hub ?: return null
    val config = options.report
    val calendar = h.calendar()
    val days = calendar.filter { it.date.startsWith(month.toString()) }
    val live = h.month.takeIf { h.date.startsWith(month.toString()) }
    val aggregate = live ?: h.months.firstOrNull { it.month == month.toString() }?.usage
    if (days.isEmpty() && aggregate == null) return null
    val usage = aggregate ?: days.map { it.usage }.combined()
    val byDay = days.associate { it.date to it.usage.tokens }
    val series = (1..month.lengthOfMonth()).map { byDay[month.atDay(it).toString()] }
    val ranking = if (config.byModel) usage.models else usage.clients
    val names = if (!config.showRanking || options.privacy) emptyList() else ranking.sortedByDescending { it.tokens }
        .take(4).map { (if (config.byModel) it.name else displayName(it.name)) to it.tokens }
    val delta = if (config.showComparison) calendar.monthDelta(month, today, 0)?.label else null
    val expected = if (month == YearMonth.from(today)) today.dayOfMonth else month.lengthOfMonth()
    return MonthlyReport(month, usage.tokens,
        if (options.privacy || !config.showCost || usage.cost == null) null else cost(usage.cost, usage.unpriced),
        series, names, config.byModel, delta, demo, aggregate == null && days.size < expected)
}
