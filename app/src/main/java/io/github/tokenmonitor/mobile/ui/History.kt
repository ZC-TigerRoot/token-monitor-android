package io.github.tokenmonitor.mobile.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.tokenmonitor.mobile.R
import io.github.tokenmonitor.mobile.data.Repository
import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.network.validDate
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter

@Composable
internal fun History(
    data: Saved, now: Long, connect: () -> Unit, repo: Repository, demo: Boolean,
    refresh: Int, openRange: (String, String) -> Unit,
) {
    val hub = data.hub
    if (hub == null) {
        Box(Modifier.fillMaxWidth().padding(18.dp)) {
            Empty(R.drawable.ic_trend, "同步后查看每天用量", "从 Token Monitor 的 Hub 读取 Token 历史。直查记录可在“额度”中查看。",
                "连接同步服务器", connect)
        }
        return
    }
    val today = now.localDate()
    val server = data.server ?: return
    val devices = hub.devices.filter { it.id.isNotBlank() }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val device = devices.firstOrNull { it.id == selected }
    var mode by rememberSaveable { mutableIntStateOf(0) }
    var retry by remember { mutableIntStateOf(0) }
    val history = remote(server.source.id, Triple(hub.privateData?.deviceHistoryRevision, refresh, retry),
        enabled = device != null && !demo) { repo.inspect(server.source.id) { histories() } }
    val deviceToday = hub.privateData?.deviceUsage?.get(device?.id)?.get("today")
    val windowOpen = (device?.info?.end ?: 0) > now
    val report = remember(hub.days, hub.date, hub.months, hub.summary, hub.today, device, history.data,
        demo, hub.preferences, deviceToday, windowOpen) {
        val result = when {
            device == null -> HistoryReport(hub.calendar(), hub.months, hub.summary)
            demo -> Examples.perDevice(hub, device)
            else -> {
                val raw = history.data?.get(device.id)
                val day = device.info?.date?.validDate()?.toString()
                val live = deviceToday
                if (day == null || raw == null || live == null || !windowOpen) raw
                else {
                    val old = raw.days.find { it.date == day }
                    val days = raw.days.filterNot { it.date == day } + Day(day, live, old?.activeMs, old?.messages)
                    raw.copy(days = days.sortedByDescending { it.date })
                }
            }
        }
        result?.presentModels(hub.preferences)
    }
    val warning = when {
        server.error.isNotBlank() -> "服务器未更新，显示最后同步的记录"
        device?.stale == true -> "这台设备的上报已过期。"
        device != null -> ""
        hub.historyWarning.isNotBlank() -> hub.historyWarning
        server.source.publicStats -> "Worker 公开模式仅显示历史预览，部分记录与细分数据不可用。"
        hub.days.isEmpty() && hub.months.isEmpty() -> "尚无历史记录。请在电脑端启用历史收集，并等待同步。"
        hub.mixedDates -> "设备的统计日期不同，实时用量按手机日期展示。"
        else -> ""
    }
    val revisions = hub.privateData?.rangeRevisions.orEmpty()
    val canOpenRange = !server.source.publicStats && (demo ||
        if (device == null) revisions.isNotEmpty() else device.id in revisions)
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 5.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Segments(listOf("每日", "月报", "年度", "概况"), mode, Modifier.fillMaxWidth()) { mode = it }
            if (devices.isNotEmpty()) DevicePicker(devices, device?.id, true) { selected = it }
            if (device != null) LoadStatus(history) { retry++ }
        }
        if (report == null) {
            if (!history.loading && history.error.isBlank())
                Box(Modifier.padding(18.dp)) { Notice("这台设备没有上报可用历史，请检查电脑端的历史收集设置。") }
            return@Column
        }
        key(mode, device?.id) {
            Report(report, mode, today, warning, canOpenRange) { openRange(it, device?.id.orEmpty()) }
        }
    }
}

private fun HistoryReport.presentModels(prefs: HubPreferences): HistoryReport {
    if (prefs.hideCosts) return this
    val ids = if (prefs.grouping == "off") emptyList()
        else (days.flatMap { it.usage.models } + months.flatMap { it.usage.models }).map { it.name }
    val names = ModelNames(prefs, ids)
    val pricing = DeepSeekPricing(prefs)
    fun show(usage: Usage) = names.apply(pricing.apply(usage))
    return copy(days = days.map { it.copy(usage = show(it.usage)) },
        months = months.map { it.copy(usage = show(it.usage)) },
        summary = summary?.copy(favoriteModel = names.resolve(summary.favoriteModel)))
}

