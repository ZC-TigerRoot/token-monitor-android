package io.github.tokenmonitor.mobile.model

import kotlinx.serialization.Serializable
import kotlin.math.roundToLong

private const val MINUTE = 60_000L
private const val BUCKET = 5 * MINUTE
private const val HORIZON = 6 * 60 * MINUTE
private const val MAX_GAP = 65 * MINUTE

@Serializable
data class Sample(val at: Long, val left: Double)

/** Bounded, account-local observations. Never interpret a fall in a balance as invoiced spend. */
@Serializable
data class WindowSeries(
    val name: String,
    val metric: Metric,
    val unit: String,
    val plan: String,
    val limit: Double?,
    val reset: Long?,
    val points: List<Sample>,
)

internal val Window.availableValue: Double? get() = when {
    unlimited || metric == Metric.SPEND -> null
    percentLeft != null -> percentLeft.takeIf { it in 0.0..100.0 }
    else -> remaining?.takeIf { it.isFinite() && it >= 0.0 }
}

internal val Window.sampleUnit get() = if (percentLeft != null) "%" else currency

internal fun Snapshot.collectSamples(previous: Map<String, List<WindowSeries>>): Map<String, List<WindowSeries>> {
    val result = mutableMapOf<String, List<WindowSeries>>()
    for (account in accounts) {
        if (!account.identified || account.stale || !account.available) continue
        val at = account.updated ?: fetchedAt
        if (at > fetchedAt || fetchedAt - at > MAX_GAP) continue
        val existing = previous[account.id].orEmpty().associateBy { it.name }
        val rows = account.windows.mapNotNull { window ->
            if (!account.canPin(window) || window.elapsed(fetchedAt)) return@mapNotNull null
            val value = window.availableValue ?: return@mapNotNull null
            val old = existing[window.name]
            val last = old?.points?.lastOrNull()
            if (last != null && at < last.at) return@mapNotNull old
            // Some services send a rounded countdown. Allow clock jitter, never a crossed boundary.
            val sameWindow = old?.reset == window.resetsAt || old?.reset != null && window.resetsAt != null &&
                old.reset > at && kotlin.math.abs(old.reset - window.resetsAt) <= 5_000L
            val continued = old != null && last != null && at - last.at <= MAX_GAP &&
                sameWindow && old.plan == account.plan && old.limit == window.limit &&
                old.metric == window.metric && old.unit == window.sampleUnit && value <= last.left
            val points = if (!continued) emptyList() else old.points.filter {
                it.at >= at - HORIZON && it.at / BUCKET < at / BUCKET
            }
            WindowSeries(window.name, window.metric, window.sampleUnit, account.plan, window.limit,
                window.resetsAt, points + Sample(at, value))
        }
        if (rows.isNotEmpty()) result[account.id] = rows
    }
    return result
}

data class Forecast(val perHour: Double, val unit: String, val span: Long, val runsOut: Long, val reset: Long?) {
    val shortfall get() = reset?.let { it - runsOut }
    val speed get() = if (unit == "%") "每小时约降 ${rate(perHour)} 个百分点" else "每小时约降 ${amount(perHour, unit)}"
}

fun Reading.forecast(window: Window, now: Long): Forecast? {
    if (cached || window.elapsed(now) || !account.canPin(window)) return null
    val series = connection.samples[account.id]?.singleOrNull { it.name == window.name } ?: return null
    val points = series.points
    val rawPlan = connection.snapshot?.accounts?.find { it.id == account.id }?.plan ?: account.plan
    if (points.size < 3 || series.plan != rawPlan || series.metric != window.metric ||
        series.unit != window.sampleUnit || series.limit != window.limit || series.reset != window.resetsAt) return null
    val last = points.last()
    if (last.left <= 0 || window.availableValue != last.left || now - last.at !in 0..MAX_GAP ||
        last.at != (account.updated ?: connection.snapshot?.fetchedAt)) return null
    // Use only contiguous, comparable observations. A flat ending is not evidence of ongoing burn.
    val span = last.at - points.first().at
    if (span < 10 * MINUTE || span > HORIZON || points.zipWithNext().any { (a, b) ->
            b.at - a.at !in 1..MAX_GAP || b.left > a.left
        }) return null
    val lastDrop = points.zipWithNext().lastOrNull { (a, b) -> b.left < a.left }?.second ?: return null
    if (now - lastDrop.at > MAX_GAP) return null
    val perMs = (points.first().left - last.left) / span
    val untilEmpty = last.left / perMs
    if (!untilEmpty.isFinite() || untilEmpty !in 1.0..(30.0 * 86_400_000) ||
        last.at + untilEmpty.roundToLong() <= now || !(perMs * 3_600_000).isFinite()) return null
    return Forecast(perMs * 3_600_000, series.unit, span, last.at + untilEmpty.roundToLong(),
        window.resetsAt.takeIf { window.boundary == "reset" })
}
