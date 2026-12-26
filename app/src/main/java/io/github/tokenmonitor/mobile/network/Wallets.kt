package io.github.tokenmonitor.mobile.network

import io.github.tokenmonitor.mobile.model.*
import kotlinx.serialization.json.*

internal object Wallets {
    fun deepSeek(body: JsonObject): Quota {
        val rows = body.rows("balance_infos").mapNotNull { row ->
            val code = row.text("currency").uppercase().ifEmpty { return@mapNotNull null }
            val amount = row.num("total_balance") ?: return@mapNotNull null
            credit(amount, code)
        }
        // Preserve the funded-row selection used on desktop. CNY and USD never get added up.
        val funded = rows.filter { (it.remaining ?: 0.0) > 0 }.maxWithOrNull(
            compareBy<Window> { it.remaining }.thenBy { it.currency == "USD" })
        val value = funded ?: rows.find { it.currency == "USD" } ?: rows.firstOrNull()
        return Quota(listOfNotNull(value), "按量付费")
    }

    fun openRouter(key: JsonObject?, credits: JsonObject?): Quota {
        val data = key?.child("data")
        val creditData = credits?.child("data")
        val total = creditData?.num("total_credits")?.takeIf { it >= 0 }
        val usage = creditData?.num("total_usage")?.takeIf { it >= 0 }
        val windows = buildList {
            val cap = data?.num("limit")?.takeIf { it > 0 }
            if (cap != null) {
                val (field, name) = when (data.text("limit_reset").lowercase()) {
                    "daily" -> "usage_daily" to "每日限额"
                    "weekly" -> "usage_weekly" to "每周限额"
                    "monthly" -> "usage_monthly" to "每月限额"
                    else -> "usage" to "密钥额度"
                }
                val byok = if (data.flag("include_byok_in_limit") == true) data.num("byok_$field") else 0.0
                val used = data.num(field)
                val left = data.num("limit_remaining") ?: if (used != null && byok != null)
                    cap - used.coerceAtLeast(0.0) - byok.coerceAtLeast(0.0) else null
                if (left != null) add(window(name, remaining = left.coerceAtLeast(0.0), limit = cap, currency = "USD"))
            }
            if (total != null && usage != null) add(credit((total - usage).coerceAtLeast(0.0), "USD", total = total, used = usage))
        }
        val spend = data?.let {
            Spend("USD", it.num("usage_daily"), it.num("usage_weekly"), it.num("usage_monthly"), it.num("usage"))
        }?.takeIf { it.meaningful }
        val plan = when {
            data?.flag("is_management_key") == true -> "Management"
            data?.flag("is_free_tier") == true -> "Free"
            data?.flag("is_free_tier") == false -> "按量付费"
            else -> ""
        }
        val note = when {
            total == null || usage == null -> "当前密钥只返回自身用量或限额，账户余额可能需要管理密钥"
            data == null -> "只读到了账户余额，密钥用量暂不可用"
            else -> ""
        }
        return Quota(windows, plan, spend, note)
    }

    fun newApi(
        account: Boolean, body: JsonObject, status: JsonObject?, periods: Map<String, JsonObject?>,
    ): Quota {
        val data = body.child("data") ?: throw Problem("New API 未返回额度，请检查密钥类型")
        val reportedUnit = status?.child("data")?.num("quota_per_unit")?.takeIf { it > 0 }
        val unit = reportedUnit ?: 500_000.0
        fun units(value: Double?) = value?.coerceAtLeast(0.0)?.div(unit)?.takeIf { it.isFinite() }
        val raw = data.num(if (account) "quota" else "total_available")
        val unlimited = data.flag("unlimited_quota") == true || account && raw == -1.0
        val left = units(raw)?.takeUnless { unlimited }
        val used = units(data.num(if (account) "used_quota" else "total_used"))
        if (!unlimited && left == null) throw Problem("New API 没有返回剩余额度，请核对接口和账户类型")
        val total = if (left != null && used != null) left + used else null
        val value = credit(left, "USD", if (account) "账户余额" else "令牌额度", total, used, unlimited,
            if (account) null else data.time("expires_at"), "expiry")
        fun spent(key: String): Double? {
            val rows = periods[key]?.get("data") as? JsonArray ?: return null
            var sum = 0.0
            for (item in rows) sum += item.obj()?.num("quota")?.takeIf { it >= 0 } ?: return null
            return units(sum)
        }
        val spend = Spend("USD", spent("today"), spent("week"), spent("month"), used)
        val note = when {
            reportedUnit == null -> "未读到站点换算比例，按原项目默认的 500,000 单位 / USD 换算"
            account && spend.today == null -> "当前站点或令牌未提供今日消费"
            else -> ""
        }
        val info = if (account) AccountInfo(requests = data.count("request_count"), group = data.text("group"))
            .takeIf { it.requests != null || it.group.isNotEmpty() } else null
        return Quota(listOf(value), if (account) "账户" else "令牌", spend.takeIf { it.meaningful }, note, info)
    }

    fun sub2api(me: JsonObject, month: JsonObject?, all: JsonObject?): Quota {
        fun data(body: JsonObject?) = body?.takeIf { it.num("code") == 0.0 }?.child("data")
        val amount = data(me)?.num("balance") ?: throw Problem("Sub2API 未返回有效的账户余额")
        val spend = Spend("USD", month = data(month)?.num("total_actual_cost"), lifetime = data(all)?.num("total_actual_cost"))
        val stats = data(month)?.let {
            ProviderUsage("month", it.count("total_requests"), null, null, it.count("total_input_tokens"),
                it.count("total_output_tokens"), it.count("total_cache_read_tokens"),
                it.count("total_cache_creation_tokens"), it.count("total_tokens"), it.num("total_cost"),
                it.num("total_actual_cost"), it.num("average_duration_ms"))
        }
        return Quota(listOf(credit(amount, "USD")), spend = spend.takeIf { it.meaningful },
            info = stats?.let { AccountInfo(currency = "USD", usage = it) })
    }

    fun custom(body: JsonObject, mapping: Mapping): Quota {
        fun mapped(path: String): Double? {
            if (path.isBlank()) return null
            var at: JsonElement? = body
            for (part in path.split('.')) {
                at = when (val value = at) {
                    is JsonArray -> part.toIntOrNull()?.let { value.getOrNull(it) }
                    is JsonObject -> value[part]
                    else -> null
                }
            }
            return at.number()?.div(mapping.divisor)?.takeIf { it.isFinite() }
        }
        val left = mapped(mapping.remaining) ?: throw Problem("未读到数字余额，请检查 JSON 字段和换算除数")
        val used = mapped(mapping.used)
        val total = mapped(mapping.total) ?: used?.let { it + left }
        if (total != null && (total < left || !total.isFinite())) throw Problem("总额不能小于余额，请检查字段映射")
        val spend = used?.let { Spend(mapping.currency, lifetime = it) }
        return Quota(listOf(credit(left, mapping.currency, total = total, used = used)), spend = spend)
    }
}