internal data class Point(val key: String, val usage: Usage, val active: Long?, val calls: Long?) {
    fun metric(index: Int): Double? = when (index) {
        0 -> usage.tokens.toDouble()
        1 -> usage.cost
        2 -> active?.toDouble()
        else -> calls?.toDouble()
    }
    fun label(index: Int): String = when (index) {
        0 -> grouped(usage.tokens) + " Token"
        1 -> cost(usage.cost, usage.unpriced)
        2 -> active?.let(::durationText) ?: "—"
        else -> calls?.let { "${grouped(it)} 次" } ?: "—"
    }
}

private fun Day.point() = Point(date, usage, activeMs, messages)
private fun MonthUsage.point() = Point(month, usage, activeMs, messages)

@Composable
private fun Report(report: HistoryReport, mode: Int, today: LocalDate, warning: String,
                   canOpenRange: Boolean, openRange: (String) -> Unit) {
    val calendar = remember(report.days) { report.days.associateBy { LocalDate.parse(it.date) } }
    val months = remember(report) { report.monthly() }
    val earliest = calendar.keys.minOrNull() ?: today
    val latest = maxOf(today, calendar.keys.maxOrNull() ?: today)
    var range by rememberSaveable { mutableIntStateOf(0) }
    val span = if (range == 0) 7L else 30L
    var page by rememberSaveable { mutableIntStateOf(0) }
    var metric by rememberSaveable { mutableIntStateOf(0) }
    var stack by rememberSaveable { mutableIntStateOf(0) }
    var picked by remember { mutableStateOf<Point?>(null) }
    val end = latest.minusDays(span * page)
    val start = end.minusDays(span - 1L)
    val fmt = DateTimeFormatter.ofPattern(if (start.year == today.year && end.year == today.year) "M/d" else "yy/M/d")
    val years = remember(months, latest) {
        (months.map { it.month.take(4).toInt() } + latest.year).distinct().sortedDescending()
    }
    val year = years[page.coerceIn(0, years.lastIndex)]
    val monthly = months.filter { it.month.startsWith("$year-") }
    val daily = mode == 0
    val heat = mode == 2
    val points = remember(daily, start, span, year, report) {
        if (daily) (0 until span).map { i ->
            val date = start.plusDays(i)
            date.toString() to calendar[date]?.point()
        } else (1..12).map { m ->
            val key = YearMonth.of(year, m).toString()
            key to monthly.find { it.month == key }?.point()
        }
    }
    val available = points.mapNotNull { it.second }
    val headline = remember(available, metric) { totals(available, metric) }
    val comparison = remember(report.days, daily, start, end, metric) {
        if (daily) report.days.comparePeriods(start, end, metric) else null
    }
    val byYear = remember(calendar, year) { calendar.filterKeys { it.year == year } }
    AdaptiveFeed(first = {
        if (warning.isNotBlank()) item { Notice(warning) }
        if (mode == 3) {
            item { ActivitySummary(report, today) }
        } else {
            item {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val options = if (heat) listOf("Token", "费用") else listOf("Token", "费用", "活跃", "调用")
                    val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
                    if (daily && maxWidth.value < 354 * fontScale) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Segments(listOf("7 天", "30 天"), range, Modifier.fillMaxWidth()) { range = it; page = 0 }
                            Segments(options, metric, Modifier.fillMaxWidth()) { metric = it }
                        }
                    } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        if (daily) {
                            Segments(listOf("7 天", "30 天"), range, compact = true) { range = it; page = 0 }
                            Spacer(Modifier.width(8.dp))
                        }
                        Segments(options, metric, Modifier.weight(1f)) { metric = it }
                    }
                }
            }
            item {
                CardBody(padding = 16.dp) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        GlyphButton(R.drawable.ic_back, "上一段时间",
                            active = if (daily) earliest < start else page < years.lastIndex) { page++ }
                        Column(Modifier.weight(1f).clip(panel).clickable(enabled = page > 0) { page = 0 },
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(if (daily) "${start.format(fmt)} – ${end.format(fmt)}" else "$year 年",
                                fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            if (page > 0) Caption("回到最近", tint = colors.primary)
                        }
                        GlyphButton(R.drawable.ic_arrow, "下一段时间", active = page > 0) { page-- }
                    }
                    Spacer(Modifier.height(8.dp))
                    Caption(listOf("已记录的 Token", "已记录的估算费用", "已记录的活跃时间", "已记录的计费调用")[metric])
                    Text(headline, fontFamily = digits, fontWeight = FontWeight.Bold, fontSize = 27.sp, maxLines = 1,
                        letterSpacing = (-.7).sp, overflow = TextOverflow.Ellipsis)
                    if (daily && comparison != null) Caption("较前 $span 天 ${comparison.label}" +
                        if (end == today) " · 本期含今天" else "", tint = colors.primary)
                    Spacer(Modifier.height(12.dp))
                    if (heat) {
                        Heatmap(year, byYear, metric) { picked = it.point() }
                        Caption("${byYear.values.count { it.usage.tokens > 0 }} 个有用量的日期 · 点按方格查看当天明细")
                    } else {
                        if (metric < 2) {
                            Segments(listOf("总量", "按工具", "按模型"), stack, Modifier.fillMaxWidth()) { stack = it }
                            Spacer(Modifier.height(10.dp))
                        }
                        TrendBars(points, metric, if (metric < 2) stack else 0) { picked = it }
                        HorizontalDivider(Modifier.padding(vertical = 12.dp), color = colors.outlineVariant)
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            val count = available.count { it.metric(metric) != null }
                            Caption("$count / ${points.size} ${if (daily) "天" else "个月"}有记录", Modifier.weight(1f))
                            Text(if (metric == 0) totals(available, 1) else if (available.isEmpty()) "—"
                                else compact(available.sumOf { it.usage.tokens }) + " Token",
                                fontFamily = digits, color = colors.primary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        }
                    }
                }
            }
            if (!daily) item {
                Caption("年报按已记录的月份汇总。月报可能晚于实时用量，缺月时按可用日期补充。")
                if (heat && report.summary?.complete != true) Caption("逐日记录不完整，热力图与活跃天数仅覆盖可用日期。")
            }
        }
    }, second = {
        if (mode == 3) {
            item { BestDays(report.days) { picked = it.point() } }
        } else if (heat) {
            item { YearStats(byYear.values.toList(), monthly, today) }
            item { BestDays(byYear.values.toList()) { picked = it.point() } }
        } else {
            item { Section(if (daily) "每日明细" else "每月明细", "点按查看详情") }
            items(points.reversed(), key = { it.first }) { (key, point) ->
                val date = if (daily) LocalDate.parse(key) else null
                val label = date?.caption(today) ?: "${key.takeLast(2).toInt()} 月"
                val hint = if (date != null) "星期" + "一二三四五六日"[date.dayOfWeek.value - 1] else key.take(4) + " 年"
                BucketLine(label, hint, point, metric) { picked = it }
            }
        }
    })
    picked?.let { point ->
        DetailSheet(point.key, { picked = null }) {
            UsageCard(point.usage, point.active, point.calls)
            val month = point.key.length == 7
            val delta = if (month) report.days.monthDelta(YearMonth.parse(point.key), today, metric)
                else LocalDate.parse(point.key).let { report.days.comparePeriods(it, it, metric) }
            val name = listOf("Token", "估算费用", "活跃时间", "计费调用")[metric]
            if (delta != null) Caption("$name · " + (if (month) "较上月同期 " else "较前一日 ") + delta.label,
                tint = colors.primary)
            if (canOpenRange && point.key.length == 10 && LocalDate.parse(point.key) >= latest.minusDays(30)) {
                Secondary("查看当天会话与项目", icon = R.drawable.ic_layers) { picked = null; openRange(point.key) }
            }
            BreakdownPanel(point.usage)
            if (point.usage.clients.isEmpty() && point.usage.models.isEmpty()) Caption("该时间段只提供汇总数据。")
        }
    }
}

