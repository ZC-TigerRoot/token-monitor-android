package io.github.tokenmonitor.mobile.network

import io.github.tokenmonitor.mobile.model.LiveTask
import io.github.tokenmonitor.mobile.model.TaskStatus
import io.github.tokenmonitor.mobile.model.displayName
import kotlinx.serialization.json.JsonObject

// Upstream sessionLive.js uses a 30 s activity lease and a 10 min fallback window.
// Mere recency is labelled separately, never counted as a confirmed running task.
private const val LIVE_MS = 30_000L
private const val RECENT_MS = 600_000L
private val controls = Regex("[\\p{Cc}\\p{Cf}\\s]+")
private fun String.singleLine() = replace(controls, " ").trim().take(80)

internal fun taskFromSession(row: JsonObject, overlay: JsonObject?, host: String, now: Long): LiveTask? {
    if (row.flag("archived") == true || row.flag("deleted") == true || row.flag("sourceDeleted") == true) return null
    val client = row.text("client").singleLine().ifEmpty { return null }
    val live = listOfNotNull(overlay, row.child("liveActivity"))
        .filter { (it.time("observedAt") ?: Long.MAX_VALUE) <= now }
        .maxByOrNull { it.time("observedAt")!! }
    val observed = live?.time("observedAt")
    val last = row.time("lastUsedAt")
    val stamp: Long
    val expires: Long
    val status: TaskStatus
    if (observed != null && now - observed < LIVE_MS && live.text("state") != "unknown") {
        stamp = observed
        expires = stamp + LIVE_MS
        status = when (live.text("state")) {
            "running" -> TaskStatus.RUNNING
            "waiting" -> TaskStatus.WAITING
            else -> return null
        }
    } else {
        if (last == null || now - last !in 0 until RECENT_MS || row.flag("turnEnded") == true) return null
        if (client == "antigravity" && row.flag("native") == true) return null
        if (live?.text("state") == "idle" && observed != null && observed >= last) return null
        if (client == "cursor" && row.flag("turnEnded") != false &&
            (row.flag("grokBotSession") == true || row.text("sessionId").startsWith("sand-subagent-") ||
                row.child("models")?.keys?.any { it.startsWith("grok-bot-") } == true)) return null
        stamp = last
        expires = stamp + RECENT_MS
        status = when {
            observed != null && observed >= last -> TaskStatus.RECENT
            client == "codex" && row.flag("waitingForInput") == true -> TaskStatus.WAITING
            row.flag("turnEnded") == false -> TaskStatus.RUNNING
            else -> TaskStatus.RECENT
        }
    }
    val model = row.text("latestModel").ifBlank {
        row.child("models")?.entries?.maxByOrNull { it.value.count() ?: 0 }?.key.orEmpty()
    }.singleLine()
    val title = row.text("title", "sessionTitle", "projectLabel").singleLine().ifBlank { displayName(client) }
    return LiveTask(client, title, model, host.singleLine(), row["totalTokens"].count() ?: row["tokens"].count(),
        status, stamp, expires)
}
