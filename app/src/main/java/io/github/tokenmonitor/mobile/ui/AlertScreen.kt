package io.github.tokenmonitor.mobile.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings as SystemSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.tokenmonitor.mobile.Alerts
import io.github.tokenmonitor.mobile.R
import io.github.tokenmonitor.mobile.TaskWatchService
import io.github.tokenmonitor.mobile.model.*

@Composable
internal fun AlertScreen(data: Saved, now: Long, demo: Boolean, alertWarning: String,
                         message: (String) -> Unit, save: (AlertSettings) -> Unit) {
    val context = LocalContext.current
    val original = data.options.alerts
    var rules by remember(original) { mutableStateOf(original) }
    var levels by remember(original) { mutableStateOf(original.levels.joinToString(", ")) }
    var contextLevel by remember(original) { mutableStateOf(original.contextLevel.toString()) }
    var days by remember(original) { mutableStateOf(original.leadDays.toString()) }
    var daily by remember(original) { mutableStateOf(original.dailyBudget?.toString().orEmpty()) }
    var monthly by remember(original) { mutableStateOf(original.monthlyBudget?.toString().orEmpty()) }
    var permission by remember { mutableStateOf(false) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        permission = it && Alerts.available(context)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { permission = Alerts.available(context) }
    val thresholds = parseThresholds(levels)
    fun budget(value: String) = value.trim().toDoubleOrNull()?.takeIf { it in 0.01..1_000_000_000.0 }
    val dailyLimit = budget(daily)
    val monthlyLimit = budget(monthly)
    val lead = days.toIntOrNull()?.takeIf { it in 0..30 }
    val level = contextLevel.toIntOrNull()?.takeIf { it in 1..100 }
    val error = when {
        thresholds == null -> "请填写 1 至 6 个阈值，每项为 1 到 99 的整数"
        lead == null -> "提前天数应为 0 至 30 天"
        level == null -> "上下文阈值应为 1 到 100 的整数"
        daily.isNotBlank() && dailyLimit == null || monthly.isNotBlank() && monthlyLimit == null ->
            "预算应在 0.01 至 10 亿美元之间，留空可取消"
        else -> null
    }
    val preview = rules.copy(levels = thresholds.orEmpty(), dailyBudget = dailyLimit, monthlyBudget = monthlyLimit,
        leadDays = lead ?: 0, contextLevel = level ?: 90)
    val until by TaskWatchService.until.collectAsStateWithLifecycle()
    var length by remember { mutableIntStateOf(1) }
    val wallets = data.readings.filter { read ->
        val a = read.account
        a.identified && (a.spend?.today != null || a.spend?.month != null ||
            a.balanceWindows().isNotEmpty() || a.id in rules.wallets)
    }
    var edit by remember { mutableStateOf<String?>(null) }
    wallets.find { it.account.id == edit }?.let { read ->
        val id = read.account.id
        WalletSheet(read, rules.wallets[id] ?: WalletRule(), { edit = null }) { rule ->
            rules = rules.copy(wallets = if (rule.empty) rules.wallets - id else rules.wallets + (id to rule))
            edit = null
        }
    }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            AdaptivePanels(first = {
                CardBody {
                    Toggle("开启系统通知", rules.enabled, "按最新有效读数检查。锁屏隐藏提醒内容。") { enabled ->
                        rules = rules.copy(enabled = enabled)
                        if (enabled && !demo && !permission && Build.VERSION.SDK_INT >= 33)
                            request.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    if (rules.enabled && !demo) {
                        if (!permission) Notice("系统通知已关闭。仍可查看预算和额度状态。", warn = true)
                        TextButton(onClick = {
                            runCatching {
                                Alerts.channels(context)
                                context.startActivity(Intent(SystemSettings.ACTION_APP_NOTIFICATION_SETTINGS)
                                    .putExtra(SystemSettings.EXTRA_APP_PACKAGE, context.packageName))
                            }.onFailure { message("请从系统设置中打开此应用的通知权限") }
                        }) { Text("系统通知设置") }
                    }
                    if (alertWarning.isNotBlank()) Notice(alertWarning, warn = true)
                    Caption(if (data.intervalMinutes == 0) "普通后台刷新已关闭。仅在应用刷新时检查，任务监控需单独开始。"
                        else "普通后台约每 ${data.intervalMinutes} 分钟检查一次，系统省电可能延迟提醒。")
                }
                Section("额度与到期")
                CardBody {
                    Toggle("低额度提醒", rules.low) { rules = rules.copy(low = it) }
                    NumericField("剩余百分比，多个阈值用逗号分隔", levels, KeyboardType.Text) { levels = it }
                    Caption("同一窗口每档提醒一次。跨过多档只提醒最低一档。")
                    Toggle("额度恢复", rules.recovered, "等新的读数确认额度回升后再提醒") { rules = rules.copy(recovered = it) }
                    Toggle("续费与到期", rules.renewals, "检查积分、重置券和套餐。订阅日历需要私有 Hub。") {
                        rules = rules.copy(renewals = it)
                    }
                    NumericField("提前天数（0–30）", days) { days = it }
                }
                Section("消费预算")
                if (data.options.privacy) Notice("退出隐私模式后可查看和修改预算。")
                else {
                    CardBody {
                        Caption("使用 Hub 的美元估算费用。与订阅扣款和直查余额分开，留空即取消。")
                        NumericField("每日预算（USD）", daily, KeyboardType.Decimal) { daily = it }
                        NumericField("每月预算（USD）", monthly, KeyboardType.Decimal) { monthly = it }
                        Toggle("达到预算时通知", rules.budgetAlerts) { rules = rules.copy(budgetAlerts = it) }
                    }
                    if (wallets.isNotEmpty()) {
                        Section("账户余额与消费")
                        CardBody(padding = 5.dp) {
                            wallets.forEach { read ->
                                val a = read.account
                                val title = listOf(a.title, a.label).filter { it.isNotBlank() }.joinToString(" · ")
                                val source = if (read.fromHub) "同步" else "直查"
                                SettingRow(R.drawable.ic_wallet, title, source + if (a.id in rules.wallets) " · 已设" else "") {
                                    edit = a.id
                                }
                            }
                        }
                        Caption("余额阈值使用原币种或原单位。服务商消费和 Hub 估算分别检查，不会相加。")
                    }
                    val rows = data.copy(options = data.options.copy(alerts = preview)).budgets(now)
                    if (rows.isNotEmpty()) BudgetCard(rows, !data.server?.error.isNullOrEmpty())
                    else if (preview.hasBudget) Notice("尚无当期可用费用，已设置的预算会在下次有效同步时检查。")
                }
            }, second = {
                Section("电脑任务")
                CardBody {
                    Toggle("等待输入", rules.waiting) { rules = rules.copy(waiting = it) }
                    Toggle("开始或继续运行", rules.running) { rules = rules.copy(running = it) }
                    Toggle("本轮结束", rules.completed, "只认电脑端明确上报的结束状态。任务消失不会触发提醒。") {
                        rules = rules.copy(completed = it)
                    }
                    Toggle("上下文占用", rules.context) { rules = rules.copy(context = it) }
                    NumericField("上下文阈值（%）", contextLevel) { contextLevel = it }
                }
                Section("离开应用后继续监控")
                CardBody {
                    if (until > 0 && !demo) {
                        Notice("正在监控电脑任务，${until.clock(now)} 停止")
                        Spacer(Modifier.height(12.dp))
                        Secondary("停止监控") { TaskWatchService.stop(context) }
                    } else {
                        Caption("在通知栏保留监控状态，后台持续接收私有 Hub 推送。断开时回退到定时查询，会增加耗电和流量。")
                        Spacer(Modifier.height(12.dp))
                        Segments(listOf("30 分钟", "1 小时", "3 小时"), length, Modifier.fillMaxWidth()) { length = it }
                        Spacer(Modifier.height(12.dp))
                        val reason = when {
                            demo -> "演示模式不会启动后台服务或发送通知。"
                            data.server?.source?.publicStats != false -> "请先连接私有 Hub。"
                            data.hubCadence != HUB_PUSH -> "请在刷新设置中将 Hub 前台刷新切换为实时推送。"
                            !TaskWatchService.allowed(data) || original != preview -> "请开启系统通知和至少一种电脑任务提醒，保存后即可开始。"
                            !permission -> "请先允许系统通知。"
                            else -> null
                        }
                        Primary("开始后台监控", enabled = reason == null) {
                            runCatching { TaskWatchService.start(context, listOf(30, 60, 180)[length]) }
                                .onFailure { message("系统暂时无法启动监控，请稍后再试") }
                        }
                        if (reason != null) Caption(reason, Modifier.padding(top = 8.dp))
                    }
                }
            })
        }
        Column(Modifier.padding(horizontal = 18.dp, vertical = 8.dp).imePadding()) {
            if (error != null) Caption(error, Modifier.padding(bottom = 6.dp), colors.error)
            Primary("保存提醒与预算", enabled = error == null) { save(preview) }
        }
    }
}

