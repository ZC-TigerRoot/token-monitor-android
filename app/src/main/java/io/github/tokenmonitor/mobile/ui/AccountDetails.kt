package io.github.tokenmonitor.mobile.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.tokenmonitor.mobile.R
import io.github.tokenmonitor.mobile.model.*

@Composable
internal fun AccountDetails(account: Account, info: AccountInfo, now: Long) {
    var open by remember(account.id) { mutableStateOf(false) }
    val coupons = info.credits
    val action = when (info.action) {
        "accountVerification" -> "需要在服务商处验证账户"
        "appSessionEncrypted" -> "桌面端会话已加密，请在电脑端检查授权"
        else -> ""
    }
    if (action.isNotBlank()) Notice(action, Modifier.padding(top = 8.dp), warn = true)
    Row(Modifier.fillMaxWidth().clip(panel).clickable { open = true }.padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        when {
            coupons != null -> Column(Modifier.weight(1f)) {
                val next = coupons.next
                val expired = next != null && next <= now
                Text("额度重置券" + (coupons.count?.let { " · $it 次" } ?: ""),
                    fontWeight = FontWeight.SemiBold, color = colors.primary, fontSize = 14.sp)
                if (next != null) Caption(if (expired) "部分券已到期，数量待刷新" else "最近到期 ${next.clock(now, true)}")
            }
            info.lots.isNotEmpty() -> Text("${info.lots.size} 笔分批额度", modifier = Modifier.weight(1f),
                fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            else -> Caption(info.origin.ifBlank { if (info.hasReading) "更多用量" else "额度来源" }, Modifier.weight(1f))
        }
        Text("账户详情", fontSize = 13.sp, color = colors.primary, modifier = Modifier.padding(start = 6.dp))
        Glyph(R.drawable.ic_arrow, tint = colors.primary, size = 15.dp)
    }
    if (!open) return
    DetailSheet("${account.title} · 账户详情", { open = false }) {
        if (coupons != null) {
            Section("额度重置券")
            CardBody {
                coupons.count?.let { DataLine("上报数量", "$it 次") }
                val dates = (coupons.expirations + listOfNotNull(coupons.next)).distinct().sorted()
                dates.forEach { time -> DataLine(if (time <= now) "已到期" else "到期时间", time.clock(now, true)) }
                if (coupons.next != null && coupons.next <= now) Caption("到期后需等待新的额度读数。", tint = colors.error)
                coupons.grants.forEachIndexed { i, grant ->
                    HorizontalDivider(Modifier.padding(vertical = 12.dp), color = colors.outlineVariant)
                    Text(grant.label.ifBlank { "重置券 ${i + 1}" }, fontWeight = FontWeight.SemiBold)
                    grant.left?.let { DataLine("剩余次数", if (grant.total != null) "$it / ${grant.total}" else "$it") }
                    grant.starts?.let { DataLine("生效时间", it.clock(now, true)) }
                    grant.ends?.let { DataLine("到期时间", it.clock(now, true)) }
                    if (grant.clears.isNotEmpty()) DataLine("适用窗口", grant.clears.joinToString("、") { windowName(it, it) })
                    val state = when {
                        grant.ends != null && grant.ends <= now -> "已到期"
                        grant.starts != null && grant.starts > now -> "尚未生效"
                        grant.paused == true -> "已暂停"
                        grant.usable == true -> "当前可用"
                        grant.requiresLimit == true -> "需达到用量上限"
                        grant.usable == false -> "暂不可用"
                        else -> ""
                    }
                    if (state.isNotEmpty()) DataLine("状态", state)
                }
            }
        }
        if (info.lots.isNotEmpty()) {
            Section("分批额度")
            CardBody {
                info.lots.forEach { lot ->
                    DataLine(lot.expiresAt?.let { it.clock(now, true) + if (it <= now) " 已到期" else " 到期" } ?: "未提供日期",
                        amount(lot.amount, lot.currency))
                }
            }
        }
        info.usage?.let { stats ->
            Section(when (stats.period) {
                "today" -> "今日用量"
                "week" -> "周用量"
                "month" -> "月用量"
                "allTime" -> "累计用量"
                else -> "服务商用量"
            })
            CardBody {
                listOf("请求次数" to stats.requests, "今日 Token" to stats.today, "本周 Token" to stats.week,
                    "输入 Token" to stats.input, "输出 Token" to stats.output, "缓存读取" to stats.read,
                    "缓存写入" to stats.write, "总 Token" to stats.total).forEach { (label, count) ->
                    count?.let { DataLine(label, grouped(it)) }
                }
                stats.standardCost?.let { DataLine("标准费用", amount(it, info.currency.ifBlank { "USD" })) }
                stats.actualCost?.let { DataLine("实际费用", amount(it, info.currency.ifBlank { "USD" })) }
                stats.durationMs?.let { DataLine("平均响应耗时", "${rate(it)} ms") }
            }
        }
        val details = buildList {
            listOf("现金余额" to info.cash, "赠送余额" to info.gift, "搜索费用" to info.search,
                "网页抓取费用" to info.fetch).forEach { (name, value) ->
                if (value != null) add(name to amount(value, info.currency))
            }
            info.requests?.let { add("累计请求" to grouped(it)) }
            info.todayTokens?.let { add("今日 Token" to grouped(it)) }
            info.since?.let { add("开始跟踪" to it.clock(now, true)) }
            info.planUsed?.let { add("套餐已用" to amount(it, "")) }
            info.planLimit?.let { add("套餐上限" to amount(it, "")) }
            info.planPercent?.let { add("套餐使用率" to percent(it)) }
            add("套餐状态" to when (info.planStatus) { "active" -> "有效"; "expired" -> "过期"; else -> "" })
            add("用量日期" to info.usageDate)
            add("账户分组" to info.group)
            add("来源设备" to info.origin)
            val source = listOf(info.source, info.sourceDetail).filter { it.isNotBlank() && it != "unknown" }
            add("查询方式" to source.distinct().joinToString(" · "))
            add("工作区" to if (info.workspace == "personal") "个人" else info.workspace)
            add("地区" to when (info.region) { "cn" -> "国内"; "global", "en" -> "国际"; else -> info.region })
        }.filter { it.second.isNotBlank() }
        if (details.isNotEmpty()) CardBody {
            details.forEach { (name, value) -> DataLine(name, value) }
            if (info.partialMonth) Caption("本月消费从开始跟踪之日计算。")
        }
    }
}
