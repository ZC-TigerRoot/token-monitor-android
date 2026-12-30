package io.github.tokenmonitor.mobile.network

import io.github.tokenmonitor.mobile.model.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.InputStream
import java.time.LocalDate

// Only the aggregate counters are authoritative, even when devices[] reports the same readings.
@Serializable
private class WireEvent(val type: String, val stats: WireStats)

@Serializable
private data class WireStats(
    val periods: WirePeriods = WirePeriods(),
    val limits: JsonObject? = null,
    val historyPreview: WireHistory? = null,
    val historyRevision: String = "",
    val devices: List<WireDevice> = emptyList(),
    val sessionDetailsOmitted: JsonElement? = null,
    val periodProjectsOmitted: JsonObject? = null,
    val projectsIncomplete: Boolean = false,
    val allTimeProjectRevisions: JsonObject? = null,
    val fixedRangeRevisions: JsonObject? = null,
    val deviceHistoryRevision: String = "",
    val subscriptionsUpdatedAt: String = "",
    val syncSettingsRevisions: JsonObject? = null,
    val deviceCount: JsonElement? = null,
)

@Serializable
private data class WireDevice(
    val hostname: String = "",
    val deviceId: String = "",
    val osName: String = "",
    val platform: String = "",
    val stale: Boolean = false,
    val updatedAt: String = "",
    val periodWindows: JsonObject? = null,
    val receivedAt: String = "",
    val agentVersion: String = "",
    val agentRuntime: String = "",
    val osVersion: String = "",
    val deviceKind: String = "",
    val limits: JsonObject? = null,
    val wslStatus: JsonObject? = null,
    val syncUploadIntervalMs: JsonElement? = null,
    val trackedClients: JsonElement? = null,
    val clientStatus: JsonObject? = null,
    val clientHealth: JsonObject? = null,
    val projectsEnabled: Boolean? = null,
    val allTimeProjectsOmitted: Boolean = false,
    val allTimeProjectsIncomplete: Boolean = false,
    val periods: WirePeriods = WirePeriods(),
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
            listOf("today" to periods.today, "month" to periods.month, "allTime" to periods.allTime).mapNotNull { (key, value) ->
                key to Breakdown(name, value?.totalTokens.count() ?: return@mapNotNull null, value?.costUsd.number(),
                    value?.unpricedTokens.count() ?: 0)
            }.toMap(), deviceId,
            DeviceInfo(deviceKind, osVersion.take(48), agentVersion.take(48), agentRuntime.take(48),
                runCatching { java.time.Instant.parse(receivedAt).toEpochMilli() }.getOrNull(),
                syncUploadIntervalMs.count(), periodWindows?.text("timeZone").orEmpty(), wslStatus?.text("state").orEmpty(),
                clientChecks(trackedClients, clientStatus, clientHealth), periodWindows?.child("today")?.text("key").orEmpty(),
                periodWindows?.child("today")?.time("endsAt"), projectsEnabled),
        )
    }
}

