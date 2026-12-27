package io.github.tokenmonitor.mobile.network

import io.github.tokenmonitor.mobile.model.*
import kotlinx.serialization.json.JsonObject
import kotlin.math.pow

/** Query results only. No login flows, refresh tokens, writes or local-desktop discovery. */
internal data class Quota(
    val windows: List<Window>,
    val plan: String = "",
    val spend: Spend? = null,
    val notice: String = "",
    val info: AccountInfo? = null,
    val profileKey: String? = null,
)

internal object Plans {
    fun codex(body: JsonObject): Quota {
        val windows = mutableListOf<Window>()
        fun addLimits(group: JsonObject?, feature: String = "") {
            for (key in listOf("primary", "secondary")) {
                val data = group?.child("${key}_window", "${key}Window", key) ?: continue
                val percent = data.num("used_percent", "usedPercent") ?: continue
                val seconds = data.num("limit_window_seconds", "limitWindowSeconds")?.toLong()
                val minutes = seconds?.div(60) ?: data.num("window_duration_mins", "windowDurationMins")?.toLong()
                val kind = when {
                    minutes == 43200L -> "billing"
                    minutes != null && minutes >= 10080 -> "weekly"
                    minutes != null && minutes >= 1440 -> "daily"
                    minutes == 300L -> "session"
                    key == "secondary" -> "weekly"
                    else -> "session"
                }
                val name = listOf(feature, windowName("", kind, minutes)).filter { it.isNotBlank() }.joinToString(" · ")
                windows += window(name, percentUsed = percent,
                    resets = data.time("reset_at", "resetAt", "resetsAt", "resets_at"))
            }
        }
        val main = body.child("rate_limit", "rateLimit", "rateLimits", "rate_limits")
        addLimits(main)
        for (feature in body.rows("additional_rate_limits", "additionalRateLimits")) {
            val id = feature.text("metered_feature", "meteredFeature")
            if (id.isNotEmpty() && id != "codex") {
                addLimits(feature.child("rate_limit", "rateLimit"), feature.text("limit_name", "limitName").ifBlank { id })
            }
        }
        val credits = main?.child("credits") ?: body.child("credits")
        if (credits != null) {
            val balance = credits.num("balance")?.takeIf { it >= 0 }
            val unlimited = credits.flag("unlimited") == true
            if (unlimited || (balance != null && (balance > 0 || credits.flag("has_credits") == true || credits.flag("hasCredits") == true)))
                windows += credit(balance, "CREDITS", "积分", unlimited = unlimited)
        }
        val resets = (body.child("rateLimitResetCredits", "rate_limit_reset_credits")
            ?: main?.child("rateLimitResetCredits", "rate_limit_reset_credits"))?.resetCredits()
        return Quota(windows, body.text("plan_type", "planType").replaceFirstChar { it.uppercase() },
            info = resets?.let { AccountInfo(credits = it) })
    }

