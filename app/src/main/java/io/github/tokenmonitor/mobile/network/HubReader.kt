package io.github.tokenmonitor.mobile.network

import io.github.tokenmonitor.mobile.model.*
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okio.ByteString.Companion.toByteString
import java.security.MessageDigest
import java.time.LocalDate
import java.time.temporal.ChronoUnit

@Serializable
private class DeviceHistories(val devices: List<DeviceHistory> = emptyList())

@Serializable
private class DeviceHistory(val deviceId: String = "", val historyAvailable: Boolean? = null,
                            val history: WireHistory? = null)

/** Optional, authenticated reads. No device registration, writes or externally supplied URLs. */
internal class HubReader(private val http: Transport, source: Source) {
    init {
        if (!source.service.isHub || source.publicStats) throw Problem("此功能需要使用密钥连接私有 Hub")
    }

    private val hub = source.normalized()
    private val headers = mapOf("Authorization" to "Bearer ${hub.secret}")

    private fun path(route: String, params: Map<String, String> = emptyMap()): String =
        (hub.baseUrl + "/api/" + route).toHttpUrl().newBuilder().apply {
            params.forEach { (key, value) -> addQueryParameter(key, value) }
        }.build().toString()

    private suspend fun json(route: String, params: Map<String, String> = emptyMap(), max: Long = 2L * 1024 * 1024) =
        http.get(path(route, params), headers, max) { parse<JsonObject>(it) }

    suspend fun status(): HubStatus = coroutineScope {
        val content = async { optional { json("sync/content") } }
        val health = http.get(path("health"), emptyMap(), 128L * 1024) { parse<JsonObject>(it) }
        if (health.flag("ok") != true) throw Problem("Hub 未返回正常运行状态")
        val build = health.child("hubBuild")
        val capability = content.await()
        HubStatus(health.text("runtime"), build?.text("runtimeBuildId", "runtimeRevision").orEmpty(),
            build?.text("coreBuildId", "coreRevision").orEmpty(), health.count("deviceCount"),
            health.time("now"), health.flag("secretRequired"), capability?.child("sessionTitles")?.flag("enabled"),
            capability?.flag("sharedSettings"))
    }

    suspend fun subscriptions(prefs: HubPreferences) = parseLedger(json("subscriptions"), prefs)

    suspend fun histories(): Map<String, HistoryReport> {
        // Older Hubs might ignore sessions=0. The decoder still skips every session.
        val result = http.get(path("devices", mapOf("sessions" to "0")), headers, 32L * 1024 * 1024) {
            parse<DeviceHistories>(it)
        }
        return result.devices.mapNotNull { d ->
            if (d.deviceId.isBlank() || d.historyAvailable == false || d.history == null) null
            else d.deviceId to d.history.report()
        }.toMap()
    }

    suspend fun preferences(old: HubPreferences, wanted: Map<String, Long>, force: Boolean = false): HubPreferences =
        coroutineScope {
            val groups = listOf("modelAliases", "customPricing", "limitAccountPresentation")
            val changed = groups.filter { key ->
                force || wanted[key]?.let { it != (old.revisions[key] ?: 0L) } == true
            }
            val fetches = changed.associateWith { key -> async {
                withTimeoutOrNull(6000L) { optional { json("sync/settings/$key") } }
            } }
            var prefs = old
            var received = 0
            for ((key, fetch) in fetches) {
                val doc = fetch.await() ?: continue
                val revision = doc.count("revision") ?: continue
                if ("value" !in doc) continue
                val value = doc["value"]
                if (value == JsonNull && revision != 0L) continue
                prefs = when (key) {
                    "modelAliases" -> {
                        if (value != JsonNull && value.obj()?.child("modelAliases") == null) continue
                        prefs.copy(aliases = value.obj()?.child("modelAliases").textMap(),
                            grouping = value.obj()?.text("modelAliasGrouping").orEmpty().ifBlank { "off" })
                    }
                    "customPricing" -> {
                        if (value != JsonNull && value !is JsonArray) continue
                        prefs.copy(pricing = doc.rows("value").mapNotNull { price ->
                            val id = price["modelId"].string()?.take(256) ?: return@mapNotNull null
                            ModelPrice(id, price.num("inputPerM"), price.num("outputPerM"),
                                price.num("cacheReadPerM"), price.num("cacheWritePerM"), price.num("cacheWrite1hPerM"))
                        })
                    }
                    else -> {
                        if (value != JsonNull && value.obj() == null) continue
                        prefs.copy(accounts = value.obj().orEmpty().mapNotNull { (provider, raw) ->
                            val row = raw.obj() ?: return@mapNotNull null
                            provider to SharedAccounts(row.child("labels").textMap(),
                                row["order"].strings(), row.child("planLabels").textMap())
                        }.toMap())
                    }
                }
                prefs = prefs.copy(revisions = prefs.revisions + (key to revision))
                received++
            }
            if (force && received == 0) throw Problem("未获取共享设置，请检查 Hub 版本和网络")
            prefs
        }

