package io.github.tokenmonitor.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.tokenmonitor.mobile.R
import io.github.tokenmonitor.mobile.model.*

internal fun Saved.taskMessage(): String = when {
    server == null -> "连接 Hub 后可查看实时任务"
    server?.source?.publicStats == true -> "公开统计不含任务，请使用密钥连接"
    !server?.error.isNullOrEmpty() -> "Hub 未更新，已隐藏上次的任务"
    hub?.devices?.let { it.isNotEmpty() && it.all { device -> device.stale } } == true -> "设备已停止上报"
    (hub?.omittedSessions ?: 0) > 0 -> "Hub 未同步全部会话，暂未发现活跃任务"
    hub?.tasks == null -> "Hub 暂未提供会话明细"
    else -> "当前没有活跃任务"
}

@Composable
internal fun TaskPanel(data: Saved, now: Long, openSessions: () -> Unit) {
    val tasks = data.visibleTasks(now)
    var expanded by remember { mutableStateOf(false) }
    val running = tasks.count { it.status == TaskStatus.RUNNING }
    val waiting = tasks.count { it.status == TaskStatus.WAITING }
    CardBody(padding = 15.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("实时任务", fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (tasks.isNotEmpty()) {
                if (running > 0) Pill("$running 运行中")
                if (waiting > 0) {
                    Spacer(Modifier.width(6.dp))
                    Pill("$waiting 等待", colors.onErrorContainer, colors.errorContainer)
                }
            } else Glyph(R.drawable.ic_clock, size = 16.dp)
        }
        if (tasks.isEmpty()) Text(data.taskMessage(), fontSize = 13.sp, color = colors.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp))
        tasks.take(if (expanded) tasks.size else 3).forEachIndexed { i, task ->
            if (i > 0) HorizontalDivider(color = colors.outlineVariant)
            TaskLine(task, now = now, prefs = data.hub?.preferences)
        }
        if (tasks.size > 3) TextButton(onClick = { expanded = !expanded }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text(if (expanded) "收起任务" else "查看全部 ${tasks.size} 个会话")
        }
        if (tasks.any { it.status == TaskStatus.RECENT }) {
            Text("最近活跃仅表示有用量记录，未确认正在运行。", fontSize = 11.sp, lineHeight = 16.sp, color = colors.onSurfaceVariant)
        }
        if (tasks.isNotEmpty() && (data.hub?.omittedSessions ?: 0) > 0) {
            Text("Hub 省略了 ${data.hub?.omittedSessions} 条会话，列表可能不完整。", fontSize = 11.sp, lineHeight = 16.sp, color = colors.onSurfaceVariant)
        }
        if (data.server?.source?.publicStats == false) {
            Row(Modifier.fillMaxWidth().clip(panel).clickable(onClick = openSessions).padding(top = 8.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                Text("会话记录", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = colors.primary)
                Glyph(R.drawable.ic_arrow, tint = colors.primary, size = 15.dp)
            }
        }
    }
}

