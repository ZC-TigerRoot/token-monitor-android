package io.github.tokenmonitor.mobile.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

@Serializable
data class ResetGrant(
    val label: String, val left: Long?, val total: Long?, val starts: Long?, val ends: Long?,
    val clears: List<String>, val usable: Boolean?, val paused: Boolean?, val requiresLimit: Boolean?,
)

@Serializable
data class ResetCredits(
    val count: Long?, val next: Long?, val expirations: List<Long> = emptyList(),
    val grants: List<ResetGrant> = emptyList(),
)

@Serializable
data class CreditLot(val amount: Double, val currency: String, val expiresAt: Long?)

@Serializable
data class ProviderUsage(
    val period: String, val requests: Long?, val today: Long?, val week: Long?,
    val input: Long?, val output: Long?, val read: Long?, val write: Long?, val total: Long?,
    val standardCost: Double?, val actualCost: Double?, val durationMs: Double?,
)

@Serializable
data class AccountInfo(
    val origin: String = "", val source: String = "", val sourceDetail: String = "",
    val workspace: String = "", val region: String = "", val action: String = "",
    val credits: ResetCredits? = null, val usage: ProviderUsage? = null,
    val currency: String = "", val cash: Double? = null, val gift: Double? = null,
    val search: Double? = null, val fetch: Double? = null, val since: Long? = null,
    val partialMonth: Boolean = false, val requests: Long? = null, val group: String = "",
    val lots: List<CreditLot> = emptyList(),
    val planUsed: Double? = null, val planLimit: Double? = null, val planPercent: Double? = null,
    val planStatus: String = "", val todayTokens: Long? = null, val usageDate: String = "",
) {
    val hasReading get() = credits != null || usage != null || lots.isNotEmpty() ||
        listOf(cash, gift, search, fetch, requests, planUsed, planLimit, planPercent, todayTokens).any { it != null }
}

@Serializable
data class SharedAccounts(
    val labels: Map<String, String> = emptyMap(), val order: List<String> = emptyList(),
    val plans: Map<String, String> = emptyMap(),
)

@Serializable
data class ModelPrice(
    val model: String, val input: Double?, val output: Double?, val read: Double?,
    val write: Double?, val writeHour: Double?,
)

@Serializable
data class HubPreferences(
    val revisions: Map<String, Long> = emptyMap(),
    val aliases: Map<String, String> = emptyMap(),
    val grouping: String = "off",
    val pricing: List<ModelPrice> = emptyList(),
    val accounts: Map<String, SharedAccounts> = emptyMap(),
    @Transient val hideCosts: Boolean = false,
) {
    fun present(rows: List<Account>): List<Account> {
        if (accounts.isEmpty()) return rows
        return rows.groupBy { it.provider }.flatMap { (provider, group) ->
            val prefs = accounts[provider] ?: return@flatMap group
            val order = prefs.order.withIndex().associate { it.value to it.index }
            fun key(a: Account) = if (!a.identified) "" else a.id.substringAfter('/').substringAfter('/')
            group.sortedBy { order[key(it)] ?: Int.MAX_VALUE }.map { a ->
                val id = key(a)
                if (id.isBlank()) a else a.copy(
                    label = prefs.labels[id]?.takeIf { it.isNotBlank() } ?: a.label,
                    plan = prefs.plans[id]?.takeIf { it.isNotBlank() } ?: a.plan,
                )
            }
        }
    }
}
