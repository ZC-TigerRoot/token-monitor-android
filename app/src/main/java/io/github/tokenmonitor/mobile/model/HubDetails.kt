package io.github.tokenmonitor.mobile.model

import kotlinx.serialization.Serializable

/** All rates use the counters for the same timed messages, never an entire day's tokens. */
@Serializable
data class Timing(val durationMs: Long, val output: Long?, val tokens: Long? = null) {
    val perSecond get() = output?.takeIf { durationMs > 0 }?.let { it * 1000.0 / durationMs }
    val perMinute get() = tokens?.takeIf { durationMs > 0 }?.let { it * 60000.0 / durationMs }
}

@Serializable
data class TokenParts(
    val input: Long?, val output: Long?, val read: Long?, val write: Long?,
    val unknown: Long? = null, val reasoning: Long? = null,
) {
    // Reasoning is included in output. Cache writes are part of prompt traffic.
    val hitPercent: Double? get() {
        if (read == null || input == null || write == null || read == 0L && write == 0L) return null
        return 100.0 * read / (read.toDouble() + write + input)
    }

    companion object {
        fun fromTotal(total: Long, output: Long?, read: Long?, write: Long?, unknown: Long?): TokenParts? {
            if (output == null && read == null && write == null && unknown == null) return null
            var remainder: Long? = total
            for (value in listOf(output, read, write, unknown ?: 0L)) {
                remainder = if (remainder != null && value != null && value in 0..remainder)
                    remainder - value else null
            }
            return TokenParts(remainder, output, read, write, unknown)
        }
    }
}

@Serializable
data class MonthUsage(val month: String, val usage: Usage, val activeMs: Long?, val messages: Long? = null)

@Serializable
data class HistorySummary(
    val activeDays: Long? = null,
    val complete: Boolean = false,
    val currentStreak: Long? = null,
    val longestStreak: Long? = null,
    val peakDayTokens: Long? = null,
    val favoriteModel: String = "",
    val messages: Long? = null,
    val activeMs: Long? = null,
    val totalTokens: Long? = null,
    val totalCost: Double? = null,
    val unpriced: Long = 0,
)

data class HistoryReport(
    val days: List<Day>,
    val months: List<MonthUsage> = emptyList(),
    val summary: HistorySummary? = null,
)

@Serializable
data class ClientCheck(
    val client: String,
    val state: String,
    val collection: String = "",
    val detected: Long? = null,
    val checked: Long? = null,
    val lastDay: String = "",
    val lastSuccess: Long? = null,
    val issue: String = "",
)

@Serializable
data class DeviceInfo(
    val kind: String = "",
    val version: String = "",
    val agent: String = "",
    val runtime: String = "",
    val receivedAt: Long? = null,
    val uploadMs: Long? = null,
    val timeZone: String = "",
    val wsl: String = "",
    val checks: List<ClientCheck> = emptyList(),
    val date: String = "",
    val end: Long? = null,
    val projectsEnabled: Boolean? = null,
)

/** Never serialized. Titles, session ids and workspace names belong to the current private view. */
data class SessionRecord(
    val key: String, val client: String, val title: String, val model: String, val device: String,
    val tokens: Long?, val project: String = "", val cost: Double? = null, val unpriced: Long = 0,
    val messages: Long? = null, val started: Long? = null, val lastUsed: Long? = null,
    val ended: Boolean? = null, val effort: String = "", val context: Long? = null, val capacity: Long? = null,
    val parts: TokenParts? = null, val timing: Timing? = null,
    val cacheObserved: Long? = null, val cacheSeconds: Long? = null,
    val models: List<Breakdown> = emptyList(), val providers: List<Breakdown> = emptyList(),
    val review: Boolean = false, val deviceId: String = "",
) {
    val contextPercent get() = capacity?.takeIf { it > 0 }?.let { limit ->
        context?.let { 100.0 * it / limit }
    }
    fun cacheRemaining(now: Long): Long? {
        if (client != "claude" || cacheObserved == null || now < cacheObserved ||
            cacheSeconds !in listOf(300L, 1800L, 3600L)) return null
        return (cacheObserved + requireNotNull(cacheSeconds) * 1000 - now).takeIf { it > 0 }
    }
}

data class Project(val key: String, val label: String, val usage: Usage)

data class PeriodDetails(
    val projects: List<Project> = emptyList(),
    val sessions: List<SessionRecord> = emptyList(),
    val omittedSessions: Long = 0,
    val omittedProjects: Long = 0,
    val incomplete: Boolean = false,
    val sessionsReported: Boolean = false,
)

data class PrivateStats(
    val periods: Map<String, PeriodDetails> = emptyMap(),
    val deviceUsage: Map<String, Map<String, Usage>> = emptyMap(),
    val deviceHistoryRevision: String = "",
    val projectRevisions: Map<String, String> = emptyMap(),
    val rangeRevisions: Map<String, String> = emptyMap(),
    val subscriptionsUpdatedAt: String = "",
    val settingRevisions: Map<String, Long> = emptyMap(),
    val canRecoverProjects: Boolean = false,
    val deviceAccounts: Map<String, List<Account>> = emptyMap(),
)

data class RangeDetail(val start: String, val end: String, val usage: Usage, val details: PeriodDetails)

data class HubStatus(
    val runtime: String, val build: String, val coreBuild: String, val count: Long?,
    val serverTime: Long?, val requiresKey: Boolean?, val titles: Boolean?, val shared: Boolean?,
)

val periodKeys = listOf("today", "month", "allTime")

fun HubUsage.period(key: String) = when (key) {
    "today" -> today
    "month" -> month
    "allTime" -> allTime
    else -> null
}

fun durationText(ms: Long): String {
    val minutes = ms / 60000
    return when {
        ms <= 0 -> "0 分钟"
        ms < 1000 -> "不足 1 秒"
        minutes == 0L -> "${ms / 1000} 秒"
        minutes < 60L -> "$minutes 分钟"
        else -> "${minutes / 60} 小时" + if (minutes % 60 == 0L) "" else " ${minutes % 60} 分"
    }
}

fun rate(value: Double) = java.text.DecimalFormat("0.#", java.text.DecimalFormatSymbols(java.util.Locale.US)).format(value)
