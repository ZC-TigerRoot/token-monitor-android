package io.github.tokenmonitor.mobile.network

import io.github.tokenmonitor.mobile.model.*
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import java.time.LocalDate

internal fun String.validDate() = if (length != 10) null else runCatching { LocalDate.parse(this) }.getOrNull()

private fun JsonObject.plan(defaultCurrency: String): PlanPeriod? {
    val start = text("startDate").validDate() ?: return null
    val step = (count("intervalCount") ?: 1).coerceIn(1L, 24L).toInt() *
        if (text("interval") == "year") 12 else 1
    return PlanPeriod(text("planName").singleLine(), count("amountMinor") ?: return null,
        text("currency").ifEmpty { defaultCurrency }, start, step, flag("autoRenew") != false,
        text("endDate").validDate()?.takeIf { it > start }, text("nextRenewalOverride").validDate())
}

internal fun parseLedger(doc: JsonObject, prefs: HubPreferences): Ledger {
    if (doc["subscriptions"] !is JsonArray) throw Problem("Hub 未提供订阅账本")
    val entries = doc.rows("subscriptions").mapNotNull { item ->
        val provider = item.text("provider")
        if (provider.isBlank()) return@mapNotNull null
        val currency = item.text("currency")
        val title = item.text("customName").singleLine().ifBlank { displayName(provider) }
        val key = item.child("binding")?.text("accountKey")
        val account = prefs.accounts[provider]?.labels?.get(key)
            ?: item.text("customAccountName").ifBlank { item.child("binding")?.text("profileName").orEmpty() }
        val prepaid = item.text("kind") == "topup"
        val topUps = if (!prepaid) emptyList() else item.rows("topUps").mapNotNull top@{
            TopUp(it.text("date").validDate() ?: return@top null, it.count("amountMinor") ?: return@top null,
                it.count("creditAmountMinor"), it.text("creditCurrency").ifBlank { currency })
        }.sortedByDescending { it.date }
        val periods = if (prepaid) emptyList() else item.rows("periods").ifEmpty { listOf(item) }
            .mapNotNull { it.plan(currency) }.sortedBy { it.start }.distinctBy { it.start }
        val plans = periods.mapIndexed { i, p ->
            val switch = periods.getOrNull(i + 1)?.start
            if (switch != null && (p.stop ?: LocalDate.MAX) > switch) p.copy(end = switch, renew = false) else p
        }
        if (topUps.isEmpty() && plans.isEmpty()) return@mapNotNull null
        SubscriptionEntry(provider, title, account.singleLine(), plans, currency, topUps)
    }
    return Ledger(entries, doc.time("updatedAt"))
}
