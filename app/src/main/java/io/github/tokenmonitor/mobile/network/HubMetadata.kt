package io.github.tokenmonitor.mobile.network

import io.github.tokenmonitor.mobile.model.*
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

internal fun JsonElement?.strings() = (this as? JsonArray).orEmpty().mapNotNull {
    it.string()?.singleLine()?.takeIf(String::isNotBlank)
}

internal fun JsonObject?.textMap(max: Int = 256) = this.orEmpty().mapNotNull { (key, value) ->
    val text = value.string()?.takeIf { it.isNotBlank() && it.length <= max }
    if (text == null || key.isEmpty() || key.length > 512) null else key to text
}.toMap()

internal fun clientChecks(tracked: JsonElement?, status: JsonObject?, health: JsonObject?): List<ClientCheck> {
    val checks = health?.child("clients")
    val clients = tracked.strings() + status?.keys.orEmpty() + checks?.keys.orEmpty()
    return clients.distinct().map { key ->
        val item = checks?.get(key).obj()
        val source = item?.child("source")
        val scan = item?.child("collection")
        ClientCheck(
            key.take(80), item?.text("overall").orEmpty().ifBlank { status?.text(key).orEmpty() },
            scan?.text("state").orEmpty(), source?.count("detectedCount"), source?.count("checkedCount"),
            item?.child("data")?.text("lastActivityDay").orEmpty(), scan?.time("lastSuccessAt"),
            scan?.text("syncDetailCode", "syncFailureStage").orEmpty(),
        )
    }
}

internal fun JsonObject.resetCredits(): ResetCredits? {
    val grants = rows("grants").map {
        ResetGrant(it.text("label").singleLine(), it.count("resetsLeft") ?: it.count("resets_left"),
            it.count("resetsTotal") ?: it.count("resets_total"), it.time("startsAt", "starts_at"),
            it.time("endsAt", "ends_at"), it["clears"].strings(), it.flag("usableNow") ?: it.flag("usable_now"),
            it.flag("paused"), it.flag("useRequiresLimit") ?: it.flag("use_requires_limit"))
    }
    val times = ((this["expirations"] ?: this["credits"] ?: this["expires_at_list"]) as? JsonArray).orEmpty().mapNotNull {
        val row = it.obj()
        if (row != null && row.text("status") !in listOf("", "available")) return@mapNotNull null
        row?.time("expiresAt", "expires_at") ?: JsonObject(mapOf("time" to it)).time("time")
    }.distinct().sorted()
    val next = listOfNotNull(time("nextExpiresAt", "next_expires_at", "expiresAt", "expires_at"), times.firstOrNull()).minOrNull()
    val count = count("availableCount") ?: count("available_count") ?: count("available") ?: count("remaining_count")
    return ResetCredits(count, next, times, grants).takeIf {
        it.count != null || next != null || grants.isNotEmpty()
    }
}

internal fun JsonObject.providerUsage() = ProviderUsage(
    text("period"), count("requests"), count("todayTokens"), count("weekTokens"),
    count("inputTokens"), count("outputTokens"), count("cacheReadTokens"), count("cacheCreationTokens"),
    count("totalTokens"), num("standardCost"), num("actualCost"), num("averageDurationMs"),
)

internal fun accountInfo(item: JsonObject, hosts: Map<String, String>, public: Boolean): AccountInfo? {
    val b = item.child("balance")
    val unit = b?.text("currency").orEmpty()
    val private = item.takeUnless { public }
    val lots = if (public) emptyList() else b?.rows("tranches").orEmpty().mapNotNull {
        CreditLot(it.num("amount") ?: return@mapNotNull null, it.text("currency").ifBlank { unit }, it.time("expiresAt"))
    }
    val device = private?.text("sourceDeviceId").orEmpty()
    val info = AccountInfo(
        origin = hosts[device] ?: device, source = item.text("source"), sourceDetail = item.text("sourceDetail"),
        workspace = private?.text("workspaceKind").orEmpty(), region = item.text("region"),
        action = item.text("actionRequired"), credits = item.child("resetCredits")?.resetCredits(),
        usage = private?.child("usageSummary")?.providerUsage(),
        currency = unit, cash = b?.num("cashBalance"), gift = b?.num("giftBalance"),
        search = b?.num("searchSpend")?.takeUnless { public }, fetch = b?.num("fetchSpend")?.takeUnless { public },
        since = b?.time("trackingSince"), partialMonth = b?.flag("monthSinceTracking") == true,
        requests = b?.count("requestCount"), group = if (public) "" else b?.text("quotaGroup").orEmpty(), lots = lots,
        planUsed = b?.num("planUsed"), planLimit = b?.num("planLimit"), planPercent = b?.num("planPercent"),
        planStatus = b?.text("planStatus").orEmpty(), todayTokens = b?.count("todayTokenTotal"),
        usageDate = b?.text("todayUsageDate", "snapshotDate").orEmpty(),
    )
    return info.takeUnless { it == AccountInfo() }
}
