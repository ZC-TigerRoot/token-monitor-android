package io.github.tokenmonitor.mobile.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.tokenmonitor.mobile.model.*
import java.time.LocalDate
import java.time.temporal.ChronoUnit

private fun Point.groups(stack: Int) = if (stack == 1) usage.clients else usage.models
private fun Breakdown.value(metric: Int) = if (metric == 0) tokens.toDouble() else cost ?: 0.0

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TrendBars(
    points: List<Pair<String, Point?>>, metric: Int, stack: Int, click: (Point) -> Unit,
) {
    val max = points.maxOfOrNull { it.second?.metric(metric) ?: 0.0 }?.takeIf { it > 0 } ?: 1.0
    val top = remember(points, metric, stack) {
        if (stack == 0) emptyList() else points.flatMap { it.second?.groups(stack).orEmpty() }.groupBy { it.name }
            .mapValues { (_, rows) -> rows.sumOf { it.value(metric) } }
            .filterValues { it > 0 }.entries.sortedByDescending { it.value }.take(4).map { it.key }
    }
    // Keep stacked categories distinct even when the chosen theme is orange or blue.
    val palette = listOf(brandColor("codex"), brandColor("deepseek"), brandColor("cursor"), brandColor("claude"))
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().height(130.dp), verticalAlignment = Alignment.Bottom) {
            points.forEachIndexed { i, (key, point) ->
                val value = point?.metric(metric)
                val fill = when {
                    value == null -> colors.outlineVariant
                    stack > 0 -> colors.outline
                    i == points.lastIndex -> colors.primary
                    else -> lerp(colors.surface, colors.primary, .63f)
                }
                Column(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(5.dp))
                    .semantics { contentDescription = "$key ${point?.label(metric) ?: "无记录"}" }
                    .clickable(enabled = point != null) { point?.let(click) },
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                        val height = if (value == null || value <= 0) 3.dp else (100 * (value / max).coerceIn(.035, 1.0)).dp
                        val width = if (points.size == 7) .58f else .77f
                        Column(Modifier.fillMaxWidth(width).height(height).clip(RoundedCornerShape(5.dp)).background(fill),
                            verticalArrangement = Arrangement.Bottom) {
                            if (point != null && stack > 0 && value != null && value > 0) {
                                val groups = point.groups(stack).associate { it.name to it.value(metric) }
                                val den = maxOf(value, groups.values.sum())
                                // The background is the residual, including models without attribution.
                                for (n in top.indices.reversed()) {
                                    val part = groups[top[n]] ?: continue
                                    if (part > 0) Box(Modifier.fillMaxWidth().height(height * (part / den).toFloat())
                                        .background(palette[n]))
                                }
                            }
                        }
                    }
                    if (points.size != 30) Text(key.takeLast(2).toInt().toString(), fontSize = 11.sp,
                        modifier = Modifier.padding(top = 6.dp), color = colors.onSurfaceVariant)
                }
            }
        }
        if (points.size == 30) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            for (i in listOf(0, 7, 14, 21, 29)) {
                val date = LocalDate.parse(points[i].first)
                Caption("${date.monthValue}/${date.dayOfMonth}")
            }
        }
        if (stack > 0 && top.isEmpty()) Caption("缺少分项数据，灰色柱仅显示汇总。")
        if (top.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (i in 0..top.size) {
                val name = if (i == top.size) "其他或未归属" else if (stack == 1) displayName(top[i]) else top[i]
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).background(if (i == top.size) colors.outline else palette[i], CircleShape))
                    Spacer(Modifier.width(5.dp))
                    Text(name, color = colors.onSurfaceVariant, fontSize = 11.sp, maxLines = 1,
                        modifier = Modifier.widthIn(max = 180.dp), overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
internal fun Heatmap(year: Int, values: Map<LocalDate, Day>, metric: Int, pick: (Day) -> Unit) {
    val colorsList = listOf(colors.surfaceVariant, lerp(colors.surface, colors.primary, .28f),
        lerp(colors.surface, colors.primary, .50f), lerp(colors.surface, colors.primary, .76f), colors.primary)
    fun amount(day: Day?) = if (metric == 0) day?.usage?.tokens?.toDouble() else day?.usage?.cost
    // Quartiles keep quiet days distinguishable even with a single unusually large run.
    val cutoffs = remember(values, metric) {
        val positive = values.values.mapNotNull { amount(it) }.filter { it > 0 }.sorted()
        if (positive.isEmpty()) emptyList() else (1..3).map { positive[it * positive.size / 4] }
    }
    // Each half-year gets its own row, so that individual days stay legible on narrow phones.
    for (firstMonth in listOf(1, 7)) {
        val first = LocalDate.of(year, firstMonth, 1)
        val last = first.plusMonths(6).minusDays(1)
        val start = first.minusDays(first.dayOfWeek.value - 1L)
        val columns = (ChronoUnit.DAYS.between(start, last) / 7L).toInt() + 1
        Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 3.dp)) {
            for (m in firstMonth until firstMonth + 6) Caption("$m 月", Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth()) {
            for (week in 0 until columns) {
                Column(Modifier.weight(1f)) {
                    for (weekday in 0..6) {
                        val date = start.plusDays(week * 7L + weekday)
                        val day = values[date]
                        val n = amount(day)
                        val color = when {
                            date < first || date > last -> Color.Transparent
                            n == null -> colorsList[0]
                            n <= 0.0 -> lerp(colors.surfaceVariant, colors.primary, .10f)
                            else -> colorsList[1 + cutoffs.count { it <= n }]
                        }
                        val active = date in first..last && day != null
                        val action = if (active) Modifier.semantics {
                            contentDescription = "$date ${if (metric == 0) grouped(day!!.usage.tokens) else cost(n, day!!.usage.unpriced)}"
                        }.clickable { pick(requireNotNull(day)) } else Modifier
                        Box(Modifier.fillMaxWidth().aspectRatio(1f).then(action).padding(.8.dp)
                            .background(color, RoundedCornerShape(2.dp)))
                    }
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
        verticalAlignment = Alignment.CenterVertically) {
        Caption("按年内分位", Modifier.weight(1f))
        Caption("少")
        colorsList.forEach { Box(Modifier.size(11.dp).background(it, RoundedCornerShape(2.dp))) }
        Caption("多")
    }
}

@Composable
internal fun ActivitySummary(report: HistoryReport, today: LocalDate) {
    val fallback = remember(report.days, today) { report.days.activity(today) }
    val summary = report.summary
    fun days(n: Long?) = n?.let { "$it 天" } ?: "—"
    val complete = summary?.complete == true
    CardBody {
        Text("使用概况", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Spacer(Modifier.height(12.dp))
        StatPair((if (complete && summary?.activeDays != null) "累计活跃" else "已记录活跃") to days(summary?.activeDays ?: fallback.activeDays),
            "当前连续" to days(summary?.currentStreak ?: fallback.currentStreak))
        Spacer(Modifier.height(10.dp))
        StatPair("最长连续" to days(summary?.longestStreak ?: fallback.longestStreak),
            "单日峰值" to ((summary?.peakDayTokens ?: fallback.peakDayTokens)?.let(::compact) ?: "—"))
        Spacer(Modifier.height(8.dp))
        val favorite = summary?.favoriteModel.orEmpty().ifBlank { fallback.favoriteModel }
        if (favorite.isNotBlank()) DataLine("常用模型", favorite)
        (summary?.messages ?: fallback.messages)?.let { DataLine("计费调用", grouped(it)) }
        (summary?.activeMs ?: fallback.activeMs)?.let { DataLine("活跃时间", durationText(it)) }
        summary?.totalTokens?.let { DataLine("历史记录 Token", grouped(it)) }
        summary?.totalCost?.let { DataLine("历史估算费用", cost(it, summary.unpriced)) }
        if (!complete) Caption("历史尚不完整，活跃天数与连续记录只覆盖已同步的日期。")
        Caption("常用模型取自有模型明细的日期。多台设备同时活跃时，时长可能重叠。")
    }
}

@Composable
internal fun YearStats(days: List<Day>, months: List<MonthUsage>, today: LocalDate) {
    val stats = remember(days, today) { days.activity(today) }
    val year = remember(months) { months.map { Point(it.month, it.usage, it.activeMs, it.messages) } }
    CardBody {
        Text("年度报告", fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Spacer(Modifier.height(12.dp))
        StatPair("年度 Token" to if (year.isEmpty()) "—" else compact(year.sumOf { it.usage.tokens }),
            "年度费用" to totals(year, 1))
        DataLine("活跃时间", totals(year, 2))
        DataLine("计费调用", totals(year, 3))
        if (days.isNotEmpty()) DataLine("年内最长连续", "${stats.longestStreak} 天")
        val top = mergeRows(months.flatMap { it.usage.models }).firstOrNull()
        if (top != null) DataLine("常用模型", top.name)
        if (days.isEmpty() && months.isNotEmpty()) Caption("该年仅保留月度数据。")
    }
}

@Composable
internal fun BestDays(days: List<Day>, onClick: (Day) -> Unit) {
    val best = remember(days) { days.filter { it.usage.tokens > 0 }.sortedByDescending { it.usage.tokens }.take(5) }
    if (best.isNotEmpty()) Column {
        Section("用量最高的日期")
        CardBody(padding = 14.dp) {
            best.forEach { day ->
                Column(Modifier.fillMaxWidth().clip(panel).clickable { onClick(day) }.padding(vertical = 5.dp)) {
                    DataLine(day.date, compact(day.usage.tokens) + " Token")
                    Meter(day.usage.tokens * 100.0 / best.first().usage.tokens, colors.primary, 4.dp)
                }
            }
        }
    }
}
