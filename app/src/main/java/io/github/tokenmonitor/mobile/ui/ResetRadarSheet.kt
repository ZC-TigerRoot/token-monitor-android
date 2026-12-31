package io.github.tokenmonitor.mobile.ui

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import io.github.tokenmonitor.mobile.R
import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.network.WhenReset
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
internal fun ResetRadarButton(now: Long, demo: Boolean, fetch: suspend () -> ResetRadar = { WhenReset.fetch() }) {
    var open by rememberSaveable(demo) { mutableStateOf(false) }
    TextButton(onClick = { open = true }, contentPadding = PaddingValues(horizontal = 4.dp)) {
        Glyph(R.drawable.ic_clock, size = 15.dp, tint = colors.primary)
        Text("GPT 重置预测", Modifier.padding(start = 4.dp), fontSize = 13.sp)
    }
    if (!open) return

    var revision by remember { mutableIntStateOf(0) }
    val state = if (demo) remember { Remote(Examples.resetRadar(now)) }
        else remote(WhenReset, revision, fetch = fetch)
    val context = LocalContext.current
    fun browse(url: String) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }
            .onFailure { Toast.makeText(context, "无法打开链接，请检查浏览器", Toast.LENGTH_SHORT).show() }
    }
    DetailSheet("Codex 重置雷达", { open = false }) {
        if (demo) Caption("离线演示 · 示例数据，不代表真实预告", tint = colors.primary)
        else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("WhenReset", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                state.data?.let { radar ->
                    val delayed = !radar.syncOk || radar.syncedAt == null || now - radar.syncedAt !in -60_000L..3_600_000L
                    val stamp = radar.syncedAt?.clock(now, true) ?: "时间未知"
                    Caption(if (delayed) "同步延迟 · 截至 $stamp" else "数据截至 $stamp",
                        tint = if (delayed) colors.error else colors.onSurfaceVariant)
                }
            }
            TextButton(onClick = { browse(WhenReset.SITE) }) { Text("打开原站") }
            GlyphButton(R.drawable.ic_refresh, "刷新重置雷达", !state.loading, colors.primary) { revision++ }
        }
        LoadStatus(state) { revision++ }
        val radar = state.data ?: return@DetailSheet
        val forecast = radar.forecast(now)
        RadarEstimate(forecast, now)
        Caption("非官方预测，按手机时区显示。个人重置时间以账户为准，发卡不代表额度已恢复。")
        RadarBasis(forecast, now, ::browse)
        RadarFeed(radar, now, ::browse)
    }
}

private fun timeLeft(ms: Long): String {
    val days = ms / 86_400_000
    val rest = ms % 86_400_000
    return when {
        days == 0L -> durationText(ms)
        rest < 60_000 -> "$days 天"
        else -> "$days 天 ${durationText(rest)}"
    }
}

private val sameYear = DateTimeFormatter.ofPattern("MM/dd HH:mm", Locale.CHINA)
private val crossYear = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm", Locale.CHINA)

private fun RadarTime.stamp(now: Long): String {
    val target = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())
    return target.format(if (target.year == now.localDate().year) sameYear else crossYear)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RadarEstimate(forecast: RadarForecast, now: Long) {
    val next = forecast.times.firstOrNull()
    val event = forecast.signal
    val source = when {
        event?.status == RadarStatus.SCHEDULED -> "已预告"
        event != null -> "待核实"
        next == null -> "暂无预测"
        else -> "历史估算"
    }
    Column(Modifier.fillMaxWidth().heroSurface().padding(18.dp)) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(event?.kind?.label ?: "下次重置或发卡", color = palette.muted, fontSize = 15.sp,
                fontWeight = FontWeight.Medium, modifier = Modifier.align(Alignment.CenterVertically).padding(end = 6.dp))
            Pill(source, palette.highlight, white.copy(.12f))
        }
        Spacer(Modifier.height(10.dp))
        if (next == null) {
            Text("暂无可用的候选时间", color = white, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Caption("还没有明确预告或足够的历史样本。", tint = palette.muted)
        } else {
            val stamp = next.stamp(now)
            Text(stamp, color = white, fontFamily = digits, fontWeight = FontWeight.Bold,
                fontSize = if (stamp.length > 11) 27.sp else 31.sp, lineHeight = 38.sp)
            Text("${next.label} · 距今 ${timeLeft(next.at - now)}", color = palette.highlight,
                fontSize = 14.sp, lineHeight = 21.sp, modifier = Modifier.padding(top = 4.dp))
            if (forecast.times.size > 1) {
                HorizontalDivider(Modifier.padding(top = 14.dp, bottom = 6.dp), color = white.copy(.18f))
                forecast.times.drop(1).forEach { other ->
                    FlowRow(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Caption(other.label, Modifier.align(Alignment.CenterVertically).padding(end = 8.dp), palette.muted)
                        Text(other.stamp(now), Modifier.align(Alignment.CenterVertically), fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp, color = white)
                    }
                }
            }
        }
    }
}

