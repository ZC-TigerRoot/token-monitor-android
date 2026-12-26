package io.github.tokenmonitor.mobile.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.tokenmonitor.mobile.BuildConfig
import io.github.tokenmonitor.mobile.R
import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.widget.WidgetData
import io.github.tokenmonitor.mobile.widget.Widgets
import io.github.tokenmonitor.mobile.widget.WidgetSlot
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private enum class Frequency(val title: String) {
    HUB("Hub 前台刷新"), DIRECT("直查前台刷新"), BACKGROUND("后台刷新")
}

@Composable
internal fun Settings(
    data: Saved, now: Long, demo: Boolean, busy: Set<String>, hub: () -> Unit,
    edit: (Source) -> Unit, add: () -> Unit, refresh: (String?) -> Unit,
    schedule: (Int) -> Unit, foreground: (Boolean, Int) -> Unit, monitor: () -> Unit,
    widgets: () -> Unit, exit: () -> Unit,
) {
    var frequency by remember { mutableStateOf<Frequency?>(null) }
    val intervals = linkedMapOf(0 to "仅手动与打开时", 15 to "15 分钟", 30 to "30 分钟", 60 to "1 小时", 180 to "3 小时")
    val context = LocalContext.current
    var license by remember { mutableStateOf(false) }
    AdaptivePanels(first = {
        if (demo) Notice("正在查看离线示例。退出演示后即可添加自己的服务器和账户。")
        Section("同步服务器")
        val server = data.server
        if (server == null) {
            CardBody {
                Text("连接 Hub 后，可查看每日用量、费用、设备和已同步的账户额度。",
                    fontSize = 14.sp, lineHeight = 21.sp, color = colors.onSurfaceVariant)
                Spacer(Modifier.height(14.dp))
                Primary("连接同步服务器", icon = R.drawable.ic_cloud, onClick = hub)
            }
        } else SourceItem(server, now, demo, busy, refresh, edit)
        Section("手机直查")
        val direct = data.connections.filterNot { it.source.service.isHub }
        direct.forEach { SourceItem(it, now, demo, busy, refresh, edit) }
        if (!demo) Secondary("添加直查账户", icon = R.drawable.ic_plus, onClick = add)
    }, second = {
        Section("刷新与桌面")
        CardBody(padding = 4.dp) {
            SettingRow(R.drawable.ic_screen, "显示器模式", "全屏常亮", onClick = monitor)
            HorizontalDivider(Modifier.padding(horizontal = 14.dp), color = colors.outlineVariant)
            for (kind in Frequency.entries) {
                val detail = when (kind) {
                    Frequency.HUB -> intervalText(data.hubCadence)
                    Frequency.DIRECT -> intervalText(data.directSeconds)
                    Frequency.BACKGROUND -> intervals[data.intervalMinutes].orEmpty()
                }
                SettingRow(if (kind == Frequency.BACKGROUND) R.drawable.ic_clock else R.drawable.ic_refresh,
                    kind.title, detail, enabled = !demo) { frequency = kind }
                HorizontalDivider(Modifier.padding(horizontal = 14.dp), color = colors.outlineVariant)
            }
            SettingRow(R.drawable.ic_grid, "桌面小组件", "2×2 · 4×2", onClick = widgets)
        }
        Text("显示器模式使用前台设置。私有 Hub 推送断开后，每 5 秒查询一次。高频刷新会增加耗电和流量。后台最快 15 分钟，受系统省电策略影响。",
            fontSize = 12.sp, lineHeight = 19.sp, color = colors.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
        Section("关于")
        CardBody {
            Text("Token Monitor  ${BuildConfig.VERSION_NAME}", fontFamily = digits, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(if (BuildConfig.FLAVOR == "xiaomi") "独立安卓客户端 · 小米组件测试版" else "独立安卓客户端 · 通用版",
                fontSize = 12.sp, color = colors.onSurfaceVariant)
            Text("本机加密保存凭据和统计摘要。额度直查仅访问你配置的服务，应用不上传数据到 Hub。",
                fontSize = 13.sp, lineHeight = 20.sp, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp))
            TextButton(onClick = { license = true }, contentPadding = PaddingValues(horizontal = 0.dp)) { Text("开源说明") }
        }
        if (demo) Primary("退出演示并连接", onClick = exit)
    })
    frequency?.let { kind ->
        val choices = when (kind) {
            Frequency.HUB -> hubIntervals.filterNot { it == HUB_PUSH && data.server?.source?.publicStats == true }.associateWith(::intervalText)
            Frequency.DIRECT -> directIntervals.associateWith(::intervalText)
            Frequency.BACKGROUND -> intervals
        }
        val selected = when (kind) {
            Frequency.HUB -> data.hubCadence
            Frequency.DIRECT -> data.directSeconds
            Frequency.BACKGROUND -> data.intervalMinutes
        }
        AlertDialog(onDismissRequest = { frequency = null }, title = { Text(kind.title) },
            containerColor = colors.surface, text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    choices.forEach { (value, label) ->
                        Row(Modifier.fillMaxWidth().clip(panel).clickable {
                            frequency = null
                            if (kind == Frequency.BACKGROUND) schedule(value) else foreground(kind == Frequency.HUB, value)
                        }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(value == selected, onClick = null, modifier = Modifier.padding(horizontal = 12.dp))
                            Text(label)
                        }
                    }
                }
            }, confirmButton = { TextButton(onClick = { frequency = null }) { Text("关闭") } })
    }
    if (license) {
        val notice = remember {
            listOf("NOTICE.txt", "TokenMonitor-MIT.txt", "CodingPass-MIT.txt", "Manrope-OFL.txt", "Apache-2.0.txt").joinToString("\n\n") {
                context.assets.open("licenses/$it").bufferedReader().use { reader -> reader.readText() }
            }
        }
        AlertDialog(onDismissRequest = { license = false }, containerColor = colors.surface,
            title = { Text("开源说明") }, text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("接口适配与部分工具图标来自 Javis603/token-monitor，本应用为独立开发的配套客户端。\n\n$notice",
                        fontSize = 12.sp, lineHeight = 19.sp)
                }
            }, confirmButton = { TextButton(onClick = { license = false }) { Text("关闭") } })
    }
}

