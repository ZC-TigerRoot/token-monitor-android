package io.github.tokenmonitor.mobile.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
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

@Composable
private fun meterTint(read: Reading, item: Window, now: Long): Color = when {
    item.elapsed(now) || read.cached -> colors.outline
    (item.percentLeft ?: 100.0) <= 20 -> colors.error
    else -> brandColor(read.account.provider)
}

@Composable
internal fun BriefQuota(read: Reading, item: Window?, now: Long) {
    val account = read.account
    Row(Modifier.fillMaxWidth().padding(horizontal = 17.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) {
        Logo(account.provider, 39.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Text(account.title, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    val caption = account.label.ifBlank { account.plan }
                    if (caption.isNotBlank()) {
                        Text(caption, fontSize = 11.sp, color = colors.onSurfaceVariant, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 74.dp).padding(start = 6.dp))
                    }
                }
                Spacer(Modifier.width(6.dp))
                val value = when {
                    item != null && item.elapsed(now) -> "待刷新"
                    item != null -> item.headline(true)
                    account.spend?.today != null -> amount(account.spend.today, account.spend.currency)
                    else -> "—"
                }
                Text(value, fontFamily = digits, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1,
                    color = if (item != null && (item.percentLeft ?: 100.0) <= 20) colors.error else colors.onSurface)
            }
            val ratio = item?.meterValue
            if (ratio != null && item.meter && !item.elapsed(now)) {
                Spacer(Modifier.height(6.dp))
                Meter(ratio, meterTint(read, item, now), 5.dp)
            }
            val summary = when {
                read.connection.error.isNotBlank() -> "刷新失败 · 显示缓存"
                account.problem().isNotBlank() -> account.problem()
                item == null -> if (account.spend?.today != null) "今日消费" else "点按查看详情"
                else -> listOf(item.caption(), item.resetDescription(now)).filter { it.isNotBlank() }.joinToString(" · ")
            }
            Row(Modifier.fillMaxWidth().padding(top = 5.dp)) {
                Text(summary, color = if (read.cached) colors.error else colors.onSurfaceVariant, fontSize = 11.sp,
                    lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                val source = if (read.fromHub) "同步" else "直查"
                val match = account.match?.takeUnless { it.kind == MatchKind.UNKNOWN }
                Text(if (match == null) source else "$source · ${match.label}", fontSize = 11.sp, lineHeight = 16.sp,
                    color = if (match == null) colors.onSurfaceVariant else colors.primary)
            }
        }
        QuotaLogButton(read, now, compact = true)
    }
}

@Composable
internal fun Quotas(data: Saved, now: Long, demo: Boolean, pin: (Pin?) -> Unit,
                    add: () -> Unit, settings: () -> Unit, widgets: () -> Unit) {
    var filter by rememberSaveable { mutableIntStateOf(0) }
    val readings = data.readings
    val entries = readings.filter { when (filter) { 1 -> it.fromHub; 2 -> !it.fromHub; else -> true } }
    LazyVerticalGrid(columns = GridCells.Adaptive(320.dp), modifier = Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Segments(listOf("全部", "Hub 同步", "手机直查"), filter, Modifier.fillMaxWidth()) { filter = it }
        }
        if (entries.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                val fromHub = filter == 1
                Empty(if (fromHub) R.drawable.ic_cloud else R.drawable.ic_wallet, "暂无账户额度",
                    if (fromHub) "请先连接 Hub，并在电脑端启用账户的额度检测和同步。" else "添加账户，即可通过原项目使用的接口直接查询额度。",
                    if (demo) null else if (fromHub) "查看设置" else "添加直查账户", if (fromHub) settings else add)
            }
        } else {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(Modifier.fillMaxWidth().clip(panel).clickable(onClick = widgets).padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    val unit = if (filter == 0 && entries.any { it.account.match != null }) "项额度" else "个账户"
                    Text("共 ${entries.size} $unit", fontSize = 13.sp, color = colors.onSurfaceVariant, modifier = Modifier.weight(1f))
                    Glyph(R.drawable.ic_grid, size = 15.dp, tint = colors.primary)
                    Text(" 桌面小组件", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = colors.primary)
                    Glyph(R.drawable.ic_arrow, size = 14.dp, tint = colors.primary)
                }
            }
        }
        if (entries.any { !it.account.identified }) item(span = { GridItemSpan(maxLineSpan) }) {
            Notice("缺少稳定标识的账户仅显示当前额度，无法与手机直查比对、固定或保留每日记录。")
        }
        items(entries) { entry ->
            AccountCard(entry, now, data.pin, if (demo) null else pin)
        }
        if (entries.isNotEmpty() && !demo) {
            item(span = { GridItemSpan(maxLineSpan) }) { Secondary("添加直查账户", icon = R.drawable.ic_plus, onClick = add) }
        }
    }
}