@Composable
private fun RadarBasis(forecast: RadarForecast, now: Long, browse: (String) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val records = forecast.confirmed
    fun latest(kind: RadarKind) = records.firstOrNull { it.kind == kind }?.publishedAt?.clock(now, true) ?: "暂无记录"
    CardBody(padding = 15.dp) {
        StatPair("上次重置" to latest(RadarKind.RESET), "上次发卡" to latest(RadarKind.CARD))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Caption("${records.size} 条确认动态 · ${forecast.gapCount} 个间隔", Modifier.weight(1f))
            TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "收起依据" else "预测依据") }
        }
        if (expanded) {
            Caption(when (forecast.signal?.status) {
                RadarStatus.SCHEDULED -> "采用雷达中时间最近的预告。即使倒计时结束，也要等后续消息确认。"
                RadarStatus.CANDIDATE -> "原帖只提到星期，尚未核实。按美国太平洋时间，参考过去同一星期几的重置时刻，最多列出两项。窗口在当地午夜结束，不表示届时一定重置。"
                else -> "从上次确认重置或发卡开始计时。有至少 5 个历史间隔时，保留长于当前等待时间的间隔，取第 25、50、75 分位并合并相同时间。分位不是发生概率。"
            })
            forecast.signal?.postUrl?.let { url ->
                TextButton(onClick = { browse(url) }) { Text("查看本次依据原帖") }
            }
        }
    }
}

@Composable
private fun RadarFeed(radar: ResetRadar, now: Long, browse: (String) -> Unit) {
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var page by remember(radar, filter) { mutableIntStateOf(0) }
    val events = radar.events.filter {
        it.publishedAt <= now && when (filter) {
            1 -> it.kind == RadarKind.RESET
            2 -> it.kind == RadarKind.CARD
            3 -> it.status == RadarStatus.COMPLETED && it.kind != RadarKind.POSITIVE
            else -> true
        }
    }
    Section("公开动态")
    CardBody(padding = 15.dp) {
        Choices(listOf("全部", "重置", "发卡", "已确认"), filter) { filter = it }
        if (events.isEmpty()) Caption("暂无相关记录", Modifier.padding(vertical = 10.dp))
        val perPage = 5
        val last = events.lastIndex.coerceAtLeast(0) / perPage
        val index = page.coerceAtMost(last)
        events.drop(index * perPage).take(perPage).forEach { event ->
            val status = when (event.status) {
                RadarStatus.COMPLETED -> "已确认"
                RadarStatus.CANDIDATE -> "待核实"
                RadarStatus.SCHEDULED -> if (event.resetAt != null && event.resetAt > now) "已预告" else "预告已过期"
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = colors.outlineVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${event.kind.label} · $status", Modifier.weight(1f), fontWeight = FontWeight.Medium, fontSize = 14.sp)
                Caption("${event.publishedAt.clock(now, true)} 发布")
            }
            event.resetAt?.let { Caption("预告时间 ${it.clock(now, true)}", tint = colors.primary) }
            val excerpt = event.translation.ifEmpty { event.text }
            if (excerpt.isNotBlank()) Text(excerpt, Modifier.padding(top = 6.dp), fontSize = 13.sp, lineHeight = 20.sp,
                maxLines = 3, overflow = TextOverflow.Ellipsis, color = colors.onSurfaceVariant)
            event.postUrl?.let { url ->
                TextButton(onClick = { browse(url) }, modifier = Modifier.align(Alignment.End)) { Text("查看原帖") }
            }
        }
        if (last > 0) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { page = index - 1 }, enabled = index > 0) { Text("上一页") }
            Caption("${index + 1} / ${last + 1}")
            TextButton(onClick = { page = index + 1 }, enabled = index < last) { Text("下一页") }
        }
    }
}