@Composable
private fun SourceItem(connection: Connection, now: Long, demo: Boolean, busy: Set<String>,
                       refresh: (String?) -> Unit, edit: (Source) -> Unit) {
    val source = connection.source
    val desc = listOfNotNull(
        source.url.toHttpUrlOrNull()?.host,
        when {
            source.publicStats -> "公开统计"
            source.codexOAuth -> "ChatGPT OAuth"
            source.service.hasRegion -> if (source.international) "国际站" else "国内站"
            source.name.isNotBlank() && !source.service.isHub -> source.service.title
            else -> null
        },
    )
    CardBody(modifier = Modifier.clip(shape).clickable(enabled = !demo) { edit(source) }, padding = 15.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Logo(source.service.provider, 39.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(source.title, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (desc.isNotEmpty()) Text(desc.joinToString(" · "), fontSize = 12.sp, lineHeight = 17.sp,
                    color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (source.id in busy) "正在刷新…" else connection.snapshot?.let {
                    (if (connection.error.isBlank()) "更新于 " else "缓存于 ") + it.fetchedAt.clock(now)
                } ?: "等待刷新", color = if (connection.error.isBlank()) colors.primary else colors.error,
                    fontSize = 12.sp, lineHeight = 17.sp)
            }
            if (!demo) {
                GlyphButton(R.drawable.ic_refresh, "刷新${source.title}", busy.isEmpty(), tint = colors.primary) { refresh(source.id) }
                Glyph(R.drawable.ic_arrow, "编辑${source.title}", 16.dp)
            }
        }
        if (connection.error.isNotBlank()) Text(connection.error, fontSize = 13.sp, lineHeight = 18.sp,
            color = colors.error, modifier = Modifier.padding(top = 10.dp))
        if (source.allowPrivateHttp) Text("此连接使用内网明文 HTTP", color = colors.error, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun SettingRow(icon: Int, title: String, detail: String, enabled: Boolean = true, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(panel).clickable(enabled = enabled, onClick = onClick)
        .padding(horizontal = 13.dp, vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        Glyph(icon, size = 20.dp, tint = colors.primary)
        Spacer(Modifier.width(12.dp))
        Text(title, fontWeight = FontWeight.Medium, fontSize = 15.sp, modifier = Modifier.weight(1f))
        Text(detail, fontSize = 13.sp, color = colors.onSurfaceVariant)
        Spacer(Modifier.width(4.dp))
        Glyph(R.drawable.ic_arrow, size = 16.dp)
    }
}

@Composable
internal fun WidgetSettings(data: Saved, now: Long, demo: Boolean, startId: Int, onBack: () -> Unit,
                            pin: (Int, Pin?) -> Unit) {
    val context = LocalContext.current
    var target by rememberSaveable(startId) { mutableIntStateOf(startId) }
    var installed by remember { mutableStateOf(emptyList<WidgetSlot>()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (!demo) installed = runCatching { Widgets.installed(context) }.getOrDefault(emptyList())
    }
    val slot = installed.firstOrNull { it.id == target }
    val activeId = slot?.id ?: 0
    val choicePin = if (slot == null) data.pin else data.widgetPins[activeId]
    val widget = WidgetData.from(data.forWidget(activeId), now)
    var fallback by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
        SubHeader("桌面小组件", onBack)
        AdaptivePanels(first = {
            Text("这里添加的是安卓原生小组件。桌面会显示用量与余额，点卡片上的服务名称可为它单独选择账户。",
                fontSize = 14.sp, color = colors.onSurfaceVariant, lineHeight = 22.sp)
            if (installed.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = slot == null, onClick = { target = 0 }, label = { Text("默认") })
                    installed.forEach { item ->
                        FilterChip(selected = slot == item, onClick = { target = item.id }, label = { Text(item.label) })
                    }
                }
            }
            if (slot?.wide != false) CardBody {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(widget.usageTitle(now), fontSize = 12.sp, color = colors.onSurfaceVariant)
                        Text(widget.tokens?.let(::compact) ?: "—", fontFamily = digits, fontSize = 27.sp, fontWeight = FontWeight.Bold)
                        Text(widget.cost.ifBlank { "请连接 Hub" }, color = colors.primary, fontSize = 13.sp)
                    }
                    VerticalDivider(Modifier.height(72.dp).padding(horizontal = 14.dp), color = colors.outlineVariant)
                    QuotaPreview(widget, now, Modifier.weight(1f))
                }
            }
            if (!demo && slot == null) Secondary("添加 4×2 用量总览", icon = R.drawable.ic_plus) { fallback = !Widgets.pin(context, true) }
            if (slot?.wide != true) Row(verticalAlignment = Alignment.CenterVertically) {
                CardBody(Modifier.weight(1f), padding = 12.dp) {
                    QuotaPreview(widget, now, Modifier.fillMaxWidth(), compact = true)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1.1f)) {
                    Text("2×2 额度与用量", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text("连接 Hub 显示今日和累计 Token，也可单独看额度。", color = colors.onSurfaceVariant, fontSize = 12.sp, lineHeight = 19.sp)
                    if (!demo && slot == null) TextButton(onClick = { fallback = !Widgets.pin(context, false) }, contentPadding = PaddingValues(0.dp)) {
                        Glyph(R.drawable.ic_plus, size = 16.dp, tint = colors.primary)
                        Text(" 添加到桌面")
                    }
                }
            }
            if (demo) Notice("这是示例。连接自己的账户后即可添加到桌面。")
            if (fallback) Notice("当前桌面未接受添加请求。请在系统桌面的「安卓小部件」中选择 Token Monitor Android。")
        }, second = {
            Section(slot?.let { "${it.label} 显示的额度" } ?: "默认显示的额度")
            if (widget.missingPin) Notice("所选额度暂不可用，请重新选择或等待下次刷新。", warn = true)
            CardBody(padding = 6.dp) {
                if (slot == null) {
                    ChoiceRow("自动选择", "优先显示可用的直查额度", choicePin == null, !demo) { pin(0, null) }
                } else {
                    ChoiceRow("跟随默认", "默认选择变更时同步更新", choicePin == null, !demo) { pin(activeId, null) }
                }
                data.choices().filter { it.entry.account.canPin(it.window) }.forEach { choice ->
                    val entry = choice.entry
                    val account = entry.account
                    val subtitle = listOf(if (entry.fromHub) "同步" else "直查", account.label, account.plan,
                        choice.window.headline(true)).filter { it.isNotBlank() }.joinToString(" · ")
                    ChoiceRow("${account.title} · ${choice.window.name}", subtitle, choicePin == choice.pin, !demo) { pin(activeId, choice.pin) }
                }
            }
            Section("澎湃 OS 添加方式")
            Text("若没有弹出添加确认，双指捏合桌面，点「添加小部件」，在「安卓小部件」或「安卓原生小部件」中找 Token Monitor Android。部分系统将入口放在列表底部或搜索页。小米专属卡片的展示另受小部件中心审核限制。",
                color = colors.onSurfaceVariant, fontSize = 13.sp, lineHeight = 21.sp)
            Text("若后台更新延迟，可在系统设置中允许本应用后台运行。点按卡片打开应用，点刷新图标可请求更新。",
                color = colors.onSurfaceVariant, fontSize = 13.sp, lineHeight = 21.sp)
        })
    }
}

