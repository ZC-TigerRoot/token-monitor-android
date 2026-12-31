package io.github.tokenmonitor.mobile.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.tokenmonitor.mobile.R
import io.github.tokenmonitor.mobile.data.Repository
import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.network.explain
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun Devices(hub: HubUsage, id: String, repo: Repository, now: Long, demo: Boolean, refresh: Int) {
    var retry by remember { mutableIntStateOf(0) }
    val status = remote(id, refresh to retry) {
        if (demo) HubStatus("node-hub", "示例构建", "0.114.0", hub.devices.size.toLong(), now, true, true, true)
        else repo.inspect(id) { status() }
    }
    var picked by remember { mutableStateOf<Device?>(null) }
    var settings by remember { mutableStateOf(false) }
    AdaptiveFeed(first = {
        item {
            CardBody {
                Text("服务器状态", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                LoadStatus(status) { retry++ }
                status.data?.let {
                    DataLine("运行环境", when (it.runtime) {
                        "cloudflare-worker" -> "Cloudflare Worker"
                        "node-hub" -> "Node Hub"
                        else -> it.runtime.ifBlank { "未知" }
                    })
                    if (it.build.isNotBlank()) DataLine("服务构建", it.build)
                    if (it.coreBuild.isNotBlank()) DataLine("核心构建", it.coreBuild)
                    it.serverTime?.let { time -> DataLine("服务器时间", time.clock(now, true)) }
                    it.requiresKey?.let { key -> DataLine("共享密钥", if (key) "需要" else "未启用") }
                    DataLine("标题同步能力", when (it.titles) { true -> "允许设备开启"; false -> "已关闭"; null -> "未知" })
                    DataLine("共享设置", when (it.shared) { true -> "支持"; false -> "未启用"; null -> "未知" })
                    if (it.titles == true) Caption("设备也要允许同步，才会显示会话标题。")
                }
            }
        }
        item { Secondary("模型别名、价格与账户显示", icon = R.drawable.ic_tune) { settings = true } }
    }, second = {
        item { Section("上报设备", "${hub.devices.size} 台") }
        if (hub.devices.isEmpty()) item { Notice("暂时没有上报设备。") }
        items(hub.devices) { device ->
            CardBody(Modifier.clip(shape).clickable { picked = device }, padding = 15.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Logo("device", 36.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(device.name, fontWeight = FontWeight.Bold)
                        Caption(listOf(device.platform, device.info?.version.orEmpty()).joinToString(" ").trim())
                    }
                    if (device.stale) Pill("上报过期", colors.onErrorContainer, colors.errorContainer)
                    else Pill("已上报")
                    Glyph(R.drawable.ic_arrow, size = 15.dp)
                }
                Spacer(Modifier.height(8.dp))
                (device.info?.receivedAt ?: device.updated)?.let { DataLine("最后上报", it.clock(now, true)) }
                val checks = device.info?.checks.orEmpty()
                val issues = checks.count { it.state in listOf("attention", "unavailable", "missing") }
                if (checks.isNotEmpty()) Caption("已跟踪 ${checks.size} 个工具" +
                    if (issues > 0) " · $issues 个需要检查" else "", tint = if (issues > 0) colors.error else colors.onSurfaceVariant)
            }
        }
    })
    picked?.let { old ->
        val current = hub.devices.firstOrNull { it.id == old.id && it.name == old.name } ?: old
        DeviceSheet(current, hub, now) { picked = null }
    }
    if (settings) SharedSettings(hub, demo, repo, id) { settings = false }
}

private fun checkLabel(state: String) = when (state) {
    "healthy", "active" -> "正常"
    "waiting" -> "等待用量"
    "attention", "failed" -> "采集异常"
    "unavailable", "missing" -> "未检测到"
    "direct" -> "直接读取"
    "ok" -> "采集成功"
    "idle" -> "空闲"
    "pending" -> "等待同步"
    "disabled" -> "已禁用"
    "no-data" -> "无数据"
    "not-installed" -> "未安装"
    "not-running" -> "未运行"
    else -> "未知"
}

