package io.github.tokenmonitor.mobile.network

import io.github.tokenmonitor.mobile.model.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.InputStream
import java.time.LocalDate

// The decoder skips sessions, projects, account secrets and unrelated settings at the stream boundary.
// Only the aggregate counters are authoritative, even when devices[] reports the same readings.
@Serializable
private data class WireStats(
    val periods: Map<String, WirePeriod> = emptyMap(),
    val limits: JsonObject? = null,
    val historyPreview: WireHistory? = null,
    val historyRevision: String = "",
    val devices: List<WireDevice> = emptyList(),
)

@Serializable
private data class WirePeriod(
    val totalTokens: JsonElement? = null,
    val costUsd: JsonElement? = null,
    val outputTokens: JsonElement? = null,
    val cacheReadTokens: JsonElement? = null,
    val unpricedTokens: JsonElement? = null,
    val capabilities: JsonObject? = null,
    val clients: JsonObject? = null,
    val models: JsonObject? = null,
    val clientCosts: JsonObject? = null,
    val modelCosts: JsonObject? = null,
) {
    fun usage(): Usage? {
        val knownComponents = capabilities?.flag("tokenComponents") != false
        return Usage(
            totalTokens.count() ?: return null, costUsd.number(),
            breakdown(clients, clientCosts), breakdown(models, modelCosts),
            outputTokens.count().takeIf { knownComponents }, cacheReadTokens.count().takeIf { knownComponents },
            unpricedTokens.count() ?: 0,
        )
    }
}

@Serializable
private data class WireDevice(
    val hostname: String = "",
    val deviceId: String = "",
    val osName: String = "",
    val platform: String = "",
    val stale: Boolean = false,
    val updatedAt: String = "",
    val periodWindows: JsonObject? = null,
    val periods: Map<String, WireDeviceTotal> = emptyMap(),
) {
    fun currentDay(now: Long): String? {
        val day = periodWindows?.child("today") ?: return null
        if ((day.time("endsAt") ?: return null) <= now) return null
        val date = runCatching { LocalDate.parse(day.text("key")) }.getOrNull() ?: return null
        val local = now.localDate()
        return date.toString().takeIf { date in local.minusDays(1)..local.plusDays(1) }
    }

    fun toDevice(): Device {
        val name = hostname.ifBlank { deviceId }.take(64)
        return Device(
            name, osName.ifBlank { platform }.take(48), stale,
            runCatching { java.time.Instant.parse(updatedAt).toEpochMilli() }.getOrNull(),
            periods.mapNotNull { (key, value) ->
                key to Breakdown(name, value.totalTokens.count() ?: return@mapNotNull null, value.costUsd.number())
            }.toMap(),
        )
    }
}

@Serializable
private data class WireDeviceTotal(val totalTokens: JsonElement? = null, val costUsd: JsonElement? = null)

private fun breakdown(values: JsonObject?, costs: JsonObject? = null): List<Breakdown> =
    values.orEmpty().mapNotNull { (label, amount) ->
        val tokens = (amount.obj()?.get("tokens") ?: amount).count() ?: return@mapNotNull null
        if (tokens == 0L) return@mapNotNull null
        Breakdown(label.take(96), tokens, (amount.obj()?.get("cost") ?: costs?.get(label)).number())
    }.sortedByDescending { it.tokens }

@Serializable
private data class WireHistory(
    val daily: List<WireDay>? = null,
    val dailyTotals: List<WireDay>? = null,
    val summary: JsonObject? = null,
) {
    fun days(): List<Day> {
        val compact = if (summary?.flag("activeDaysComplete") == true) dailyTotals.orEmpty() else emptyList()
        return (compact + daily.orEmpty()).mapNotNull { it.toDay() }
            .associateBy { it.date }.values.sortedByDescending { it.date }
    }
}

@Serializable
private data class WireDay(
    val date: String = "",
    val tokens: JsonElement? = null,
    val cost: JsonElement? = null,
    val activeTimeMs: JsonElement? = null,
    val unpricedTokens: JsonElement? = null,
    val perClient: JsonObject? = null,
    val perModel: JsonObject? = null,
) {
    fun toDay(): Day? {
        if (date.length != 10 || runCatching { LocalDate.parse(date) }.isFailure) return null
        return Day(date, Usage(
            tokens.count() ?: return null, cost.number(), breakdown(perClient), breakdown(perModel),
            unpriced = unpricedTokens.count() ?: 0,
        ), activeTimeMs.count())
    }
}

internal object Hub {
    fun stats(input: InputStream, source: Source, now: Long): Snapshot {
        val stats = parse<WireStats>(input)
        val today = stats.periods["today"]?.usage() ?: throw Problem("返回内容缺少今日用量，请确认这是 Token Monitor Hub")
        val dates = if (source.publicStats) emptyList() else stats.devices.mapNotNull { it.currentDay(now) }.distinct()
        val hub = HubUsage(
            today, stats.periods["month"]?.usage(), stats.periods["allTime"]?.usage(),
            if (source.publicStats) emptyList() else stats.devices.map { it.toDevice() },
            stats.historyPreview?.days().orEmpty(), stats.historyRevision.take(100),
            date = dates.singleOrNull() ?: now.localDate().toString(),
            mixedDates = dates.size > 1,
        )
        val accounts = stats.limits?.rows("providers").orEmpty().mapIndexedNotNull { index, item ->
            parseProvider(item, source, index)
        }
        val occurrences = accounts.groupingBy { it.id }.eachCount()
        return Snapshot(now, hub, accounts.mapIndexed { i, account ->
            if (occurrences[account.id] == 1) account else account.copy(id = "${account.id}/$i", identified = false)
        })
    }

