package io.github.tokenmonitor.mobile.model

import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.YearMonth

@Serializable
data class LimitMark(val at: Long, val left: Double, val reset: Long?, val band: Int?, val plan: String)

@Serializable
data class AlertMemory(
    val limits: Map<String, LimitMark> = emptyMap(),
    val notices: Map<String, Long> = emptyMap(),
)

enum class Topic(val title: String) {
    QUOTA("额度变化"), BUDGET("消费预算"), RENEWAL("续费与到期"), TASK("任务状态")
}

/** Text here is suitable for notifications. Never include a project, host, title or account ID. */
data class Signal(val topic: Topic, val title: String, val body: String, val ledger: Boolean = false)

data class BudgetUsage(val period: String, val spent: Double, val limit: Double, val partial: Boolean,
                       val currency: String = "USD", val account: String = "", val label: String = "",
                       val sourceId: String = "") {
    val fraction get() = spent / limit
    val amountText get() = (if (partial) "≥ " else "") + amount(spent, currency)
    val limitText get() = amount(limit, currency)
}

fun Saved.budgets(now: Long): List<BudgetUsage> {
    val today = now.localDate()
    val current = hub?.takeIf { it.date == today.toString() }
    val rules = options.alerts
    return buildList {
        fun addBudget(label: String, value: Usage?, limit: Double?) {
            val spent = value?.cost ?: return
            if (limit != null && limit > 0 && spent >= 0 && spent.isFinite())
                add(BudgetUsage(label, spent, limit, value.unpriced > 0, sourceId = server?.source?.id.orEmpty()))
        }
        addBudget("今日", current?.today, rules.dailyBudget)
        addBudget("本月", current?.month, rules.monthlyBudget)
        if (rules.wallets.isNotEmpty()) for (read in readings) {
            val a = read.account
            val rule = rules.wallets[a.id] ?: continue
            val usage = a.spend ?: continue
            if (!a.identified || read.cached || read.observationTime.localDate() != today ||
                usage.currency != rule.currency) continue
            val name = listOf(a.title, a.label).filter { it.isNotBlank() }.joinToString(" · ")
            fun actual(label: String, value: Double?, limit: Double?, partial: Boolean = false) {
                if (limit != null && value != null && value.isFinite() && value >= 0)
                    add(BudgetUsage(label, value, limit, partial, rule.currency, a.id, name, read.connection.source.id))
            }
            val date = a.info?.usageDate.orEmpty()
            if (date.isEmpty() || date == today.toString()) actual("今日", usage.today, rule.daily)
            if (date.isEmpty() || date.take(7) == today.toString().take(7))
                actual("本月", usage.month, rule.monthly, a.info?.partialMonth == true)
        }
    }
}

internal data class Evaluation(val state: AlertMemory, val events: List<Signal>)

private const val DAY = 86_400_000L

