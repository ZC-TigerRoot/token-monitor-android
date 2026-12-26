package io.github.tokenmonitor.mobile.network

import io.github.tokenmonitor.mobile.model.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

internal fun JsonObject.timing(): Timing? {
    val ms = count("timedDurationMs")?.takeIf { it > 0 } ?: return null
    val output = this["timedOutputTokens"].count()
    val total = this["timedTokens"].count()
    return if (output != null || total != null) Timing(ms, output, total) else null
}

internal fun JsonObject.count(key: String) = this[key].count()

internal fun JsonObject.parts(total: Long, exact: Boolean = false): TokenParts? {
    val known = exact || flag("tokenComponentsAvailable") == true || containsKey("unclassifiedTokens")
    fun component(key: String) = count(key) ?: if (known) 0L else null
    return TokenParts.fromTotal(total, component("outputTokens"), component("cacheReadTokens"),
        component("cacheWriteTokens"), count("unclassifiedTokens"))
}

internal fun breakdown(
    values: JsonObject?, costs: JsonObject? = null, missing: JsonObject? = null,
    components: JsonObject? = null, timing: JsonObject? = null,
): List<Breakdown> = values.orEmpty().mapNotNull { (label, amount) ->
    val row = amount.obj()
    val tokens = (row?.get("tokens") ?: amount).count() ?: return@mapNotNull null
    if (tokens == 0L || label.isBlank()) return@mapNotNull null
    val split = components?.get(label).obj()
    val parts = when {
        split != null -> {
            val input = split.count("inputTokens")
            val output = split.count("outputTokens")
            val read = split.count("cacheReadTokens")
            val write = split.count("cacheWriteTokens")
            val rest = TokenParts.fromTotal(tokens, output, read, write, null)?.input
            TokenParts(input, output, read, write, rest?.let { (it - (input ?: 0L)).coerceAtLeast(0) })
        }
        else -> row?.parts(tokens)
    }
    Breakdown(label.take(256), tokens, (row?.get("cost") ?: costs?.get(label)).number(),
        row?.count("unpricedTokens") ?: missing?.get(label).count() ?: 0,
        parts, timing?.get(label).obj()?.timing(), row?.count("messages"))
}.sortedByDescending { it.tokens }

internal fun project(key: String, raw: JsonObject): Project? {
    val total = raw.count("tokens") ?: raw.count("totalTokens") ?: return null
    val name = raw.text("label").ifBlank { key.take(120) }.singleLine()
    if (key.isBlank() || name.isBlank()) return null
    return Project(key, name, Usage(total, raw.num("costUsd", "cost"),
        breakdown(raw.child("clients")), breakdown(raw.child("models")),
        unpriced = raw.count("unpricedTokens") ?: 0))
}

// Avoid materializing session maps on all-time counters or on the device-history route.
@Serializable
internal class WirePeriods(
    val today: WireSessionPeriod? = null,
    val month: WireSessionPeriod? = null,
    val allTime: WirePeriod? = null,
) {
    operator fun get(key: String): WirePeriod? = when (key) {
        "today" -> today
        "month" -> month
        "allTime" -> allTime
        else -> null
    }
}

@Serializable
internal class WireSessionPeriod : WirePeriod() {
    val sessions: JsonElement? = null
    val sessionActivity: JsonElement? = null
}

@Serializable
internal open class WirePeriod(
    val totalTokens: JsonElement? = null,
    val costUsd: JsonElement? = null,
    val outputTokens: JsonElement? = null,
    val cacheReadTokens: JsonElement? = null,
    val cacheWriteTokens: JsonElement? = null,
    val unpricedTokens: JsonElement? = null,
    val unclassifiedTokens: JsonElement? = null,
    val capabilities: JsonObject? = null,
    val timedDurationMs: JsonElement? = null,
    val timedOutputTokens: JsonElement? = null,
    val timedTokens: JsonElement? = null,
    val modelThroughput: JsonObject? = null,
    val clients: JsonObject? = null,
    val models: JsonObject? = null,
    val clientCosts: JsonObject? = null,
    val modelCosts: JsonObject? = null,
    val clientCacheReads: JsonObject? = null,
    val clientCacheWrites: JsonObject? = null,
    val clientOutputs: JsonObject? = null,
    val clientUnclassifiedTokens: JsonObject? = null,
    val clientUnpricedTokens: JsonObject? = null,
    val modelCacheReads: JsonObject? = null,
    val modelCacheWrites: JsonObject? = null,
    val modelOutputs: JsonObject? = null,
    val modelUnclassifiedTokens: JsonObject? = null,
    val modelUnpricedTokens: JsonObject? = null,
    val clientModels: JsonObject? = null,
    val clientModelCosts: JsonObject? = null,
    val clientModelUnpricedTokens: JsonObject? = null,
    val projects: JsonElement? = null,
) {
    private fun rows(byTool: Boolean): List<Breakdown> {
        val reads = if (byTool) clientCacheReads else modelCacheReads
        val writes = if (byTool) clientCacheWrites else modelCacheWrites
        val outputs = if (byTool) clientOutputs else modelOutputs
        val unknown = if (byTool) clientUnclassifiedTokens else modelUnclassifiedTokens
        val values = if (byTool) breakdown(clients, clientCosts, clientUnpricedTokens)
            else breakdown(models, modelCosts, modelUnpricedTokens, timing = modelThroughput)
        if (reads == null && writes == null && outputs == null && unknown == null) return values
        return values.map { row ->
            fun lookup(map: JsonObject?) = map?.let { it.count(row.name) ?: 0L }
            val rest = lookup(unknown)
            val split = TokenParts.fromTotal(row.tokens, lookup(outputs), lookup(reads), lookup(writes), rest)
            row.copy(parts = if (capabilities?.flag("tokenComponents") == false && rest == null)
                split?.copy(input = null) else split)
        }
    }

    fun usage(): Usage? {
        val count = totalTokens.count() ?: return null
        val exact = capabilities?.flag("tokenComponents") != false
        fun component(value: JsonElement?) = value.count()?.takeIf { exact || it > 0 }
        val output = component(outputTokens)
        val read = component(cacheReadTokens)
        val write = component(cacheWriteTokens)
        val unknown = unclassifiedTokens.count() ?: if (!exact)
            (count - (output ?: 0) - (read ?: 0) - (write ?: 0)).coerceAtLeast(0) else null
        val timing = timedDurationMs.count()?.takeIf { it > 0 && capabilities?.flag("throughput") != false }
            ?.let { Timing(it, timedOutputTokens.count(), timedTokens.count()) }
        val matrix = clientModels.orEmpty().mapNotNull { (client, value) ->
            val models = breakdown(value.obj(), clientModelCosts?.get(client).obj(), clientModelUnpricedTokens?.get(client).obj())
            if (models.isEmpty()) null else client.take(256) to models
        }.toMap()
        return Usage(count, costUsd.number(), rows(true), rows(false), output, read, unpricedTokens.count() ?: 0,
            write, unknown, timing, matrix)
    }
}
