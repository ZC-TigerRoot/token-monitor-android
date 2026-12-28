package io.github.tokenmonitor.mobile.network

import io.github.tokenmonitor.mobile.model.Spend
import io.github.tokenmonitor.mobile.model.Window
import io.github.tokenmonitor.mobile.model.amount
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import kotlin.math.roundToLong

/** Android port of ZC-TigerRoot's CodingPass 0.1.0 backend.cjs and usage.cjs (MIT). */
internal object CodingPass {
    private const val ORIGIN = "https://codingpass.ai"
    private const val MICRO = 1_000_000.0
    private val cookieName = Regex("[A-Za-z0-9!#$%&'*+.^_|~\\x60-]+")
    private val prefix = Regex("^cookie\\s*:\\s*", RegexOption.IGNORE_CASE)

    fun cookie(raw: String): String {
        val message = "请填写 CodingPass 控制台 Cookie，格式为名称=值，多个字段用分号分隔"
        if (raw.length > 16384) throw Problem(message)
        val parts = raw.trim().replaceFirst(prefix, "").split(';', '\n', '\r').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty() || parts.any { part ->
                '=' !in part || !part.substringBefore('=').matches(cookieName) || part.any { it !in ' '..'~' }
            }) throw Problem(message)
        return parts.joinToString("; ").also { if (it.length > 16384) throw Problem(message) }
    }

    suspend fun query(http: Transport, cookie: String, previousKey: String?): Quota = coroutineScope {
        val headers = mapOf("Cookie" to cookie, "Origin" to ORIGIN, "Referer" to "$ORIGIN/app")
        // Saves always verify the submitted Cookie. Older caches acquire a key on their first refresh.
        val profileKey = previousKey?.takeIf { it.isNotBlank() } ?: run {
            val state = http.get("$ORIGIN/api/auth/state", headers) { parse<JsonObject>(it) }
            val userId = state["userId"] as? JsonPrimitive
            if (userId?.isString != true || userId.content.isBlank())
                throw Problem("CodingPass 登录已失效，请更新控制台 Cookie", 401)
            hubKey("codingpass", userId.content)
        }
        val wallet = async {
            optional { withTimeoutOrNull(8_000) { http.post("$ORIGIN/api/app/wallet", "{}", headers).unwrap() } }
        }
        val usage = http.post("$ORIGIN/api/app/usage", """{"json":{}}""", headers).unwrap()
            ?: throw Problem("CodingPass 未返回套餐数据")
        read(usage, wallet.await()).copy(profileKey = profileKey)
    }

    private fun JsonObject.unwrap() = if (containsKey("json")) child("json") else this

    internal fun read(usage: JsonObject, wallet: JsonObject?): Quota {
        val quota = usage.child("quota")
        val live = usage.child("live")
        val subscription = usage.child("subscription")
        val layers = live?.rows("global").orEmpty().associateBy { it.text("layer") }
        val windows = mutableListOf<Window>()
        val notes = mutableListOf<String>()

        fun add(name: String, layer: String, key: String) {
            val row = layers[layer]
            val capKey = "limit${key}Micro"
            val usedKey = "used${key}Micro"
            val cap = quota?.num(capKey) ?: row?.num("limitMicro")
            val used = row?.num("usedMicro") ?: quota?.num(usedKey)
            if (cap == null || cap <= 0) {
                if (cap == 0.0 || quota?.get(capKey) == kotlinx.serialization.json.JsonNull ||
                    row?.get("limitMicro") == kotlinx.serialization.json.JsonNull) notes += "$name 不限额"
                return
            }
            val idle = key == "5h" && live != null && live.time("window5hStartAt") == null
            val reset = when {
                key == "5h" && live?.time("window5hStartAt") == null -> null
                key == "" -> row?.time("resetAt") ?: quota?.time("monthEnd")
                else -> row?.time("resetAt")
            }
            val spent = (used ?: 0.0).coerceAtLeast(0.0) / MICRO
            val limit = cap / MICRO
            windows += window(name, remaining = (limit - spent).coerceAtLeast(0.0), used = spent, limit = limit,
                currency = "USD", resets = reset, detail = if (idle) "窗口尚未开始" else "已用 " + amount(spent, "USD"))
        }
        add("5 小时", "global_5h", "5h")
        add("每周", "global_week", "Week")
        add("每月", "global_month", "")
        if (subscription == null && "subscription" in usage)
            notes += if (quota != null) "套餐正在开通中" else "当前没有生效的套餐"
        subscription?.time("periodEnd")?.let { notes += "本期结束 " + Instant.ofEpochMilli(it).toString().take(10) }
        val month = subscription?.num("quotaResetCredits")?.toInt() ?: 0
        val week = subscription?.num("quotaResetWeekCredits")?.toInt() ?: 0
        if (month > 0 || week > 0) notes += "可重置整期 $month 次、每周 $week 次"

        // The console rounds the basis-point exchange factor before applying it to both amounts.
        val rate = wallet?.num("rateBps")?.takeIf { it > 0 }
        val factor = if (rate != null) (MICRO / rate).roundToLong() / 100.0 else 1.0
        fun dollars(key: String) = wallet?.num(key)?.let { (it * factor).roundToLong() / MICRO }
        val balance = dollars("balanceMicro")
        val spend = if (balance == null) null else {
            windows += credit(balance, "USD", name = "按量钱包")
            wallet?.flag("paygEnabled")?.let { notes += if (it) "按量计费已开启" else "按量计费已关闭" }
            dollars("monthSpentMicro")?.let { Spend("USD", month = it) }
        }
        if (wallet == null && windows.isNotEmpty()) notes += "按量钱包暂不可用"
        return Quota(windows, subscription?.text("planName", "planCode").orEmpty().take(80), spend,
            notes.joinToString(" · "))
    }
}
