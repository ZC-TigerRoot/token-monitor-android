package io.github.tokenmonitor.mobile

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.view.drawToBitmap
import io.github.tokenmonitor.mobile.data.Repository
import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.network.Fetcher
import io.github.tokenmonitor.mobile.ui.MonitorApp
import io.github.tokenmonitor.mobile.ui.MonitorTheme
import io.github.tokenmonitor.mobile.widget.WidgetData
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w392dp-h852dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InsightsScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val storage = InMemory()
    private val repo = Repository(storage, Fetcher { _, _ -> error("Demo must not contact the Hub") })

    private fun start(sample: Boolean = true) {
        if (!sample) storage.saved = Examples.data(System.currentTimeMillis()).copy(hubSeconds = 0, directSeconds = 0)
        runBlocking { repo.load() }
        compose.setContent { MonitorTheme { MonitorApp(repo) } }
        if (sample) tap("先看离线演示")
        compose.waitForIdle()
    }

    private fun tap(label: String) = compose.onNodeWithText(label).performClick()
    private fun find(label: String) = compose.onNodeWithText(label, substring = true)
    private fun screen(name: String) {
        val file = File("build/reports/screens/$name.png")
        file.parentFile!!.mkdirs()
        val bitmap = compose.runOnIdle { compose.activity.findViewById<android.view.View>(android.R.id.content).drawToBitmap() }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun inspectSessionsProjectsAndModelCosts() {
        start()
        tap("优化首页加载速度")
        compose.onNodeWithText("上下文占用").assertExists()
        compose.onNodeWithText("缓存命中率").assertExists()
        compose.onNodeWithText("推理强度").assertExists()
        tap("完成")
        tap("明细")
        find("共 4 条会话").assertIsDisplayed()
        screen("sessions")
        compose.onNode(hasSetTextAction()).performTextInput("发布清单")
        find("共 1 条会话").assertExists()
        tap("整理发布清单")
        compose.onNodeWithText("会话详情").assertExists()
        tap("完成")
        tap("项目")
        tap("按估算费用")
        compose.onNodeWithText("token-monitor").assertIsDisplayed()
        screen("projects")
        tap("token-monitor")
        compose.onNodeWithText("项目明细").assertExists()
        tap("完成")
        tap("用量")
        screen("components")
        tap("Codex")
        compose.onNodeWithText("使用的模型").assertExists()
        tap("完成")
        tap("模型明细")
        tap("gpt-5.4")
        compose.onNodeWithText("来源工具").assertExists()
        tap("完成")
        tap("会话")
        tap("昨日")
        find("单台设备").assertExists()
        assertTrue(storage.saved.connections.isEmpty())
    }

    @Test fun reportsShowBreakdownsAndDeviceFilters() {
        start()
        tap("趋势")
        tap("按模型")
        tap("30 天")
        screen("stacked-models")
        tap("活跃")
        compose.onNodeWithText("已记录的活跃时间").assertExists()
        tap("调用")
        compose.onNodeWithText("已记录的计费调用").assertExists()
        tap("月报")
        compose.onNodeWithText("每月明细").assertExists()
        screen("monthly")
        tap("年度")
        tap("费用")
        find("个有用量的日期").assertIsDisplayed()
        screen("heatmap")
        tap("概况")
        compose.onNodeWithText("最长连续").assertExists()
        screen("activity-summary")
        tap("全部设备")
        tap("Studio")
        compose.onNodeWithText("Studio").assertIsDisplayed()
        tap("每日")
        tap("今天")
        compose.onNodeWithText("缓存读取").assertDoesNotExist()
        tap("查看当天会话与项目")
        find("单台设备").assertExists()
        compose.onNodeWithText("Studio").assertIsDisplayed()
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("Studio").assertIsDisplayed()
        compose.onNodeWithText("每日明细").assertExists()
    }

    @Test fun providerDeviceAndBillingDrillDowns() {
        start()
        tap("额度")
        find("额度重置券").assertIsDisplayed()
        compose.onAllNodesWithText("账户详情").onFirst().performClick()
        compose.onNodeWithText("上报数量").assertIsDisplayed()
        tap("完成")
        tap("明细")
        tap("设备")
        compose.onNodeWithText("Node Hub").assertExists()
        screen("devices")
        tap("MacBook Pro")
        compose.onNodeWithText("工具采集状态").assertExists()
        tap("完成")
        tap("模型别名、价格与账户显示")
        tap("自定义价格")
        compose.onNodeWithText("demo-model").assertExists()
        tap("完成")
        tap("订阅")
        compose.onNodeWithText("账单日历").assertExists()
        screen("ledger")
        compose.onNodeWithContentDescription("下个月").performClick()
        compose.onNodeWithText("回到本月").assertExists()
        tap("回到本月")
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("按量充值"))
        compose.onNodeWithText("按量充值").performClick()
        compose.onNodeWithText("累计充值").assertExists()
        assertTrue(storage.saved.connections.isEmpty())
    }

    @Test @Config(qualifiers = "zh-rCN-w320dp-h640dp-night-xhdpi")
    fun narrowPhoneAndPrivateWidgetPreference() {
        start(false)
        tap("趋势")
        screen("daily-narrow-night")
        tap("年度")
        screen("year-narrow-night")
        tap("明细")
        tap("项目")
        screen("projects-narrow-night")
        tap("设置")
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("桌面小组件"))
        compose.onNodeWithText("桌面小组件").performScrollTo().performClick()
        compose.onNodeWithText("4×2 显示上下文占用").performScrollTo()
        compose.onNode(isToggleable()).performClick()
        compose.waitUntil(5000) { storage.saved.widgetContext }
        assertEquals(40.0, WidgetData.from(storage.saved, System.currentTimeMillis()).contextPercent)
    }

    @Test @Config(qualifiers = "zh-rCN-w1180dp-h820dp-land-mdpi")
    fun wideReportsAndLedger() {
        start()
        tap("趋势")
        tap("年度")
        screen("annual-tablet")
        compose.onNodeWithText("年度报告").assertIsDisplayed()
        tap("明细")
        tap("订阅")
        compose.onNodeWithText("订阅与充值").assertIsDisplayed()
        screen("ledger-tablet")
        tap("设备")
        screen("devices-tablet")
        tap("用量")
        tap("模型明细")
        screen("usage-tablet")
    }
}