internal fun totals(rows: List<Point>, metric: Int): String {
    if (rows.none { it.metric(metric) != null }) return "—"
    return when (metric) {
        0 -> grouped(rows.sumOf { it.usage.tokens })
        1 -> cost(rows.sumOf { it.usage.cost ?: 0.0 },
            if (rows.any { it.usage.unpriced > 0 || it.usage.cost == null }) 1 else 0)
        2 -> durationText(rows.sumOf { it.active ?: 0 })
        else -> "${grouped(rows.sumOf { it.calls ?: 0 })} 次"
    }
}

@Composable
private fun BucketLine(label: String, hint: String, point: Point?, metric: Int, open: (Point) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(panel).background(colors.surface).clickable(enabled = point != null) { point?.let(open) }
        .padding(horizontal = 16.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Caption(hint)
        }
        if (point != null) {
            Column(horizontalAlignment = Alignment.End) {
                Text(point.label(metric), fontWeight = FontWeight.Bold, fontFamily = digits, fontSize = 14.sp)
                Caption(point.label(if (metric == 0) 1 else 0))
            }
            Spacer(Modifier.width(8.dp))
            Glyph(R.drawable.ic_arrow, size = 15.dp)
        } else Caption("无记录")
    }
}

@Composable
internal fun DataLine(name: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(name, fontSize = 14.sp, color = colors.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(value, fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
            modifier = Modifier.weight(1.65f), textAlign = androidx.compose.ui.text.style.TextAlign.End)
    }
}
