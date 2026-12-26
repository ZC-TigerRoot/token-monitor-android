package io.github.tokenmonitor.mobile.network

import io.github.tokenmonitor.mobile.model.Metric
import io.github.tokenmonitor.mobile.model.Window
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.*
import java.io.InputStream
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

internal val wireJson = Json { ignoreUnknownKeys = true; coerceInputValues = true }

@OptIn(ExperimentalSerializationApi::class)
internal inline fun <reified T> parse(input: InputStream): T = wireJson.decodeFromStream<T>(input)

internal fun JsonElement?.obj() = this as? JsonObject
internal fun JsonElement?.string() = (this as? JsonPrimitive)?.contentOrNull?.trim()
internal fun JsonElement?.number() = string()?.toDoubleOrNull()?.takeIf { it.isFinite() }
internal fun JsonElement?.count() = string()?.toLongOrNull()?.takeIf { it >= 0 }
internal fun JsonObject.child(vararg names: String) = names.firstNotNullOfOrNull { this[it].obj() }
internal fun JsonObject.rows(vararg names: String) = names.firstNotNullOfOrNull { this[it] as? JsonArray }
    .orEmpty().mapNotNull { it.obj() }
internal fun JsonObject.text(vararg names: String) = names.firstNotNullOfOrNull {
    this[it].string()?.takeIf(String::isNotBlank)?.take(120)
}.orEmpty()
internal fun JsonObject.num(vararg names: String) = names.firstNotNullOfOrNull { this[it].number() }
internal fun JsonObject.flag(name: String) = (this[name] as? JsonPrimitive)?.booleanOrNull
internal fun JsonObject.time(vararg names: String): Long? = names.firstNotNullOfOrNull { key ->
    val raw = this[key].string() ?: return@firstNotNullOfOrNull null
    val numeric = raw.toDoubleOrNull()?.takeIf { it.isFinite() }
    when {
        numeric != null -> (if (numeric < 1e12) numeric * 1000 else numeric).toLong()
        raw.length == 10 -> runCatching { LocalDate.parse(raw).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() }.getOrNull()
        else -> runCatching { Instant.parse(raw).toEpochMilli() }.getOrNull()
    }?.takeIf { it in 1..253402300799999L }
}

internal inline fun <T> optional(block: () -> T): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (_: java.io.IOException) {
    null
} catch (_: kotlinx.serialization.SerializationException) {
    null
}

internal fun window(
    name: String,
    left: Double? = null,
    percentUsed: Double? = null,
    remaining: Double? = null,
    used: Double? = null,
    limit: Double? = null,
    currency: String = "",
    metric: Metric = Metric.QUOTA,
    resets: Long? = null,
    boundary: String = "reset",
    detail: String = "",
    unlimited: Boolean = false,
    meter: Boolean = true,
): Window {
    val percent = left ?: percentUsed?.let { 100 - it } ?: limit?.takeIf { it > 0 }?.let { total ->
        remaining?.let { 100 * (it / total) } ?: used?.let { 100 - 100 * (it / total) }
    }
    return Window(
        name, percent?.takeIf { !unlimited && it.isFinite() }?.coerceIn(0.0, 100.0),
        remaining, used, limit, currency, metric, resets, boundary, detail, unlimited, meter,
    )
}

internal fun credit(
    amount: Double?, currency: String, name: String = "可用余额", total: Double? = null,
    used: Double? = null, unlimited: Boolean = false, resets: Long? = null, boundary: String = "reset",
) = window(name, remaining = amount, limit = total, used = used, currency = currency,
    metric = Metric.CREDITS, unlimited = unlimited, resets = resets, boundary = boundary,
    meter = total != null && total > 0)
