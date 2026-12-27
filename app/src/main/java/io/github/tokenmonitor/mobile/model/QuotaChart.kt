package io.github.tokenmonitor.mobile.model

import java.time.LocalDate

internal data class QuotaDay(val date: LocalDate, val record: QuotaRecord?)
internal data class QuotaChart(val days: List<QuotaDay>, val series: List<QuotaSeries>)

// A missing point is a gap. An unlimited window is an observation without a numeric value.
internal data class QuotaPoint(val value: Double?, val label: String)

internal data class QuotaSeries(
    val title: String,
    val percent: Boolean,
    val currency: String,
    val bars: Boolean,
    val points: List<QuotaPoint?>,
) {
    val low: Double
    val high: Double
    val hasNumbers: Boolean

    init {
        val numbers = points.mapNotNull { it?.value }
        hasNumbers = numbers.isNotEmpty()
        val min = numbers.minOrNull() ?: 0.0
        val max = numbers.maxOrNull() ?: 0.0
        // Bars always start at zero. Zoom in on changes in a balance, including overdrafts.
        low = when {
            percent -> 0.0
            bars || min == max -> minOf(0.0, min)
            else -> min
        }
        high = when {
            percent -> 100.0
            bars || min == max -> maxOf(0.0, max)
            else -> max
        }
    }

    fun fraction(value: Double): Float {
        if (high == low) return 0f
        val span = high - low
        val ratio = if (span.isFinite()) (value - low) / span
            else (value / 2 - low / 2) / (high / 2 - low / 2)
        return ratio.coerceIn(0.0, 1.0).toFloat()
    }

    fun tick(value: Double) = if (percent) percent(value) else amount(value, currency, short = true)
}

private data class SeriesKey(
    val name: String, val metric: Metric?, val currency: String, val percent: Boolean, val bars: Boolean,
)

/** Preserve calendar spacing and independent units even if the provider reorders or omits windows. */
internal fun List<QuotaRecord>.quotaChart(end: LocalDate, count: Int = QUOTA_DAYS): QuotaChart {
    val byDate = groupBy { it.date }.mapValues { (_, rows) -> rows.maxBy { it.observedAt } }
    val days = (count - 1 downTo 0).map {
        val date = end.minusDays(it.toLong())
        QuotaDay(date, byDate[date.toString()])
    }
    val series = linkedMapOf<Pair<SeriesKey, Int>, MutableList<QuotaPoint?>>()
    // Order cards by the latest snapshot. Keep older windows visible after a plan change.
    for (i in days.indices.reversed()) {
        val row = days[i].record ?: continue
        val occurrences = mutableMapOf<SeriesKey, Int>()
        fun add(key: SeriesKey, value: Double?, unlimited: Boolean = false) {
            val label = when {
                unlimited -> "不限量"
                value == null || !value.isFinite() -> return
                key.percent -> percent(value)
                else -> amount(value, key.currency)
            }
            val index = occurrences.getOrDefault(key, 0) + 1
            occurrences[key] = index
            val points = series.getOrPut(key to index) { MutableList(count) { null } }
            points[i] = QuotaPoint(value.takeUnless { unlimited }, label)
        }

        for (w in row.windows) {
            val asPercent = when (w.metric) {
                Metric.QUOTA -> w.percentLeft != null || w.unlimited
                Metric.CREDITS -> w.remaining == null && w.percentLeft != null
                Metric.SPEND -> w.used == null && w.percentLeft != null
            }
            val used = when {
                w.metric == Metric.SPEND -> asPercent || w.used != null
                else -> !asPercent && w.remaining == null && w.used != null && !w.unlimited
            }
            val value = when {
                asPercent -> w.meterValue
                used -> w.used
                else -> w.remaining
            }
            add(SeriesKey(w.name, w.metric, w.currency, asPercent, used), value, w.unlimited)
        }
        row.spend?.let { spend ->
            fun spending(title: String, value: Double?) =
                add(SeriesKey(title, null, spend.currency, percent = false, bars = true), value)
            spending("当日消费", spend.today)
            spending("近 7 天消费", spend.week)
            spending("本月消费", spend.month)
            spending("累计消费", spend.lifetime)
        }
    }
    return QuotaChart(days, series.map { (id, points) ->
        val (key, ordinal) = id
        val base = when {
            key.metric == null || points.none { it?.value != null } -> key.name
            key.bars -> "${key.name} · 已用"
            key.metric == Metric.CREDITS -> key.name
            else -> "${key.name}剩余"
        }
        val title = if (ordinal == 1) base else "$base · $ordinal"
        QuotaSeries(title, key.percent, key.currency, key.bars, points)
    })
}
