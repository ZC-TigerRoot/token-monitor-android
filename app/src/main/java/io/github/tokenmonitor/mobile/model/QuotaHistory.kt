package io.github.tokenmonitor.mobile.model

import kotlinx.serialization.Serializable

/**
 * One observation per phone-local day and stable account. These are readings, never
 * deltas. A rolling reset, a top-up and a plan change can all increase a balance.
 */
@Serializable
data class QuotaRecord(
    val date: String,
    val observedAt: Long,
    val windows: List<Window>,
    val spend: Spend? = null,
)

internal const val QUOTA_DAYS = 14

internal fun Connection.withRecordsFrom(previous: Connection?): Connection {
    val fresh = snapshot ?: return this
    val today = fresh.fetchedAt.localDate()
    val start = today.minusDays(QUOTA_DAYS - 1L).toString()
    val end = today.toString()
    // An offline desktop may omit an account from one successful Hub response.
    // Keep its readings within the same 14-day range, without rendering a phantom account.
    val records = previous?.records.orEmpty().mapValues { (_, readings) ->
        readings.filter { it.date in start..end }
    }.filterValues { it.isNotEmpty() }.toMutableMap()
    for (account in fresh.accounts) {
        if (!account.identified) {
            records.remove(account.id)
            continue
        }
        val rows = records[account.id].orEmpty().toMutableList()
        val observed = (account.updated ?: fresh.fetchedAt).coerceAtMost(fresh.fetchedAt)
        val date = observed.localDate().toString()
        if (account.available && !account.stale && date >= start) {
            val windows = account.windows.filterNot { it.elapsed(observed) }.map { it.copy(detail = "") }
            if (windows.isNotEmpty() || account.spend?.meaningful == true) {
                rows.add(0, QuotaRecord(date, observed, windows, account.spend))
            }
        }
        if (rows.isNotEmpty()) {
            records[account.id] = rows.sortedByDescending { it.observedAt }.distinctBy { it.date }
        }
    }
    return copy(records = records, samples = fresh.collectSamples(previous?.samples.orEmpty()))
}