private fun WireStats.privateView(now: Long): Pair<PrivateStats, List<LiveTask>?> {
    val tasks = mutableListOf<LiveTask>()
    fun detail(name: String): PeriodDetails {
        val list = mutableListOf<SessionRecord>()
        val deviceKeys = mutableSetOf<String>()
        var reported = false
        fun collect(period: WirePeriod?, device: WireDevice?) {
            if (period !is WireSessionPeriod) return
            val sessions = period.sessions.obj() ?: return
            reported = true
            val activity = period.sessionActivity.obj()
            val host = device?.hostname?.ifBlank { device.deviceId }.orEmpty()
            val end = device?.periodWindows?.child(name)?.time("endsAt")
            val expired = end != null && end <= now
            for ((key, value) in sessions) {
                if (device != null) deviceKeys += key
                else if (key in deviceKeys) continue
                if (expired) continue
                val row = value.obj() ?: continue
                val record = sessionRecord(key, row, host, device?.deviceId.orEmpty()) ?: continue
                list += record
                if (name == "today" && device?.stale != true &&
                    (device != null || devices.isEmpty() || devices.any { !it.stale })) {
                    taskFromSession(row, activity?.get(key).obj(), host, now, record)?.let(tasks::add)
                }
            }
        }
        // The same row is present in the aggregate and the device map. Retain its origin only once.
        devices.forEach { collect(it.periods[name], it) }
        collect(periods[name], null)
        val projects = periods[name]?.projects.obj().orEmpty().mapNotNull { (key, value) ->
            value.obj()?.let { project(key, it) }
        }.sortedByDescending { it.usage.tokens }
        return PeriodDetails(projects, list.sortedByDescending { it.lastUsed },
            sessionDetailsOmitted.obj()?.count(name) ?: 0, periodProjectsOmitted?.count(name) ?: 0,
            if (name == "allTime") projectsIncomplete else devices.any { it.projectsEnabled == false &&
                (it.periods[name]?.totalTokens.count() ?: 0) > 0 }, reported)
    }

    val details = periodKeys.associateWith(::detail)
    // An inline rollup is already in the aggregate. Fetch only confirmed omissions.
    val paged = devices.filter { it.allTimeProjectsOmitted && it.projectsEnabled != false &&
        it.periods.allTime?.projects.obj().isNullOrEmpty() }.mapTo(mutableSetOf()) { it.deviceId }
    val revisions = allTimeProjectRevisions.textMap().filterKeys { it in paged }
    val incomplete = devices.filter { it.allTimeProjectsOmitted || it.allTimeProjectsIncomplete ||
        it.projectsEnabled == false && (it.periods.allTime?.totalTokens.count() ?: 0) > 0 }
    val recoverable = incomplete.isNotEmpty() && incomplete.all {
        it.allTimeProjectsOmitted && !it.allTimeProjectsIncomplete && it.projectsEnabled != false &&
            it.deviceId in revisions && it.periods.allTime?.projects.obj().isNullOrEmpty()
    }
    val deviceUsage = devices.filter { it.deviceId.isNotBlank() }.associate { device ->
        device.deviceId to periodKeys.mapNotNull { name ->
            device.periods[name]?.usage()?.let { name to it }
        }.toMap()
    }
    val private = PrivateStats(details, deviceUsage, deviceHistoryRevision.take(100), revisions,
        fixedRangeRevisions.textMap(), subscriptionsUpdatedAt.take(64),
        syncSettingsRevisions.orEmpty().mapNotNull { (k, v) -> v.count()?.let { k to it } }.toMap(), recoverable)
    return private to if (details["today"]?.sessionsReported == true)
        tasks.sortedWith(compareBy<LiveTask> { it.status }.thenByDescending { it.observedAt }) else null
}

internal object Hub {
    private val aliasProviders = setOf("ollama", "opencode", "cline")
    private val hashedKey = Regex("sha256:[a-f0-9]{64}")

    fun event(input: InputStream, source: Source, now: Long): Snapshot {
        val event = parse<WireEvent>(input)
        if (event.type != "stats") throw Problem("Hub 推送类型不兼容")
        return stats(event.stats, source, now)
    }

    fun stats(input: InputStream, source: Source, now: Long) = stats(parse<WireStats>(input), source, now)

    private fun stats(stats: WireStats, source: Source, now: Long): Snapshot {
        val today = stats.periods.today?.usage() ?: throw Problem("返回内容缺少今日用量，请确认这是 Token Monitor Hub")
        val dates = if (source.publicStats) emptyList() else stats.devices.mapNotNull { it.currentDay(now) }.distinct()
        val preview = stats.historyPreview?.report()
        val view = if (source.publicStats) null else stats.privateView(now)
        val devices = if (source.publicStats) emptyList() else stats.devices.map { it.toDevice() }
        val hosts = devices.filter { it.id.isNotEmpty() }.associate { it.id to it.name }
        val privateData = view?.first?.copy(deviceAccounts = stats.devices.mapNotNull { device ->
            val accounts = device.limits?.rows("providers")?.mapIndexedNotNull { index, item ->
                parseProvider(item, source, index, hosts)
            }.orEmpty()
            if (device.deviceId.isEmpty() || accounts.isEmpty()) null else device.deviceId to accounts
        }.toMap())
        val hub = HubUsage(
            today, stats.periods.month?.usage(), stats.periods.allTime?.usage(),
            devices,
            preview?.days.orEmpty(), stats.historyRevision.take(100),
            date = dates.singleOrNull() ?: now.localDate().toString(),
            mixedDates = dates.size > 1,
            tasks = view?.second, privateData = privateData,
            months = preview?.months.orEmpty(), summary = preview?.summary,
            deviceCount = if (source.publicStats) stats.deviceCount.count()?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt()
                else stats.devices.size,
            omittedSessions = if (source.publicStats) 0 else stats.sessionDetailsOmitted.obj()?.get("today").count() ?: 0,
        )
        val accounts = stats.limits?.rows("providers").orEmpty().mapIndexedNotNull { index, item ->
            parseProvider(item, source, index, hosts)
        }
        val occurrences = accounts.groupingBy { it.id }.eachCount()
        return Snapshot(now, hub, accounts.mapIndexed { i, account ->
            if (occurrences[account.id] == 1) account else account.copy(id = "${account.id}/$i", identified = false)
        })
    }