@Composable
private fun WalletSheet(read: Reading, current: WalletRule, close: () -> Unit, apply: (WalletRule) -> Unit) {
    val account = read.account
    val spend = account.spend
    val currency = spend?.currency ?: current.currency
    val old = current.takeIf { it.currency == currency }
    var daily by remember { mutableStateOf(old?.daily?.toString().orEmpty()) }
    var monthly by remember { mutableStateOf(old?.monthly?.toString().orEmpty()) }
    var values by remember { mutableStateOf(current.balances.associate { (it.name to it.currency) to it.amount.toString() }) }
    val keys = (account.balanceWindows().map { it.name to it.currency } + values.keys).distinct()
    val valid = (values.values + listOf(daily, monthly)).all {
        it.isBlank() || it.trim().toDoubleOrNull()?.let { n -> n in 0.0001..1_000_000_000.0 } == true
    }
    val next = WalletRule(currency, daily.toDoubleOrNull(), monthly.toDoubleOrNull(),
        keys.mapNotNull { key -> values[key]?.toDoubleOrNull()?.let { BalanceFloor(key.first, key.second, it) } })
    DetailSheet("${account.title} · 账户规则", close, "取消") {
        Caption("仅用于这个来源的账户。留空取消，填好后点应用，再保存提醒与预算。")
        if (keys.isNotEmpty()) CardBody {
            Text("低余额提醒")
            keys.forEach { key ->
                val unit = key.second.ifBlank { "原单位" }
                NumericField("${key.first}低于或等于（$unit）", values[key].orEmpty(), KeyboardType.Decimal) { v ->
                    values = values + (key to v)
                }
            }
            Caption("跟随低额度与额度恢复开关。余额超过阈值后可再次触发。")
        }
        if (spend?.today != null || spend?.month != null || old?.daily != null || old?.monthly != null) CardBody {
            Text("服务商消费预算")
            if (spend?.today != null || old?.daily != null)
                NumericField("每日预算（$currency）", daily, KeyboardType.Decimal) { daily = it }
            if (spend?.month != null || old?.monthly != null)
                NumericField("每月预算（$currency）", monthly, KeyboardType.Decimal) { monthly = it }
        }
        if (!valid) Caption("请输入 0.0001 至 10 亿之间的数值", tint = colors.error)
        Primary("应用账户规则", enabled = valid) { apply(next) }
        if (!current.empty) TextButton(onClick = { apply(WalletRule()) }) { Text("取消这组规则") }
    }
}

@Composable
private fun NumericField(label: String, value: String, keyboard: KeyboardType = KeyboardType.Number, change: (String) -> Unit) {
    OutlinedTextField(value, { change(it.take(48)) }, Modifier.fillMaxWidth().padding(vertical = 5.dp),
        label = { Text(label) }, singleLine = true, shape = panel, keyboardOptions = KeyboardOptions(keyboardType = keyboard))
}