/** Called only after a successful refresh, never on cache load, opening a page or a failed request. */
internal fun Saved.evaluate(now: Long, sourceId: String, ledger: Ledger? = null): Evaluation {
    val config = options.alerts
    if (!config.enabled) return Evaluation(AlertMemory(), emptyList())
    val today = now.localDate()
    val expiry = today.plusDays(config.leadDays.toLong())
    val events = mutableListOf<Signal>()
    // Keep a newer mark when a late response or a wall-clock correction moves time backwards.
    val limits = alerts.limits.filterValues { it.at >= now - 35 * DAY }.toMutableMap()
    val notices = alerts.notices.filterValues { it >= today.toEpochDay() }.toMutableMap()
    fun once(key: String, until: LocalDate, event: Signal) {
        if (notices.put(key, until.toEpochDay()) == null) events += event
    }
    for (group in accountGroups(now, merge = true, order = QuotaOrder.DEFAULT)) {
        val read = group.readings.find { it.connection.source.id == sourceId } ?: continue
        val a = read.account
        val at = read.observationTime
        if (read.cached || !a.identified || now - at !in 0..3_600_000L) continue
        val account = a.matchedHubId ?: a.id
        val prefix = "${account.length}:$account:"
        val service = publicName(a.provider)
        val wallet = config.wallets[a.id]
        if (wallet != null && (config.low || config.recovered)) for (balance in a.balanceWindows()) {
            if (balance.elapsed(now)) continue
            val floor = wallet.balances.find { it.name == balance.name && it.currency == balance.currency } ?: continue
            val value = balance.remaining ?: continue
            val key = "${a.id.length}:${a.id}:balance:${floor.currency}:${floor.amount}:${floor.name}"
            val prev = limits[key]
            if (prev != null && at <= prev.at) continue
            val isLow = value <= floor.amount
            val description = if (options.privacy) "打开应用查看余额" else "${floor.name} · 剩余 ${amount(value, floor.currency)}"
            if (config.low && isLow && prev?.band == null)
                events += Signal(Topic.QUOTA, "$service 余额不足", description)
            if (config.recovered && !isLow && prev?.band != null)
                events += Signal(Topic.QUOTA, "$service 余额已恢复", description)
            limits[key] = LimitMark(at, value, null, if (isLow) 1 else null, a.plan)
        }
        if (config.low || config.recovered) for ((owner, window) in group.choices) {
            if (owner !== read) continue
            if (!a.canPin(window) || window.elapsed(now) || window.unlimited || window.metric == Metric.SPEND) continue
            val left = window.percentLeft?.takeIf { it in 0.0..100.0 } ?: continue
            val key = "$prefix${window.metric}:${window.name}"
            val previous = limits[key]?.takeIf { it.plan == a.plan }
            if (previous != null && at <= previous.at) continue
            val reset = window.resetsAt.takeIf { window.boundary == "reset" }
            val crossed = previous?.reset?.let { it <= at } == true
            val recovered = previous != null && previous.left < left && (
                crossed || previous.reset == null && (
                    previous.left <= config.warnAt && left > config.warnAt || previous.left == 0.0 && left > 0
                )
            )
            val band = config.levels.filter { left <= it }.minOrNull()
            val last = if (crossed || recovered) null else previous?.band
            val label = if (options.privacy) service else "$service · ${window.name.take(36)}"
            if (recovered && config.recovered) {
                events += Signal(Topic.QUOTA, "$label 额度已恢复", "最新剩余 ${percent(left)}")
            } else if (config.low && band != null && (last == null || band < last || left == 0.0 && (previous?.left ?: 0.0) > 0)) {
                val time = window.resetDescription(now)
                events += Signal(Topic.QUOTA, "$label 额度不足", listOf("剩余 ${percent(left)}", time)
                    .filter { it.isNotBlank() }.joinToString(" · "))
            }
            limits[key] = LimitMark(at, left, reset, listOfNotNull(band, last).minOrNull(), a.plan)
        }
        if (config.renewals) {
            val dates = buildList {
                addAll(a.info?.lots.orEmpty().filter { it.amount > 0 }.mapNotNull { it.expiresAt })
                addAll(a.info?.credits?.expirations.orEmpty())
                addAll(a.info?.credits?.grants.orEmpty().filter { it.left != 0L }.mapNotNull { it.ends })
                addAll(a.windows.filter { it.boundary == "expiry" }.mapNotNull { it.resetsAt })
            }.filter { it > now }.map { it.localDate() }.distinct()
            for (day in dates.filter { it <= expiry }) {
                once("credit:$prefix$day", day, Signal(Topic.RENEWAL, "$service 额度即将到期", "$day · 请检查积分和可用权益"))
            }
        }
    }
    if (config.budgetAlerts && config.hasBudget) for (row in budgets(now)) {
        if (row.sourceId != sourceId || row.spent < row.limit) continue
        val end = if (row.period == "今日") today else YearMonth.from(today).atEndOfMonth()
        val scope = if (row.account.isEmpty()) "Hub 估算" else "服务商消费"
        once("budget:${row.account.length}:${row.account}:${row.period}:$end:${row.currency}:${row.limit}", end,
            Signal(Topic.BUDGET, "${row.period}已达到预算", if (options.privacy) "打开应用查看预算状态"
                else "$scope ${row.amountText} · 预算 ${row.limitText}"))
    }
    if (server?.source?.id == sourceId && server?.error.isNullOrEmpty()) {
        if (config.renewals && server?.source?.publicStats == false && ledger != null) {
            // A 30-day lead from late January can reach March. Include the intervening month.
            val calendar = generateSequence(YearMonth.from(today)) { it.plusMonths(1) }
                .takeWhile { it <= YearMonth.from(expiry) }.flatMap { ledger.calendar(it) }
            calendar.filter { it.date in today..expiry && it.kind in listOf(BillKind.RENEW, BillKind.END) }
                .groupBy { it.date to it.kind }.forEach { (key, items) ->
                    val (date, kind) = key
                    once("plan:$kind:$date:${items.size}", date, Signal(Topic.RENEWAL,
                        "${items.size} 项订阅预计${kind.label}", "$date · 点按查看订阅日历", ledger = true))
                }
        }
    }
    return Evaluation(AlertMemory(limits, notices), events)
}

