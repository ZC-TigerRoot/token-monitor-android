package io.github.tokenmonitor.mobile

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.view.drawToBitmap
import androidx.work.Configuration
import androidx.work.WorkManager
import io.github.tokenmonitor.mobile.data.Repository
import io.github.tokenmonitor.mobile.model.Examples
import io.github.tokenmonitor.mobile.network.Fetcher
import io.github.tokenmonitor.mobile.ui.MonitorApp
import io.github.tokenmonitor.mobile.updates.AppUpdates
import io.github.tokenmonitor.mobile.updates.UpdateStep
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
class UpdateScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val fixture = ReleaseFixture()
    private val updates by lazy {
        AppUpdates(compose.activity.applicationContext, fixture.github, true, { false }, { _, _, _ -> })
    }
    private val memory = InMemory()
    private val repo = Repository(memory, Fetcher { _, _ -> error("Unexpected account request") })

    private fun start(connected: Boolean) {
        if (!WorkManager.isInitialized()) {
            WorkManager.initialize(compose.activity.applicationContext, Configuration.Builder().build())
        }
        if (connected) memory.saved = Examples.data(System.currentTimeMillis()).copy(hubSeconds = 0, directSeconds = 0)
        runBlocking { repo.load() }
        compose.setContent { MonitorApp(repo, updates = updates) }
        compose.waitForIdle()
    }

    private fun tap(label: String) = compose.onNodeWithText(label).performClick()
    private fun screen(name: String) {
        val file = File("build/reports/screens/update-$name.png")
        file.parentFile?.mkdirs()
        val bitmap = compose.runOnIdle { compose.activity.findViewById<android.view.View>(android.R.id.content).drawToBitmap() }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun overviewAnnouncesNewReleaseAndSettingsKeepsTheActionAfterDismissal() {
        start(true)
        compose.waitUntil(5000) { updates.ui.value.release != null }
        compose.onNodeWithText("发现新版本 ${fixture.version}").assertIsDisplayed()
        screen("overview")
        tap("稍后")
        compose.onNodeWithText("查看更新").assertDoesNotExist()
        tap("设置")
        tap("概览")
        compose.onNodeWithText("查看更新").assertDoesNotExist()
        tap("设置")
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(1)
        compose.onNodeWithText("应用更新").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("自动检查更新").assertIsOn()
        tap("自动下载安装包")
        compose.onNodeWithText("自动下载安装包").assertIsOff()
        tap("自动检查更新")
        compose.onNodeWithText("自动检查更新").assertIsOff()
        compose.onNodeWithText("自动下载安装包").assertDoesNotExist()
        tap("下载 ${fixture.version}")
        compose.waitUntil(5000) { updates.ui.value.ready && updates.ui.value.step == UpdateStep.IDLE }
        compose.onNodeWithText("${fixture.version} 已下载并通过校验").assertIsDisplayed()
        compose.onNodeWithText("允许此来源安装应用").assertIsDisplayed()
        tap("完成")
        assertFalse(updates.ui.value.automatic)
        assertEquals(4, fixture.requests.size)
    }

    @Test fun welcomeAllowsManualCheckAndDemoDoesNotUseTheNetwork() {
        start(false)
        compose.onNodeWithText("检查更新").assertIsDisplayed()
        screen("welcome")
        tap("先看离线演示")
        tap("设置")
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(1)
        compose.onNodeWithText("应用更新").performScrollTo().assertIsNotEnabled()
        assertTrue(fixture.requests.isEmpty())
        tap("退出演示")
        fixture.latest = "${io.github.tokenmonitor.mobile.updates.RELEASES}/tag/v${BuildConfig.VERSION_NAME}"
        compose.onNodeWithText("检查更新").performScrollTo().performClick()
        compose.waitUntil(5000) { updates.ui.value.checkedAt > 0 }
        compose.onNodeWithText("当前已是最新版本").assertIsDisplayed()
        assertEquals(1, fixture.requests.size)
    }

    @Test @Config(qualifiers = "zh-rCN-w320dp-h640dp-night-xhdpi")
    fun manualUpdateControlsFitNarrowDarkScreens() {
        start(false)
        compose.onNodeWithText("检查更新").performScrollTo().assertIsDisplayed().performClick()
        compose.waitUntil(5000) { updates.ui.value.release != null }
        compose.onNodeWithText("下载 ${fixture.version}").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("自动下载安装包").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("GitHub 发布页").performScrollTo().assertIsDisplayed()
    }
}
