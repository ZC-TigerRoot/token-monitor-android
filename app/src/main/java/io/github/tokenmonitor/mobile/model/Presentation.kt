package io.github.tokenmonitor.mobile.model

import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

fun grouped(value: Long): String = String.format(Locale.US, "%,d", value)

private fun number(value: Double, pattern: String): String =
    DecimalFormat(pattern, DecimalFormatSymbols.getInstance(Locale.US)).apply {
        roundingMode = RoundingMode.HALF_UP
    }.format(value)

fun compact(value: Long): String = when {
    value >= 999_995_000_000L -> number(value / 1e12, "0.##") + "T"
    value >= 999_995_000L -> number(value / 1e9, "0.##") + "B"
    value >= 999_995L -> number(value / 1e6, "0.##") + "M"
    value >= 1000 -> number(value / 1e3, "0.##") + "K"
    else -> value.toString()
}

fun amount(value: Double, currency: String, short: Boolean = false): String {
    val symbol = when (currency) {
        "USD" -> "$"
        "CNY" -> "¥"
        else -> ""
    }
    val suffix = when (currency) {
        "USD", "CNY", "" -> ""
        "CREDITS" -> " 积分"
        else -> " $currency"
    }
    val digits = when {
        short && value >= 10000 -> compact(value.toLong())
        value != 0.0 && abs(value) < 0.0001 -> if (value > 0) "<0.0001" else ">-0.0001"
        currency.isEmpty() || currency == "CREDITS" -> number(value, "#,##0.####")
        value != 0.0 && abs(value) < .01 -> number(value, "#,##0.00##")
        else -> number(value, "#,##0.00")
    }
    return "$symbol$digits$suffix"
}

fun cost(value: Double?, unpriced: Long = 0, short: Boolean = false): String =
    if (value == null) "—" else (if (unpriced > 0) "≥ " else "") + amount(value, "USD", short)

fun percent(value: Double): String = when {
    value > 0 && value < .1 -> "<0.1%"
    value in 99.95..99.999999999 -> ">99.9%"
    else -> number(value, "0.#") + "%"
}

fun Window.headline(short: Boolean = false): String = when {
    unlimited -> "不限量"
    metric == Metric.SPEND && used != null -> amount(used, currency, short)
    metric == Metric.CREDITS && remaining != null -> amount(remaining, currency, short)
    percentLeft != null -> percent(percentLeft)
    remaining != null -> amount(remaining, currency, short)
    used != null -> "已用 " + amount(used, currency, short)
    else -> "—"
}

fun Window.caption() = when {
    unlimited -> name
    metric == Metric.SPEND -> "$name · 已用"
    metric == Metric.QUOTA && (percentLeft != null || remaining != null) -> "${name}剩余"
    else -> name
}

val Window.meterValue get() = percentLeft?.let { if (metric == Metric.SPEND) 100 - it else it }

fun Window.resetDescription(now: Long): String {
    val time = resetsAt ?: return ""
    val label = when (boundary) {
        "expiry" -> "到期"
        "mixed" -> "重置或到期"
        else -> "重置"
    }
    if (time <= now) return if (boundary == "expiry") "已到期" else "待刷新"
    val remainingMinutes = (time - now + 59999) / 60000
    val h = remainingMinutes / 60
    val m = remainingMinutes % 60
    val suffix = when {
        h >= 24 -> "${h / 24}天" + (if (h % 24 == 0L) "" else "${h % 24}小时")
        h > 0L -> "${h}小时" + (if (m == 0L) "" else "${m}分")
        else -> "${m}分钟"
    }
    return "${suffix}后$label"
}

fun Long.clock(now: Long = System.currentTimeMillis(), includeDate: Boolean = false): String {
    val stamp = Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault())
    val fmt = when {
        stamp.year != now.localDate().year -> "yy/MM/dd HH:mm"
        includeDate || stamp.toLocalDate() != now.localDate() -> "MM/dd HH:mm"
        else -> "HH:mm"
    }
    return stamp.format(DateTimeFormatter.ofPattern(fmt, Locale.CHINA))
}

fun LocalDate.caption(today: LocalDate): String = when (this) {
    today -> "今天"
    today.minusDays(1) -> "昨天"
    else -> format(DateTimeFormatter.ofPattern(if (year == today.year) "M 月 d 日" else "yyyy/MM/dd", Locale.CHINA))
}

fun Account.problem() = when {
    status == "unauthorized" -> "需要重新授权"
    status == "sourceRateLimited" -> "查询受限"
    status == "rateLimited" -> "额度受限"
    status == "unavailable" || status == "error" -> "上游暂不可用"
    status == "disabled" || status == "notConfigured" -> "未启用"
    stale -> "上报已过期"
    else -> ""
}

data class Choice(val entry: Reading, val window: Window) {
    val pin get() = Pin(entry.account.id, window.name)
}

fun Saved.choices(): List<Choice> = readings.flatMap { r -> r.account.windows.map { Choice(r, it) } }

fun Saved.selected(now: Long): Choice? {
    val all = choices()
    // Never substitute another account for a manually selected one.
    if (pin != null) return all.firstOrNull { it.pin == pin && it.entry.account.canPin(it.window) }
    if (options.attentionWidget) attentionChoice(now)?.let { return it }
    return all.minByOrNull {
        (if (it.entry.cached || it.window.elapsed(now)) 4 else 0) +
            (if (it.window.metric == Metric.SPEND) 2 else 0) +
            (if (it.entry.fromHub) 1 else 0)
    }
}
