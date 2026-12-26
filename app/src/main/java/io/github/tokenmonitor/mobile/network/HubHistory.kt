package io.github.tokenmonitor.mobile.network

import io.github.tokenmonitor.mobile.model.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.time.LocalDate
import java.time.YearMonth

@Serializable
internal class WireHistory(
    private val daily: List<WireBucket>? = null,
    private val dailyTotals: List<WireBucket>? = null,
    private val monthly: List<WireBucket>? = null,
    private val summary: JsonObject? = null,
) {
    fun report(requireData: Boolean = false): HistoryReport {
        if (requireData && daily == null && dailyTotals == null && monthly == null)
            throw Problem("服务器未提供历史数据")
        val info = summary?.let {
            HistorySummary(it.count("activeDays"), it.flag("activeDaysComplete") == true,
                it.count("currentStreak"), it.count("longestStreak"), it.count("peakDayTokens"),
                it.text("favoriteModel"), it.count("messages"), it.count("activeTimeMs"),
                it.count("totalTokens"), it.num("totalCost"), it.count("unpricedTokens") ?: 0)
        }
        val compact = if (info?.complete == true) dailyTotals.orEmpty() else emptyList()
        val days = (compact + daily.orEmpty()).mapNotNull { it.toDay() }
            .associateBy { it.date }.values.sortedByDescending { it.date }
        val months = monthly.orEmpty().mapNotNull { it.toMonth() }
            .associateBy { it.month }.values.sortedByDescending { it.month }
        return HistoryReport(days, months, info)
    }
}

@Serializable
internal class WireBucket(
    private val date: String = "",
    private val month: String = "",
    private val tokens: JsonElement? = null,
    private val cost: JsonElement? = null,
    private val activeTimeMs: JsonElement? = null,
    private val messages: JsonElement? = null,
    private val unpricedTokens: JsonElement? = null,
    private val perClient: JsonObject? = null,
    private val perModel: JsonObject? = null,
    private val cacheReadTokens: JsonElement? = null,
    private val cacheWriteTokens: JsonElement? = null,
    private val outputTokens: JsonElement? = null,
    private val unclassifiedTokens: JsonElement? = null,
    private val tokenComponentsAvailable: JsonElement? = null,
) {
    private fun usage(): Usage? {
        val count = tokens.count() ?: return null
        val exact = tokenComponentsAvailable.string()?.toBooleanStrictOrNull()
        // Old history buckets may contain normalized zeroes for unknown components.
        fun component(raw: JsonElement?) = raw.count()?.takeIf { exact != false || it > 0 }
            ?: if (exact == true) 0L else null
        val output = component(outputTokens)
        val read = component(cacheReadTokens)
        val write = component(cacheWriteTokens)
        val rest = unclassifiedTokens.count() ?: if (exact == false)
            (count - (output ?: 0) - (read ?: 0) - (write ?: 0)).coerceAtLeast(0) else null
        return Usage(count, cost.number(), breakdown(perClient), breakdown(perModel),
            output, read, unpricedTokens.count() ?: 0, write, rest)
    }

    private fun calls(): Long? {
        messages.count()?.let { return it }
        val clients = perClient?.values?.takeIf { it.isNotEmpty() } ?: return null
        return clients.map { it.obj()?.count("messages") ?: return null }.sum()
    }

    fun toDay(): Day? {
        if (date.length != 10 || runCatching { LocalDate.parse(date) }.isFailure) return null
        return Day(date, usage() ?: return null, activeTimeMs.count(), calls())
    }

    fun toMonth(): MonthUsage? {
        if (month.length != 7 || runCatching { YearMonth.parse(month) }.isFailure) return null
        return MonthUsage(month, usage() ?: return null, activeTimeMs.count(), calls())
    }
}

internal fun HubUsage.withCachedHistory(old: HubUsage) = copy(
    days = old.days, months = old.months, summary = old.summary ?: summary,
    historyRevision = old.historyRevision, historyFetchedAt = old.historyFetchedAt, historyWarning = old.historyWarning,
    historyFormat = old.historyFormat,
)

internal const val HISTORY_FORMAT = 1