    fun claude(body: JsonObject, now: Long = System.currentTimeMillis()): Quota {
        val windows = mutableListOf<Window>()
        fun add(data: JsonObject?, name: String) {
            val used = data?.num("usedPercent", "used_percent", "utilization", "percent") ?: return
            windows += window(name, percentUsed = used, resets = data.time("resets_at", "resetsAt"))
        }
        add(body.child("five_hour", "fiveHour"), "5 小时")
        add(body.child("seven_day", "sevenDay"), "每周")
        for (model in listOf("sonnet", "opus", "oauth_apps", "cowork")) {
            add(body.child("seven_day_$model"), "每周 · " + model.replace('_', ' ').replaceFirstChar { it.uppercase() })
        }
        for (entry in body.rows("limits")) {
            val model = entry.child("scope")?.child("model")?.text("display_name").orEmpty()
            if (entry.text("kind") == "weekly_scoped" && model.isNotBlank() &&
                windows.none { it.name.endsWith("· $model", true) }) add(entry, "每周 · $model")
        }

        val spend = body.child("spend")
        val extra = body.child("extra_usage", "extraUsage")
        if (spend?.flag("enabled") == true || extra?.flag("is_enabled") == true || extra?.flag("isEnabled") == true) {
            fun money(key: String, legacy: String): Double? {
                val obj = spend?.child(key)
                val value = obj?.num("amount_minor", "amountMinor")
                val exp = if (value != null) obj.num("exponent") else extra?.num("decimal_places", "decimalPlaces")
                val scale = (exp ?: 2.0).takeIf { it in 0.0..12.0 } ?: return null
                return (value ?: extra?.num(legacy))?.div(10.0.pow(scale))
            }
            val used = money("used", "used_credits")
            val cap = money("limit", "monthly_limit")
            val currency = spend?.child("used")?.text("currency").orEmpty().ifBlank {
                extra?.text("currency").orEmpty().ifBlank { "USD" }
            }.uppercase()
            if (used != null) windows += window("额外消费", used = used, limit = cap, currency = currency,
                metric = Metric.SPEND, meter = cap != null)
        }
        val grants = body.child("cedar_ember")?.resetCredits()?.grants.orEmpty().filter {
            (it.left ?: 0) > 0 && (it.ends == null || it.ends > now)
        }
        val dates = grants.mapNotNull { it.ends }.distinct().sorted()
        val account = body.child("account")?.text("uuid", "id").orEmpty().ifBlank { body.text("account_uuid") }
        val org = body.child("organization")?.text("uuid", "id").orEmpty().ifBlank { body.text("organization_uuid") }
        val profile = if (account.isNotBlank() && org.isNotBlank())
            hubKey("claude-account", "account:$account:organization:$org") else null
        return Quota(windows, info = if (grants.isEmpty()) null else AccountInfo(
            credits = ResetCredits(grants.sumOf { it.left ?: 0 }, dates.firstOrNull(), dates, grants)),
            profileKey = profile)
    }

    fun copilot(body: JsonObject): Quota {
        val reset = body.time("quota_reset_date", "quotaResetDate")
        val snapshots = body.child("quota_snapshots", "quotaSnapshots")
        val limits = body.child("monthly_quotas", "monthlyQuotas")
        val left = body.child("limited_user_quotas", "limitedUserQuotas")
        val windows = buildList {
            for ((key, legacy, label) in listOf(
                Triple("premium_interactions", "completions", "Premium"),
                Triple("chat", "chat", "Chat"),
            )) {
                val snapshot = snapshots?.child(key)
                val unlimited = snapshot?.flag("unlimited") == true
                val value = window(label, left = snapshot?.num("percent_remaining", "percentRemaining"),
                    remaining = snapshot?.num("remaining") ?: left?.num(legacy),
                    limit = snapshot?.num("entitlement") ?: limits?.num(legacy),
                    resets = reset.takeUnless { unlimited }, unlimited = unlimited)
                if (value.meaningful) add(value)
            }
        }
        if (windows.isEmpty() && body.flag("token_based_billing") == true) throw Problem("该 Copilot 账户按量计费，没有可读的配额窗口")
        return Quota(windows, body.text("copilot_plan", "copilotPlan"))
    }

    fun ollama(body: JsonObject): Quota {
        val included = body.child("included")
        val windows = buildList {
            for ((key, label) in listOf("session" to "5 小时", "weekly" to "每周")) {
                val tier = included?.child(key) ?: continue
                val remaining = tier.num("remaining_percent") ?: continue
                add(window(label, left = remaining, resets = tier.time("resets_at")))
            }
            val cap = included?.num("allowance_usd")?.takeIf { it > 0 }
            val balance = included?.num("balance_usd")
            if (isEmpty() && cap != null && balance != null)
                add(credit(balance.coerceAtLeast(0.0), "USD", "套餐余额", cap, resets = included.child("period")?.time("until")))
            body.child("purchased")?.num("balance_usd")?.let { add(credit(it, "USD", "已购余额")) }
        }
        return Quota(windows)
    }