    private fun parseProvider(item: JsonObject, source: Source, index: Int): Account? {
        val provider = item.text("provider").ifBlank { return null }
        val status = item.text("status").ifBlank { "ok" }
        val balance = item.child("balance")
        val currency = balance?.text("currency").orEmpty()
        val windows = item.rows("windows").mapNotNull { row ->
            val metric = when (row.text("metric")) {
                "credits" -> Metric.CREDITS
                "spend" -> Metric.SPEND
                else -> Metric.QUOTA
            }
            val kind = row.text("kind")
            val name = windowName(row.text("label"), kind, row.num("windowMinutes")?.toLong())
            val detail = row.text("detail")
            val money = row.text("currency").ifBlank {
                if (metric != Metric.QUOTA || provider == "openrouter") currency else ""
            }
            val expiry = if (metric == Metric.CREDITS) balance?.time("expiresAt") else null
            window(
                name, row.num("remainingPercent"), row.num("usedPercent", "utilization"),
                row.num("remaining"), row.num("used"), row.num("limit"), money, metric,
                row.time("resetsAt", "resetAt") ?: expiry,
                row.text("boundaryKind").ifBlank { if (expiry == null) "reset" else "expiry" },
                detail, detail.equals("Unlimited", true), row.flag("showMeter") != false,
            ).takeIf { it.meaningful }
        }.toMutableList()
        if (windows.none { it.metric == Metric.CREDITS }) {
            val legacy = balance?.num("amount") ?: item.num("balanceUsd")
            if (legacy != null) windows.add(credit(legacy, currency.ifBlank { "USD" },
                resets = balance?.time("expiresAt"), boundary = "expiry"))
        }
        val spend = balance?.let {
            Spend(currency, it.num("todaySpend"), it.num("weekSpend"), it.num("monthSpend"), it.num("allTimeSpend"))
        }?.takeIf { it.meaningful }
        if (status in setOf("disabled", "notConfigured") && windows.isEmpty() && spend == null) return null
        val title = when (item.text("adapterId")) {
            "newapi-account", "newapi-token" -> "New API"
            "sub2api" -> "Sub2API"
            else -> displayName(provider)
        }
        val label = when {
            source.publicStats -> ""
            item.text("accountName").isNotBlank() -> item.text("accountName")
            else -> item.text("accountEmail").substringBefore('@').take(2).let { if (it.isEmpty()) "" else "$it•••" }
        }
        val plan = if (source.publicStats) "" else item.text("planLabel", "accountLabel").takeUnless { it == label }.orEmpty()
        val key = if (source.publicStats) "" else item.text("accountKey")
        return Account(
            id = "${source.id}/$provider/${key.ifBlank { "anonymous-$index" }}",
            identified = key.isNotEmpty(),
            provider = provider, title = title, label = label, plan = plan, windows = windows, spend = spend,
            status = status, stale = item.flag("stale") == true, updated = item.time("updatedAt"),
        )
    }

    fun history(input: InputStream): List<Day> {
        val wire = parse<WireHistory>(input)
        if (wire.daily == null && wire.dailyTotals == null) throw Problem("服务器未提供历史数据")
        return wire.days()
    }

    suspend fun fetch(http: Transport, source: Source, old: HubUsage?, now: Long): Snapshot {
        val headers = if (source.publicStats) emptyMap() else mapOf("Authorization" to "Bearer ${source.secret}")
        val path = if (source.publicStats) "/api/public/stats" else "/api/stats"
        val result = http.get(source.baseUrl + path, headers, 32L * 1024 * 1024) { stats(it, source, now) }
        val usage = requireNotNull(result.hub)
        if (source.publicStats) return result
        // The upstream revision fingerprints the complete history, not only the 30-day preview.
        if (old != null && usage.historyRevision.isNotBlank() && usage.historyRevision == old.historyRevision &&
            old.historyFetchedAt > 0 && old.historyWarning.isEmpty() && now - old.historyFetchedAt in 0..86_400_000L) {
            return result.copy(hub = usage.copy(days = old.days, historyFetchedAt = old.historyFetchedAt))
        }
        val days = optional { http.get(source.baseUrl + "/api/history", headers, 16L * 1024 * 1024, ::history) }
        val merged = if (days != null) {
            usage.copy(days = days.ifEmpty { usage.days }, historyFetchedAt = now)
        } else {
            val previous = old?.days.orEmpty().associateBy { it.date }
            val preview = usage.days.map { row ->
                previous[row.date]?.takeIf {
                    it.usage.tokens == row.usage.tokens && (row.usage.cost == null || it.usage.cost == row.usage.cost) &&
                        (row.usage.unpriced == 0L || it.usage.unpriced == row.usage.unpriced)
                } ?: row
            }
            usage.copy(
                days = (previous.values + preview).associateBy { it.date }.values.sortedByDescending { it.date },
                historyFetchedAt = old?.historyFetchedAt ?: 0,
                historyWarning = "历史接口暂不可用，显示服务器预览和已有记录",
            )
        }
        return result.copy(hub = merged)
    }
}
