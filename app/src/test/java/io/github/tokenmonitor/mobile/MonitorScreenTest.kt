package io.github.tokenmonitor.mobile

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.view.drawToBitmap
import io.github.tokenmonitor.mobile.data.Repository
import io.github.tokenmonitor.mobile.data.forDisplay
import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.network.Fetcher
import io.github.tokenmonitor.mobile.network.codexKey
import io.github.tokenmonitor.mobile.ui.*
import io.github.tokenmonitor.mobile.widget.Launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w392dp-h852dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MonitorScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val now = LocalDate.of(2026, 12, 27).atTime(10, 32).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val memory = InMemory()
    private val repo = Repository(memory, Fetcher { _, old -> requireNotNull(old) })

    private fun start(route: Launch = Launch()) {
        memory.saved = Examples.data(System.currentTimeMillis()).copy(hubSeconds = 0, directSeconds = 0)
        runBlocking { repo.load() }
        compose.setContent { MonitorApp(repo, route) }
        compose.waitForIdle()
    }

    private fun tap(label: String) = compose.onNodeWithText(label).performClick()
    private fun scrollTap(label: String) = compose.onNodeWithText(label).performScrollTo().performClick()
    private fun back() = compose.onNodeWithContentDescription("返回").performClick()
    private fun screen(name: String) {
        val file = File("build/reports/screens/$name.png")
        file.parentFile?.mkdirs()
        val bitmap = compose.runOnIdle { compose.activity.findViewById<android.view.View>(android.R.id.content).drawToBitmap() }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun privacyHidesLiveTaskTitlesAndDoesNotAffectOriginalData() {
        start()
        compose.onNodeWithContentDescription("开启隐私模式").performClick()
        compose.waitUntil(5000) { repo.ui.value.saved.options.privacy }
        compose.onNodeWithText("优化首页加载速度").assertDoesNotExist()
        compose.onNodeWithText("任务 1").assertExists()
        compose.onNodeWithText("8.74", substring = true).assertDoesNotExist()
        screen("privacy")
        tap("明细")
        compose.onNodeWithText("隐私模式仅显示", substring = true).assertExists()
        compose.onNodeWithContentDescription("退出隐私模式").performClick()
        compose.waitUntil(5000) { !repo.ui.value.saved.options.privacy }
        tap("概览")
        compose.onNodeWithText("优化首页加载速度").assertExists()
    }

    @Test fun notificationRouteOpensCurrentSessionsEvenWhenDashboardPanelIsHidden() {
        memory.saved = Examples.data(System.currentTimeMillis()).copy(hubSeconds = 0, directSeconds = 0,
            options = MonitorOptions(panels = listOf(Panel.TOTAL)))
        runBlocking { repo.load() }
        compose.setContent { MonitorApp(repo, Launch(action = Alerts.OPEN_TASKS)) }
        compose.onNodeWithText("Hub 明细").assertIsDisplayed()
        compose.onNodeWithText("共 4 条会话", substring = true).assertIsDisplayed()
    }

    @Test fun configuredBudgetCanBeSavedWithoutGrantingNotifications() {
        start(Launch(action = Alerts.OPEN_BUDGET))
        compose.onNodeWithText("提醒与预算").assertExists()
        screen("alert-settings")
        val input = compose.onNodeWithText("每日预算（USD）")
        input.performScrollTo().performTextReplacement("-1")
        compose.onNodeWithText("保存提醒与预算").assertIsNotEnabled()
        input.performTextReplacement("5")
        tap("保存提醒与预算")
        compose.waitUntil(5000) { memory.saved.options.alerts.dailyBudget == 5.0 }
        assertFalse(memory.saved.options.alerts.enabled)
        back()
        tap("概览")
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("预算进度"))
        compose.onNodeWithText("预算进度").assertIsDisplayed()
        screen("budget")
    }

    @Test fun reorderHideChangeIntervalAndRestoreDashboard() {
        start()
        tap("设置")
        scrollTap("首页与账户")
        screen("dashboard-settings")
        compose.onAllNodesWithText("上移").onFirst().performClick()
        compose.waitUntil(5000) { memory.saved.options.panels.first() == Panel.TASKS }
        tap("本月")
        compose.waitUntil(5000) { memory.saved.options.initialPeriod == 1 }
        scrollTap("桌面优先显示紧张额度")
        compose.waitUntil(5000) { memory.saved.options.attentionWidget }
        scrollTap("恢复默认")
        compose.waitUntil(5000) { memory.saved.options.panels == Panel.entries && memory.saved.options.initialPeriod == 0 }
        back()
        compose.onNode(hasText("设置") and hasClickAction()).assertIsSelected()
    }

    @Test fun directWalletThresholdIsEditableAndPersists() {
        start(Launch(action = Alerts.OPEN_BUDGET))
        scrollTap("DeepSeek")
        compose.onNode(hasSetTextAction() and hasText("可用余额低于或等于（CNY）")).performTextInput("25")
        tap("应用账户规则")
        tap("保存提醒与预算")
        compose.waitUntil(5000) { memory.saved.options.alerts.wallets.isNotEmpty() }
        val floor = memory.saved.options.alerts.wallets.getValue("local-example").balances.single()
        assertEquals(BalanceFloor("可用余额", "CNY", 25.0), floor)
    }

    @Test fun phoneAvailabilityAndPrediction() {
        val data = Examples.data(now)
        compose.setContent { MonitorTheme { Surface(color = MaterialTheme.colorScheme.background) {
            Quotas(data, now, true, {}, {}, {}, {})
        } } }
        compose.onAllNodesWithText("按此速度可用至重置", substring = true).onFirst().assertIsDisplayed()
        screen("forecast")
        tap("可用性 · 3")
        compose.onNodeWithText("账户可用性").assertIsDisplayed()
        compose.onNodeWithText("即将受限").assertExists()
        screen("availability")
        tap("返回详情")
        compose.onNodeWithText("排序", substring = true).performClick()
        tap("异常优先")
        tap("完成")
        compose.onNodeWithText("Claude").assertIsDisplayed()
    }

    @Test fun customQuotaOrderIsSharedByTheQuotaSheetAndSettings() {
        start()
        tap("额度")
        compose.onNodeWithText("排序", substring = true).performClick()
        tap("自定义")
        compose.waitUntil(5000) { repo.ui.value.saved.options.order == QuotaOrder.CUSTOM }
        compose.onNodeWithContentDescription("上移 Codex").assertIsNotEnabled()
        compose.onNodeWithContentDescription("下移 DeepSeek").assertIsNotEnabled()
        compose.onNodeWithContentDescription("上移 Claude").performClick()
        val manual = listOf("example/claude", "example/codex", "local-example")
        compose.waitUntil(5000) { memory.saved.options.customOrder == manual }
        tap("完成")
        compose.onNodeWithText("Claude").assertIsDisplayed()
        tap("设置")
        scrollTap("首页与账户")
        scrollTap("原排序")
        compose.waitUntil(5000) { repo.ui.value.saved.options.order == QuotaOrder.DEFAULT }
        scrollTap("自定义")
        compose.waitUntil(5000) { repo.ui.value.saved.options.order == QuotaOrder.CUSTOM }
        compose.onNodeWithContentDescription("上移 Claude").assertIsNotEnabled()
        compose.onNodeWithText("桌面优先显示紧张额度").performScrollTo()
        screen("quota-order")
        compose.onNodeWithContentDescription("下移 Claude").performScrollTo().performClick()
        compose.waitUntil(5000) { memory.saved.options.customOrder == listOf("example/codex", "example/claude", "local-example") }
    }

    @Test fun longPressQuotaDragMovesAcrossRowsOnlyOnDrop() {
        start()
        tap("额度")
        compose.onNodeWithText("排序", substring = true).performClick()
        tap("自定义")
        val original = listOf("example/codex", "example/claude", "local-example")
        compose.waitUntil(5000) { repo.ui.value.saved.options.customOrder == original }

        fun handle(name: String) = compose.onNodeWithContentDescription("长按拖动 $name").assertIsDisplayed()
        fun holdCodexOver(target: String): SemanticsNodeInteraction {
            val from = handle("Codex")
            val destination = handle(target).fetchSemanticsNode().boundsInRoot.center
            val delta = destination - from.fetchSemanticsNode().boundsInRoot.center
            from.performTouchInput {
                down(center)
                move(viewConfiguration.longPressTimeoutMillis + 100)
                for (step in 1..8) moveTo(center + delta * (step / 8f))
            }
            assertEquals(destination.y, from.fetchSemanticsNode().boundsInRoot.center.y, 1f)
            return from
        }

        holdCodexOver("DeepSeek").performTouchInput { cancel() }
        compose.waitForIdle()
        assertEquals(original, memory.saved.options.customOrder)
        compose.onNodeWithContentDescription("上移 Codex").assertIsNotEnabled()
        holdCodexOver("DeepSeek").performTouchInput { up() }
        compose.waitUntil(5000) { memory.saved.options.customOrder == listOf("example/claude", "local-example", "example/codex") }
        tap("完成")
        tap("设置")
        scrollTap("首页与账户")
        compose.onNodeWithText("桌面优先显示紧张额度").performScrollTo()
        val codex = holdCodexOver("Claude")
        screen("quota-order-drag")
        codex.performTouchInput { up() }
        compose.waitUntil(5000) { memory.saved.options.customOrder == original }
    }

    @Test fun customOrderOnHomeDoesNotPromoteTheDesktopPin() {
        val data = Examples.data(now).copy(options = MonitorOptions(panels = listOf(Panel.QUOTAS),
            order = QuotaOrder.CUSTOM, customOrder = listOf("example/claude", "example/codex")))
        assertEquals("example/codex", data.pin?.accountId)
        compose.setContent { MonitorTheme { Overview(data, now, true, {}, {}, {}) { _, _ -> } } }
        fun top(title: String) = compose.onNodeWithText(title, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top
        assertTrue(top("Claude") < top("Codex"))
    }

    @Test fun mergedViewPicksFreshSourceAndOffersSeparateDailyRecords() {
        val key = codexKey("test@example.org", "scope")
        val remote = Source(Service.HUB, "hub")
        val direct = Source(Service.CODEX, "direct", secret = "fixture")
        val row = Account("hub/codex/$key", "codex", "Codex", "工作",
            windows = listOf(Window("5 小时", 80.0), Window("每周", 18.0)), updated = now - 1)
        val second = row.copy(id = "direct", label = "手机", updated = now,
            windows = listOf(Window("5 小时", 78.0)), profileKey = key)
        val merged = Saved(listOf(Connection(remote, Snapshot(now, accounts = listOf(row))).withRecordsFrom(null),
            Connection(direct, Snapshot(now, accounts = listOf(second))).withRecordsFrom(null)),
            options = MonitorOptions(mergeAccounts = true)).forDisplay()
        compose.setContent { MonitorTheme { Surface(color = MaterialTheme.colorScheme.background) {
            Quotas(merged, now, true, {}, {}, {}, {})
        } } }
        compose.onNodeWithText("78%").assertIsDisplayed()
        compose.onNodeWithText("18%").assertIsDisplayed()
        compose.onNodeWithText("80%").assertDoesNotExist()
        screen("combined")
        tap("同步 · 工作")
        compose.onNodeWithText("80%").assertExists()
        tap("每日记录")
        compose.onNodeWithContentDescription("5 小时剩余 80%", substring = true).assertExists()
    }

    @Test @Config(qualifiers = "zh-rCN-w900dp-h800dp-xhdpi")
    fun reportPreviewAndSavedPngHaveTheSameDimensions() {
        val data = Examples.data(now)
        val report = data.monthlyReport(YearMonth.from(now.localDate()), now.localDate(), true)!!
        compose.setContent { MonitorTheme { Surface(color = MaterialTheme.colorScheme.background) {
            FeatureScreen(Feature.EXPORT, data, now, true, "", {}, {}, {}, {})
        } } }
        compose.waitUntil(8000) {
            compose.onAllNodesWithContentDescription("月报，", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        screen("report-settings")
        val image = report.image(ThemeColor.GPT)
        File("build/reports/screens/monthly-share.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertEquals(1080, image.width)
        val bytes = java.io.ByteArrayOutputStream().also { report.png(ThemeColor.CLAUDE, it) }.toByteArray()
        val png = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        assertEquals(image.width, png.width)
        assertEquals(image.height, png.height)
    }

    @Test fun privateNotificationsUseChannelsAndAreRemovedOnPrivacyToggle() {
        val context: Context = compose.activity
        Shadows.shadowOf(compose.activity.application).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val manager = context.getSystemService(NotificationManager::class.java)
        val saved = Saved(listOf(Connection(Source(Service.HUB, "phone"))),
            options = MonitorOptions(alerts = AlertSettings(enabled = true)))
        Alerts.reconcile(context, saved)
        Alerts.post(context, Topic.entries.map { Signal(it, it.title, "fixture") })
        val posted = manager.activeNotifications.map { it.notification }
        assertEquals(4, posted.size)
        assertTrue(posted.all { it.visibility == Notification.VISIBILITY_SECRET && it.contentIntent != null })
        assertTrue(Alerts.monitoring(context, now + 10000).actions.single().title.contains("停止"))
        Alerts.reconcile(context, saved.copy(options = saved.options.copy(privacy = true)))
        assertTrue(manager.activeNotifications.isEmpty())
    }
}
