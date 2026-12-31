package io.github.tokenmonitor.mobile.model

/** The Hub subtotal and this comparison are deliberately independent, even after alias grouping. */
data class PriceReference(val low: Double, val high: Double, val tokens: Long, val basis: Basis) {
    enum class Basis { CUSTOM, PUBLIC, MIXED }

    val range: String get() {
        val start = amount(low, "USD")
        val end = amount(high, "USD")
        return if (start == end) start else "$start–$end"
    }
    val explanation: String get() = when (basis) {
        Basis.CUSTOM -> "按完整模型 ID 匹配 Hub 自定义单价。"
        Basis.PUBLIC -> "按 DeepSeek 公开价（空闲至高峰）折算。"
        Basis.MIXED -> "分别按 Hub 自定义单价和 DeepSeek 公开价折算。"
    } + "仅供参考，不代表第三方实付，不计入 Hub 合计。"
}

internal fun List<Breakdown>.referenceSubtotal(): PriceReference? {
    val rows = mapNotNull { it.reference }
    val first = rows.firstOrNull() ?: return null
    if (rows.size == 1) return first
    val basis = if (rows.all { it.basis == first.basis }) first.basis else PriceReference.Basis.MIXED
    return PriceReference(rows.sumOf { it.low }, rows.sumOf { it.high }, rows.sumOf { it.tokens }, basis)
        .takeIf { it.high.isFinite() }
}

internal fun Breakdown.costLabel(): String? {
    val known = cost?.let { cost(it, unpriced) }
    val ref = reference ?: return known
    val label = if (ref.tokens == tokens) "参考" else "部分参考"
    return listOfNotNull(known, "$label ${ref.range}").joinToString(" · ")
}

// USD / million tokens, 2026-12-31 off-peak snapshot: https://api-docs.deepseek.com/quick_start/pricing/
// The counters do not tell us the billing route or time of each request. Peak is twice off-peak.
private val flash = ModelPrice("deepseek-flash", .15, .60, .003, .15, null)
private val pro = ModelPrice("deepseek-v4-pro", .66, 1.98, .022, .66, null)
private val flashId = Regex("""deepseek-(?:flash|v4-flash(?:-vision-exp)?|v4\.1-flash)(?:-\d{4})?""")
private val proId = Regex("""deepseek-v4-pro(?:-\d{4})?""")
private val free = Regex("""(?:^|[/:\s_\-\[])free(?:$|[/:\s_\-\]])""")

private fun ModelPrice.quote(parts: TokenParts, total: Long): Double? {
    if ((parts.unknown ?: 0) != 0L) return null
    if ((parts.write ?: 0) > 0 && writeHour != null && writeHour != write) return null
    var left = total
    var sum = 0.0
    fun charge(count: Long?, price: Double?): Boolean {
        if (count == null || count !in 0..left) return false
        if (count == 0L) return true
        if (price == null || !price.isFinite() || price < 0) return false
        left -= count
        sum += count * price
        return true
    }
    // Reasoning is already included in output. Do not guess a split or fill custom rates from another table.
    if (!charge(parts.input, input) || !charge(parts.output, output) ||
        !charge(parts.read, read) || !charge(parts.write, write) || left != 0L) return null
    return (sum / 1_000_000).takeIf { it.isFinite() }
}

internal class DeepSeekPricing(prefs: HubPreferences) {
    private val hidden = prefs.hideCosts
    private val custom = prefs.pricing.groupBy { it.model.trim().lowercase() }

    private fun estimate(row: Breakdown, parts: TokenParts): PriceReference? {
        // Some Hubs omit both the price key and unpriced counter. An explicit 0, on the
        // other hand, may be a free route. Never reprice a paid or partly priced row.
        if (hidden || row.cost != null || row.tokens <= 0 ||
            (row.unpriced != 0L && row.unpriced != row.tokens)) return null
        val id = row.name.trim().lowercase()
        val route = id.substringAfterLast('/')
        val leaf = route.substringAfterLast(':')
        if (!route.startsWith("deepseek-") && !leaf.startsWith("deepseek-")) return null
        if (free.containsMatchIn(id)) return null
        val exact = custom[id]
        if (exact != null) {
            val value = exact.singleOrNull()?.quote(parts, row.tokens) ?: return null
            return PriceReference(value, value, row.tokens, PriceReference.Basis.CUSTOM)
        }
        val rate = when {
            flashId.matches(leaf) -> flash
            proId.matches(leaf) -> pro
            else -> return null
        }
        val low = rate.quote(parts, row.tokens) ?: return null
        return PriceReference(low, low * 2, row.tokens, PriceReference.Basis.PUBLIC)
    }

    private fun model(row: Breakdown, fallback: TokenParts? = null): Breakdown {
        val parts = row.parts ?: fallback ?: return row
        val reference = estimate(row, parts) ?: return row
        return row.copy(parts = parts, reference = reference)
    }

    fun apply(usage: Usage): Usage {
        if (hidden || usage.models.isEmpty()) return usage
        val models = usage.models.map { row ->
            val single = usage.models.size == 1 && row.tokens == usage.tokens
            model(row, if (single) usage.parts else null)
        }
        if (models.none { it.reference != null }) return usage
        // An intersection can use the split on either axis if it covers that whole row.
        // With several tools and several models there is no safe way to prorate a split.
        val complete = models.filter { it.reference != null }.associateBy { it.name }
        val tools = usage.clients.associateBy { it.name }
        val matrix = usage.clientModels.mapValues { (tool, rows) ->
            val client = tools[tool]
            rows.map { row ->
                val full = complete[row.name]
                when {
                    full == null || row.cost != null || client?.cost == 0.0 -> row
                    row.unpriced != 0L && row.unpriced != row.tokens -> row
                    row.tokens == full.tokens -> row.copy(reference = full.reference)
                    rows.size == 1 && client != null && row.tokens == client.tokens -> model(row, client.parts)
                    else -> row
                }
            }
        }
        // The default overview reads clients, not models or the nested cross-tab. Only
        // attach a comparison to the tool; it must never be added back to the Hub total.
        val clients = usage.clients.map { tool ->
            val rows = matrix[tool.name].orEmpty()
            val ref = rows.referenceSubtotal()
            if (ref == null || tool.cost != null || rows.sumOf { it.tokens } > tool.tokens ||
                (tool.unpriced > 0 && ref.tokens > tool.unpriced)) tool
            else tool.copy(reference = ref)
        }
        return usage.copy(clients = clients, models = models, clientModels = matrix)
    }

    fun sessionModels(session: SessionRecord): List<Breakdown> = session.models.map { row ->
        val single = session.models.size == 1 && row.tokens == session.tokens
        if (single && (session.cost != null || session.unpriced != 0L && session.unpriced != row.tokens)) row
        else model(row, if (single) session.parts else null)
    }
}

/** Resolve prices by raw ID, before any display aliases strip a third-party prefix. */
internal fun Usage.presentModels(prefs: HubPreferences): Usage =
    models.modelNames(prefs).apply(DeepSeekPricing(prefs).apply(this))
