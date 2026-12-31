package io.github.tokenmonitor.mobile

import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.network.Hub
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class DeepSeekPricingTest {
    private val id = "deepseek/deepseek-v4.1-flash"
    private val hub = Source(Service.HUB)
    private val parts = TokenParts(1_000_000, 1_000_000, 1_000_000, 0, reasoning = 100_000)
    private val flash = Breakdown(id, 3_000_000, parts = parts)
    private val price = ModelPrice(id, 1.0, 2.0, .25, null, null)
    private fun show(row: Breakdown, vararg rates: ModelPrice) =
        Usage(row.tokens, models = listOf(row)).presentModels(HubPreferences(pricing = rates.toList())).models.single()

    @Test fun sparsePriceAndWriteKeysWithNoUnpricedMapWorkForPollAndPush() {
        val body = """{"periods":{"today":{"totalTokens":5000000,"costUsd":0.42,
            "capabilities":{"tokenComponents":true},"models":{"$id":4000000,"other":1000000},
            "modelCosts":{"other":0.42},"modelOutputs":{"$id":500000},"modelCacheReads":{"$id":3000000},
            "modelCacheWrites":{},"modelUnclassifiedTokens":{},"clientModels":{"tool":{"$id":4000000}}}}}"""
        val push = """{"type":"stats","stats":$body}"""
        for (snapshot in listOf(Hub.stats(body.byteInputStream(), hub, 0), Hub.event(push.byteInputStream(), hub, 0))) {
            val usage = snapshot.hub!!.today
            val shown = usage.presentModels(HubPreferences())
            val row = shown.models.first()
            assertEquals(.384, row.reference!!.low, 1e-9)
            assertEquals(.768, row.reference.high, 1e-9)
            assertEquals(row.reference, shown.clientModels.getValue("tool").single().reference)
            assertEquals(.42, shown.cost)
            assertEquals(.42, shown.models.last().cost)
            assertNull(row.cost)
            assertNull(usage.models.first().reference)
            assertEquals(Json.encodeToString(usage), Json.encodeToString(shown))
            assertEquals(shown, shown.presentModels(HubPreferences()))
        }
    }

    @Test fun thirdPartyCustomPriceIsScopedToFullIdBeforeAliasMerging() {
        val third = flash.copy(name = "Partner/DeepSeek-V4.1-Flash")
        val prefs = HubPreferences(grouping = "prefix", pricing = listOf(price,
            price.copy(model = "partner/deepseek-v4.1-flash", input = 3.0)))
        val usage = Usage(6_000_000, models = listOf(flash, third))
        val row = usage.presentModels(prefs).models.single()
        assertEquals(8.50, row.reference!!.low, 1e-9)
        assertEquals(PriceReference.Basis.CUSTOM, row.reference.basis)
        assertEquals(6_000_000L, row.reference.tokens)
        val bare = price.copy(model = "deepseek-v4.1-flash")
        assertEquals(PriceReference.Basis.PUBLIC, show(third, bare, price).reference?.basis)
        assertEquals(0.0, show(flash, price.copy(input = 0.0, output = 0.0, read = 0.0)).reference?.high)
        assertNull(show(flash, price.copy(read = null)).reference)
        assertNull(show(flash, price.copy(input = -1.0)).reference)
        assertNull(show(flash, price, price.copy(input = 3.0)).reference)
        val tagged = third.copy(name = third.name + ":fast")
        assertNull(show(tagged).reference)
        assertEquals(3.25, show(tagged, price.copy(model = tagged.name)).reference?.low)
        val write = flash.copy(parts = parts.copy(read = 0, write = 1_000_000))
        assertNull(show(write, price.copy(write = .5, writeHour = 1.0)).reference)
    }

    @Test fun aliasGroupSeparatesKnownPriceFromMissingPriceReference() {
        val paid = flash.copy(name = "different/deepseek-v4.1-flash", cost = 2.0)
        val usage = Usage(6_000_000, 2.0, models = listOf(flash, paid))
        val shown = usage.presentModels(HubPreferences(grouping = "prefix"))
        assertEquals("≥ $2.00 · 部分参考 $0.75–$1.51", shown.models.single().costLabel())
        assertEquals(2.0, shown.cost)
        assertEquals(0L, shown.unpriced)
        assertEquals(flash.tokens, shown.models.single().reference?.tokens)
    }

    @Test fun knownCostsFreeRoutesAndPartialOrInconsistentSplitsAreNotRepriced() {
        for (row in listOf(flash.copy(cost = 0.0), flash.copy(cost = .00005), flash.copy(cost = 4.0, unpriced = 20),
            flash.copy(unpriced = 20), flash.copy(parts = null), flash.copy(parts = parts.copy(unknown = 5)),
            flash.copy(parts = parts.copy(input = null)), flash.copy(parts = parts.copy(write = 1)),
            flash.copy(name = "gateway/deepseek-v4-flash:free"), flash.copy(name = "free/deepseek-flash"),
            flash.copy(name = "deepseek-v4-flash-free"), flash.copy(name = "not-deepseek-flash"),
            flash.copy(name = "deepseek-unknown"), flash.copy(name = "other"))) {
            assertEquals(row, show(row))
        }
        assertEquals(2.662, show(flash.copy(name = "cn:deepseek-v4-pro-0813")).reference!!.low, 1e-9)
        assertEquals(.753, show(flash.copy(unpriced = flash.tokens, name = "deepseek-v4.1-flash-1214"))
            .reference!!.low, 1e-9)
    }

    @Test fun noProrationAcrossToolsOrSessions() {
        val tool = Breakdown(id, 1_500_000)
        val usage = Usage(flash.tokens, models = listOf(flash),
            clientModels = mapOf("a" to listOf(tool), "b" to listOf(tool)))
        assertTrue(usage.presentModels(HubPreferences()).clientModels.values.flatten().all { it.reference == null })
        val one = SessionRecord("key", "tool", "", id, "", flash.tokens, parts = parts,
            models = listOf(flash.copy(parts = null)))
        val pricing = DeepSeekPricing(HubPreferences())
        assertNotNull(pricing.sessionModels(one).single().reference)
        assertNull(pricing.sessionModels(one.copy(cost = .02)).single().reference)
        assertNull(pricing.sessionModels(one.copy(cost = 0.0)).single().reference)
        assertNull(pricing.sessionModels(one.copy(unpriced = 10)).single().reference)
        assertTrue(pricing.sessionModels(one.copy(models = listOf(tool, tool.copy(name = "other"))))
            .all { it.reference == null })
    }

    @Test fun toolReferencesUseExactCoverageAndNeverReplaceReportedAmounts() {
        val tool = Breakdown("dsh", flash.tokens)
        val model = flash.copy(parts = null)
        val source = Usage(tool.tokens, models = listOf(flash), clients = listOf(tool),
            clientModels = mapOf(tool.name to listOf(model)))
        val prefs = HubPreferences(pricing = listOf(price))
        val shown = source.presentModels(prefs)
        assertEquals(3.25, shown.clients.single().reference?.low)
        assertEquals(shown.models.single().reference, shown.clients.single().reference)
        assertNull(shown.cost)
        assertNull(shown.clients.single().cost)
        assertNull(source.clients.single().reference)
        fun forTool(row: Breakdown) = source.copy(clients = listOf(row)).presentModels(prefs).clients.single()
        assertNull(forTool(tool.copy(cost = 0.0)).reference)
        assertNull(forTool(tool.copy(cost = .05)).reference)
        assertNull(forTool(tool.copy(tokens = 50)).reference)
        assertNull(forTool(tool.copy(unpriced = 123)).reference)
        assertEquals("部分参考 $3.25", forTool(tool.copy(tokens = 4_000_000)).costLabel())
        assertNull(source.copy(clientModels = emptyMap()).presentModels(prefs).clients.single().reference)
        assertNull(source.copy(clientModels = mapOf("dsh" to listOf(model.copy(cost = 0.0))))
            .presentModels(prefs).clients.single().reference)
    }

    @Test fun multipleToolsUsingOneModelUseTheirOwnSplitsRatherThanTokenRatios() {
        val a = Breakdown("dsh", 1_000_000, parts = TokenParts(0, 0, 1_000_000, 0))
        val b = Breakdown("other", 2_000_000, parts = TokenParts(1_000_000, 1_000_000, 0, 0))
        val data = Usage(flash.tokens, clients = listOf(a, b), models = listOf(flash),
            clientModels = listOf(a, b).associate { it.name to listOf(Breakdown(id, it.tokens)) })
        val shown = data.presentModels(HubPreferences(pricing = listOf(price)))
        assertEquals(listOf(.25, 3.0), shown.clients.map { it.reference?.low })
        assertEquals(shown.models.single().reference, shown.clients.referenceSubtotal())
    }

    @Test fun privacyMasksReferencesAndDoesNotRecreateThemFromTokenCounts() {
        val usage = Usage(flash.tokens, models = listOf(flash)).presentModels(HubPreferences())
        val data = Saved(listOf(Connection(hub, Snapshot(0, HubUsage(usage, date = "2026-12-01")))),
            options = MonitorOptions(privacy = true)).privateView().hub!!
        assertNull(data.today.models.single().reference)
        assertNull(data.today.presentModels(data.preferences).models.single().costLabel())
    }

    @Test fun historyAndSingleModelFallbackRequireFullyAttributedComponents() {
        val history = """{"daily":[{"date":"2026-11-01","tokens":3000000,
            "perModel":{"$id":{"tokens":3000000,"outputTokens":1000000,"cacheReadTokens":1000000,
            "unclassifiedTokens":0}}}]}"""
        val day = Hub.history(history.byteInputStream()).single()
        val prefs = HubPreferences(pricing = listOf(price))
        assertEquals(3.25, day.usage.presentModels(prefs).models.single().reference?.low)
        val single = Usage(3_000_000, models = listOf(flash.copy(parts = null)),
            output = 1_000_000, cacheRead = 1_000_000, cacheWrite = 0)
        assertEquals(3.25, single.presentModels(prefs).models.single().reference?.low)
        assertNull(single.copy(tokens = 4_000_000).presentModels(prefs).models.single().reference)
        assertNull(single.copy(unclassified = 2).presentModels(prefs).models.single().reference)
    }
}
