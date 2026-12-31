package io.github.tokenmonitor.mobile.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.tokenmonitor.mobile.R
import io.github.tokenmonitor.mobile.data.Repository
import io.github.tokenmonitor.mobile.model.*

internal enum class DetailTab(val title: String) {
    SESSIONS("会话"), PROJECTS("项目"), USAGE("用量"), DEVICES("设备"), LEDGER("订阅")
}

private val ranges = linkedMapOf(
    "today" to "今日", "month" to "本月", "allTime" to "累计", "yesterday" to "昨日",
    "week" to "本周", "last7" to "近 7 天", "last30" to "近 30 天",
)

@Composable
internal fun HubDetails(
    data: Saved, now: Long, demo: Boolean, repo: Repository, tab: DetailTab, initial: String,
    initialDevice: String, refresh: Int,
    connect: () -> Unit, select: (DetailTab) -> Unit, clearDate: () -> Unit,
) {
    val server = data.server
    val hub = data.hub
    if (server == null || hub == null) {
        Box(Modifier.padding(18.dp)) {
            Empty(R.drawable.ic_cloud, "连接后查看 Hub 明细", "查看项目、会话、设备诊断、用量拆分和电脑端的订阅账本。",
                "连接同步服务器", connect)
        }
        return
    }
    val public = server.source.publicStats || data.options.privacy
    val current = if (public) DetailTab.USAGE else tab
    val day = initial.takeUnless { public || it in periodKeys }.orEmpty()
    var period by rememberSaveable(initial) { mutableStateOf(if (public && initial !in periodKeys) "today" else initial) }
    val key = if (period == "allTime" && current == DetailTab.SESSIONS) "today" else period
    val options = ranges.filterKeys { (!public || it in periodKeys) && (current != DetailTab.SESSIONS || it != "allTime") }
    val id = server.source.id
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 5.dp)) {
            if (data.options.privacy) Notice("隐私模式仅显示用量汇总。退出隐私模式后可查看私人明细。")
            else if (public) Notice("公开模式显示汇总用量。会话、项目、设备和订阅需要私有连接。")
            else Segments(DetailTab.entries.map { it.title }, current.ordinal, Modifier.fillMaxWidth()) {
                val next = DetailTab.entries[it]
                if (next == DetailTab.SESSIONS && period == "allTime") period = "today"
                select(next)
            }
            if (server.error.isNotBlank()) Notice("Hub 未更新，当前为上次读取的记录。", Modifier.padding(top = 6.dp), true)
        }
        when (current) {
            DetailTab.DEVICES -> Devices(hub, id, repo, now, demo, refresh)
            DetailTab.LEDGER -> LedgerScreen(hub, id, repo, now, demo, refresh)
            else -> {
                Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (day.isNotBlank()) {
                        Text(day, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        TextButton(onClick = clearDate) { Text("切换统计周期") }
                    } else Choices(options.values.toList(), options.keys.indexOf(key)) { period = options.keys.elementAt(it) }
                }
                if (key in periodKeys) {
                    CurrentDetails(hub, id, repo, current, key, now, refresh, data.visibleTasks(now))
                } else FixedDetails(hub, id, repo, current, key, now, demo, refresh, initialDevice)
            }
        }
    }
}

@Composable
private fun CurrentDetails(hub: HubUsage, id: String, repo: Repository, tab: DetailTab, key: String,
                           now: Long, refresh: Int, live: List<LiveTask>) {
    val private = hub.privateData
    val details = private?.periods?.get(key) ?: PeriodDetails()
    val revisions = private?.projectRevisions.orEmpty()
    val extra = tab == DetailTab.PROJECTS && key == "allTime" && revisions.isNotEmpty()
    var retry by remember { mutableIntStateOf(0) }
    val pages = remote(revisions, refresh to retry, extra) {
        repo.inspect(id) {
            revisions.flatMap { (device, revision) -> projects(device, revision) }
        }
    }
    val all = remember(details, pages.data, extra) {
        if (!extra || pages.data == null) details else details.copy(
            projects = mergeProjects(details.projects + pages.data),
            incomplete = details.incomplete && private?.canRecoverProjects != true,
        )
    }
    if (extra) Box(Modifier.padding(horizontal = 18.dp)) { LoadStatus(pages) { retry++ } }
    if (tab == DetailTab.SESSIONS && key == "today") {
        DetailResults(tab, hub.period(key), all, now, hub.preferences, live)
    } else DetailResults(tab, hub.period(key), all, now, hub.preferences)
}

