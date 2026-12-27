package io.github.tokenmonitor.mobile

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.core.view.drawToBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import io.github.tokenmonitor.mobile.data.Repository
import io.github.tokenmonitor.mobile.data.Storage
import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.network.Fetcher
import io.github.tokenmonitor.mobile.network.Gateway
import io.github.tokenmonitor.mobile.network.ChatGptOAuth
import kotlinx.coroutines.CompletableDeferred
import io.github.tokenmonitor.mobile.network.Problem
import io.github.tokenmonitor.mobile.ui.MonitorApp
import io.github.tokenmonitor.mobile.ui.MonitorTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

internal class InMemory(var saved: Saved = Saved()) : Storage {
    override fun read() = saved
    override fun write(value: Saved) { saved = value }
    override fun clear() { saved = Saved() }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w392dp-h852dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val memory = InMemory()
    private val repository = Repository(memory, Fetcher { source, _ ->
        if (source.secret == "denied") throw Problem("密钥错误", 401)
        if (source.service == Service.GLM_TEAM) {
            return@Fetcher Snapshot(System.currentTimeMillis(), accounts = listOf(
                Account(source.id, source.service.provider, source.service.title, windows = listOf(Window("每周", 62.0)))
            ))
        }
        Examples.data(System.currentTimeMillis()).connections.first { it.source.service == source.service }.snapshot!!
    })

    private fun start(data: Saved = Saved()) {
        memory.saved = data
        runBlocking { repository.load() }
        compose.setContent { MonitorTheme { MonitorApp(repository) } }
        compose.waitForIdle()
    }
    private fun screen(name: String) {
        val file = File("build/reports/screens/$name.png")
        file.parentFile!!.mkdirs()
        val bitmap = compose.runOnIdle { compose.activity.findViewById<android.view.View>(android.R.id.content).drawToBitmap() }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue(bitmap.width >= 300)
    }
    private fun tap(text: String) = compose.onNodeWithText(text).performClick()

    private fun tapPhoneSetting(text: String) {
        // Bring the refresh panel into view above the snackbar from the previous save.
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(1)
        compose.onNodeWithText(text).performScrollTo().assertIsDisplayed().performClick()
    }

    @Test fun demoIsReadOnlyAndHasAllPages() {
        start()
        screen("welcome")
        tap("先看离线演示")
        compose.onNodeWithText("1,284,690").assertIsDisplayed()
        screen("overview")
        tap("本月")
        compose.onNodeWithText("近 7 日 Token").assertExists()
        tap("今日")
        tap("趋势")
        compose.onNodeWithText("每日明细").assertExists()
        screen("history")
        tap("30 天")
        tap("费用")
        compose.onNodeWithText("已记录的估算费用").assertExists()
        tap("额度")
        screen("quotas")
        compose.onAllNodesWithText("每日记录").onFirst().performClick()
        compose.onNodeWithText("每日额度记录").assertIsDisplayed()
        compose.onNodeWithText("14 天").assertIsDisplayed()
        compose.onNodeWithContentDescription("5 小时剩余 73%", substring = true).assertIsSelected()
        tap("完成")
        compose.waitForIdle()
        compose.onNode(hasText("手机直查") and hasClickAction()).performClick()
        compose.onNodeWithText("DeepSeek").assertExists()
        compose.onNodeWithText("Codex").assertDoesNotExist()
        tap("设置")
        tapPhoneSetting("桌面小组件")
        screen("widgets")
        compose.onNodeWithContentDescription("返回").performClick()
        tap("退出演示")
        compose.onNodeWithText("添加直查账户").assertExists()
        assertTrue(memory.saved.connections.isEmpty())
    }

    @Test @Config(qualifiers = "zh-rCN-w320dp-h640dp-night-xhdpi")
    fun narrowDarkPhone() {
        start(Examples.data(System.currentTimeMillis()))
        screen("overview-dark")
        tap("额度")
        screen("quotas-dark")
        tap("设置")
        screen("settings-dark")
        tapPhoneSetting("桌面小组件")
        compose.onNodeWithText("2×2 额度与用量").assertIsDisplayed()
        screen("widgets-dark")
    }

    @Test fun connectAndKeepPasswordOutOfUiState() {
        start()
        tap("连接同步服务器")
        compose.onNodeWithText("Hub 地址").performTextInput("https://example.org")
        compose.onNodeWithText("Hub 共享密钥（Secret）").performTextInput("example-test")
        tap("验证并保存")
        compose.waitUntil(8000) { repository.ui.value.saved.server != null }
        compose.waitForIdle()
        assertEquals("", repository.ui.value.saved.server?.source?.secret)
        assertEquals("example-test", memory.saved.server?.source?.secret)
        compose.onNodeWithText("1,284,690").assertExists()
    }