    fun miniMax(body: JsonObject, international: Boolean, wallet: Boolean): Quota {
        val code = body.child("base_resp")?.num("status_code")?.toInt()
        if (code == 1004) throw Problem("密钥无效或站点不匹配，请检查 MiniMax 所在区域", 401)
        if (code != null && code != 0) throw Problem("MiniMax 暂时无法提供额度")
        if (wallet) {
            val balance = body.num("available_amount") ?: throw Problem("未返回可用余额")
            return Quota(listOf(credit(balance, if (international) "USD" else "CNY")), "按量付费")
        }
        val data = body.child("data")?.takeIf { it.containsKey("model_remains") } ?: body
        val general = data.rows("model_remains").firstOrNull { it.text("model_name") == "general" }
        val windows = buildList {
            if (general != null) {
                for ((key, label, end) in listOf(
                    Triple("current_interval", "5 小时", "end_time"),
                    Triple("current_weekly", "每周", "weekly_end_time"),
                )) {
                    val percent = general.num("${key}_remaining_percent") ?: continue
                    if (general.num("${key}_status") == 3.0 && percent >= 100) continue
                    add(window(label, left = percent, resets = general.time(end)))
                }
            }
        }
        return Quota(windows, "Token Plan")
    }

    fun devin(body: JsonObject): Quota {
        // Current fields express 1 as 1%, while older nested ratios express 1 as 100%.
        fun legacyPercent(value: Double): Double = if (value <= 1.0) value * 100 else value
        fun quota(kind: String, title: String): Window? {
            if (body.flag("has_quota_allocation") == false || body.flag("hide_${kind}_quota") == true) return null
            val current = body.num("${kind}_percentage")
            if (current != null) return window(title,
                percentUsed = if (current < 1.0) current * 100 else current,
                resets = body.time("${kind}_reset_at"))
            val keys = arrayOf(kind, "${kind}_quota", "${kind}_usage", "${kind}_limit")
            for (parent in listOfNotNull(body, body.child("quota"), body.child("usage"), body.child("limits"))) {
                val row = parent.child(*keys)
                // A scalar daily_limit or weekly_limit represents capacity, not use.
                val scalar = parent.num(kind, "${kind}_usage", "${kind}_used_percent")
                val usedPercent = row?.num("used_percent", "usedPercent", "usage_percent", "usagePercent",
                    "percent_used", "percentUsed", "percent") ?: scalar
                val left = row?.num("remaining_percent", "remainingPercent", "percent_remaining", "percentRemaining")
                val used = row?.num("used", "usage", "used_count", "usedCount", "consumed")
                val total = row?.num("limit", "quota", "total", "max")?.takeIf { it > 0.0 }
                val remaining = row?.num("remaining", "left", "available")
                val ratio = when {
                    usedPercent != null -> legacyPercent(usedPercent)
                    left != null -> 100 - legacyPercent(left)
                    total != null && used != null -> 100 * (used / total)
                    total != null && remaining != null -> 100 * (1 - remaining / total)
                    else -> continue
                }
                return window(title, percentUsed = ratio, resets = row?.time("reset_at", "resets_at", "resetAt", "resetsAt")
                    ?: parent.time("${kind}_reset_at"))
            }
            return null
        }
        val balance = body.num("overage_balance")?.takeIf { it >= 0 }
            ?: body.num("overage_balance_cents")?.takeIf { it >= 0 }?.div(100)
        return Quota(listOfNotNull(quota("daily", "每日"), quota("weekly", "每周"),
            balance?.let { credit(it, "USD", "额外余额") }),
            body.text("plan_name", "planName").ifBlank { body.child("plan")?.text("name", "slug").orEmpty() })
    }

