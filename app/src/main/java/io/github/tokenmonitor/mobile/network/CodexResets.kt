package io.github.tokenmonitor.mobile.network

import io.github.tokenmonitor.mobile.model.NextReset
import io.github.tokenmonitor.mobile.model.ResetForecast
import io.github.tokenmonitor.mobile.model.ResetType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

/** One anonymous client for all entry points. Never use account or Hub credentials here. */
internal class CodexResets(
    private val transport: Transport,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    companion object {
        private const val STATUS = "https://codex-resets.com/api/v1/status"
        val shared by lazy { CodexResets(HttpTransport()) }
    }

    private val lock = Mutex()
    private var cached: Result<ResetForecast>? = null
    private var cachedAt = 0L
    private var validUntil = 0L

    suspend fun fetch(force: Boolean = false): ResetForecast = lock.withLock {
        if (!force && clock() in cachedAt until validUntil) cached?.let { return@withLock it.getOrThrow() }
        val result = try {
            val forecast = withTimeoutOrNull(6_000L) {
                transport.get(STATUS, emptyMap(), maxBytes = 256L * 1024) { readStatus(parse(it)) }
            } ?: throw Problem("读取重置预测超时，请稍后重试")
            Result.success(forecast)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Don't store a response body or prompt for account credentials on a public API failure.
            val previous = cached?.getOrNull()
            if (previous != null) Result.success(previous.copy(stale = true))
            else Result.failure(when {
                e is SerializationException -> Problem("重置预测数据格式异常，请稍后重试")
                e is Problem && e.status in 300..499 && e.status != 429 ->
                    Problem("暂时无法读取重置预测，请稍后重试", e.status)
                else -> Problem(e.explain(), (e as? Problem)?.status ?: 0)
            })
        }
        cached = result
        cachedAt = clock()
        val data = result.getOrNull()
        val expiry = (data?.nextAt(cachedAt) as? NextReset.Watch)?.expiresAt
        val ttl = if (data == null || data.stale) 30_000L else 15 * 60_000L
        validUntil = minOf(cachedAt + ttl, expiry ?: Long.MAX_VALUE)
        result.getOrThrow()
    }

    private fun readStatus(body: JsonObject): ResetForecast {
        val data = body.child("data") ?: body
        val last = data.child("latest_reset", "latestReset", "last_reset", "lastReset")
        val schedule = data.child("scheduled_reset", "scheduledReset")
        val next = when {
            schedule != null && schedule.text("status").equals("scheduled", ignoreCase = true) ->
                NextReset.Scheduled(schedule.time("scheduled_for", "scheduledFor"), schedule.resetType())
            data["active_watch"] == JsonNull || data["activeWatch"] == JsonNull -> null
            else -> readWatch(data.child("active_watch", "activeWatch", "watch", "forecast", "prediction") ?: invalid())
        }
        return ResetForecast(
            next = next,
            latestAt = last?.time("reset_at", "resetAt", "occurred_at", "occurredAt", "announced_at", "announcedAt")
                ?: data.time("latest_reset_at", "latestResetAt", "last_reset_at", "lastResetAt", "latest_reset", "latestReset"),
            latestType = last?.resetType(),
        )
    }

    private fun JsonObject.resetType() = when (text("reset_type", "resetType").lowercase()) {
        "regular" -> ResetType.REGULAR
        "banked" -> ResetType.BANKED
        else -> null
    }

    private fun readWatch(watch: JsonObject): NextReset.Watch? {
        val forecast = watch.child("forecast", "prediction") ?: watch
        val active = watch.text("active", "is_active", "isActive", "status").ifEmpty { forecast.text("active") }
            .lowercase()
        if (active in setOf("false", "0", "inactive", "closed", "no")) return null
        val chance = forecast.num("reset_chance_percent", "resetChancePercent", "probability_percent",
            "probabilityPercent", "chance_percent", "chancePercent", "percentage")?.takeIf { it in 0.0..100.0 }
            ?: forecast.num("probability", "probability_48h", "probability48h", "chance", "confidence", "score")
                ?.takeIf { it in 0.0..1.0 }?.times(100)
        val predicted = forecast.time("predicted_at", "predictedAt", "expected_at", "expectedAt", "target_at",
            "targetAt", "predicted_for", "predictedFor", "expected_reset_at", "expectedResetAt", "deadline", "until", "by")
        if (active !in setOf("true", "1", "active", "open", "yes") && !watch.text("level").equals("strong", true)
            && chance == null && predicted == null) invalid()

        // A watch's deadline is not itself a predicted reset.
        val expires = forecast.expiry() ?: watch.expiry()
        return NextReset.Watch(predicted, chance, expires)
    }

    private fun JsonObject.expiry(): Long? {
        val names = arrayOf("valid_until", "validUntil", "expires_at", "expiresAt")
        return time(*names) ?: if (text(*names).isNotEmpty()) invalid() else null
    }

    private fun invalid(): Nothing = throw Problem("重置预测数据格式异常，请稍后重试")
}