@Composable
private fun FixedDetails(hub: HubUsage, id: String, repo: Repository, tab: DetailTab, key: String,
                         now: Long, demo: Boolean, refresh: Int, initialDevice: String) {
    val revisions = hub.privateData?.rangeRevisions.orEmpty()
    val devices = hub.devices.filter { it.id in revisions || demo }
    if (devices.isEmpty()) {
        Box(Modifier.padding(18.dp)) {
            Empty(R.drawable.ic_clock, "设备尚未同步分时明细", "请在电脑端启用历史收集。普通每日用量仍可在「趋势」查看。")
        }
        return
    }
    var selected by rememberSaveable { mutableStateOf(initialDevice) }
    val device = devices.find { it.id == selected } ?: devices.first()
    var retry by remember { mutableIntStateOf(0) }
    val revision = revisions[device.id].orEmpty()
    val loaded = remote(Triple(device.id, key, revision), refresh to retry) {
        if (demo) Examples.range(hub, device, key) else repo.inspect(id) { range(device, revision, key) }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        DevicePicker(devices, device.id, false) { selected = it.orEmpty() }
        LoadStatus(loaded) { retry++ }
        loaded.data?.let { Caption("${it.start} — ${it.end} · 单台设备") }
    }
    loaded.data?.let { DetailResults(tab, it.usage, it.details, now, hub.preferences) }
}

@Composable
private fun DetailResults(
    tab: DetailTab, usage: Usage?, details: PeriodDetails, now: Long, prefs: HubPreferences,
    live: List<LiveTask> = emptyList(),
) {
    when (tab) {
        DetailTab.SESSIONS -> Sessions(details, now, live, prefs)
        DetailTab.PROJECTS -> Projects(details, prefs)
        DetailTab.USAGE -> if (usage == null) Box(Modifier.padding(18.dp)) { Notice("该周期暂无用量。") }
            else UsageDetails(usage, prefs)
        else -> Unit
    }
}

private fun SessionRecord.matches(value: String) = value.isBlank() ||
    listOf(title, project, client, displayName(client), device, model, key).any { it.contains(value, true) } ||
    models.any { it.name.contains(value, true) }

@Composable
private fun Sessions(details: PeriodDetails, now: Long, live: List<LiveTask>, prefs: HubPreferences) {
    // These values may contain a private title. Never put them in a saved-state Bundle.
    var search by remember { mutableStateOf("") }
    var order by rememberSaveable { mutableIntStateOf(0) }
    var picked by remember { mutableStateOf<Pair<String, String>?>(null) }
    val records = details.sessions
    val rows = remember(search, records, order) {
        val matches = records.filter { it.matches(search.trim()) }
        when (order) {
            1 -> matches.sortedByDescending { it.tokens }
            2 -> matches.sortedByDescending { it.cost }
            else -> matches
        }
    }
    val status = remember(live, now / 1000) {
        live.filter { now in it.observedAt until it.expiresAt }.mapNotNull { task ->
            task.session?.let { (it.key to it.deviceId) to task.status.label }
        }.toMap()
    }
    fun label(row: SessionRecord) = status[row.key to row.deviceId] ?: when {
        row.ended == true -> "已结束"
        row.review -> "后台审阅"
        else -> "有记录"
    }
    AdaptiveFeed(first = {
        item {
            OutlinedTextField(search, { search = it.take(160) }, singleLine = true, shape = panel,
                modifier = Modifier.fillMaxWidth(), placeholder = { Text("搜索会话、项目、模型或设备", fontSize = 14.sp) },
                trailingIcon = { if (search.isNotEmpty()) TextButton(onClick = { search = "" }) { Text("清空") } })
        }
        item { Segments(listOf("最近活跃", "按 Token", "按费用"), order, Modifier.fillMaxWidth()) { order = it } }
        if (details.omittedSessions > 0) item { Notice("Hub 省略了 ${details.omittedSessions} 条会话，列表仅含已同步的记录。") }
        item { Caption("共 ${rows.size} 条会话 · 仅展示摘要，标题不会保存到本机。") }
    }, second = {
        if (rows.isEmpty()) item {
            Empty(R.drawable.ic_clock, if (search.isNotEmpty()) "没有匹配的会话" else "暂无会话记录",
                if (search.isNotEmpty()) "可尝试工具或设备名称。" else if (!details.sessionsReported)
                    "Hub 未返回该周期的会话。请刷新，或检查电脑端的同步设置。" else "当前时段没有可展示的会话。")
        }
        items(rows) { row ->
            CardBody(Modifier.clip(shape).clickable { picked = row.key to row.deviceId }, padding = 15.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Logo(row.client, 34.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(row.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            fontWeight = FontWeight.SemiBold, fontSize = 15.sp, lineHeight = 21.sp)
                        Caption(listOf(row.model, row.effort, row.device).filter { it.isNotBlank() }.joinToString(" · "))
                    }
                    Spacer(Modifier.width(8.dp))
                    Pill(label(row))
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Caption(row.lastUsed?.clock(now, true) ?: "时间未知", Modifier.weight(1f))
                    Text(row.tokens?.let { "${compact(it)} Token" } ?: "—", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    row.cost?.let { Caption("  ·  ${cost(it, row.unpriced, true)}", tint = colors.primary) }
                }
            }
        }
    })
    picked?.let { key -> records.find { it.key == key.first && it.deviceId == key.second }?.let {
        SessionSheet(it, now, label(it), prefs) { picked = null }
    } }
}

