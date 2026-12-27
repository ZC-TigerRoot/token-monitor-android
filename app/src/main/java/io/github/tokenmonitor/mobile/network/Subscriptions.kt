package io.github.tokenmonitor.mobile.network

import io.github.tokenmonitor.mobile.model.*
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import java.net.URLEncoder

/** Fixed provider hosts. User/workspace identifiers may only supply a validated URL component. */
internal object Subscriptions {
    fun openCode(body: JsonObject): Quota {
        val usage = body.child("usage") ?: throw Problem("没有读到 OpenCode Go 套餐")
        val windows = buildList {
            for ((field, label) in listOf("rolling" to "约 5 小时", "weekly" to "每周", "monthly" to "每月")) {
                val row = usage.child(field)
                val used = row?.num("percent") ?: if (row?.text("status") == "rate-limited") 100.0 else null
                if (used != null) add(window(label, percentUsed = used, resets = row?.time("resetsAt")))
                else if (field != "monthly") throw Problem("未读到完整的 OpenCode Go 时段和周额度")
            }
        }
        return Quota(windows, "Go")
    }

    fun hermes(body: JsonObject, now: Long): Quota {
        if (body.text("error").isNotEmpty()) throw Problem("Nous Portal 未返回有效的账户信息")
        val plan = body.child("subscription")
        val access = body.child("paid_service_access")
        val purchased = access?.num("purchased_credits_remaining") ?: body.num("purchased_credits_remaining")
        val seen = mutableSetOf<String>()
        var allModels = false
        val windows = buildList {
            for (row in body.child("usage_window")?.rows("gauges").orEmpty()) {
                val id = row.text("id")
                val scope = row.text("scope")
                val used = row.num("used_bp") ?: continue
                if (id.isBlank() || scope !in setOf("all", "top_tier") || used !in 0.0..10_000.0 ||
                    used % 1.0 != 0.0 || !seen.add(id)) continue
                if (scope == "all") allModels = true
                val name = when (id) {
                    "day" -> "每日"
                    "week" -> "每周"
                    "month" -> "每月"
                    "top_tier" -> "大型模型"
                    else -> row.text("label").ifBlank { id }
                }
                val reset = row.num("resets_at_ms")?.toLong()?.takeIf { it in 1..(now + 366L * 86_400_000L) }
                add(window(name, percentUsed = used / 100, resets = reset))
            }
            if (allModels) {
                purchased?.let { add(credit(it, "USD", "已购余额")) }
            } else {
                clear()
                val cap = plan?.num("monthly_credits")
                val remaining = plan?.num("credits_remaining")
                if (cap != null && cap > 0 && remaining != null && remaining <= cap) {
                    add(window("每月额度", remaining = remaining, limit = cap, currency = "USD",
                        resets = plan.time("current_period_end")))
                }
                (access?.num("total_usable_credits") ?: purchased)?.let { add(credit(it, "USD")) }
            }
        }
        return Quota(windows, plan?.text("plan").orEmpty())
    }

    suspend fun cline(now: Long, get: suspend (String) -> JsonObject): Quota = coroutineScope {
        val users = "https://api.cline.bot/api/v1/users"
        val plan = try {
            get("$users/me/plan/usage-limits")
        } catch (e: Problem) {
            if (e.status !in setOf(404, 405)) throw e
            null
        }
        val planRows = plan?.takeIf { it.flag("success") == true }?.child("data")?.rows("limits").orEmpty()
            .associateBy { it.text("type").lowercase() }
        val windows = mutableListOf<Window>()
        for ((type, name) in listOf("five_hour" to "5 小时", "weekly" to "每周", "monthly" to "每月")) {
            val detail = planRows[type] ?: continue
            val used = detail.num("percentUsed", "percent_used") ?: continue
            windows += window(name, percentUsed = used, resets = detail.time("resetsAt", "resets_at"))
        }
        val profile = if (windows.isEmpty()) get("$users/me") else optional { get("$users/me") }
        val id = profile?.child("data")?.text("id")?.takeIf { it.matches(Regex("[a-zA-Z0-9_-]{1,120}")) }
        var spend: Spend? = null
        if (id != null) {
            val today = now.localDate()
            val wallet = async {
                optional { withTimeoutOrNull(8_000) { get("$users/$id/balance") } }
            }
            val daily = async {
                optional { withTimeoutOrNull(8_000) {
                    get("$users/$id/usages/daily?startDate=${today.withDayOfMonth(1)}&endDate=$today")
                } }
            }
            wallet.await()?.takeIf { it.flag("success") == true }?.child("data")
                ?.num("balance")?.takeIf { it >= 0 }?.let {
                    windows += credit(it / 1_000_000, "CREDITS", "账户积分")
                }
            // A free model can still carry its notional price. Cline reports costUsd in 1e-8 USD.
            val items = daily.await()?.takeIf { it.flag("success") == true }?.child("data")?.rows("items").orEmpty()
            val charged = items.filterNot { item ->
                listOf("aiModelName", "aiModelTypeName").any {
                    val model = item.text(it).lowercase()
                    model == "cline-free" || model.startsWith("cline-free/")
                }
            }.sumOf { it.num("costUsd")?.takeIf { amount -> amount > 0 } ?: 0.0 }
            if (charged > 0 && charged.isFinite()) spend = Spend("USD", month = charged / 100_000_000)
        }
        Quota(windows, if (planRows.isNotEmpty()) "ClinePass" else "", spend,
            profileKey = id?.let { hubKey("cline", it) })
    }

