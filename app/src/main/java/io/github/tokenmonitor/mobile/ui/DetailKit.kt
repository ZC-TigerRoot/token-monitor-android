package io.github.tokenmonitor.mobile.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.tokenmonitor.mobile.R
import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.network.explain
import kotlinx.coroutines.CancellationException

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DetailSheet(title: String, close: () -> Unit, closeLabel: String = "完成", content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(onDismissRequest = close, containerColor = colors.background,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = close) { Text(closeLabel) }
            }
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
        }
    }
}

@Composable
internal fun Caption(text: String, modifier: Modifier = Modifier, tint: Color = colors.onSurfaceVariant) {
    Text(text, fontSize = 12.sp, lineHeight = 18.sp, color = tint, modifier = modifier)
}

@Composable
internal fun StatPair(left: Pair<String, String>, right: Pair<String, String>) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for ((name, value) in listOf(left, right)) {
            Column(Modifier.weight(1f).clip(panel).background(colors.surfaceVariant).padding(12.dp)) {
                Caption(name)
                Text(value, fontWeight = FontWeight.Bold, color = colors.onSurface, fontSize = 17.sp,
                    lineHeight = 23.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun Choices(labels: List<String>, selected: Int, change: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        labels.forEachIndexed { i, name ->
            FilterChip(selected == i, onClick = { change(i) }, label = { Text(name, maxLines = 1) })
        }
    }
}

@Composable
internal fun DevicePicker(options: List<Device>, selected: String?, all: Boolean, onPick: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val current = options.find { it.id == selected }
    Box {
        Row(Modifier.fillMaxWidth().clip(panel).background(colors.surface).clickable { open = true }
            .padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            Glyph(R.drawable.ic_screen, tint = colors.primary, size = 18.dp)
            Spacer(Modifier.width(9.dp))
            Text(current?.name ?: if (all) "全部设备" else "选择设备", fontSize = 14.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text("切换", fontSize = 13.sp, color = colors.primary)
            Glyph(R.drawable.ic_arrow, size = 15.dp, tint = colors.primary)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (all) DropdownMenuItem(text = { Text("全部设备") }, onClick = { open = false; onPick(null) })
            options.forEach { d ->
                DropdownMenuItem(text = {
                    Column {
                        Text(d.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Caption(listOf(d.platform, if (d.stale) "上报过期" else "").filter { it.isNotBlank() }.joinToString(" · "))
                    }
                }, onClick = { open = false; onPick(d.id) })
            }
        }
    }
}

internal data class Remote<T>(val data: T? = null, val loading: Boolean = false, val error: String = "")

/** Data lives only while the user is viewing the selected Hub and section. */
@Composable
internal fun <T : Any> remote(
    identity: Any?, revision: Any?, enabled: Boolean = true, fetch: suspend () -> T,
): Remote<T> {
    var state by remember(identity) { mutableStateOf(Remote<T>(loading = enabled)) }
    val latest by rememberUpdatedState(fetch)
    LaunchedEffect(identity, revision, enabled) {
        if (!enabled) {
            state = Remote()
            return@LaunchedEffect
        }
        state = state.copy(loading = true, error = "")
        state = try {
            Remote(latest())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            state.copy(loading = false, error = e.explain())
        }
    }
    return state
}

@Composable
internal fun LoadStatus(state: Remote<*>, retry: () -> Unit) {
    if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (state.error.isNotBlank()) {
        Column {
            Notice(state.error + if (state.data == null) "" else "，保留上次读取的内容", warn = true)
            TextButton(onClick = retry) { Text("重新读取") }
        }
    }
}

@Composable
internal fun TimingLines(value: Timing?) {
    if (value == null) return
    value.perSecond?.let { DataLine("平均输出速度", "${rate(it)} tok/s") }
    value.perMinute?.let { DataLine("Token 消耗速度", "${rate(it)} tok/min") }
    Caption("仅统计有计时的请求，耗时可能包含等待和工具执行。")
}

@Composable
internal fun PartsChart(parts: TokenParts) {
    val slices = listOf(
        Triple("普通输入", parts.input, brandColor("codex")),
        Triple("缓存读取", parts.read, brandColor("deepseek")),
        Triple("缓存写入", parts.write, brandColor("claude")),
        Triple("输出 Token", parts.output, brandColor("cursor")),
        Triple("未分类", parts.unknown?.takeIf { it > 0 }, colors.outline),
    ).filter { it.second != null }
    if (slices.any { (it.second ?: 0) > 0 }) {
        Row(Modifier.padding(vertical = 10.dp).fillMaxWidth().height(10.dp).clip(CircleShape)) {
            slices.forEach { (_, n, color) ->
                if (n != null && n > 0) Box(Modifier.weight(n.toFloat()).fillMaxHeight().background(color))
            }
        }
    }
    slices.forEach { (name, value, color) ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(color, CircleShape))
            Spacer(Modifier.width(8.dp))
            DataLine(name, grouped(requireNotNull(value)))
        }
    }
    parts.reasoning?.takeIf { it > 0 }?.let { DataLine("其中推理 Token", grouped(it)) }
    parts.hitPercent?.let { DataLine("缓存命中率", percent(it)) }
    if ((parts.unknown ?: 0) > 0) Caption("部分记录缺少用量拆分，命中率仅按已分类的输入计算。")
}

@Composable
internal fun UsageCard(usage: Usage, active: Long? = null, calls: Long? = null) {
    CardBody {
        StatPair("Token 用量" to compact(usage.tokens), "估算费用" to cost(usage.cost, usage.unpriced, true))
        Spacer(Modifier.height(8.dp))
        DataLine("合计 Token", grouped(usage.tokens))
        usage.models.referenceSubtotal()?.let {
            DataLine("DeepSeek 参考（未计入合计）", it.range)
        }
        if (usage.unpriced > 0) DataLine("未定价 Token", grouped(usage.unpriced))
        active?.let { DataLine("活跃时间", durationText(it)) }
        calls?.let { DataLine("计费调用", grouped(it)) }
        usage.parts?.let { PartsChart(it) }
        TimingLines(usage.timing)
    }
}

@Composable
internal fun RowDetails(row: Breakdown) {
    DataLine("Token 用量", grouped(row.tokens))
    row.cost?.let { DataLine("估算费用", cost(it, row.unpriced)) }
    row.reference?.let {
        DataLine("参考估价", it.range)
        if (it.tokens != row.tokens) DataLine("参考价覆盖 Token", grouped(it.tokens))
        Caption(it.explanation)
    }
    if (row.unpriced > 0) DataLine("未定价 Token", grouped(row.unpriced))
    row.messages?.let { DataLine("计费调用", grouped(it)) }
    row.parts?.let { PartsChart(it) }
    TimingLines(row.timing)
}