@Composable
private fun Projects(details: PeriodDetails, prefs: HubPreferences) {
    var order by rememberSaveable { mutableIntStateOf(0) }
    var open by remember { mutableStateOf<String?>(null) }
    val rows = remember(details.projects, order) {
        if (order == 0) details.projects else details.projects.sortedByDescending { it.usage.cost }
    }
    val max = rows.maxOfOrNull { if (order == 0) it.usage.tokens.toDouble() else it.usage.cost ?: 0.0 } ?: 0.0
    AdaptiveFeed(first = {
        item { Segments(listOf("按 Token", "按估算费用"), order, Modifier.fillMaxWidth()) { order = it } }
        if (details.incomplete || details.omittedProjects > 0) item {
            Notice("部分设备未上报完整项目数据" +
                if (details.omittedProjects > 0) "，省略 ${details.omittedProjects} 个项目。" else "。", warn = true)
        }
        item { Caption("已归属 ${rows.size} 个项目 · 同名工作目录可能合并，未归属的用量不参与排名。") }
    }, second = {
        if (rows.isEmpty()) item {
            Empty(R.drawable.ic_layers, "暂无项目数据", "请检查电脑端是否启用项目统计。部分工具不提供项目归属。")
        }
        items(rows) { row ->
            val usage = row.usage
            CardBody(Modifier.clip(shape).clickable { open = row.key }, padding = 16.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(row.label, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Glyph(R.drawable.ic_arrow, size = 16.dp)
                }
                val value = if (order == 0) usage.tokens.toDouble() else usage.cost ?: 0.0
                Spacer(Modifier.height(10.dp))
                Meter(if (max > 0) value / max * 100 else 0.0, colors.primary)
                Spacer(Modifier.height(8.dp))
                Row {
                    Caption(grouped(usage.tokens) + " Token", Modifier.weight(1f))
                    Text(cost(usage.cost, usage.unpriced), color = colors.primary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }
            }
        }
    })
    rows.find { it.key == open }?.let { row ->
        DetailSheet("项目明细", { open = null }) {
            Text(row.label, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            UsageCard(row.usage)
            BreakdownPanel(row.usage.presentModels(prefs))
            val unknown = row.usage.tokens - row.usage.models.sumOf { it.tokens }
            if (unknown > 0) Caption("另有 ${grouped(unknown)} Token 未提供模型归属。")
        }
    }
}

@Composable
private fun UsageDetails(usage: Usage, prefs: HubPreferences) {
    val shown = remember(usage, prefs) { usage.presentModels(prefs) }
    var by by rememberSaveable { mutableIntStateOf(0) }
    var picked by remember(by) { mutableStateOf<String?>(null) }
    val rows = if (by == 0) shown.clients else shown.models
    AdaptiveFeed(first = {
        item { UsageCard(shown) }
        item { Caption("点按工具可查看它使用的模型及费用。速度和未定价用量仅在有数据时显示。") }
    }, second = {
        item { Segments(listOf("工具明细", "模型明细"), by, Modifier.fillMaxWidth()) { by = it } }
        if (rows.isEmpty()) item { Notice("服务器未提供这项明细。") }
        items(rows) { row ->
            val label = if (by == 0) displayName(row.name) else row.name
            CardBody(Modifier.clip(shape).clickable { picked = row.name }, padding = 14.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Logo(if (by == 0) row.name else "model", 32.dp, model = if (by == 1) row.name else null)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(label, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Caption(listOfNotNull(row.costLabel(),
                            row.timing?.perSecond?.let { "${rate(it)} tok/s" },
                            row.parts?.hitPercent?.let { "命中 ${percent(it)}" }).joinToString(" · "))
                    }
                    Text(compact(row.tokens), fontWeight = FontWeight.Bold)
                    Glyph(R.drawable.ic_arrow, size = 15.dp)
                }
            }
        }
    })
    rows.find { it.name == picked }?.let { row ->
        DetailSheet(if (by == 0) "工具用量" else "模型用量", { picked = null }) {
            CardBody {
                Text(if (by == 0) displayName(row.name) else row.name, fontWeight = FontWeight.Bold)
                RowDetails(row)
            }
            val nested = if (by == 0) shown.clientModels[row.name].orEmpty()
                else shown.clientModels.mapNotNull { (tool, models) ->
                    models.find { it.name == row.name }?.copy(name = displayName(tool))
                }.sortedByDescending { it.tokens }
            if (nested.isNotEmpty()) {
                Section(if (by == 0) "使用的模型" else "来源工具")
                nested.forEach { part -> CardBody {
                    Text(part.name, fontWeight = FontWeight.Bold)
                    RowDetails(part)
                } }
            } else Caption("该周期没有工具与模型的交叉统计。")
        }
    }
}
