package io.github.tokenmonitor.mobile.network

import io.github.tokenmonitor.mobile.model.*
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A public read, deliberately independent of Gateway, Source and all account refreshes. */
internal object WhenReset {
    const val SITE = "https://whenreset.uk/"
    private val client by lazy { HttpTransport() }
    private val identifier = Regex("[a-zA-Z0-9_-]{1,80}")
    private val post = Regex("https://(?:x|twitter)\\.com/thsottiaux/status/[0-9]{1,24}")
    private val controls = Regex("[\\p{Cc}\\p{Cf}]+")

    suspend fun fetch(transport: Transport = client): ResetRadar = try {
        transport.get("${SITE}api/radar.json", emptyMap(), maxBytes = 2L * 1024 * 1024) { stream ->
            val body = parse<JsonObject>(stream)
            val sync = body.child("sync")
            val status = sync?.text("status")
            val rows = body["events"] as? JsonArray
            if (body["version"] != JsonPrimitive(1) || body.child("account")?.text("username") != "thsottiaux" ||
                status !in setOf("ok", "error", "unconfigured") || rows == null || rows.size > 1000) invalid()
            val events = rows.mapNotNull { row ->
                val event = row.obj() ?: invalid()
                if (event.text("status") == "dismissed") null else event.readEvent()
            }
            ResetRadar(events, sync?.time("lastSuccessAt"), status == "ok")
        }
    } catch (e: Problem) {
        // Public feed failures are never a reason to change personal account credentials.
        if (e.status in 300..499 && e.status != 429) throw Problem("暂时无法读取公开雷达，请稍后重试或查看原站", e.status)
        throw e
    }

    private fun JsonObject.readEvent(): RadarEvent {
        val id = text("id").takeIf(identifier::matches) ?: invalid()
        val kind = when (text("type")) {
            "reset" -> RadarKind.RESET
            "card" -> RadarKind.CARD
            "positive" -> RadarKind.POSITIVE
            else -> invalid()
        }
        val status = when (text("status")) {
            "completed" -> RadarStatus.COMPLETED
            "scheduled" -> RadarStatus.SCHEDULED
            "candidate" -> RadarStatus.CANDIDATE
            else -> invalid()
        }
        val published = time("publishedAt") ?: invalid()
        val scheduled = if (status == RadarStatus.SCHEDULED) time("resetAt")?.takeIf { it >= published } ?: invalid() else null
        fun excerpt(field: String) = this[field].string().orEmpty().take(2000).replace(controls, " ").trim()
        return RadarEvent(id, kind, status, published, excerpt("text").ifEmpty { excerpt("title") },
            excerpt("translation"), scheduled, text("occurrenceId").takeIf(identifier::matches) ?: id,
            this["sourceUrl"].string()?.takeIf(post::matches))
    }

    private fun invalid(): Nothing = throw Problem("重置雷达数据格式异常，请稍后重试或查看原站")
}