/** In-memory only. A disappearing session, a stale device or an idle observation never means completion. */
internal class TaskTracker {
    private data class Identity(val device: String, val key: String, val client: String)
    private data class Seen(val state: TaskStatus, val at: Long, val high: Boolean, val used: Long?)
    private val active = mutableMapOf<Identity, Seen>()
    private fun SessionRecord.identity() = Identity(deviceId, key, client)

    fun clear() = active.clear()

    fun observe(data: Saved, now: Long): List<Signal> {
        val rules = data.options.alerts
        if (!rules.taskAlerts || data.server?.source?.publicStats != false) {
            clear()
            return emptyList()
        }
        val hub = data.hub ?: return emptyList()
        if (!data.server?.error.isNullOrEmpty()) return emptyList()
        active.entries.removeAll { now - it.value.at !in 0..(6 * 3_600_000L) }
        val events = mutableListOf<Signal>()
        val live = mutableSetOf<Identity>()
        fun send(client: String, title: String, body: String) {
            events += Signal(Topic.TASK, "${publicName(client)} $title", body)
        }
        for (task in data.visibleTasks(now)) {
            if (task.status == TaskStatus.RECENT) continue
            val session = task.session?.takeIf { it.key.isNotBlank() } ?: continue
            val id = session.identity()
            live += id
            val prev = active[id]
            if (prev != null && prev.at > task.observedAt) continue
            val high = session.contextPercent?.let { it >= rules.contextLevel } ?: prev?.high ?: false
            if (task.status != prev?.state) {
                when (task.status) {
                    TaskStatus.RUNNING -> if (rules.running) send(task.client,
                        if (prev == null) "开始运行" else "继续运行", "已收到电脑端的运行状态")
                    TaskStatus.WAITING -> if (rules.waiting) send(task.client, "等待输入", "请回到电脑检查待确认的操作")
                    TaskStatus.RECENT -> Unit
                }
            }
            if (rules.context && high && prev?.high != true) {
                send(task.client, "上下文占用偏高", "已使用 ${percent(requireNotNull(session.contextPercent))}")
            }
            active[id] = Seen(task.status, task.observedAt, high, session.lastUsed)
        }
        val stale = hub.devices.filter { it.stale }.map { it.id }.toSet()
        for (row in hub.privateData?.periods?.get("today")?.sessions.orEmpty()) {
            val id = row.identity()
            if (row.ended != true || id in live || row.deviceId in stale) continue
            val seen = active[id] ?: continue
            if (row.lastUsed != null && (row.lastUsed > now || row.lastUsed < (seen.used ?: 0L))) continue
            active.remove(id)
            if (rules.completed) send(row.client, "本轮任务已结束", "电脑端已确认本轮结束")
        }
        return events
    }
}
