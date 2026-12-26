package io.github.tokenmonitor.mobile.model

import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.abs

// Subscription money uses hundredths even for currencies displayed without decimals.
// The calendar is a projection of the user's plan entries, not provider transactions.
data class PlanPeriod(
    val name: String, val minor: Long, val currency: String, val start: LocalDate,
    val stepMonths: Int, val renew: Boolean, val end: LocalDate? = null, val override: LocalDate? = null,
) {
    init { require(stepMonths in 1..288) }

    val stop get() = end ?: if (renew) null else start.plusMonths(stepMonths.toLong())
    val price get() = amount(minor / 100.0, currency)
    val interval get() = when (stepMonths) {
        1 -> "月"
        12 -> "年"
        else -> if (stepMonths % 12 == 0) "${stepMonths / 12} 年" else "$stepMonths 个月"
    }

    private fun indexNear(date: LocalDate) =
        (ChronoUnit.MONTHS.between(YearMonth.from(start), YearMonth.from(date)) / stepMonths).coerceAtLeast(0)

    // A moved renewal replaces its nearest scheduled renewal. It anchors later cycles.
    private val moved: Long? = override?.takeIf { it > start && (end == null && renew || end != null && it < end) }?.let {
        val before = indexNear(it).coerceAtLeast(1)
        val a = start.plusMonths(before * stepMonths)
        val b = start.plusMonths((before + 1) * stepMonths)
        if (abs(a.toEpochDay() - it.toEpochDay()) <= abs(b.toEpochDay() - it.toEpochDay())) before else before + 1
    }

    private fun date(index: Long): LocalDate =
        if (moved != null && index >= moved) requireNotNull(override).plusMonths((index - moved) * stepMonths)
        else start.plusMonths(index * stepMonths)

    fun next(from: LocalDate): LocalDate? {
        val until = stop
        if (until != null && from >= until) return null
        var i = (indexNear(from) - 2).coerceAtLeast(0L)
        while (date(i) < from) i++
        return date(i).takeIf { until == null || it < until }
    }
}

data class TopUp(val date: LocalDate, val minor: Long, val credit: Long? = null, val creditUnit: String = "")

data class SubscriptionEntry(
    val provider: String, val title: String, val account: String, val plans: List<PlanPeriod>,
    val currency: String, val topUps: List<TopUp> = emptyList(),
) {
    fun current(today: LocalDate) = plans.lastOrNull { it.start <= today && (it.stop ?: LocalDate.MAX) > today }
    fun next(today: LocalDate) = plans.mapNotNull { p -> p.next(today)?.let { it to p } }.minByOrNull { it.first }
}

enum class BillKind(val label: String) { START("开通"), RENEW("续费"), TOP_UP("充值"), END("到期") }
data class Bill(val date: LocalDate, val service: String, val name: String, val minor: Long,
                val unit: String, val kind: BillKind)

data class Ledger(val entries: List<SubscriptionEntry>, val updated: Long?) {
    fun calendar(month: YearMonth): List<Bill> = buildList {
        val start = month.atDay(1)
        val end = month.atEndOfMonth()
        for (row in entries) {
            val title = listOf(row.title, row.account).filter(String::isNotBlank).joinToString(" · ")
            row.topUps.filter { it.date in start..end }.forEach {
                add(Bill(it.date, title, "", it.minor, row.currency, BillKind.TOP_UP))
            }
            for ((index, plan) in row.plans.withIndex()) {
                var charge = plan.next(start)
                while (charge != null && charge <= end) {
                    add(Bill(charge, title, plan.name, plan.minor, plan.currency,
                        if (charge == plan.start) BillKind.START else BillKind.RENEW))
                    charge = plan.next(charge.plusDays(1))
                }
                val stop = plan.stop
                if (stop != null && stop in start..end && row.plans.getOrNull(index + 1)?.start != stop)
                    add(Bill(stop, title, plan.name, 0, plan.currency, BillKind.END))
            }
        }
    }.sortedBy { it.date }
}
