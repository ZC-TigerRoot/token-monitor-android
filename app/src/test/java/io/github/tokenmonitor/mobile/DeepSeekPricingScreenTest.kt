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
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w392dp-h852dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DeepSeekPricingScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun missingModelPriceShowsReferenceRangeWithoutChangingHubTotal() {
        val model = "deepseek/deepseek-v4.1-flash"
        val source = Source(Service.HUB, id = "example", url = "https://example.org")
        val body = """{"periods":{"today":{
            "totalTokens":4000000,"costUsd":2.5,
            "outputTokens":1000000,"cacheReadTokens":1000000,"cacheWriteTokens":0,
            "models":{"$model":3000000,"other":1000000},"modelCosts":{"other":2.5},
            "modelOutputs":{"$model":1000000},"modelCacheReads":{"$model":1000000},
            "modelCacheWrites":{"$model":0}
        }}}"""
        val snapshot = Hub.stats(body.byteInputStream(), source, System.currentTimeMillis())
        val saved = Saved(listOf(Connection(source, snapshot)), hubSeconds = 0, directSeconds = 0)
        val repo = Repository(InMemory(saved), Fetcher { _, _ -> error("Unexpected Hub request") })
        runBlocking { repo.load() }
        compose.setContent { MonitorTheme { MonitorApp(repo) } }

        compose.onNodeWithText("DeepSeek 参考 \$0.75–\$1.51", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("开启隐私模式").performClick()
        compose.waitUntil(5000) { repo.ui.value.saved.options.privacy }
        compose.onNodeWithText("参考", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("退出隐私模式").performClick()
        compose.waitUntil(5000) { !repo.ui.value.saved.options.privacy }
        compose.onNodeWithText("DeepSeek 参考 \$0.75–\$1.51", substring = true).assertIsDisplayed()
        compose.onNodeWithText("明细").performClick()
        compose.onNodeWithText("用量").performClick()
        compose.onNodeWithText("\$2.50").assertIsDisplayed()
        compose.onNodeWithText("模型明细").performClick()
        compose.onNode(hasText(model) and hasText("参考 \$0.75–\$1.51", substring = true))
            .performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("模型用量").assertIsDisplayed()
        compose.onNodeWithText("公开价", substring = true).assertExists()
        compose.onNodeWithText("第三方", substring = true).assertExists()
        assertEquals(2.5, repo.ui.value.saved.hub?.today?.cost)
    }
}
