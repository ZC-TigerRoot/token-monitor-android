package io.github.tokenmonitor.mobile.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.tokenmonitor.mobile.R
import io.github.tokenmonitor.mobile.model.*
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun History(data: Saved, now: Long, connect: () -> Unit) {
    val hub = data.hub
    if (hub == null) {
        Box(Modifier.fillMaxWidth().padding(18.dp)) {
            Empty(R.drawable.ic_trend, "同步后查看每天用量", "从 Token Monitor 的 Hub 读取 Token 历史。直查记录可在“额度”中查看。",
                "连接同步服务器", connect)
        }
        return
    }
    val today = now.localDate()
    val calendar = remember(hub) { hub.calendar().associateBy { LocalDate.parse(it.date) } }
    val earliest = calendar.keys.minOrNull() ?: today
    var range by rememberSaveable { mutableIntStateOf(0) }
    val span = if (range == 0) 7L else 30L
    var page by rememberSaveable { mutableIntStateOf(0) }
    var metric by rememberSaveable { mutableIntStateOf(0) }
    var detail by remember { mutableStateOf<Day?>(null) }
    val end = maxOf(today, LocalDate.parse(hub.date)).minusDays(span * page)
    val start = end.minusDays(span - 1L)
    val values = remember(calendar, end, start) { (0L until span).map { i -> start.plusDays(i) to calendar[start.plusDays(i)] } }
    val available = values.mapNotNull { it.second }
    val tokens = available.sumOf { it.usage.tokens }
    val knownCosts = available.mapNotNull { it.usage.cost }
    val hasUnpriced = available.any { it.usage.unpriced > 0 || it.usage.cost == null }
    val totalCost = knownCosts.takeIf { it.isNotEmpty() }?.sum()
    val fmt = DateTimeFormatter.ofPattern(if (start.year == today.year) "M 月 d 日" else "yy/MM/dd")
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Segments(listOf("7 天", "30 天"), range, compact = true) { range = it; page = 0 }
                Spacer(Modifier.weight(1f))
                Segments(listOf("Token", "费用"), metric, compact = true) { metric = it }
            }
        }
        val warning = when {
            !data.server?.error.isNullOrBlank() -> "服务器未更新，显示最后同步的记录"
            hub.historyWarning.isNotBlank() -> hub.historyWarning
            data.server?.source?.publicStats == true -> "Worker 公开模式仅显示统计预览，无法获取受保护的完整历史。"
            hub.days.isEmpty() -> "尚无历史记录。请在电脑端启用历史收集，并等待同步。"
            else -> ""
        }
        if (warning.isNotBlank()) item { Notice(warning, warn = data.server?.source?.publicStats != true) }
        if (hub.mixedDates) item { Notice("设备的统计日期不同，实时用量按手机日期展示。") }
        item {
            CardBody {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    GlyphButton(R.drawable.ic_back, "上一段时间", active = earliest < start) { page++ }
                    Column(Modifier.weight(1f).clip(panel).clickable(enabled = page > 0) { page = 0 },
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("${start.format(fmt)} – ${end.format(fmt)}", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        if (page > 0) Text("回到最近", fontSize = 11.sp, color = colors.primary)
                    }
                    GlyphButton(R.drawable.ic_arrow, "下一段时间", active = page > 0) { page-- }
                }
                Spacer(Modifier.height(10.dp))
                Text(if (metric == 0) "已记录的 Token" else "已记录的估算费用",
                    color = colors.onSurfaceVariant, fontSize = 13.sp)
                Text(when {
                    available.isEmpty() -> "—"
                    metric == 0 -> grouped(tokens)
                    else -> cost(totalCost, if (hasUnpriced) 1 else 0)
                }, fontFamily = digits, fontWeight = FontWeight.Bold, fontSize = 29.sp, maxLines = 1,
                    letterSpacing = (-.9).sp, color = colors.onSurface, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(16.dp))
                DayBars(values, metric, today) { detail = it }
                Spacer(Modifier.height(16.dp))
                HorizontalDivider(color = colors.outlineVariant)
                Spacer(Modifier.height(13.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${available.size} / $span 天有记录", fontSize = 12.sp, color = colors.onSurfaceVariant)
                    Spacer(Modifier.weight(1f))
                    val secondary = when {
                        available.isEmpty() -> "—"
                        metric == 0 -> cost(totalCost, if (hasUnpriced) 1 else 0)
                        else -> compact(tokens) + " Token"
                    }
                    Text(secondary, fontFamily = digits, color = colors.primary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
            }
        }
        item { Section("每日明细", "点按查看详情") }
        items(values.reversed(), key = { it.first.toString() }) { (date, item) ->
            Row(Modifier.fillMaxWidth().clip(panel).background(colors.surface)
                .clickable(enabled = item != null) { detail = item }.padding(horizontal = 16.dp, vertical = 15.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(date.caption(today), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text("星期" + "一二三四五六日"[date.dayOfWeek.value - 1], fontSize = 12.sp, color = colors.onSurfaceVariant)
                }
                if (item != null) {
                    Column(horizontalAlignment = Alignment.End) {
                        Text(grouped(item.usage.tokens) + " Token", fontWeight = FontWeight.Bold, fontFamily = digits, fontSize = 14.sp)
                        Text(cost(item.usage.cost, item.usage.unpriced), fontSize = 13.sp, color = colors.onSurfaceVariant)
                    }
                    Spacer(Modifier.width(8.dp))
                    Glyph(R.drawable.ic_arrow, size = 15.dp)
                } else {
                    Text("无记录", fontSize = 13.sp, color = colors.onSurfaceVariant)
                }
            }
        }
    }
    detail?.let { day ->
        ModalBottomSheet(onDismissRequest = { detail = null }, containerColor = colors.background,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)
                .padding(bottom = 26.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(day.date, fontFamily = digits, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                CardBody {
                    DataLine("Token 用量", grouped(day.usage.tokens))
                    DataLine("估算费用", cost(day.usage.cost, day.usage.unpriced))
                    day.usage.output?.let { DataLine("输出 Token", grouped(it)) }
                    day.usage.cacheRead?.let { DataLine("缓存读取", grouped(it)) }
                    day.activeMs?.takeIf { it >= 60000 }?.let { DataLine("活跃时间", "${it / 60000} 分钟") }
                }
                BreakdownPanel(day.usage)
                if (day.usage.clients.isEmpty() && day.usage.models.isEmpty()) {
                    Text("服务器只提供了当天的汇总数据。", color = colors.onSurfaceVariant, fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun DayBars(values: List<Pair<LocalDate, Day?>>, metric: Int, today: LocalDate, clicked: (Day) -> Unit) {
    val raw = values.map { (_, day) -> if (metric == 0) day?.usage?.tokens?.toDouble() else day?.usage?.cost }
    val max = raw.filterNotNull().maxOrNull()?.takeIf { it > 0 } ?: 1.0
    Row(Modifier.fillMaxWidth().height(140.dp), verticalAlignment = Alignment.Bottom) {
        values.forEachIndexed { index, (date, item) ->
            val value = raw[index]
            val tint = when {
                value == null -> colors.outlineVariant
                date == today -> colors.primary
                else -> if (isSystemInDarkTheme()) androidx.compose.ui.graphics.Color(0xFF3C947B) else androidx.compose.ui.graphics.Color(0xFF79CDB3)
            }
            val label = if (value == null) "无记录" else if (metric == 0) "${value.toLong()} Token" else cost(value)
            Column(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(6.dp))
                .semantics { contentDescription = "$date $label" }
                .clickable(enabled = item != null) { item?.let(clicked) },
                horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                    val height = if (value == null || value == 0.0) 3.dp else (110 * (value / max).coerceIn(.045, 1.0)).dp
                    Box(Modifier.fillMaxWidth(if (values.size == 7) .59f else .72f)
                        .height(height).background(tint, RoundedCornerShape(6.dp)))
                }
                if (values.size == 7) {
                    Text("${date.dayOfMonth}", fontSize = 12.sp,
                        modifier = Modifier.padding(top = 8.dp), color = if (date == today) colors.primary else colors.onSurfaceVariant)
                }
            }
        }
    }
    if (values.size > 7) Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        listOf(0, 7, 14, 21, 29).forEach { i ->
            val date = values[i].first
            Text("${date.monthValue}/${date.dayOfMonth}", fontSize = 11.sp, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
internal fun DataLine(name: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(name, fontSize = 14.sp, color = colors.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(value, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
    }
}
