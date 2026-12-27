package io.github.tokenmonitor.mobile.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.OutputStream
import java.time.YearMonth

/** Explicit allow-list. Do not serialize Saved, Source, SessionRecord, or arbitrary service metadata. */
@Serializable
internal data class ReportRow(
    val kind: String,
    val date: String,
    val tokens: Long? = null,
    val estimatedUsd: Double? = null,
    val partialCost: Boolean? = null,
    val activeMs: Long? = null,
    val calls: Long? = null,
    val service: String? = null,
    val account: Int? = null,
    val origin: String? = null,
    val window: String? = null,
    val remainingPct: Double? = null,
    val remaining: Double? = null,
    val used: Double? = null,
    val currency: String? = null,
    val observedAt: Long? = null,
    val unlimited: Boolean? = null,
    val resetsAt: Long? = null,
) {
    fun cells() = listOf(kind, date, tokens, estimatedUsd, partialCost, activeMs, calls, service,
        account, origin, window, remainingPct, remaining, used, currency, observedAt, unlimited, resetsAt)
}

private val safeLabel = Regex("([0-9]{1,4} (分钟|小时|天)|每周|每月|每日|每年|当前时段|账单周期|额度|可用额度|可用余额|已购余额|额外消费|令牌额度|密钥额度|套餐余额|积分|余额|5h)")

internal fun Saved.reportRows(month: YearMonth?): List<ReportRow> = buildList {
    val money = options.report.showCost && !options.privacy
    fun accepts(day: String) = month == null || day.startsWith(month.toString())
    hub?.calendar()?.filter { accepts(it.date) }?.sortedBy { it.date }?.forEach { day ->
        add(ReportRow("usage", day.date, day.usage.tokens, day.usage.cost.takeIf { money },
            (day.usage.unpriced > 0).takeIf { money }, day.activeMs, day.messages))
    }
    val monthly = hub?.let { summary ->
        val rows = summary.months.associateBy { it.month }.toMutableMap()
        val key = summary.date.take(7)
        summary.month?.let { live ->
            rows[key] = MonthUsage(key, live, rows[key]?.activeMs, rows[key]?.messages)
        }
        rows.values
    }.orEmpty()
    monthly.filter { accepts(it.month) }.sortedBy { it.month }.forEach { row ->
        add(ReportRow("month", row.month, row.usage.tokens, row.usage.cost.takeIf { money },
            (row.usage.unpriced > 0).takeIf { money }, row.activeMs, row.messages))
    }
    var number = 0
    for (link in connections) for ((id, records) in link.records) {
        val account = link.snapshot?.accounts?.find { it.id == id } ?: continue
        number++
        val provider = publicName(account.provider)
        val source = if (link.source.service.isHub) "Hub" else "Direct"
        val aliases = mutableMapOf<String, String>()
        fun alias(name: String): String = if (safeLabel.matches(name)) name
            else aliases.getOrPut(name) { "窗口 ${aliases.size + 1}" }
        for (row in records.filter { accepts(it.date) }.sortedBy { it.date }) {
            val base = ReportRow("quota", row.date, service = provider, account = number,
                origin = source, observedAt = row.observedAt)
            for (window in row.windows) {
                if (!money && window.percentLeft == null && !window.unlimited) continue
                add(base.copy(window = alias(window.name), remainingPct = window.percentLeft,
                    remaining = window.remaining.takeIf { money }, used = window.used.takeIf { money },
                    currency = window.currency.takeIf { money && it.matches(Regex("[A-Z]{3,10}")) },
                    resetsAt = window.resetsAt, unlimited = window.unlimited))
            }
            if (money) row.spend?.let { spend ->
                listOf("today" to spend.today, "week" to spend.week, "month" to spend.month,
                    "lifetime" to spend.lifetime).forEach { (period, value) ->
                    if (value != null) add(base.copy(kind = "spend", window = period, used = value,
                        currency = spend.currency.takeIf { it.matches(Regex("[A-Z]{3,10}")) }))
                }
            }
        }
    }
}

internal enum class ReportFormat(val mime: String) {
    CSV("text/csv"), JSON("application/json"), PNG("image/png")
}

internal fun writeReportRows(rows: List<ReportRow>, format: ReportFormat, stream: OutputStream) {
    val writer = stream.bufferedWriter(Charsets.UTF_8)
    when (format) {
        ReportFormat.CSV -> {
            writer.write("\uFEFFkind,date,tokens,estimatedUsd,partialCost,activeMs,calls,service,account,origin,window,remainingPct,remaining,used,currency,observedAt,unlimited,resetsAt\r\n")
            for (row in rows) {
                writer.write(row.cells().joinToString(",") { cell ->
                    when (cell) {
                        null -> ""
                        is String -> {
                            val text = if (cell.trimStart().firstOrNull() in listOf('=', '+', '-', '@')) "'$cell" else cell
                            "\"" + text.replace("\"", "\"\"") + "\""
                        }
                        else -> cell.toString()
                    }
                })
                writer.write("\r\n")
            }
        }
        ReportFormat.JSON -> {
            writer.write("[\n")
            rows.forEachIndexed { index, row ->
                if (index > 0) writer.write(",\n")
                writer.write(Json.encodeToString(row))
            }
            writer.write("\n]\n")
        }
        ReportFormat.PNG -> error("PNG requires the monthly summary")
    }
    writer.flush()
}
