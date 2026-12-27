package io.github.tokenmonitor.mobile.data

import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.network.comparisonKeys

/** Compare only explicitly scoped identifiers. Never change account IDs, history or pin ownership. */
private fun Source.sameRegion(remote: Account): Boolean {
    if (!service.hasRegion) return true
    return when (remote.info?.region.orEmpty()) {
        "" -> true
        "bigmodel-cn", "cn" -> !international
        "en", "global", "intl" -> international
        else -> false
    }
}

private data class Pairing(val hub: Account, val direct: Account, val kind: MatchKind)

private fun Saved.accountMatches(links: MutableMap<String, String>): Map<String, AccountMatch> {
    val privateHub = server?.takeUnless { it.source.publicStats } ?: return emptyMap()
    if (connections.size < 2) return emptyMap()
    val accounts = readings
    val remote = accounts.filter { it.fromHub }.groupBy { it.account.provider }
    val matched = mutableMapOf<String, AccountMatch>()
    val pairs = mutableListOf<Pairing>()
    for (read in accounts) {
        if (read.fromHub || !read.account.identified) continue
        val source = read.connection.source
        val local = read.account
        if (source.service.provider != local.provider) continue
        val candidates = remote[local.provider] ?: continue
        val keys = source.comparisonKeys(local.profileKey)
        val prefix = "${privateHub.source.id}/${local.provider}/"
        val pair = candidates.mapNotNull { candidate ->
            val account = candidate.account
            if (!account.identified || !account.id.startsWith(prefix) || !source.sameRegion(account)) return@mapNotNull null
            val key = account.id.removePrefix(prefix)
            // Prefer a user-scoped identity over a credential if both are present.
            val kind = keys.entries.firstOrNull { it.key == key || it.key in account.keyAliases }?.value
                ?: return@mapNotNull null
            Pairing(account, local, kind)
        }.singleOrNull()
        if (pair != null) pairs += pair
        else matched[local.id] = AccountMatch(MatchKind.UNKNOWN)
    }

    // If there are several matched accounts of one provider, show the same number on both cards.
    for (provider in pairs.groupBy { it.hub.provider }.values) {
        val groups = provider.groupBy { it.hub.id }
        groups.values.forEachIndexed { i, group ->
            val number = (i + 1).takeIf { groups.size > 1 }
            val first = group.first()
            matched[first.hub.id] = AccountMatch(first.kind, first.direct.label, number, group.size)
            group.forEach { pair ->
                matched[pair.direct.id] = AccountMatch(pair.kind, pair.hub.label, number)
                if (pair.kind == MatchKind.ACCOUNT) links[pair.direct.id] = pair.hub.id
            }
        }
    }
    return matched
}

/** Only the display result crosses into the UI. Recompute it after every edit, refresh and removal. */
internal fun Saved.forDisplay(): Saved {
    val links = mutableMapOf<String, String>()
    val matches = accountMatches(links)
    return copy(connections = connections.map { link ->
        val snapshot = link.snapshot
        val visible = if (snapshot == null || snapshot.accounts.none {
                it.profileKey != null || it.keyAliases.isNotEmpty() || it.match != null || it.id in matches
            }) snapshot else snapshot.copy(accounts = snapshot.accounts.map { account ->
            account.copy(profileKey = null, keyAliases = emptyList(), match = matches[account.id],
                matchedHubId = links[account.id])
        })
        link.copy(source = link.source.redacted(), snapshot = visible)
    })
}