    fun glm(quota: JsonObject?, balance: JsonObject?, international: Boolean): Quota {
        val data = quota?.child("data")
        val usage = mutableListOf<Pair<Long?, Window>>()
        var mcp: Window? = null
        val windows = buildList {
            data?.rows("limits").orEmpty().forEach { row ->
                val type = row.text("type", "limit_type").uppercase()
                if (type !in setOf("TOKENS_LIMIT", "TIME_LIMIT", "CREDIT_LIMIT")) return@forEach
                val total = row.num("usage")?.takeIf { it > 0 }
                val remaining = row.num("remaining")
                val used = listOfNotNull(row.num("currentValue", "current_value"),
                    if (total != null && remaining != null) total - remaining else null).maxOrNull()
                val percent = if (total != null && used != null) (used / total) * 100
                    else row.num("percentage", "usedPercent", "used_percent") ?: return@forEach
                val minutes = row.num("number")?.takeIf { it in 1.0..525600.0 }?.toLong()?.times(when (row.num("unit")?.toInt()) {
                    5 -> 1L
                    3 -> 60L
                    1 -> 1440L
                    6 -> 10080L
                    else -> 0L
                })?.takeIf { it > 0 }
                val reset = row.time("nextResetTime", "next_reset_time")
                if (type == "TIME_LIMIT") {
                    // MCP can carry a one-minute marker despite being billed monthly.
                    mcp = window("MCP · 每月", percentUsed = percent, remaining = remaining, resets = reset)
                } else {
                    usage += minutes to window("每周", percentUsed = percent, resets = reset)
                }
            }
            // Match the desktop client's short and long windows, independent of wire order.
            usage.sortBy { it.first ?: Long.MAX_VALUE }
            val short = usage.size >= 2 || (usage.firstOrNull()?.first ?: Long.MAX_VALUE) <= 360L
            if (short) add(usage.first().second.copy(name = "5 小时"))
            if (usage.size >= 2 || !short) usage.lastOrNull()?.let { add(it.second) }
            mcp?.let { add(it) }
            balance?.child("data")?.num("availableBalance")?.let {
                add(credit(it.coerceAtLeast(0.0), if (international) "USD" else "CNY"))
            }
        }
        return Quota(windows, data?.text("planName", "plan_name", "packageName", "plan", "level").orEmpty())
    }

    fun kimi(payload: JsonObject): Quota {
        val body = payload.child("data") ?: payload
        val windows = linkedMapOf<String, Window>()
        fun add(detail: JsonObject, name: String, period: JsonObject? = null) {
            val used = detail.num("used", "usedValue", "used_value", "usedAmount", "currentValue", "current_value", "consumed")
            val limit = detail.num("limit", "limitValue", "limit_value", "total", "quota", "max")?.takeIf { it > 0 }
            val remaining = detail.num("remaining", "remainingValue", "remaining_value")
            val percent = when {
                used != null && limit != null -> 100 * (used / limit)
                remaining != null && limit != null -> 100 * (1 - remaining / limit)
                else -> detail.num("percent", "percentage", "usedPercent", "used_percent", "usagePercentage") ?: return
            }
            fun JsonObject.reset() = time("resetTime", "reset_time", "resetAt", "reset_at")
            windows.putIfAbsent(name, window(name, percentUsed = percent, resets = detail.reset() ?: period?.reset()))
        }
        body.child("usage")?.let {
            val name = it.text("name", "label", "title")
            add(it, if ("小时" in name || name.contains("hour", true)) "5 小时" else "每周")
        }
        val items = body.rows("limits", "limitInfos", "limit_infos", "rateLimits", "rate_limits", "windows").map { item ->
            val period = item.child("window", "period", "rateLimit", "timeWindow") ?: item
            val unit = period.text("timeUnit", "time_unit", "unit", "windowUnit").uppercase()
            val duration = period.num("duration", "windowDuration", "window_duration", "size", "value")
            val multiplier = when {
                "MIN" in unit -> 1.0
                "HOUR" in unit -> 60.0
                "DAY" in unit -> 1440.0
                "WEEK" in unit -> 10080.0
                else -> Double.MAX_VALUE
            }
            Triple((duration ?: 1.0) * multiplier, item.child("detail", "usage", "quota") ?: item, period)
        }.sortedBy { it.first }
        items.forEachIndexed { i, (minutes, detail, period) ->
            val session = if (items.size == 2) i == 0 else minutes <= 360
            add(detail, if (session) "5 小时" else "每周", period)
        }
        for ((key, label) in listOf("limit_5h" to "5 小时", "limit_month_total" to "每月")) {
            val entry = body.child("usages")?.child(key) ?: continue
            val ratio = entry.num("used_ratio", "usedRatio") ?: continue
            windows.putIfAbsent(label, window(label, percentUsed = ratio * 100, resets = entry.time("reset_time", "resetTime")))
        }
        return Quota(listOfNotNull(windows["5 小时"], windows["每周"], windows["每月"]))
    }
}
