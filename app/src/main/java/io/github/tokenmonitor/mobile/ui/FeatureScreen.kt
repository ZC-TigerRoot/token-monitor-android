package io.github.tokenmonitor.mobile.ui

import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.tokenmonitor.mobile.R
import io.github.tokenmonitor.mobile.model.*

internal enum class Feature(val title: String) {
    ALERTS("提醒与预算"), HOME("首页与账户"), EXPORT("导出与月报")
}

internal typealias ChangeOptions = ((MonitorOptions) -> MonitorOptions) -> Unit

@Composable
internal fun OptionsCard(data: Saved, open: (Feature) -> Unit, privacy: () -> Unit) {
    val settings = data.options
    Section("监控与报告")
    CardBody(padding = 4.dp) {
        SettingRow(R.drawable.ic_clock, Feature.ALERTS.title, if (settings.alerts.enabled) "已开启" else "未开启") { open(Feature.ALERTS) }
        HorizontalDivider(Modifier.padding(horizontal = 14.dp), color = colors.outlineVariant)
        SettingRow(R.drawable.ic_home, Feature.HOME.title, "自定义") { open(Feature.HOME) }
        HorizontalDivider(Modifier.padding(horizontal = 14.dp), color = colors.outlineVariant)
        SettingRow(R.drawable.ic_trend, Feature.EXPORT.title, "CSV · JSON · PNG") { open(Feature.EXPORT) }
        HorizontalDivider(Modifier.padding(horizontal = 14.dp), color = colors.outlineVariant)
        Box(Modifier.padding(horizontal = 13.dp)) {
            Toggle("隐私模式", settings.privacy, "隐藏金额、账户名和任务详情，暂停编辑已有连接") { privacy() }
        }
    }
}

@Composable
internal fun Toggle(title: String, checked: Boolean, hint: String = "", change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(panel).toggleable(checked, role = Role.Switch, onValueChange = change)
        .padding(vertical = 8.dp).heightIn(min = 40.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 10.dp)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            if (hint.isNotEmpty()) Caption(hint)
        }
        Switch(checked, onCheckedChange = null)
    }
}

@Composable
internal fun FeatureScreen(feature: Feature, data: Saved, now: Long, demo: Boolean, alertWarning: String,
                           back: () -> Unit, update: ChangeOptions, message: (String) -> Unit,
                           saveRules: (AlertSettings) -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.padding(horizontal = 14.dp)) { SubHeader(feature.title, back) }
        if (demo) Caption("离线演示 · 设置只在本次演示生效", Modifier.padding(start = 18.dp, bottom = 8.dp), colors.primary)
        when (feature) {
            Feature.ALERTS -> AlertScreen(data, now, demo, alertWarning, message, saveRules)
            Feature.HOME -> DashboardSettings(data.options, update)
            Feature.EXPORT -> ExportScreen(data, now, demo, update, message)
        }
    }
}

@Composable
private fun DashboardSettings(options: MonitorOptions, update: ChangeOptions) {
    val order = options.panels + Panel.entries.filterNot { it in options.panels }
    AdaptivePanels(first = {
        Section("首页卡片", "恢复默认") {
            update { it.copy(panels = Panel.entries.toList(), initialPeriod = 0) }
        }
        CardBody {
            Caption("选择常用内容，上移卡片调整顺序。连接具备相应数据后才会显示。")
            order.forEachIndexed { index, item ->
                val enabled = item in options.panels
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(enabled, enabled = !enabled || options.panels.size > 1,
                        onCheckedChange = { show -> update {
                            it.copy(panels = if (show) (it.panels + item).distinct()
                                else (it.panels - item).ifEmpty { it.panels })
                        } })
                    Text(item.title, Modifier.weight(1f), fontSize = 15.sp)
                    if (enabled && index > 0) TextButton(onClick = {
                        update { current ->
                            val list = current.panels.toMutableList()
                            val at = list.indexOf(item)
                            if (at > 0) list.add(at - 1, list.removeAt(at))
                            current.copy(panels = list)
                        }
                    }) { Text("上移") }
                }
            }
            HorizontalDivider(color = colors.outlineVariant)
            Spacer(Modifier.height(12.dp))
            Caption("默认统计周期")
            Spacer(Modifier.height(8.dp))
            Segments(listOf("今日", "本月", "累计"), options.initialPeriod, Modifier.fillMaxWidth()) { n ->
                update { it.copy(initialPeriod = n) }
            }
        }
    }, second = {
        Section("多账户显示")
        CardBody {
            Caption("额度列表排序")
            Choices(QuotaOrder.entries.map { it.label }, options.order.ordinal) { n -> update { it.copy(order = QuotaOrder.entries[n]) } }
            Toggle("合并同一账户", options.mergeAccounts, "选取较新的有效读数，切换可核对两个来源。历史和固定项仍然独立。") { value ->
                update { it.copy(mergeAccounts = value) }
            }
            Toggle("桌面优先显示紧张额度", options.attentionWidget, "仅影响自动选择。已固定的账户和窗口始终优先。") { value ->
                update { it.copy(attentionWidget = value) }
            }
        }
        Notice("剩余优先会同时考虑短时和每周额度。不同币种分组排序，不换算汇率。")
    })
}

@Composable
internal fun BudgetCard(rows: List<BudgetUsage>, cached: Boolean) {
    CardBody {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("预算进度", Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 17.sp)
            if (rows.any { it.account.isEmpty() }) Pill(if (cached) "Hub 缓存" else "Hub 估算")
        }
        rows.forEach { row ->
            Spacer(Modifier.height(9.dp))
            val over = row.fraction >= 1
            val tone = if (over) colors.error else colors.primary
            if (row.label.isNotEmpty()) Caption("${row.label} · 服务商消费")
            DataLine(row.period, "${row.amountText} / ${row.limitText}")
            Meter((row.fraction * 100).coerceIn(0.0, 100.0), tone, 7.dp)
            Spacer(Modifier.height(4.dp))
            val remaining = if (row.partial) "最多剩余" else "剩余"
            Caption((if (row.partial) "至少 " else "") + percent(row.fraction * 100) +
                if (over) " · 已达到预算" else " · $remaining ${amount(row.limit - row.spent, row.currency)}", tint = tone)
        }
        if (rows.any { it.partial }) Caption("部分用量缺少定价或记录不完整，支出只含已知部分。")
    }
}