    private fun parseProvider(item: JsonObject, source: Source, index: Int, hosts: Map<String, String>): Account? {
        val id = item.text("provider").ifBlank { return null }
        val provider = when (id) {
            "plugin:codingpass:plan" -> "codingpass"
            "plugin:vercel-token-pass:pass" -> "vercel-token-pass"
            else -> id
        }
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
        val info = accountInfo(item, hosts, source.publicStats)
        if (status in setOf("disabled", "notConfigured") && windows.isEmpty() && spend == null &&
            info?.hasReading != true && info?.action.isNullOrBlank()) return null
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
        val aliases = if (key.isBlank() || provider !in aliasProviders) emptyList()
            else item["accountKeyAliases"].strings().asSequence().filter(hashedKey::matches).distinct().take(16).toList()
        return Account(
            id = "${source.id}/$id/${key.ifBlank { "anonymous-$index" }}",
            identified = key.isNotEmpty(),
            provider = provider, title = title, label = label, plan = plan, windows = windows, spend = spend,
            status = status, stale = item.flag("stale") == true, updated = item.time("updatedAt"),
            info = info, keyAliases = aliases,
        )
    }

    fun history(input: InputStream) = parse<WireHistory>(input).report(requireData = true).days

    suspend fun fetch(http: Transport, source: Source, old: HubUsage?, now: Long, foreground: Boolean = false): Snapshot {
        val headers = if (source.publicStats) emptyMap() else mapOf("Authorization" to "Bearer ${source.secret}")
        val path = if (source.publicStats) "/api/public/stats" else "/api/stats"
        val result = http.get(source.baseUrl + path, headers, 32L * 1024 * 1024) { stats(it, source, now) }
        if (source.publicStats) return result
        val current = requireNotNull(result.hub)
        val previousPrefs = old?.preferences ?: HubPreferences()
        val revisions = current.privateData?.settingRevisions.orEmpty()
        val prefs = if (revisions.isEmpty() || foreground && old != null &&
            old.privateData?.settingRevisions == revisions && now - old.historyFetchedAt in 0 until 300_000L)
            previousPrefs else HubReader(http, source).preferences(previousPrefs, revisions)
        val usage = current.copy(preferences = prefs)
        // Fast dashboard polls need today's counters and activity, not another full history download.
        // Keep the revision of the cached history so the next full refresh can detect a change.
        if (foreground && old?.historyFormat == HISTORY_FORMAT && old.date == usage.date && old.historyFetchedAt > 0 &&
            now - old.historyFetchedAt in 0 until 300_000L) {
            return result.copy(hub = usage.withCachedHistory(old))
        }
        // The upstream revision fingerprints the complete history, not only the 30-day preview.
        if (old?.historyFormat == HISTORY_FORMAT && usage.historyRevision.isNotBlank() && usage.historyRevision == old.historyRevision &&
            old.historyFetchedAt > 0 && old.historyWarning.isEmpty() && now - old.historyFetchedAt in 0..86_400_000L) {
            return result.copy(hub = usage.withCachedHistory(old))
        }
        val report = optional { http.get(source.baseUrl + "/api/history", headers, 16L * 1024 * 1024) {
            parse<WireHistory>(it).report(requireData = true)
        } }
        val merged = if (report != null) {
            usage.copy(days = report.days.ifEmpty { usage.days }, historyFetchedAt = now, historyFormat = HISTORY_FORMAT,
                months = report.months.ifEmpty { usage.months }, summary = report.summary ?: usage.summary)
        } else {
            val previous = old?.days.orEmpty().associateBy { it.date }
            val preview = usage.days.map { row ->
                previous[row.date]?.takeIf {
                    it.usage.tokens == row.usage.tokens && (row.usage.cost == null || it.usage.cost == row.usage.cost) &&
                        (row.usage.unpriced == 0L || it.usage.unpriced == row.usage.unpriced)
                } ?: row
            }
            val months = old?.months.orEmpty().associateBy { it.month }.toMutableMap()
            for (month in usage.months) {
                val before = months[month.month]
                if (before == null || before.usage.tokens != month.usage.tokens || before.usage.cost != month.usage.cost ||
                    before.usage.unpriced != month.usage.unpriced) months[month.month] = month
            }
            usage.copy(
                days = (previous.values + preview).associateBy { it.date }.values.sortedByDescending { it.date },
                months = months.values.sortedByDescending { it.month },
                summary = usage.summary ?: old?.summary,
                historyFetchedAt = old?.historyFetchedAt ?: 0,
                historyFormat = old?.historyFormat ?: 0,
                historyWarning = "历史接口暂不可用，显示服务器预览和已有记录",
            )
        }
        return result.copy(hub = merged)
    }
}
