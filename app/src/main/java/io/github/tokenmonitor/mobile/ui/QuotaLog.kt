package io.github.tokenmonitor.mobile.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.tokenmonitor.mobile.R
import io.github.tokenmonitor.mobile.model.*
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun QuotaLogButton(read: Reading, now: Long, compact: Boolean = false) {
    val account = read.account
    val rows = read.connection.records[account.id].orEmpty()
    if (rows.isEmpty()) return
    var open by remember(account.id) { mutableStateOf(false) }
    if (compact) {
        IconButton(onClick = { open = true }, modifier = Modifier.size(40.dp)) {
            val source = if (read.fromHub) "Hub 同步" else "手机直查"
            val description = listOf("${account.title}每日记录", source, account.label)
                .filter(String::isNotBlank).joinToString("，")
            Glyph(R.drawable.ic_trend, description, 19.dp, colors.primary)
        }
    } else {
        Row(Modifier.clip(panel).clickable { open = true }.padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Glyph(R.drawable.ic_trend, size = 15.dp, tint = colors.primary)
            Spacer(Modifier.width(4.dp))
            Text("每日记录", fontSize = 13.sp, color = colors.primary, fontWeight = FontWeight.Medium)
            Glyph(R.drawable.ic_arrow, size = 15.dp, tint = colors.primary)
        }
    }
    if (open) QuotaLog(read, rows, now) { open = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QuotaLog(read: Reading, rows: List<QuotaRecord>, now: Long, close: () -> Unit) {
    val account = read.account
    val end = (read.connection.snapshot?.fetchedAt ?: now).localDate()
    var range by remember { mutableIntStateOf(if (rows.any { it.date < end.minusDays(6).toString() }) 1 else 0) }
    val chart = remember(rows, end, range) { rows.quotaChart(end, if (range == 0) 7 else QUOTA_DAYS) }
    var picked by remember { mutableStateOf<LocalDate?>(null) }
    val index = chart.days.indexOfFirst { it.date == picked }.takeIf { it >= 0 }
        ?: chart.days.indexOfLast { it.record != null }.coerceAtLeast(0)
    val tint = brandColor(account.provider)
    ModalBottomSheet(onDismissRequest = close, containerColor = colors.background,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Logo(account.provider, 40.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("每日额度记录", fontWeight = FontWeight.Bold, fontSize = 20.sp)
                    val source = if (read.fromHub) "Hub 同步" else "手机直查"
                    Text(listOf(account.title, source, account.label).filter { it.isNotBlank() }.joinToString(" · "),
                        fontSize = 13.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        color = colors.onSurfaceVariant)
                }
                TextButton(onClick = close) { Text("完成") }
            }
            HistoryPicker(chart.days, index, now, range, pick = { picked = it }) {
                range = it
                picked = null
            }
            LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (chart.series.isEmpty()) item { Notice("这段时间没有额度记录。") }
                else if (chart.days.count { it.record != null } == 1) item {
                    Caption("目前只有一天的记录。下一天有读数后，就能看到变化。")
                }
                items(chart.series) { series ->
                    SeriesCard(series, chart.days, index, tint) { picked = chart.days[it].date }
                }
                item {
                    Caption("点按或左右滑动查看当天读数。手机保留近 $QUOTA_DAYS 天每日最后一次有效记录，缺失日期留空。充值或重置会改变余额，消费以服务商上报为准。")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HistoryPicker(days: List<QuotaDay>, index: Int, now: Long, range: Int,
                          pick: (LocalDate) -> Unit, changeRange: (Int) -> Unit) {
    val day = days[index]
    val previous = (index - 1 downTo 0).firstOrNull { days[it].record != null }
    val next = (index + 1..days.lastIndex).firstOrNull { days[it].record != null }
    FlowRow(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Segments(listOf("7 天", "$QUOTA_DAYS 天"), range, Modifier.align(Alignment.CenterVertically),
            compact = true, onSelect = changeRange)
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton({ previous?.let { pick(days[it].date) } }, enabled = previous != null, modifier = Modifier.size(40.dp)) {
                Glyph(R.drawable.ic_arrow, "上一条记录", 18.dp, LocalContentColor.current, Modifier.rotate(180f))
            }
            Column(Modifier.widthIn(min = 80.dp, max = 120.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(day.date.caption(now.localDate()), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Caption(day.record?.observedAt?.clock(now)?.takeLast(5) ?: "无记录")
            }
            IconButton({ next?.let { pick(days[it].date) } }, enabled = next != null, modifier = Modifier.size(40.dp)) {
                Glyph(R.drawable.ic_arrow, "下一条记录", 18.dp, LocalContentColor.current)
            }
        }
    }
}

@Composable
private fun SeriesCard(series: QuotaSeries, days: List<QuotaDay>, index: Int, tint: Color, select: (Int) -> Unit) {
    CardBody(padding = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(series.title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.weight(1f),
                maxLines = 3, overflow = TextOverflow.Ellipsis)
            val label = series.points[index]?.label
            Text(label ?: "无记录", fontSize = if (label == null) 13.sp else 19.sp,
                fontFamily = digits, fontWeight = FontWeight.Bold, color = if (label == null) colors.onSurfaceVariant else tint,
                modifier = Modifier.weight(1f), textAlign = TextAlign.End, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth()) {
            val plotHeight = if (series.hasNumbers) 116.dp else 48.dp
            val axisWidth = with(LocalDensity.current) { 54.sp.toDp().coerceAtMost(78.dp) }
            Column(Modifier.height(plotHeight).width(axisWidth).padding(end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween, horizontalAlignment = Alignment.End) {
                if (series.hasNumbers && series.high != series.low) {
                    AxisText(series.tick(series.high))
                    if (series.percent) AxisText("50%")
                } else Spacer(Modifier.weight(1f))
                if (series.hasNumbers) AxisText(series.tick(series.low))
            }
            Column(Modifier.weight(1f)) {
                Box(Modifier.fillMaxWidth().height(plotHeight).pointerInput(days) {
                    detectHorizontalDragGestures { change, _ ->
                        select((change.position.x / size.width * days.size).toInt().coerceIn(days.indices))
                    }
                }) {
                    QuotaPlot(series, index, tint)
                    Row(Modifier.fillMaxSize()) {
                        series.points.forEachIndexed { i, point ->
                            val description = "${days[i].date} ${series.title} ${point?.label ?: "无记录"}"
                            Box(Modifier.weight(1f).fillMaxHeight().semantics {
                                contentDescription = description
                                selected = i == index
                            }.clickable { select(i) }, contentAlignment = Alignment.Center) {
                                if (point != null && point.value == null)
                                    Text("∞", color = tint, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
                DayAxis(days, index, tint)
            }
        }
    }
}

@Composable
private fun AxisText(text: String, color: Color = colors.onSurfaceVariant) {
    Text(text, fontSize = 11.sp, lineHeight = 16.sp, color = color,
        maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun DayAxis(days: List<QuotaDay>, index: Int, tint: Color) {
    val divisions = if (LocalDensity.current.fontScale > 1.25f) 2 else 3
    val ticks = (0..divisions).map { (days.lastIndex * it.toFloat() / divisions).roundToInt() }
    // Keep labels centered on their actual days, even when 14 slots do not divide evenly into thirds.
    Layout(modifier = Modifier.fillMaxWidth().padding(top = 4.dp), content = {
        for (i in ticks) {
            val date = days[i].date
            AxisText("${date.monthValue}/${date.dayOfMonth}", if (i == index) tint else colors.onSurfaceVariant)
        }
    }) { labels, constraints ->
        val width = constraints.maxWidth
        val measured = labels.map { it.measure(constraints.copy(minWidth = 0, maxWidth = width / labels.size)) }
        layout(width, measured.maxOf { it.height }) {
            measured.forEachIndexed { i, label ->
                val center = (ticks[i] + .5f) * width / days.size
                label.placeRelative((center - label.width / 2f).roundToInt().coerceIn(0, width - label.width), 0)
            }
        }
    }
}

@Composable
private fun QuotaPlot(series: QuotaSeries, index: Int, tint: Color) {
    val grid = colors.outlineVariant
    val surface = colors.surface
    Canvas(Modifier.fillMaxSize().padding(vertical = 8.dp)) {
        val slot = size.width / series.points.size
        fun x(i: Int) = slot * (i + .5f)
        fun y(value: Double) = size.height * (1 - series.fraction(value))
        val zero = y(0.0)
        if (series.hasNumbers) {
            for (at in listOf(0f, size.height / 2, size.height)) {
                drawLine(grid, Offset(0f, at), Offset(size.width, at), 1.dp.toPx())
            }
        }
        if (series.low < 0 && series.high > 0)
            drawLine(grid, Offset(0f, zero), Offset(size.width, zero), 2.dp.toPx())
        drawRoundRect(tint.copy(alpha = .09f), Offset(slot * index, 0f), Size(slot, size.height),
            CornerRadius(5.dp.toPx()))
        val fill = Brush.verticalGradient(listOf(tint.copy(.23f), tint.copy(.02f)))
        var last: Offset? = null
        series.points.forEachIndexed { i, point ->
            val value = point?.value
            if (value == null) {
                last = null
                return@forEachIndexed
            }
            val p = Offset(x(i), y(value))
            if (series.bars) {
                val height = abs(zero - p.y).coerceAtLeast(2.dp.toPx())
                drawRoundRect(if (i == index) tint else tint.copy(.54f),
                    Offset(p.x - slot * .3f, if (value < 0) zero else zero - height),
                    Size(slot * .6f, height), CornerRadius(3.dp.toPx()))
            } else {
                last?.let { from ->
                    val area = Path().apply {
                        moveTo(from.x, size.height)
                        lineTo(from.x, from.y)
                        lineTo(p.x, p.y)
                        lineTo(p.x, size.height)
                        close()
                    }
                    drawPath(area, fill)
                    drawLine(tint, from, p, 2.dp.toPx(), StrokeCap.Round)
                }
                drawCircle(tint, 2.8.dp.toPx(), p)
                last = p
            }
        }
        if (!series.bars) series.points[index]?.value?.let {
            val center = Offset(x(index), y(it))
            drawCircle(surface, 6.dp.toPx(), center)
            drawCircle(tint, 4.5.dp.toPx(), center)
        }
    }
}