    @Test fun addDirectAccountPinAndNavigateWithoutHub() {
        start()
        tap("添加直查账户")
        compose.onNodeWithText("DeepSeek").performClick()
        compose.onNodeWithText("API Key").performTextInput("local-secret")
        tap("验证并保存")
        compose.waitUntil(8000) { repository.ui.value.saved.connections.size == 1 }
        compose.waitForIdle()
        compose.onNodeWithText("¥86.40").assertIsDisplayed()
        compose.onNodeWithContentDescription("固定到桌面小组件").performClick()
        compose.waitUntil(8000) { memory.saved.pin != null }
        assertEquals("可用余额", memory.saved.pin?.window)
        assertEquals("", repository.ui.value.saved.connections.single().source.secret)
        tap("概览")
        compose.onNodeWithText("查看每日 Token 和费用").assertExists()
        tap("趋势")
        compose.onNodeWithText("同步后查看每天用量").assertExists()
    }

    @Test fun searchAndConnectTeamPlanWithProject() {
        start()
        tap("添加直查账户")
        compose.onNode(hasSetTextAction()).performTextInput("Team")
        tap("GLM Team")
        compose.onNodeWithText("API Key").performTextInput("team-test-only")
        compose.onNodeWithText("组织 ID（Organization）").performScrollTo().performTextInput("org-x")
        compose.onNodeWithText("项目 ID（Project）").performScrollTo().performTextInput("project-y")
        tap("验证并保存")
        // The repository emits on the IO dispatcher before the editor returns to the quota tab.
        compose.waitUntil(8000) { compose.onAllNodesWithText("62%").fetchSemanticsNodes().size == 1 }
        val account = repository.ui.value.saved.connections.single().source
        assertEquals(Service.GLM_TEAM, account.service)
        assertEquals("org-x", account.accountId)
        assertEquals("project-y", account.projectId)
        assertEquals("", account.secret)
        compose.onNodeWithText("62%").assertExists()
    }

