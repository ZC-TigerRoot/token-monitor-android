package io.github.tokenmonitor.mobile

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import io.github.tokenmonitor.mobile.data.Repository
import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.network.Fetcher
import io.github.tokenmonitor.mobile.network.Hub
import io.github.tokenmonitor.mobile.ui.MonitorApp
import io.github.tokenmonitor.mobile.ui.MonitorTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w392dp-h852dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ToolPricingScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun dshReferenceIsVisibleOnDefaultToolTabAndInUsageDetails() {
        val model = "deepseek/deepseek-v4.1-flash"
        val source = Source(Service.HUB, id = "example", url = "https://example.org")
        val body = """{"periods":{"today":{
            "totalTokens":7000000,"costUsd":2.5,"capabilities":{"tokenComponents":true},
            "outputTokens":1000000,"cacheReadTokens":1000000,"cacheWriteTokens":0,
            "clients":{"codex":4000000,"dsh":3000000},"clientCosts":{"codex":2.5},
            "clientOutputs":{"dsh":1000000},"clientCacheReads":{"dsh":1000000},"clientCacheWrites":{},
            "models":{"gpt":4000000,"$model":3000000},"modelCosts":{"gpt":2.5},
            "modelOutputs":{"$model":1000000},"modelCacheReads":{"$model":1000000},"modelCacheWrites":{},
            "clientModels":{"codex":{"gpt":4000000},"dsh":{"$model":3000000}},
            "clientModelCosts":{"codex":{"gpt":2.5}}
        }}}"""
        val snapshot = Hub.stats(body.byteInputStream(), source, System.currentTimeMillis())
        val saved = Saved(listOf(Connection(source, snapshot)), hubSeconds = 0, directSeconds = 0)
        val repo = Repository(InMemory(saved), Fetcher { _, _ -> error("Unexpected Hub request") })
        runBlocking { repo.load() }
        compose.setContent { MonitorTheme { MonitorApp(repo) } }

        val reference = "参考 \$0.75–\$1.51"
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("GPT 重置预测"))
        compose.onNodeWithText("GPT 重置预测").assertIsDisplayed()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("用量拆分"))
        compose.onNodeWithText("用量拆分").performScrollTo()
        // The overview rows are not clickable. Verify the price beside the exact tool
        // token count, not just the similar subtotal in the header or the model tab.
        fun checkTool(name: String, tokens: String, price: String) {
            compose.onNodeWithText(name).assertIsDisplayed()
            val note = compose.onNodeWithText(tokens).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val amount = compose.onAllNodesWithText(price).onLast().assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertTrue("$name price should be beside its token count", amount.center.y in note.top..note.bottom)
        }
        checkTool("Codex", "4,000,000 Token", "\$2.50")
        checkTool("Dsh", "3,000,000 Token", reference)

        compose.onNodeWithText("用量拆分").performClick()
        for ((name, price) in listOf("Codex" to "\$2.50", "Dsh" to reference)) {
            val row = hasText(name) and hasText(price, substring = true)
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(row)
            compose.onNode(row).assertIsDisplayed()
        }
    }
}