@Composable
private fun QuotaPreview(widget: WidgetData, now: Long, modifier: Modifier, compact: Boolean = false) {
    val usageOnly = compact && widget.usageOnly
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(if (usageOnly) widget.usageTitle(now) else widget.provider.ifBlank { "剩余额度" }, fontSize = 13.sp, fontWeight = FontWeight.Bold,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(if (usageOnly) compact(requireNotNull(widget.tokens)) else widget.window?.takeUnless { it.elapsed(now) }?.headline(true) ?: "—", fontSize = 24.sp, fontFamily = digits,
            fontWeight = FontWeight.Bold, color = colors.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val window = widget.window
        window?.meterValue?.takeIf { window.meter && !window.elapsed(now) }?.let { Meter(it, colors.primary, 5.dp) }
        Text(if (usageOnly) "估算 ${widget.cost}" else window?.caption() ?: "暂无额度", fontSize = 11.sp, color = colors.onSurfaceVariant)
        Text(if (usageOnly) widget.syncTime(now) else widget.quotaMeta(now), fontSize = 10.sp, color = colors.onSurfaceVariant, maxLines = 1)
        if (compact) {
            val lines = widget.compactLines(now)
            if (lines.isNotEmpty()) HorizontalDivider(color = colors.outlineVariant)
            for ((label, value) in lines) Row(Modifier.fillMaxWidth()) {
                Text(label, fontSize = 10.sp, color = colors.onSurfaceVariant, modifier = Modifier.weight(1f), maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
                Text(value, fontSize = 11.sp, fontFamily = digits, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
    }
}

@Composable
private fun ChoiceRow(title: String, label: String, selected: Boolean, enabled: Boolean, choose: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(panel).clickable(enabled = enabled, onClick = choose).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(label, fontSize = 12.sp, color = colors.onSurfaceVariant)
        }
        if (selected) Box(Modifier.size(24.dp).background(colors.primaryContainer, CircleShape),
            contentAlignment = Alignment.Center) { Glyph(R.drawable.ic_check, "已选择", 16.dp, colors.primary) }
    }
}
