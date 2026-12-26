package io.github.tokenmonitor.mobile.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.tokenmonitor.mobile.R
import io.github.tokenmonitor.mobile.data.Repository
import io.github.tokenmonitor.mobile.model.*
import java.time.LocalDate
import java.time.YearMonth

@Composable
internal fun LedgerScreen(hub: HubUsage, id: String, repo: Repository, now: Long, demo: Boolean, refresh: Int) {
    var retry by remember { mutableIntStateOf(0) }
    val stamp = hub.privateData?.subscriptionsUpdatedAt.orEmpty()
    val loaded = remote(id, Triple(refresh, retry, stamp)) {
        if (demo) Examples.ledger(now) else repo.inspect(id) { subscriptions(hub.preferences) }
    }
    val ledger = loaded.data
    val today = now.localDate()
    var offset by rememberSaveable { mutableIntStateOf(0) }
    var day by rememberSaveable(offset) { mutableIntStateOf(0) }
    val month = YearMonth.from(today).plusMonths(offset.toLong())
    val bills = remember(ledger, month) { ledger?.calendar(month).orEmpty() }
    var open by remember { mutableStateOf<SubscriptionEntry?>(null) }
    val rows = remember(ledger, today) {
        ledger?.entries.orEmpty().sortedBy { it.next(today)?.first ?: LocalDate.MAX }
    }
    AdaptiveFeed(first = {
        item { LoadStatus(loaded) { retry++ } }
        if (ledger != null && rows.isEmpty()) item {
            Empty(R.drawable.ic_wallet, "还没有订阅记录", "在电脑端录入套餐或充值记录并同步后，就能在这里查看。")
        }
        if (ledger != null && rows.isNotEmpty()) {
            item {
                CardBody {
                    MonthHeader(month, offset, { offset = it; day = 0 })
                    BillingCalendar(month, today, day, bills) { day = if (day == it) 0 else it }
                    HorizontalDivider(Modifier.padding(vertical = 12.dp), color = colors.outlineVariant)
                    val selected = bills.filter { day == 0 || it.date.dayOfMonth == day }
                    val sums = selected.filter { it.kind != BillKind.END }.groupBy { it.unit }
                    if (selected.isEmpty()) Caption("这个月没有账单事件。")
                    if (sums.isNotEmpty()) {
                        sums.forEach { (currency, events) ->
                            DataLine(if (day == 0) "本月计划与充值" else "所选日合计",
                                amount(events.sumOf { it.minor } / 100.0, currency))
                        }
                    }
                    selected.forEach { bill ->
                        Row(Modifier.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                            Pill("${bill.date.dayOfMonth} 日")
                            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                                Text(bill.service, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                Caption(listOf(bill.kind.label, bill.name).filter { it.isNotBlank() }.joinToString(" · "))
                            }
                            if (bill.kind != BillKind.END) Text(amount(bill.minor / 100.0, bill.unit),
                                fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        }
                    }
                }
            }
            item { Caption("从电脑端账本读取。续费日期和金额按套餐周期推算，请以实际扣款为准。点选亮起的日期可筛选。") }
        }
    }, second = {
        if (ledger != null && rows.isNotEmpty()) {
            item { Section("订阅与充值", ledger.updated?.let { "${it.clock(now, true)} 更新" }) }
            items(rows) { row ->
                val next = row.next(today)
                val plan = row.current(today) ?: next?.second ?: row.plans.lastOrNull()
                val top = row.topUps.firstOrNull()
                CardBody(Modifier.clip(shape).clickable { open = row }, padding = 15.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Logo(row.provider, 36.dp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(row.title, fontWeight = FontWeight.Bold)
                            Caption(listOf(row.account, plan?.name ?: "按量充值").filter { it.isNotBlank() }.joinToString(" · "))
                        }
                        Glyph(R.drawable.ic_arrow, size = 16.dp)
                    }
                    if (plan != null) {
                        DataLine("套餐价格", "${plan.price} / ${plan.interval}")
                        val stop = plan.stop
                        when {
                            next != null -> DataLine(if (next.first == next.second.start) "计划开通" else "预计续费",
                                next.first.caption(today) + " · " + next.second.price)
                            stop != null -> DataLine(if (stop <= today) "已到期" else "到期日", stop.toString())
                            else -> Caption("暂无预计续费信息")
                        }
                    } else if (top != null) {
                        DataLine("最近充值", amount(top.minor / 100.0, row.currency))
                        Caption("${top.date} · 共 ${row.topUps.size} 笔")
                    }
                }
            }
        }
    })
    open?.let { row -> DetailSheet("${row.title} · " + if (row.plans.isEmpty()) "充值记录" else "套餐历史", { open = null }) {
        row.plans.asReversed().forEach { plan ->
            CardBody {
                Text(plan.name.ifBlank { row.title }, fontWeight = FontWeight.Bold)
                DataLine("价格", "${plan.price} / ${plan.interval}")
                DataLine("生效日期", plan.start.toString())
                DataLine("自动续费", if (plan.renew) "开启" else "关闭")
                plan.stop?.let { DataLine("结束日期", it.toString()) }
                plan.override?.let { DataLine("指定续费日", it.toString()) }
            }
        }
        if (row.topUps.isNotEmpty()) CardBody {
            DataLine("累计充值", amount(row.topUps.sumOf { it.minor } / 100.0, row.currency))
            row.topUps.forEach { top ->
                HorizontalDivider(Modifier.padding(vertical = 6.dp), color = colors.outlineVariant)
                DataLine(top.date.toString(), amount(top.minor / 100.0, row.currency))
                top.credit?.let { DataLine("到账金额", amount(it / 100.0, top.creditUnit)) }
            }
        }
    } }
}

