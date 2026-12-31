package io.github.tokenmonitor.mobile.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.tokenmonitor.mobile.R
import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.network.CodexResets
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.roundToLong

@Composable
internal fun ResetForecastButton(
    now: Long, demo: Boolean,
    fetch: suspend (force: Boolean) -> ResetForecast = { CodexResets.shared.fetch(it) },
) {
    var open by rememberSaveable(demo) { mutableStateOf(false) }
    TextButton(onClick = { open = true }, contentPadding = PaddingValues(horizontal = 4.dp)) {
        Glyph(R.drawable.ic_clock, size = 15.dp, tint = colors.primary)
        Text("GPT 重置预测", Modifier.padding(start = 4.dp), fontSize = 13.sp)
    }
    if (!open) return

    var revision by remember { mutableIntStateOf(0) }
    val state = if (demo) remember { Remote(Examples.resetForecast(now)) }
        else remote("codex-resets", revision) { fetch(revision > 0) }
    DetailSheet("Codex 重置预测", { open = false }) {
        LoadStatus(state) { revision++ }
        state.data?.let { Summary(it, now) }
        if (demo) Caption("离线演示 · 示例数据", tint = colors.primary)
        else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                if (state.data?.stale == true) Caption("刷新失败，显示上次结果", tint = colors.error)
                Caption("Codex Resets · 第三方预测 · 本地时间")
            }
            GlyphButton(R.drawable.ic_refresh, "刷新重置预测", !state.loading, colors.primary) { revision++ }
        }
    }
}

private fun Long.stamp(now: Long): String {
    val day = when (localDate().toEpochDay() - now.localDate().toEpochDay()) {
        -1L -> "昨天"
        0L -> "今天"
        1L -> "明天"
        else -> return clock(now, includeDate = true)
    }
    return "$day ${clock(this)}"
}

private fun remaining(ms: Long): String {
    val (scale, unit) = when {
        ms >= 48 * 3_600_000L -> 86_400_000.0 to "天"
        ms >= 3_600_000L -> 3_600_000.0 to "小时"
        else -> 60_000.0 to "分钟"
    }
    return "约 ${(ms / scale).roundToLong().coerceAtLeast(1)} ${unit}后"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Summary(data: ResetForecast, now: Long) {
    val next = data.nextAt(now)
    val schedule = next as? NextReset.Scheduled
    val watch = next as? NextReset.Watch
    val time = schedule?.at ?: watch?.predictedAt?.takeIf { it > now }
    val chance = watch?.chancePercent?.let {
        DecimalFormat("0.##", DecimalFormatSymbols(Locale.US)).format(it) + "%"
    }
    Column(Modifier.fillMaxWidth().heroSurface().padding(18.dp)) {
        if (next == null) {
            Text("当前没有重置信号", color = white, fontWeight = FontWeight.Bold, fontSize = 19.sp)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val title = when {
                    schedule != null -> "下次重置"
                    time != null -> "预计重置"
                    chance != null -> "重置概率"
                    else -> "下次重置"
                }
                Text(title, Modifier.weight(1f), color = palette.muted, fontSize = 14.sp)
                Pill(if (schedule != null) "已排期" else "检测到信号", palette.highlight, white.copy(.12f))
            }
            Text(time?.stamp(now) ?: chance ?: "时间尚未公布", Modifier.padding(top = 6.dp),
                color = white, fontWeight = FontWeight.Bold, fontFamily = digits, fontSize = 26.sp, lineHeight = 34.sp)
            val details = listOfNotNull(
                schedule?.type?.label,
                if (time != null && chance != null) "概率 $chance" else null,
                when {
                    time != null && time > now -> remaining(time - now)
                    time != null -> "排期已过，待确认"
                    watch?.expiresAt != null -> "信号有效至 ${watch.expiresAt.stamp(now)}"
                    else -> null
                },
            )
            if (details.isNotEmpty()) Text(details.joinToString(" · "), Modifier.padding(top = 4.dp),
                color = palette.highlight, fontSize = 14.sp, lineHeight = 20.sp)
        }
        val latest = listOfNotNull(data.latestType?.label, data.latestAt?.stamp(now))
        if (latest.isNotEmpty()) {
            HorizontalDivider(Modifier.padding(vertical = 12.dp), color = white.copy(.18f))
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("上次重置", Modifier.padding(end = 8.dp), color = palette.muted, fontSize = 13.sp)
                Text(latest.joinToString(" · "), color = white, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}