@Composable
private fun DeviceSheet(device: Device, hub: HubUsage, now: Long, close: () -> Unit) {
    val info = device.info
    var key by remember { mutableIntStateOf(0) }
    val usage = hub.privateData?.deviceUsage?.get(device.id)?.get(periodKeys[key])
    DetailSheet("设备详情", close) {
        CardBody {
            Text(device.name, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            DataLine("系统", listOf(device.platform, info?.version.orEmpty()).joinToString(" ").trim().ifEmpty { "未知" })
            device.updated?.let { DataLine("采集时间", it.clock(now, true)) }
            info?.receivedAt?.let { DataLine("Hub 接收", it.clock(now, true)) }
            if (info != null) {
                if (info.kind.isNotBlank()) DataLine("设备类型", info.kind)
                if (info.agent.isNotBlank()) DataLine("采集端版本", info.agent)
                if (info.runtime.isNotBlank()) DataLine("采集方式", info.runtime)
                info.uploadMs?.let { DataLine("上报间隔", if (it == 0L) "实时" else durationText(it)) }
                if (info.timeZone.isNotBlank()) DataLine("统计时区", info.timeZone)
                if (info.wsl.isNotBlank()) DataLine("WSL", checkLabel(info.wsl))
                info.projectsEnabled?.let { DataLine("项目统计", if (it) "已开启" else "已关闭") }
            }
        }
        if (device.stale) Notice("上报已过期，以下为该设备最后一次上报的数据。", warn = true)
        Section("该设备用量")
        Segments(listOf("今日", "本月", "累计"), key, Modifier.fillMaxWidth()) { key = it }
        if (key == 0 && !info?.date.isNullOrEmpty()) Caption("采集端日期 ${info?.date}")
        if (usage != null) {
            val shown = remember(usage, hub.preferences) { usage.presentModels(hub.preferences) }
            UsageCard(shown)
            BreakdownPanel(shown)
        } else device.periods[periodKeys[key]]?.let { CardBody { RowDetails(it) } }
        val accounts = hub.privateData?.deviceAccounts?.get(device.id).orEmpty()
        if (accounts.isNotEmpty()) {
            Section("该设备上报的额度")
            Caption("同一账户可能由多台设备上报。额度页只保留 Hub 选出的读数。")
            hub.preferences.present(accounts).forEach { account ->
                CardBody {
                    Text(listOf(account.title, account.label, account.plan).filter { it.isNotBlank() }.joinToString(" · "),
                        fontWeight = FontWeight.SemiBold)
                    if (account.problem().isNotBlank()) Caption(account.problem(), tint = colors.error)
                    account.windows.forEach { window ->
                        DataLine(window.caption(), if (window.elapsed(now)) "待刷新" else window.headline())
                    }
                    account.updated?.let { Caption("更新于 ${it.clock(now, true)}") }
                }
            }
        }
        Section("工具采集状态")
        if (info?.checks.isNullOrEmpty()) Caption("该设备未上报工具诊断信息。")
        info?.checks?.forEach { check ->
            CardBody(padding = 14.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Logo(check.client, 32.dp)
                    Text(displayName(check.client), modifier = Modifier.weight(1f).padding(horizontal = 10.dp), fontWeight = FontWeight.SemiBold)
                    Pill(checkLabel(check.state))
                }
                if (check.collection.isNotBlank()) DataLine("采集状态", checkLabel(check.collection))
                if (check.checked != null && check.detected != null) DataLine("检测到的数据源", "${check.detected} / ${check.checked}")
                if (check.lastDay.isNotBlank()) DataLine("最后活跃", check.lastDay)
                check.lastSuccess?.let { DataLine("最近同步成功", it.clock(now, true)) }
                if (check.issue.isNotBlank()) Caption("异常类型 · ${check.issue}", tint = colors.error)
            }
        }
    }
}

@Composable
private fun SharedSettings(hub: HubUsage, demo: Boolean, repo: Repository, id: String, close: () -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val prefs = hub.preferences
    val behind = hub.privateData?.settingRevisions.orEmpty().any { (key, version) -> version != (prefs.revisions[key] ?: 0L) }
    DetailSheet("共享设置", close) {
        Caption("别名仅用于分组。DeepSeek 缺价时，优先按完整模型 ID 匹配自定义价格，参考估价不计入 Hub 合计。")
        if (!demo) {
            if (behind) Notice("共享设置版本有变化，当前显示已读到的内容。", warn = true)
            Secondary(if (busy) "正在读取…" else "重新读取共享设置", icon = R.drawable.ic_refresh) {
                if (!busy) scope.launch {
                    busy = true
                    message = try { repo.readPreferences(id); "读取完成" }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { e.explain() }
                    finally { busy = false }
                }
            }
            if (message.isNotEmpty()) Caption(message)
        }
        Segments(listOf("模型别名", "自定义价格", "账户显示"), tab, Modifier.fillMaxWidth()) { tab = it }
        when (tab) {
            0 -> CardBody {
                DataLine("自动分组", when (prefs.grouping) {
                    "duplicates" -> "合并重复名称"
                    "prefix" -> "去掉供应商前缀"
                    else -> "关闭"
                })
                if (prefs.aliases.isEmpty()) Caption("暂无自定义别名。")
                if (prefs.aliases.isNotEmpty()) {
                    val aliases = remember(prefs.aliases) { prefs.aliases.entries.toList() }
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 400.dp)) {
                        items(aliases) { (source, target) -> DataLine(source, target) }
                    }
                }
            }
            1 -> {
                Caption("价格单位为美元 / 百万 Token，未设置的单价不显示。")
                if (prefs.pricing.isEmpty()) Notice("暂无自定义模型价格。")
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(prefs.pricing) { price ->
                        CardBody {
                            Text(price.model, fontWeight = FontWeight.Bold)
                            listOf("输入" to price.input, "输出" to price.output, "缓存读取" to price.read,
                                "缓存写入" to price.write, "一小时写入" to price.writeHour).forEach { (label, value) ->
                                if (value != null) DataLine(label, amount(value, "USD"))
                            }
                        }
                    }
                }
            }
            else -> {
                if (prefs.accounts.isEmpty()) Notice("电脑端还没有共享账户名称或排序。")
                prefs.accounts.forEach { (provider, group) ->
                    CardBody {
                        Text(displayName(provider), fontWeight = FontWeight.Bold)
                        (group.order + group.labels.keys + group.plans.keys).distinct().forEachIndexed { index, key ->
                            DataLine("账户 ${index + 1}", listOfNotNull(group.labels[key], group.plans[key])
                                .filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "默认名称" })
                        }
                    }
                }
            }
        }
    }
}
