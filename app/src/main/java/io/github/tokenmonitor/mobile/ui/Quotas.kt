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
    read.low(item) -> colors.error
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
                    color = if (item != null && read.low(item)) colors.error else colors.onSurface)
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Quotas(data: Saved, now: Long, demo: Boolean, pin: (Pin?) -> Unit,
                    add: () -> Unit, settings: () -> Unit, widgets: () -> Unit, update: ChangeOptions? = null,
                    directActions: @Composable (Source) -> Unit = {}) {
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var panelOpen by rememberSaveable { mutableStateOf(false) }
    var sorting by remember { mutableStateOf(false) }
    var local by remember(data.options) { mutableStateOf(data.options) }
    val display = if (update == null) data.copy(options = local) else data
    val options = display.options
    fun change(transform: (MonitorOptions) -> MonitorOptions) {
        if (update == null) local = transform(local) else update(transform)
    }
    val readings = display.readings
    val entries = readings.filter { when (filter) { 1 -> it.fromHub; 2 -> !it.fromHub; else -> true } }
    val groups = display.accountGroups(now, entries, filter == 0 && options.mergeAccounts)
    val missing = data.connections.filter { filter != 1 && !it.source.service.isHub && it.snapshot?.accounts.isNullOrEmpty() }
    val canManage = !demo && !data.options.privacy
    if (sorting) DetailSheet("额度显示", { sorting = false }) {
        QuotaDisplaySettings(display, now, ::change)
        Caption("预测使用最近 6 小时内、至少 10 分钟的 3 个有效样本。出现重置、充值或断档时会重新采样。")
    }
    LazyVerticalGrid(columns = GridCells.Adaptive(320.dp), modifier = Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Segments(listOf("全部", "Hub 同步", "手机直查"), filter, Modifier.fillMaxWidth()) { filter = it }
        }
        if (!demo && data.options.privacy && (missing.isNotEmpty() || entries.any { !it.fromHub })) {
            item(span = { GridItemSpan(maxLineSpan) }) { AccountPrivacyNotice() }
        }
        item(key = "quota-actions", span = { GridItemSpan(maxLineSpan) }) {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                if (entries.isNotEmpty()) {
                    TextButton(onClick = { panelOpen = !panelOpen }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                        Text(if (panelOpen) "返回详情" else "可用性 · ${groups.size}", fontSize = 13.sp)
                    }
                }
                ResetForecastButton(now, demo)
                if (entries.isNotEmpty()) {
                    TextButton(onClick = { sorting = true }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                        Glyph(R.drawable.ic_tune, size = 15.dp, tint = colors.primary)
                        Text(if (options.order == QuotaOrder.DEFAULT) " 排序" else " ${options.order.label}", fontSize = 13.sp)
                    }
                    TextButton(onClick = widgets, contentPadding = PaddingValues(horizontal = 4.dp)) {
                        Text("桌面小组件", fontSize = 13.sp)
                    }
                }
            }
        }
        if (entries.isEmpty() && missing.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                val fromHub = filter == 1
                Empty(if (fromHub) R.drawable.ic_cloud else R.drawable.ic_wallet, "暂无账户额度",
                    if (fromHub) "请先连接 Hub，并在电脑端启用账户的额度检测和同步。" else "添加账户，即可通过原项目使用的接口直接查询额度。",
                    if (demo) null else if (fromHub) "查看设置" else "添加直查账户", if (fromHub) settings else add)
            }
        }
        if (entries.any { !it.account.identified }) item(span = { GridItemSpan(maxLineSpan) }) {
            Notice("缺少稳定标识的账户仅显示当前额度，无法与手机直查比对、固定或保留每日记录。")
        }
        if (panelOpen && groups.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                AvailabilityPanel(groups, now)
            }
        } else items(groups) { group ->
            AccountCard(group, now, data.pin, if (demo) null else pin, if (canManage) directActions else null)
        }
        items(missing) { connection ->
            CardBody {
                Text(connection.source.title, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Caption(connection.error.ifBlank { "暂无额度数据" })
                if (canManage) directActions(connection.source)
            }
        }
        if ((entries.isNotEmpty() || missing.isNotEmpty()) && !demo) {
            item(span = { GridItemSpan(maxLineSpan) }) { Secondary("添加直查账户", icon = R.drawable.ic_plus, onClick = add) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun QuotaDisplaySettings(data: Saved, now: Long, update: ChangeOptions) {
    val options = data.options
    CardBody {
        Caption("额度列表排序")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuotaOrder.entries.forEach { mode ->
                FilterChip(selected = mode == options.order, label = { Text(mode.label) }, onClick = {
                    update { current ->
                        if (mode == QuotaOrder.CUSTOM && current.customOrder.isEmpty()) {
                            val ids = data.accountGroups(now).flatMap { it.orderIds }
                            current.copy(order = mode, customOrder = ids)
                        } else current.copy(order = mode)
                    }
                })
            }
        }
        if (options.order == QuotaOrder.CUSTOM) {
            CustomQuotaOrder(data.accountGroups(now), update)
            HorizontalDivider(Modifier.padding(vertical = 8.dp), color = colors.outlineVariant)
        }
        Toggle("合并同一账户", options.mergeAccounts, "仅在全部来源中合并。相同密钥或共享额度池仍分开显示。") { value ->
            update { it.copy(mergeAccounts = value) }
        }
        Toggle("桌面优先显示紧张额度", options.attentionWidget, "只影响自动选择，不会替换已固定窗口。") { value ->
            update { it.copy(attentionWidget = value) }
        }
    }
}

@Composable
private fun AccountCard(group: AccountGroup, now: Long, selected: Pin?, onPin: ((Pin?) -> Unit)?,
                        directActions: (@Composable (Source) -> Unit)?) {
    var source by remember(group.readings.map { it.account.id }) { mutableStateOf<String?>(null) }
    val read = group.readings.find { it.account.id == source } ?: group.primary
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
        if (group.merged) {
            val labels = group.readings.map { row -> (if (row.fromHub) "同步" else "直查") +
                row.account.label.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty() }
            Choices(listOf("自动") + labels, 1 + group.readings.indexOfFirst { it.account.id == source }) { i ->
                source = group.readings.getOrNull(i - 1)?.account?.id
            }
            Caption("同一账户 · 自动选取最新有效来源。切换来源可查看各自历史和固定项。")
        } else account.match?.let { match ->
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
        val windows = if (source == null) group.choices else account.windows.map { Choice(read, it) }
        var owner = read
        for ((reading, window) in windows) {
            if (reading !== owner) {
                owner = reading
                Caption(if (reading.fromHub) "Hub 补充窗口" else "直查补充窗口", Modifier.padding(top = 12.dp))
            }
            val target = Pin(reading.account.id, window.name)
            QuotaRow(reading, window, now, target == selected, if (onPin == null || !reading.account.canPin(window)) null else {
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
        val note = read.connection.snapshot?.notice.orEmpty()
        if (!account.hasReading && problem.isBlank() && note.isBlank()) Text("该账户没有返回可显示的额度",
            fontSize = 13.sp, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 14.dp))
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
        if (!read.fromHub) directActions?.invoke(read.connection.source)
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
            color = if (!expired && read.low(item)) colors.error else colors.onSurface)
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
    read.forecast(item, now)?.let { forecast ->
        val gap = forecast.shortfall
        val text = when {
            gap == null -> "预计约 ${durationText(forecast.runsOut - now)} 后耗尽"
            gap > 0 -> "预计 ${forecast.runsOut.clock(now)} 耗尽，比重置早 ${durationText(gap)}"
            else -> "按此速度可用至重置"
        }
        Caption("近 ${durationText(forecast.span)} · ${forecast.speed}\n$text", Modifier.padding(top = 6.dp),
            if (gap != null && gap > 0) colors.error else colors.primary)
    }
}

@Composable
private fun AvailabilityPanel(groups: List<AccountGroup>, now: Long) {
    val best = groups.filter { it.status == Availability.GOOD && it.limit?.percentLeft != null }
        .groupBy { it.primary.account.provider }.mapValues { (_, rows) -> rows.maxBy { it.limit!!.percentLeft!! } }
    CardBody {
        Text("账户可用性", fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Caption("按各窗口中最低的剩余比例判断。同服务有多组可用额度时，优先推荐余量较高的账户。")
        groups.forEach { group ->
            val read = group.primary
            val account = read.account
            val recommended = best[account.provider] === group && groups.count { it.primary.account.provider == account.provider } > 1
            HorizontalDivider(Modifier.padding(vertical = 12.dp), color = colors.outlineVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Logo(account.provider, 32.dp)
                Column(Modifier.weight(1f).padding(horizontal = 9.dp)) {
                    Text(listOf(account.title, account.label).filter { it.isNotBlank() }.joinToString(" · "),
                        fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Caption(if (group.merged) "已合并" else if (read.fromHub) "Hub 同步" else "手机直查")
                }
                if (group.status == Availability.GOOD) Pill(if (recommended) "推荐使用" else "可用")
                else Pill(group.status.label, colors.onErrorContainer, colors.errorContainer)
            }
            val windows = group.choices.map { it.window }.filter { it.metric != Metric.SPEND }
            if (windows.isNotEmpty()) Caption(windows.joinToString("    ") {
                "${it.name}  " + if (it.elapsed(now)) "待刷新" else it.headline(true)
            }, Modifier.padding(top = 7.dp), colors.onSurface)
            if (read.cached) Caption("上次记录 · ${read.observationTime.clock(now)}", tint = colors.error)
            else group.limit?.takeIf { it.resetsAt != null }?.let { Caption("${it.name} · ${it.resetDescription(now)}") }
        }
    }
}
