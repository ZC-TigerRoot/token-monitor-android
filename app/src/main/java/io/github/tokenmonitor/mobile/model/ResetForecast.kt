package io.github.tokenmonitor.mobile.model

internal enum class ResetType(val label: String) {
    REGULAR("常规重置"), BANKED("备用重置额度"),
}

internal sealed interface NextReset {
    data class Scheduled(val at: Long?, val type: ResetType?) : NextReset
    data class Watch(val predictedAt: Long?, val chancePercent: Double?, val expiresAt: Long?) : NextReset
}

/** Public service-wide information, never an account's quota window. */
internal data class ResetForecast(
    val next: NextReset? = null,
    val latestAt: Long? = null,
    val latestType: ResetType? = null,
    val stale: Boolean = false,
) {
    // Expiry ends a watch, not a schedule. Only latest_reset can confirm a reset.
    fun nextAt(now: Long): NextReset? = next?.takeUnless {
        it is NextReset.Watch && it.expiresAt != null && it.expiresAt <= now
    }
}
