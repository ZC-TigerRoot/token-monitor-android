package io.github.tokenmonitor.mobile.model

import kotlinx.serialization.Serializable

@Serializable
enum class Panel(val title: String) {
    TOTAL("用量主卡"), TASKS("实时任务"), QUOTAS("额度概览"), BUDGET("预算进度"), BREAKDOWN("用量拆分")
}

@Serializable
enum class QuotaOrder(val label: String) {
    DEFAULT("原排序"), AVAILABLE("剩余优先"), RESET("重置时间"), ISSUE("异常优先"), CUSTOM("自定义")
}

@Serializable
data class MonitorOptions(
    val privacy: Boolean = false,
    val mergeAccounts: Boolean = false,
    val order: QuotaOrder = QuotaOrder.DEFAULT,
    val attentionWidget: Boolean = false,
    val panels: List<Panel> = Panel.entries.toList(),
    val initialPeriod: Int = 0,
    val alerts: AlertSettings = AlertSettings(),
    val report: ReportOptions = ReportOptions(),
    val customOrder: List<String> = emptyList(),
)

@Serializable
data class ReportOptions(
    val showCost: Boolean = true,
    val showRanking: Boolean = true,
    val byModel: Boolean = false,
    val showComparison: Boolean = true,
)

@Serializable
data class AlertSettings(
    val enabled: Boolean = false,
    val low: Boolean = true,
    val levels: List<Int> = listOf(20, 10, 5),
    val recovered: Boolean = true,
    val renewals: Boolean = false,
    val leadDays: Int = 3,
    val dailyBudget: Double? = null,
    val monthlyBudget: Double? = null,
    val budgetAlerts: Boolean = true,
    val waiting: Boolean = true,
    val running: Boolean = false,
    val completed: Boolean = true,
    val context: Boolean = true,
    val contextLevel: Int = 90,
    val wallets: Map<String, WalletRule> = emptyMap(),
) {
    val warnAt get() = levels.maxOrNull() ?: 20
    val taskAlerts get() = enabled && (waiting || running || completed || context)
    val hasBudget get() = dailyBudget != null || monthlyBudget != null || wallets.values.any { it.daily != null || it.monthly != null }

    fun valid() = levels.size in 1..6 && levels.all { it in 1..99 } && levels.distinct().size == levels.size &&
        leadDays in 0..30 && contextLevel in 1..100 &&
        listOfNotNull(dailyBudget, monthlyBudget).all { it in 0.01..1_000_000_000.0 } &&
        wallets.values.all { it.valid() }
}

@Serializable
data class BalanceFloor(val name: String, val currency: String, val amount: Double)

@Serializable
data class WalletRule(
    val currency: String = "",
    val daily: Double? = null,
    val monthly: Double? = null,
    val balances: List<BalanceFloor> = emptyList(),
) {
    val empty get() = daily == null && monthly == null && balances.isEmpty()
    fun valid() = (listOfNotNull(daily, monthly) + balances.map { it.amount }).all { it in 0.0001..1_000_000_000.0 } &&
        balances.distinctBy { it.name to it.currency }.size == balances.size
}

internal fun Account.balanceWindows() = windows.filter {
    canPin(it) && it.metric != Metric.SPEND && !it.unlimited && it.remaining != null && it.percentLeft == null
}

internal fun parseThresholds(text: String): List<Int>? {
    val parts = text.trim().split(Regex("[,，、]+|\\s+")).filter { it.isNotBlank() }
    if (parts.size !in 1..6) return null
    val levels = parts.map { it.toIntOrNull()?.takeIf { n -> n in 1..99 } ?: return null }
    return levels.distinct().sortedDescending()
}