    suspend fun factory(now: Long, get: suspend (String) -> JsonObject): Quota {
        var base = "https://api.factory.ai"
        val me = try {
            get("$base/api/app/auth/me")
        } catch (e: Problem) {
            if (e.status !in setOf(404, 405)) throw e
            base = "https://app.factory.ai"
            get("$base/api/app/auth/me")
        }
        val user = me.child("userProfile")
        val id = user?.text("id").orEmpty().ifBlank { user?.child("workosUser")?.text("id").orEmpty() }
        val sub = me.child("organization")?.child("subscription")
        val plan = sub?.child("orbSubscription")?.child("plan")?.text("name").orEmpty()
            .ifBlank { sub?.text("factoryTier").orEmpty() }
        val bill = try {
            get("https://api.factory.ai/api/billing/limits")
        } catch (e: Problem) {
            if (e.status !in setOf(404, 405, 403)) throw e
            null
        }
        val limits = bill?.child("limits")
        val windows = mutableListOf<Window>()
        if (bill?.flag("usesTokenRateLimitsBilling") == true && limits?.child("standard") != null) {
            val kinds = mapOf("fiveHour" to "5 小时", "weekly" to "每周", "monthly" to "每月")
            for ((pool, prefix) in listOf("standard" to "", "core" to "Core · ")) {
                val selection = limits.child(pool) ?: continue
                if (pool == "core" && kinds.keys.none { key ->
                        val entry = selection.child(key)
                        (entry?.num("usedPercent") ?: 0.0) > 0 || entry?.time("windowEnd") != null ||
                            entry?.num("secondsRemaining") != null
                    }) continue
                for ((field, label) in kinds) {
                    val row = selection.child(field) ?: continue
                    val used = row.num("usedPercent") ?: continue
                    val seconds = row.num("secondsRemaining")
                    val end = row.time("windowEnd")
                    val reset = seconds?.takeIf { it in 0.001..31_622_400.0 }?.let { now + (it * 1000).toLong() }
                        ?: end?.takeIf { it > now }
                    val expired = seconds == null && end != null && end <= now
                    windows += window(prefix + label, percentUsed = if (expired) 0.0 else used, resets = reset)
                }
            }
            bill.num("extraUsageBalanceCents")?.let {
                windows += credit(it.coerceAtLeast(0.0) / 100, "USD", "额外余额")
            }
        } else {
            val suffix = if (id.isBlank()) "" else "&userId=${URLEncoder.encode(id, "UTF-8")}"
            val usage = get("$base/api/organization/subscription/usage?useCache=true$suffix").child("usage")
            for (field in listOf("standard", "premium")) {
                val bucket = usage?.child(field) ?: continue
                val ratio = bucket.num("usedRatio")
                val used = bucket.num("userTokens")
                val total = bucket.num("totalAllowance")?.takeIf { it > 0 && it <= 1e12 }
                val percent = when {
                    ratio != null && ratio in -0.001..1.001 && !(ratio == 0.0 && (used ?: 0.0) > 0 && total != null) -> ratio * 100
                    total != null && used != null -> 100 * (used / total)
                    total == null && ratio != null && ratio in -0.1..100.1 -> ratio
                    else -> continue
                }
                windows += window(field.replaceFirstChar { it.uppercase() }, percentUsed = percent,
                    used = used, limit = total, resets = usage.time("endDate"))
            }
        }
        return Quota(windows, plan, profileKey = id.takeIf { it.isNotBlank() }?.let { hubKey("factory", it) })
    }
}