    @Test fun failedVerificationDoesNotPersistDraftOrLeakErrorDetails() {
        start()
        tap("连接同步服务器")
        compose.onNodeWithText("Hub 地址").performTextInput("https://example.org")
        compose.onNodeWithText("Hub 共享密钥（Secret）").performTextInput("denied")
        tap("验证并保存")
        compose.waitUntil(8000) { compose.onAllNodesWithText("密钥错误").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(memory.saved.connections.isEmpty())
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("连接同步服务器").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "zh-rCN-w1180dp-h820dp-land-mdpi")
    fun tabletHasIndependentColumnsAndMonitorRestoresTheWindow() {
        start()
        screen("tablet-welcome")
        tap("先看离线演示")
        compose.onNodeWithText("实时任务").assertIsDisplayed()
        compose.onNodeWithText("额度概览").assertIsDisplayed()
        val usage = compose.onNodeWithText("1,284,690").fetchSemanticsNode().boundsInRoot
        assertTrue(compose.onNodeWithText("额度概览").fetchSemanticsNode().boundsInRoot.left > usage.right)
        screen("tablet-overview")
        tap("趋势")
        compose.onNodeWithText("每日明细").assertIsDisplayed()
        screen("tablet-history")
        tap("额度")
        compose.onNodeWithText("DeepSeek").assertIsDisplayed()
        screen("tablet-quotas")
        tap("设置")
        screen("tablet-settings")
        val flag = android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        val before = compose.activity.window.attributes.flags and flag
        val orientation = compose.activity.requestedOrientation
        tap("显示器模式")
        compose.onNodeWithText("1,284,690").assertIsDisplayed()
        compose.onNodeWithText("等待输入").assertIsDisplayed()
        screen("tablet-monitor")
        compose.onNodeWithContentDescription("切换显示额度").performClick()
        compose.onNodeWithText("切换显示额度").assertIsDisplayed()
        compose.onAllNodesWithText("Claude · 5 小时剩余").onLast().performClick()
        compose.onNodeWithText("42%").assertIsDisplayed()
        assertEquals(null, memory.saved.pin)
        assertTrue(compose.activity.window.attributes.flags and flag != 0)
        tap("累计")
        compose.onNodeWithText(grouped(Examples.data(System.currentTimeMillis()).hub!!.allTime!!.tokens)).assertExists()
        compose.onNodeWithContentDescription("退出显示器模式").performClick()
        compose.onNodeWithText("桌面小组件").assertIsDisplayed()
        assertEquals(before, compose.activity.window.attributes.flags and flag)
        assertEquals(orientation, compose.activity.requestedOrientation)
        tap("桌面小组件")
        screen("tablet-widgets")
        compose.runOnIdle {
            val other = compose.activity.findViewById<android.widget.TextView>(R.id.widget_secondary_value)
            assertEquals("56%", other.text.toString())
            assertTrue(other.isShown)
        }
    }

    @Test @Config(qualifiers = "zh-rCN-w720dp-h320dp-land-xhdpi")
    fun landscapePhoneShowsMonitorAndCanExit() {
        start(Examples.data(System.currentTimeMillis()))
        compose.onNodeWithContentDescription("显示器模式").performClick()
        compose.onNodeWithText("1,284,690").assertIsDisplayed()
        compose.onNodeWithText("实时任务").assertIsDisplayed()
        compose.onNodeWithText("73%").assertIsDisplayed()
        screen("phone-monitor")
        compose.onNodeWithContentDescription("退出显示器模式").performClick()
        compose.onNodeWithText("概览").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "zh-rCN-w800dp-h1200dp-port-mdpi")
    fun portraitTabletWorksWithDirectAccountOnly() {
        val onlyDirect = Examples.data(System.currentTimeMillis()).connections.last()
        start(Saved(connections = listOf(onlyDirect)))
        screen("tablet-direct")
        compose.onNodeWithContentDescription("显示器模式").performClick()
        compose.onNodeWithText("¥86.40").assertIsDisplayed()
        compose.onNodeWithText("今日 Token").assertDoesNotExist()
        screen("direct-monitor")
    }

    @Test fun oauthManualAndCodingPassAreDiscoverableWithoutNetwork() {
        start()
        tap("添加直查账户")
        compose.onNode(hasText("Codex") and hasClickAction()).performClick()
        compose.onNodeWithText("使用 ChatGPT 登录").assertIsDisplayed()
        compose.onNodeWithText("ChatGPT 访问令牌").assertDoesNotExist()
        tap("访问令牌")
        compose.onNodeWithText("ChatGPT 访问令牌").assertIsDisplayed()
        tap("ChatGPT OAuth")
        compose.onNodeWithContentDescription("返回").performClick()
        tap("添加直查账户")
        tap("CodingPass")
        compose.onNodeWithText("控制台 Cookie 请求头").assertIsDisplayed()
    }

    @Test fun foregroundSettingsPersistIndependently() {
        start(Examples.data(System.currentTimeMillis()))
        tap("设置")
        tapPhoneSetting("Hub 前台刷新")
        tap("5 秒")
        compose.waitUntil(4000) { memory.saved.hubSeconds == 5 }
        tapPhoneSetting("直查前台刷新")
        tap("30 秒")
        compose.waitUntil(4000) { memory.saved.directSeconds == 30 }
        assertEquals(30, memory.saved.intervalMinutes)
    }

    @Test fun oauthEditorCanCancelThenLogInAndKeepTokensOutOfView() {
        val release = CompletableDeferred<Unit>()
        val fake = Fixtures {
            when {
                it.url.endsWith("/usercode") -> """{"user_code":"DEMO-3456","device_auth_id":"device-test"}"""
                it.url.endsWith("/deviceauth/token") -> """{"authorization_code":"local-code","code_verifier":"demo-proof"}"""
                it.url.endsWith("/oauth/token") -> """{"access_token":"synthetic-access","refresh_token":"synthetic-refresh"}"""
                else -> """{"rate_limit":{"primary_window":{"used_percent":37,"limit_window_seconds":18000}}}"""
            }
        }
        val gateway = object : Fetcher by Gateway(fake) {
            override fun oauth() = ChatGptOAuth(fake, pause = { release.await() })
        }
        val repo = Repository(memory, gateway)
        runBlocking { repo.load() }
        compose.setContent { MonitorTheme { MonitorApp(repo) } }
        tap("添加直查账户")
        compose.onNode(hasText("Codex") and hasClickAction()).performClick()
        tap("使用 ChatGPT 登录")
        compose.onNodeWithText("DEMO-3456").assertIsDisplayed()
        val secure = android.view.WindowManager.LayoutParams.FLAG_SECURE
        assertTrue(compose.activity.window.attributes.flags and secure != 0)
        tap("取消登录")
        compose.onNodeWithText("DEMO-3456").assertDoesNotExist()
        assertTrue(memory.saved.connections.isEmpty())
        tap("使用 ChatGPT 登录")
        compose.onNodeWithText("DEMO-3456").assertIsDisplayed()
        release.complete(Unit)
        compose.waitUntil(8000) { repo.ui.value.saved.connections.isNotEmpty() }
        compose.waitUntil(8000) { compose.onAllNodesWithText("63%").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("DEMO-3456").assertDoesNotExist()
        compose.onNodeWithText("synthetic-access", substring = true).assertDoesNotExist()
        assertEquals("", repo.ui.value.saved.connections.single().source.refreshToken)
        assertEquals("synthetic-refresh", memory.saved.connections.single().source.refreshToken)
        assertEquals(0, compose.activity.window.attributes.flags and secure)
    }
}