@Composable
private fun MonthHeader(month: YearMonth, offset: Int, select: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        GlyphButton(R.drawable.ic_back, "上个月", offset > -1200) { select(offset - 1) }
        Column(Modifier.weight(1f).clip(panel).clickable { select(0) }, horizontalAlignment = Alignment.CenterHorizontally) {
            Text("${month.year} 年 ${month.monthValue} 月", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Caption(if (offset == 0) "账单日历" else "回到本月")
        }
        GlyphButton(R.drawable.ic_arrow, "下个月", offset < 1200) { select(offset + 1) }
    }
}

@Composable
private fun BillingCalendar(month: YearMonth, today: LocalDate, picked: Int, bills: List<Bill>, select: (Int) -> Unit) {
    val first = month.atDay(1).dayOfWeek.value - 1
    val markers = bills.mapTo(mutableSetOf()) { it.date.dayOfMonth }
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        for (d in "一二三四五六日") Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { Caption("$d") }
    }
    for (week in 0 until (first + month.lengthOfMonth() + 6) / 7) {
        Row(Modifier.fillMaxWidth()) {
            for (column in 0..6) {
                val day = week * 7 + column - first + 1
                Box(Modifier.weight(1f).height(36.dp), contentAlignment = Alignment.Center) {
                    if (day !in 1..month.lengthOfMonth()) return@Box
                    val selected = picked == day
                    val hasBill = day in markers
                    val isToday = month.atDay(day) == today
                    val fill = when {
                        selected -> colors.primary
                        hasBill -> colors.primaryContainer
                        else -> colors.surface
                    }
                    val tint = if (selected) colors.onPrimary else if (isToday || hasBill) colors.primary else colors.onSurfaceVariant
                    Box(Modifier.size(32.dp).clip(CircleShape).background(fill)
                        .then(if (isToday) Modifier.border(1.dp, colors.primary, CircleShape) else Modifier)
                        .semantics { contentDescription = "${month.atDay(day)}" + if (hasBill) " 有账单" else "" }
                        .clickable(enabled = hasBill) { select(day) }, contentAlignment = Alignment.Center) {
                        Text(day.toString(), color = tint, fontSize = 13.sp, fontWeight = if (hasBill) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
        }
    }
}
