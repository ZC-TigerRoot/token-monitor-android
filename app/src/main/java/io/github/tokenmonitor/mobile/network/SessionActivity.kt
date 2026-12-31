package io.github.tokenmonitor.mobile.network

import io.github.tokenmonitor.mobile.model.*
import kotlinx.serialization.json.JsonObject

// Upstream sessionLive.js uses a 30 s activity lease and a 10 min fallback window.
// Mere recency is labelled separately, never counted as a confirmed running task.
private const val LIVE_MS = 30_000L
private const val RECENT_MS = 600_000L
private val controls = Regex("[\\p{Cc}\\p{Cf}\\s]+")
internal fun String.singleLine() = replace(controls, " ").trim().take(160)

internal fun sessionRecord(key: String, row: JsonObject, host: String, deviceId: String = ""): SessionRecord? {
    if (row.flag("archived") == true || row.flag("deleted") == true || row.flag("sourceDeleted") == true) return null
    val client = row.text("client").singleLine().ifEmpty { return null }
    val models = breakdown(row.child("models"), row.child("modelCosts"), row.child("modelUnpricedTokens"),
        components = row.child("modelTokenComponents"))
    val model = row.text("latestModel").ifBlank { models.firstOrNull()?.name.orEmpty() }.singleLine()
    val title = row.text("title", "sessionTitle", "projectLabel").singleLine().ifBlank { displayName(client) }
    val total = row.count("totalTokens") ?: row.count("tokens")
    val input = row.count("inputTokens")
    val output = row.count("outputTokens")
    val read = row.count("cacheReadTokens")
    val write = row.count("cacheWriteTokens")
    val rest = total?.let { TokenParts.fromTotal(it, output, read, write, null)?.input }
    val unknown = if (rest != null && input != null) (rest - input).coerceAtLeast(0) else null
    val split = TokenParts(input, output, read, write, unknown, row.count("reasoningTokens"))
        .takeIf { input != null || output != null || read != null || write != null || it.reasoning != null }
    val cache = row.child("promptCache")
    return SessionRecord(
        key, client, title, model, host.singleLine(), total, row.text("projectLabel").singleLine(),
        row.num("costUsd", "cost"), row.count("unpricedTokens") ?: 0, row.count("messageCount"),
        row.time("startedAt"), row.time("lastUsedAt"), row.flag("turnEnded"),
        row.text("reasoningEffort").singleLine(), row.count("contextTokens"), row.count("contextWindow"),
        split, row.timing(), cache?.time("observedAt"), cache?.count("ttlSeconds"),
        models, breakdown(row.child("providers")), row.text("sessionKind") == "background-review", deviceId,
    )
}

internal fun taskFromSession(
    row: JsonObject, overlay: JsonObject?, host: String, now: Long,
    record: SessionRecord? = sessionRecord(row.text("sessionId"), row, host),
): LiveTask? {
    if (row.flag("archived") == true || row.flag("deleted") == true || row.flag("sourceDeleted") == true) return null
    val client = record?.client ?: return null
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
    return LiveTask(client, record.title, record.model, record.device, record.tokens, status, stamp, expires, record)
}
