package io.github.tokenmonitor.mobile.model

import java.time.LocalDate

private val separators = Regex("[._\\s-]+")
private fun String.aliasKey() = lowercase().replace(separators, "-").trim('-')
private fun String.leaf() = trimEnd('/').substringAfterLast('/')

/** Keep the original IDs and money in storage. Group only the presentation of matching models. */
class ModelNames(prefs: HubPreferences, ids: List<String>) {
    private val explicit = prefs.aliases.mapKeys { it.key.aliasKey() }
    private val inferred = if (prefs.grouping !in listOf("duplicates", "prefix")) emptyMap()
        else ids.distinct().groupBy { it.leaf().aliasKey() }.filterValues {
            prefs.grouping == "prefix" || it.size > 1
        }.mapValues { (_, group) ->
            group.minWith(compareBy<String> { it != it.leaf() }.thenBy { it.leaf() != it.leaf().lowercase() }
                .thenBy { it.leaf().any { ch -> ch == '.' || ch == '_' || ch.isWhitespace() } }
                .thenBy { it.leaf().length }.thenBy { it.lowercase() }).leaf()
        }

    fun resolve(id: String): String {
        explicit[id.aliasKey()]?.let { return it }
        val short = inferred[id.leaf().aliasKey()] ?: return id
        return explicit[short.aliasKey()] ?: short
    }

    fun group(rows: List<Breakdown>): List<Breakdown> {
        if (explicit.isEmpty() && inferred.isEmpty()) return rows
        return mergeRows(rows.map { it.copy(name = resolve(it.name)) })
    }

    fun apply(usage: Usage) = if (explicit.isEmpty() && inferred.isEmpty()) usage else usage.copy(
        models = group(usage.models),
        clientModels = usage.clientModels.mapValues { group(it.value) },
    )
}

fun List<Breakdown>.modelNames(prefs: HubPreferences) = ModelNames(prefs, map { it.name })

private fun <T> List<T>.sumKnown(field: (T) -> Long?): Long? {
    if (isEmpty()) return null
    var sum = 0L
    for (row in this) sum += field(row) ?: return null
    return sum
}

fun mergeRows(rows: List<Breakdown>): List<Breakdown> = rows.groupBy { it.name }.map { (key, bucket) ->
    if (bucket.size == 1) return@map bucket.first()
    val time = bucket.mapNotNull { it.timing }
    val hasParts = bucket.all { it.parts != null }
    val parts = if (hasParts) TokenParts(bucket.sumKnown { it.parts?.input }, bucket.sumKnown { it.parts?.output },
        bucket.sumKnown { it.parts?.read }, bucket.sumKnown { it.parts?.write },
        bucket.sumOf { it.parts?.unknown ?: 0 }, bucket.sumKnown { it.parts?.reasoning }) else null
    val duration = time.sumOf { it.durationMs }
    val timing = if (duration > 0) Timing(duration, time.sumKnown { it.output }, time.sumKnown { it.tokens }) else null
    val reference = bucket.referenceSubtotal()
    val costs = bucket.mapNotNull { it.cost }
    // A reference-only route must not hide a paid sibling under the same display alias.
    val partial = reference != null && costs.isNotEmpty() && costs.size < bucket.size
    val known = costs.takeIf { partial || it.size == bucket.size }?.sum()
    val unpriced = bucket.sumOf { if (partial && it.cost == null) it.tokens else it.unpriced }
    Breakdown(key, bucket.sumOf { it.tokens }, known, unpriced, parts, timing, bucket.sumKnown { it.messages }, reference)
}.sortedByDescending { it.tokens }

fun List<Usage>.combined(): Usage {
    val costs = mapNotNull { it.cost }
    return Usage(sumOf { it.tokens }, costs.takeIf { it.size == size && isNotEmpty() }?.sum(),
        mergeRows(flatMap { it.clients }), mergeRows(flatMap { it.models }),
        sumKnown { it.output }, sumKnown { it.cacheRead }, sumOf { it.unpriced },
        sumKnown { it.cacheWrite }, sumKnown { it.unclassified })
}

fun mergeProjects(projects: List<Project>): List<Project> = projects.groupBy { it.key }.map { (key, rows) ->
    if (rows.size == 1) rows.first()
    else Project(key, rows.minOf { it.label }, rows.map { it.usage }.combined())
}.sortedByDescending { it.usage.tokens }

/** Fill only absent months from available days. Never sum the daily and monthly tiers together. */
fun HistoryReport.monthly(): List<MonthUsage> {
    val existing = months.mapTo(mutableSetOf()) { it.month }
    val extra = days.groupBy { it.date.take(7) }.filterKeys { it !in existing }.map { (key, values) ->
        MonthUsage(key, values.map { it.usage }.combined(), values.sumKnown { it.activeMs }, values.sumKnown { it.messages })
    }
    return (months + extra).sortedByDescending { it.month }
}

/** Calculated from dated observations only. Callers label the visible scope on incomplete histories. */
fun List<Day>.activity(today: LocalDate): HistorySummary {
    val active = filter { it.usage.tokens > 0 }.map { LocalDate.parse(it.date) }.distinct().sorted()
    var run = 0L
    var best = 0L
    var previous: LocalDate? = null
    for (date in active) {
        run = if (previous?.plusDays(1) == date) run + 1L else 1L
        best = maxOf(best, run)
        previous = date
    }
    return HistorySummary(active.size.toLong(), false, if (previous == today) run else 0, best,
        maxOfOrNull { it.usage.tokens }, mergeRows(flatMap { it.usage.models }).firstOrNull()?.name.orEmpty(),
        sumKnown { it.messages }, sumKnown { it.activeMs })
}