@Composable
internal fun TaskLine(task: LiveTask, dense: Boolean = false, now: Long, prefs: HubPreferences? = null) {
    val session = task.session
    var expanded by remember(session?.key, task.client, task.device) { mutableStateOf(false) }
    val tint = when (task.status) {
        TaskStatus.RUNNING -> colors.primary
        TaskStatus.WAITING -> colors.error
        TaskStatus.RECENT -> colors.onSurfaceVariant
    }
    val tool = displayName(task.client)
    val detail = listOf(if (tool != task.title) tool else "", task.model, session?.effort.orEmpty(), task.device)
        .filter { it.isNotBlank() }.joinToString(" · ")
    Row(Modifier.fillMaxWidth().clip(panel).clickable(onClickLabel = "查看任务详情") { expanded = !expanded }
        .padding(vertical = if (dense) 6.dp else 11.dp), verticalAlignment = Alignment.CenterVertically) {
        Logo(task.client, if (dense) 30.dp else 36.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(task.title, fontSize = if (dense) 13.sp else 15.sp, lineHeight = if (dense) 17.sp else 20.sp,
                fontWeight = FontWeight.SemiBold, maxLines = if (expanded && session == null) 5 else 1, overflow = TextOverflow.Ellipsis)
            if (detail.isNotBlank()) Text(detail, fontSize = if (dense) 11.sp else 12.sp, lineHeight = 17.sp,
                color = colors.onSurfaceVariant, maxLines = if (expanded && session == null) 5 else 1, overflow = TextOverflow.Ellipsis)
            if (session != null) {
                val stats = listOfNotNull(session.contextPercent?.let { "上下文 ${percent(it)}" },
                    session.timing?.perSecond?.let { "${rate(it)} tok/s" })
                if (stats.isNotEmpty()) {
                    Text(stats.joinToString(" · "), fontSize = if (dense) 10.sp else 11.sp, lineHeight = 16.sp,
                        color = colors.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    session.contextPercent?.let { Meter(it, if (it >= 90) colors.error else colors.primary, 3.dp) }
                }
            }
        }
        Spacer(Modifier.width(7.dp))
        Column(horizontalAlignment = Alignment.End) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(6.dp).background(tint, CircleShape))
                Text(task.status.label, fontSize = if (dense) 11.sp else 12.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium,
                    color = tint, modifier = Modifier.padding(start = 4.dp))
            }
            task.tokens?.let {
                Text(compact(it) + " Token", fontFamily = digits, fontSize = if (dense) 10.sp else 11.sp,
                    lineHeight = 16.sp, color = colors.onSurfaceVariant)
            }
        }
    }
    if (expanded && session != null) SessionSheet(session, now, task.status.label, prefs) { expanded = false }
}

@Composable
internal fun SessionSheet(row: SessionRecord, now: Long, status: String?, prefs: HubPreferences?, close: () -> Unit) {
    val models = remember(row, prefs) { prefs?.let { DeepSeekPricing(it).sessionModels(row) } ?: row.models }
    DetailSheet("会话详情", close) {
        CardBody {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Logo(row.client)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(row.title, fontWeight = FontWeight.Bold, fontSize = 17.sp, lineHeight = 23.sp)
                    Caption(listOf(displayName(row.client), row.device, status.orEmpty()).filter { it.isNotBlank() }.joinToString(" · "))
                }
            }
            Spacer(Modifier.height(10.dp))
            if (row.project.isNotBlank() && row.title != row.project) DataLine("项目", row.project)
            if (row.model.isNotBlank()) DataLine("最近模型", row.model)
            if (row.effort.isNotBlank()) DataLine("推理强度", row.effort)
            if (row.review) DataLine("类型", "后台审阅")
            row.started?.let { DataLine("开始时间", it.clock(now, true)) }
            row.lastUsed?.let {
                val age = now - it
                DataLine("最后活跃", if (age in 0..59_999) "${age / 1000} 秒前" else it.clock(now, true))
            }
            row.messages?.let { DataLine("计费调用", grouped(it)) }
        }
        row.contextPercent?.let { pct ->
            CardBody {
                DataLine("上下文占用", percent(pct))
                Meter(pct, if (pct >= 90) colors.error else colors.primary, 9.dp)
                val capacity = requireNotNull(row.capacity)
                val used = requireNotNull(row.context)
                DataLine("已用 / 上限", "${compact(used)} / ${compact(capacity)}")
                DataLine("剩余空间", "${compact((capacity - used).coerceAtLeast(0))} · ${percent((100 - pct).coerceAtLeast(0.0))}")
                Caption("按最近一次上报计算，部分工具的上下文上限为估算值。")
            }
        }
        CardBody {
            row.tokens?.let { DataLine("Token 用量", grouped(it)) }
            row.cost?.let { DataLine("估算费用", cost(it, row.unpriced)) }
            if (row.unpriced > 0) DataLine("未定价 Token", grouped(row.unpriced))
            row.parts?.let { PartsChart(it) }
            row.cacheRemaining(now)?.let { DataLine("预计缓存剩余", durationText(it)) }
            TimingLines(row.timing)
            if (row.tokens == null && row.parts == null && row.cost == null && row.timing == null)
                Caption("该会话未上报用量明细")
        }
        if (models.isNotEmpty()) {
            Section("模型用量")
            models.forEach { model -> CardBody {
                Text(model.name, fontWeight = FontWeight.SemiBold)
                RowDetails(model)
            } }
        }
        if (row.providers.isNotEmpty()) CardBody {
            row.providers.forEach { DataLine(displayName(it.name), grouped(it.tokens) + " Token") }
        }
    }
}