@Composable
private fun AccountCard(read: Reading, now: Long, selected: Pin?, onPin: ((Pin?) -> Unit)?) {
    val account = read.account
    CardBody {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Logo(account.provider, 42.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(account.title, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val subtitle = listOf(account.label, account.plan).filter(String::isNotBlank).distinct().joinToString(" · ")
                if (subtitle.isNotBlank())
                    Text(subtitle, color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        fontSize = 12.sp, lineHeight = 17.sp)
            }
            Pill(if (read.fromHub) "Hub 同步" else "手机直查")
        }
        account.match?.let { match ->
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (match.kind == MatchKind.UNKNOWN) {
                    Caption("无法确认与 Hub 是否为同一账户")
                } else {
                    val source = if (read.fromHub) "手机直查" else "Hub 同步"
                    val name = when {
                        match.peerCount > 1 -> "（${match.peerCount} 项）"
                        match.peer.isBlank() -> ""
                        else -> "「${match.peer}」"
                    }
                    Glyph(R.drawable.ic_check, size = 15.dp, tint = colors.primary)
                    Spacer(Modifier.width(5.dp))
                    Text("${match.label} · $source$name", color = colors.primary, fontSize = 12.sp,
                        lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        val problem = read.connection.error.ifBlank { account.problem() }
        if (problem.isNotBlank()) {
            Spacer(Modifier.height(12.dp))
            Notice(problem + if (account.hasReading && read.cached) "，以下为上次记录" else "", warn = true)
        }
        for (window in account.windows) {
            val target = Pin(account.id, window.name)
            QuotaRow(read, window, now, target == selected, if (onPin == null || !account.canPin(window)) null else {
                { onPin(if (target == selected) null else target) }
            })
        }
        account.spend?.let { spend ->
            Spacer(Modifier.height(14.dp))
            Column(Modifier.fillMaxWidth().clip(panel).background(colors.background).padding(horizontal = 14.dp, vertical = 9.dp)) {
                listOf("今日消费" to spend.today, "近 7 天消费" to spend.week,
                    "本月消费" to spend.month, "累计消费" to spend.lifetime).forEach { (name, value) ->
                    if (value != null) DataLine(name, amount(value, spend.currency))
                }
            }
        }
        account.info?.let { AccountDetails(account, it, now) }
        if (!account.hasReading && problem.isBlank()) Text("该账户没有返回可显示的额度",
            fontSize = 13.sp, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 14.dp))
        val note = read.connection.snapshot?.notice.orEmpty()
        if (note.isNotBlank()) Text(note, fontSize = 12.sp, lineHeight = 18.sp,
            color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp))
        val time = account.updated ?: read.connection.snapshot?.fetchedAt
        Row(Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 36.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (time != null) {
                Glyph(R.drawable.ic_clock, size = 13.dp)
                Text(" ${time.clock(now, true)} " + if (account.updated == null) "读取" else "更新",
                    fontSize = 11.sp, color = colors.onSurfaceVariant, modifier = Modifier.weight(1f))
            } else Spacer(Modifier.weight(1f))
            QuotaLogButton(read, now)
        }
    }
}

@Composable
private fun QuotaRow(read: Reading, item: Window, now: Long, pinned: Boolean, onPin: (() -> Unit)?) {
    val expired = item.elapsed(now)
    val tone = meterTint(read, item, now)
    val title = when {
        item.metric == Metric.SPEND -> "已用"
        item.metric == Metric.CREDITS || item.unlimited -> ""
        item.percentLeft != null || item.remaining != null -> "剩余"
        else -> ""
    }
    Spacer(Modifier.height(11.dp))
    Row(Modifier.fillMaxWidth().heightIn(min = 39.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(item.name, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f), maxLines = 2,
            overflow = TextOverflow.Ellipsis)
        if (title.isNotBlank() && !expired)
            Text("$title ", fontSize = 12.sp, color = colors.onSurfaceVariant)
        Text(if (expired) "—" else item.headline(), fontSize = 18.sp, fontWeight = FontWeight.Bold, fontFamily = digits,
            color = if (!expired && (item.percentLeft ?: 100.0) <= 20) colors.error else colors.onSurface)
        if (onPin != null) {
            Box(Modifier.padding(start = 7.dp).size(32.dp)
                .background(if (pinned) colors.primaryContainer else colors.surface, CircleShape)
                .clip(CircleShape).clickable(onClick = onPin), contentAlignment = Alignment.Center) {
                Glyph(R.drawable.ic_pin, if (pinned) "取消固定" else "固定到桌面小组件", 16.dp,
                    tint = if (pinned) colors.primary else colors.outline)
            }
        }
    }
    val ratio = item.meterValue
    if (!expired && ratio != null && item.meter) {
        Meter(ratio, tone, 7.dp)
    }
    val detail = buildList {
        if (expired) {
            add(item.resetDescription(now) + " · 上次记录 " + item.headline())
        } else if (item.resetsAt != null) {
            add(item.resetDescription(now) + "（" + item.resetsAt.clock(now, true) + "）")
        }
        if (!item.unlimited && !expired) {
            if (item.limit != null && item.limit > 0) {
                val cap = amount(item.limit, item.currency)
                if (item.metric == Metric.QUOTA && item.remaining != null) add("剩余 ${amount(item.remaining, item.currency)} / $cap")
                else add("总额 $cap")
            }
            if (item.detail.isNotBlank()) add(item.detail)
        }
    }
    if (detail.isNotEmpty()) Text(detail.joinToString(" · "), fontSize = 12.sp, lineHeight = 18.sp,
        color = if (expired) colors.error else colors.onSurfaceVariant, modifier = Modifier.padding(top = 7.dp))
}
