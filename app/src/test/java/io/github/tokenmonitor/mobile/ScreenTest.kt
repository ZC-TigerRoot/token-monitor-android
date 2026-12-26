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
        tap("完成")
        compose.waitForIdle()
        compose.onNode(hasText("手机直查") and hasClickAction()).performClick()
        compose.onNodeWithText("DeepSeek").assertExists()
        compose.onNodeWithText("Codex").assertDoesNotExist()
        tap("设置")
        tap("桌面小组件")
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
        compose.waitUntil(8000) { repository.ui.value.saved.connections.size == 1 }
        compose.waitForIdle()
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
}