    private fun invalid(): Nothing = throw Problem("Hub 明细不完整或版本已更新，请刷新后重试")

    private suspend fun rows(route: String, params: Map<String, String>, revision: String, page: Int): JsonArray {
        val doc = json(route, params + mapOf("revision" to revision, "page" to page.toString()), 1024L * 1024)
        return doc["rows"] as? JsonArray ?: invalid()
    }

    suspend fun projects(device: String, revision: String): List<Project> {
        if (!revision.matches(Regex("[a-f0-9]{64}"))) invalid()
        val params = mapOf("deviceId" to device)
        val index = json("all-time-projects", params)
        if (index.text("revision") != revision) invalid()
        val count = index.count("pageCount")?.takeIf { it in 1..32 } ?: invalid()
        // The revision hashes the compact JSON array of all tuples, independent of page boundaries.
        val hash = MessageDigest.getInstance("SHA-256")
        hash.update('['.code.toByte())
        val result = mutableMapOf<String, Project>()
        for (page in 0 until count.toInt()) {
            for (raw in rows("all-time-projects", params, revision, page)) {
                val tuple = raw as? JsonArray ?: invalid()
                if (tuple.size != 2) invalid()
                val key = tuple[0].string() ?: invalid()
                if (key in result) invalid()
                if (result.isNotEmpty()) hash.update(','.code.toByte())
                hash.update(raw.toString().toByteArray())
                result[key] = project(key, tuple[1].obj() ?: invalid()) ?: invalid()
            }
        }
        hash.update(']'.code.toByte())
        if (hash.digest().toByteString().hex() != revision) invalid()
        return result.values.toList()
    }

    suspend fun range(device: Device, revision: String, name: String): RangeDetail {
        val date = name.validDate()
        if (date == null && name !in setOf("yesterday", "week", "last7", "last30")) invalid()
        val params = mutableMapOf("deviceId" to device.id)
        if (date != null) params["daily"] = "1"
        val index = json("fixed-ranges", params, 4L * 1024 * 1024)
        if (revision.isBlank() || index.text("revision") != revision) invalid()
        val meta = index.child("ranges")?.child(name) ?: throw Problem("这台设备还没有同步所选时间段")
        val start = meta.text("start").validDate() ?: invalid()
        val end = meta.text("end").validDate() ?: invalid()
        val span = ChronoUnit.DAYS.between(start, end) + 1L
        val today = device.info?.date?.validDate()
        val valid = when (name) {
            "yesterday" -> span == 1L && (today == null || end == today.minusDays(1))
            "week" -> span in 1..7 && (today == null || end == today)
            "last7", "last30" -> span == (if (name == "last7") 7L else 30L) && (today == null || end == today)
            else -> start == date && end == date
        }
        if (!valid) invalid()
        val totals = meta.child("totals") ?: invalid()
        val usage = wireJson.decodeFromJsonElement<WirePeriod>(totals).usage() ?: invalid()
        val first = meta.count("firstPage")?.takeIf { it in 0..64 } ?: invalid()
        val pages = meta.count("pageCount")?.takeIf { it in 0..(64 - first) } ?: invalid()
        val sessions = mutableListOf<SessionRecord>()
        val projects = mutableListOf<Project>()
        val seen = mutableSetOf<Pair<String, String>>()
        for (page in first until first + pages) {
            for (raw in rows("fixed-ranges", params, revision, page.toInt())) {
                val tuple = raw as? JsonArray ?: invalid()
                if (tuple.size != 4 || tuple[0].string() != name) invalid()
                val kind = tuple[1].string() ?: invalid()
                val key = tuple[2].string() ?: invalid()
                if (!seen.add(kind to key)) invalid()
                val row = tuple[3].obj() ?: invalid()
                when (kind) {
                    "sessions" -> sessionRecord(key, row, device.name, device.id)?.let(sessions::add)
                    "projects" -> projects += project(key, row) ?: invalid()
                    else -> invalid()
                }
            }
        }
        if (seen.count { it.first == "sessions" }.toLong() != meta.count("sessions") ||
            projects.size.toLong() != meta.count("projects")) invalid()
        return RangeDetail(start.toString(), end.toString(), usage,
            PeriodDetails(projects.sortedByDescending { it.usage.tokens }, sessions.sortedByDescending { it.lastUsed },
                sessionsReported = true))
    }
}
