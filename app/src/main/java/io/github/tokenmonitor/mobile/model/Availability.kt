package io.github.tokenmonitor.mobile.model

enum class Availability(val label: String) {
    ERROR("需检查"), UNKNOWN("待刷新"), EMPTY("已受限"), LOW("即将受限"), GOOD("可用"), UNSCORED("仅供参考")
}

val Reading.observationTime get() = account.updated ?: connection.snapshot?.fetchedAt ?: 0L

/** A 5-hour limit and a weekly limit constrain the same account. Never add their percentages. */
fun Reading.bottleneck(now: Long): Window? = account.windows.asSequence()
    .filter { it.availableValue != null && !it.elapsed(now) }
    .minWithOrNull(compareBy<Window> { if (it.availableValue == 0.0) 0 else if (low(it)) 1 else if (it.percentLeft != null) 2 else 3 }
        .thenBy { it.sampleUnit }.thenBy { it.availableValue }.thenBy { it.resetsAt ?: Long.MAX_VALUE })

fun Reading.availability(now: Long): Availability {
    if (cached) return Availability.ERROR
    val limit = bottleneck(now)
    return when {
        account.status == "rateLimited" || limit?.availableValue == 0.0 -> Availability.EMPTY
        account.windows.any { it.metric != Metric.SPEND && !it.unlimited && it.elapsed(now) } -> Availability.UNKNOWN
        limit != null && low(limit) -> Availability.LOW
        limit != null || account.windows.any { it.unlimited && !it.elapsed(now) } -> Availability.GOOD
        else -> Availability.UNSCORED
    }
}

data class AccountGroup(val readings: List<Reading>, val primary: Reading, val choices: List<Choice>,
                        val focus: Choice?, val status: Availability, val nextReset: Long?) {
    val limit get() = focus?.window
    val merged get() = readings.size > 1
    internal val orderIds = readings.mapNotNull { it.account.takeIf(Account::identified)?.id }
    val preferred get() = when (status) {
        Availability.GOOD -> 0
        Availability.LOW -> 1
        Availability.EMPTY -> 2
        Availability.UNKNOWN -> 3
        Availability.ERROR -> 4
        Availability.UNSCORED -> 5
    }
}

private fun List<Reading>.combinedChoices(primary: Reading, now: Long): List<Choice> {
    val base = primary.account.windows.map { Choice(primary, it) }
    if (size == 1) return base
    // Keep duplicate labels within a single source separate. A supplemental window still owns
    // its original pin, history, timestamp and thresholds.
    fun Choice.key() = Triple(window.name, window.metric, window.currency)
    val result = base.toMutableList()
    for (other in sortedByDescending { it.observationTime }) {
        if (other === primary || other.cached) continue
        val extra = other.account.windows.filter { it.meaningful && !it.elapsed(now) }.map { Choice(other, it) }
        for ((key, values) in extra.groupBy { it.key() }) {
            val original = result.filter { it.key() == key }
            if (original.any { !it.window.elapsed(now) }) continue
            result.removeAll(original)
            result.addAll(values)
        }
    }
    return result
}

fun Saved.accountGroups(now: Long, entries: List<Reading> = readings,
                        merge: Boolean = options.mergeAccounts, order: QuotaOrder = options.order): List<AccountGroup> {
    // A credential match or a shared pool alone never establishes user identity.
    val grouped = if (merge) entries.withIndex().groupBy { (i, read) ->
        val a = read.account
        when {
            !a.identified -> "row:$i"
            read.fromHub -> "hub:${a.id}"
            a.matchedHubId != null && a.match?.kind == MatchKind.ACCOUNT -> "hub:${a.matchedHubId}"
            else -> "row:$i"
        }
    }.values.map { list -> list.map { it.value } } else entries.map { listOf(it) }
    val groups = grouped.map { rows ->
        val best = rows.minWith(compareBy<Reading> { it.cached }
            .thenBy { r -> r.account.windows.none { !it.elapsed(now) && it.meaningful } }
            .thenByDescending { it.observationTime }.thenBy { it.fromHub })
        val choices = rows.combinedChoices(best, now)
        val windows = choices.map { it.window }
        val combined = best.copy(account = best.account.copy(windows = windows))
        val limit = combined.bottleneck(now)
        AccountGroup(rows, best, choices, choices.find { it.window === limit }, combined.availability(now),
            windows.filter { it.boundary == "reset" && !it.elapsed(now) }.mapNotNull { it.resetsAt }.minOrNull())
    }
    return when (order) {
        QuotaOrder.DEFAULT -> groups
        QuotaOrder.AVAILABLE -> groups.sortedWith(compareBy<AccountGroup> { it.preferred }
            .thenBy { it.limit?.sampleUnit ?: "~" }.thenByDescending { it.limit?.availableValue })
        QuotaOrder.RESET -> groups.sortedWith(compareBy<AccountGroup> { it.primary.cached }.thenBy { it.nextReset ?: Long.MAX_VALUE })
        QuotaOrder.ISSUE -> groups.sortedWith(compareBy<AccountGroup> { it.status.ordinal }
            .thenBy { it.limit?.sampleUnit ?: "~" }.thenBy { it.limit?.availableValue })
        QuotaOrder.CUSTOM -> groups.inCustomOrder(options.quotaRanks)
    }
}

private val MonitorOptions.quotaRanks get() = customOrder.withIndex().associate { it.value to it.index }

private fun List<AccountGroup>.inCustomOrder(rank: Map<String, Int>): List<AccountGroup> {
    // A merged row keeps its place when a different source supplies the freshest reading.
    return sortedBy { row -> row.orderIds.minOfOrNull { rank[it] ?: rank.size } ?: Int.MAX_VALUE }
}

internal fun MonitorOptions.moveQuota(groups: List<AccountGroup>, item: AccountGroup, step: Int): MonitorOptions {
    // Use the latest saved order, including moves that haven't reached the UI yet.
    val rank = quotaRanks
    val rows = groups.inCustomOrder(rank).toMutableList()
    val from = rows.indexOfFirst { it.orderIds == item.orderIds }
    if (from < 0 || from + step !in rows.indices) return this
    rows.add(from + step, rows.removeAt(from))

    // Keep sources within merged rows together, and leave temporarily missing IDs in their slots.
    val visible = rows.flatMapTo(linkedSetOf()) { row -> row.orderIds.sortedBy { rank[it] ?: rank.size } }
    val reordered = visible.iterator()
    val result = (customOrder + visible).distinct().map { if (it in visible) reordered.next() else it }
    return copy(customOrder = result)
}

internal fun Saved.attentionChoice(now: Long): Choice? = accountGroups(now, merge = true, order = QuotaOrder.ISSUE)
    .filter { it.status in listOf(Availability.EMPTY, Availability.LOW, Availability.GOOD) }
    .sortedWith(compareBy<AccountGroup> { it.status.ordinal }.thenBy { it.limit?.percentLeft ?: 101.0 }
        .thenBy { it.nextReset ?: Long.MAX_VALUE })
    .firstNotNullOfOrNull { it.focus }
