package io.github.tokenmonitor.mobile.network

import io.github.tokenmonitor.mobile.model.Window
import io.github.tokenmonitor.mobile.model.amount
import io.github.tokenmonitor.mobile.model.percent
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.math.RoundingMode

/** Vercel Token Pass 1.0.0. The top-level balance and total_used belong to a different pool. */
internal object VercelTokenPass {
    const val MAX_USD = 9_007_199_254_740_991.0
    private val decimal = Regex("""\d+(?:\.\d+)?""")
    private val timestamp = Regex("""\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d+)?(?:Z|[+-]\d{2}:\d{2})""",
        RegexOption.IGNORE_CASE)

    private fun JsonObject.dollars(key: String): Double? {
        val value = this[key] as? JsonPrimitive ?: return null
        if (value.isString && !decimal.matches(value.content.trim())) return null
        return value.number()?.takeIf { it in 0.0..MAX_USD }
    }

    private fun JsonObject.reset() = if (timestamp.matches(text("resets_at"))) time("resets_at") else null
    private fun Double.rounded() = toBigDecimal().setScale(12, RoundingMode.HALF_UP).toDouble()

    private fun Window.describe(source: String, idle: Boolean = false) = copy(detail = buildList {
        percentLeft?.let { add("剩余 ${percent(it)}") }
        used?.let { add("已用 ${amount(it, currency)}") }
        if (source.isNotBlank()) add(source)
        if (resetsAt == null) add(if (idle) "首次请求后开始计时" else "未返回重置时间")
    }.joinToString(" · "))

    fun read(body: JsonObject, monthlyGrant: Double): Quota {
        fun unavailable(): Nothing = throw Problem("Vercel 未返回可用的 Token Pass 额度，请稍后再试")
        val error = body["error"]
        if (error != null && error != JsonNull && error != JsonPrimitive(false)) unavailable()
        if (body["token_pass"] == JsonNull)
            return Quota(emptyList(), notice = "当前团队未开通 Token Pass，普通网关余额不计入套餐。")
        val pass = body.child("token_pass")?.takeIf { "remaining" in it } ?: unavailable()
        val balance = pass.dollars("remaining")
        val session = pass.child("window")
        val cap = session?.dollars("limit")?.takeIf { it > 0 }
        val spent = session?.dollars("used")

        // Standard plans grant 20% per fixed window. Never use a manual total to override a reported cap.
        val month = balance?.let {
            val candidate = cap?.let { (it * 5).rounded() } ?: monthlyGrant
            val total = candidate.takeIf { it > 0 && it >= balance }
            val source = when {
                total == null -> ""
                cap != null -> "月总额按 5 小时上限 × 5 推算"
                else -> "月总额为手动设置"
            }
            credit(balance, "USD", "月度余额", total, total?.let { (it - balance).rounded() }, resets = pass.reset())
                .describe(source)
        }
        val fiveHours = if (cap != null && spent != null) {
            val left = (cap - spent).coerceAtLeast(0.0).rounded()
            val idle = spent == 0.0 && session["started_at"] == JsonNull && session["resets_at"] == JsonNull
            credit(left, "USD", "5 小时额度", cap, spent, resets = session.reset()).describe("固定窗口", idle)
        } else null
        val notice = when {
            balance == null && fiveHours == null -> unavailable()
            balance == null -> "月度余额暂不可用"
            pass["window"] == JsonNull -> "当前没有 5 小时上限或窗口尚未开启"
            fiveHours?.remaining == null -> "5 小时额度暂不可用"
            balance < fiveHours.remaining -> "5 小时内实际可用的额度不能超过月度余额。"
            else -> ""
        }
        return Quota(listOfNotNull(month, fiveHours), plan = "团队共享", notice = notice)
    }
}
