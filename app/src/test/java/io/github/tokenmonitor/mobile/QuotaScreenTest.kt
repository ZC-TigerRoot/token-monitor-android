package io.github.tokenmonitor.mobile

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.view.drawToBitmap
import io.github.tokenmonitor.mobile.data.forDisplay
import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.network.codexKey
import io.github.tokenmonitor.mobile.ui.MonitorTheme
import io.github.tokenmonitor.mobile.ui.Overview
import io.github.tokenmonitor.mobile.ui.QuotaLogButton
import io.github.tokenmonitor.mobile.ui.Quotas
import io.github.tokenmonitor.mobile.ui.ResetForecastButton
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w392dp-h852dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class QuotaScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val date = LocalDate.of(2026, 12, 27)
    private fun at(ago: Int) = date.minusDays(ago.toLong()).atTime(10, 32).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val now = at(0)

    private fun screen(name: String, dialog: Boolean = true) {
        compose.waitForIdle()
        val bitmap = compose.runOnIdle {
            val main = compose.activity.window.decorView
            val frame = main.drawToBitmap()
            if (dialog) WindowInspector.getGlobalWindowViews().last { it !== main }.draw(Canvas(frame))
            frame
        }
        val file = File("build/reports/screens/$name.png")
        file.parentFile!!.mkdirs()
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun quotaForecastShowsOnlyTheSummaryAndDoesNotChangeAccounts() {
        val sample = Examples.data(now)
        compose.setContent { MonitorTheme { Quotas(sample, now, true, {}, {}, {}, {}) } }
        compose.onNodeWithText("GPT 重置预测").performClick()
        compose.onNodeWithText("离线演示 · 示例数据", substring = true).assertIsDisplayed()
        compose.onNodeWithText("打开原站").assertDoesNotExist()
        compose.onNodeWithText("公开动态").assertDoesNotExist()
        compose.onNodeWithText("预测依据").assertDoesNotExist()
        compose.onNodeWithContentDescription("刷新重置预测").assertDoesNotExist()
        compose.onNodeWithText("已排期").assertIsDisplayed()
        compose.onNodeWithText("明天 04:32").assertIsDisplayed()
        compose.onNodeWithText("常规重置 · 约 18 小时后").assertIsDisplayed()
        compose.onNodeWithText("上次重置").assertIsDisplayed()
        compose.onNodeWithText("备用重置额度 · 12/25 09:32").assertIsDisplayed()
        screen("reset-forecast")
        compose.onNodeWithText("完成").performClick()
        compose.onNodeWithText("Codex 重置预测").assertDoesNotExist()
        compose.onNodeWithText("73%").assertIsDisplayed()
    }

    @Test @Config(fontScale = 1.35f, qualifiers = "zh-rCN-w320dp-h640dp-night-xhdpi")
    fun forecastFetchesOnDemandAndHidesExpiredSignalsEvenWhenOffline() {
        val clock = mutableLongStateOf(now)
        val requests = mutableListOf<Boolean>()
        val signal = NextReset.Watch(null, 75.25, now + 3_600_000)
        compose.setContent { MonitorTheme {
            ResetForecastButton(clock.longValue, demo = false) { force ->
                requests.add(force)
                ResetForecast(signal, at(1), ResetType.REGULAR, stale = requests.size == 2)
            }
        } }
        compose.runOnIdle { assertTrue(requests.isEmpty()) }
        compose.onNodeWithText("GPT 重置预测").performClick()
        compose.onNodeWithText("检测到信号").assertIsDisplayed()
        compose.onNodeWithText("75.25%").assertIsDisplayed()
        compose.onNodeWithText("信号有效至 今天 11:32").assertIsDisplayed()
        compose.onNodeWithText("预计重置").assertDoesNotExist()
        compose.onNodeWithText("打开原站").assertDoesNotExist()
        compose.onNodeWithText("查看原帖").assertDoesNotExist()
        screen("reset-forecast-dark")
        compose.onNodeWithContentDescription("刷新重置预测").performClick()
        compose.onNodeWithText("刷新失败，显示上次结果").assertIsDisplayed()
        compose.onNodeWithText("75.25%").assertIsDisplayed()
        compose.runOnIdle { clock.longValue += 3_600_000 }
        compose.onNodeWithText("当前没有重置信号").assertIsDisplayed()
        compose.onNodeWithText("75.25%").assertDoesNotExist()
        compose.onNodeWithText("常规重置 · 昨天 10:32").assertIsDisplayed()
        compose.runOnIdle { assertEquals(listOf(false, true), requests) }
    }

    @Test fun scheduleDoesNotBecomeALatestResetWhenTheTimePasses() {
        val clock = mutableLongStateOf(now)
        compose.setContent { MonitorTheme {
            ResetForecastButton(clock.longValue, demo = false) {
                ResetForecast(NextReset.Scheduled(now + 3_600_000, null))
            }
        } }
        compose.onNodeWithText("GPT 重置预测").performClick()
        compose.onNodeWithText("今天 11:32").assertIsDisplayed()
        compose.runOnIdle { clock.longValue += 3_600_000 }
        compose.onNodeWithText("排期已过，待确认").assertIsDisplayed()
        compose.onNodeWithText("上次重置").assertDoesNotExist()
    }

    @Test fun closingForecastCancelsInFlightRetryAndNeverFetchesDuringDemo() {
        val waiting = CompletableDeferred<ResetForecast>()
        var requests = 0
        var stopped = false
        val demo = androidx.compose.runtime.mutableStateOf(false)
        compose.setContent { MonitorTheme {
            ResetForecastButton(now, demo.value) {
                if (++requests == 1) throw java.net.UnknownHostException("private text")
                try { waiting.await() } finally { stopped = true }
            }
        } }
        compose.onNodeWithText("GPT 重置预测").performClick()
        compose.onNodeWithText("private text", substring = true).assertDoesNotExist()
        compose.onNodeWithText("重新读取").performClick()
        compose.onNodeWithContentDescription("刷新重置预测").assertIsNotEnabled()
        compose.onNodeWithText("完成").performClick()
        compose.runOnIdle {
            assertTrue(stopped)
            demo.value = true
        }
        compose.onNodeWithText("GPT 重置预测").performClick()
        compose.onNodeWithText("已排期").assertIsDisplayed()
        compose.runOnIdle { assertEquals(2, requests) }
    }

    @Test fun holdingNearTheSheetEdgeRevealsMoreRowsBeforeCommittingOnce() {
        val accounts = (1..16).map { Account("hub/codex/$it", "codex", "Codex", label = "账户 $it") }
        val link = Connection(Source(Service.HUB, "hub"), Snapshot(now, accounts = accounts))
        val data = Saved(listOf(link), options = MonitorOptions(order = QuotaOrder.CUSTOM))
        val writes = mutableListOf<MonitorOptions>()
        compose.setContent { MonitorTheme {
            Quotas(data, now, true, {}, {}, {}, {}, update = { writes.add(it(data.options)) })
        } }
        compose.onNodeWithText("自定义", substring = true).performClick()
        val handle = hasContentDescription("长按拖动 Codex · 账户 1")
        val first = compose.onNode(handle)
        val last = compose.onNodeWithContentDescription("长按拖动 Codex · 账户 16")
        last.assertIsNotDisplayed()
        val scroll = compose.onNode(hasScrollAction() and hasAnyDescendant(handle))
        val distance = scroll.fetchSemanticsNode().boundsInRoot.bottom - first.fetchSemanticsNode().boundsInRoot.center.y
        first.performTouchInput {
            down(center)
            move(viewConfiguration.longPressTimeoutMillis + 100)
            moveBy(Offset(0f, distance - 12f))
        }
        compose.waitForIdle()
        last.assertIsDisplayed()
        assertTrue(writes.isEmpty())
        first.performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(accounts.first().id, writes.single().customOrder.last())
    }

    @Test fun overviewChartSelectsTheSameDateAcrossWindows() {
        val sample = Examples.data(now)
        compose.setContent { MonitorTheme { Overview(sample, now, true, {}, {}, {}, { _, _ -> }) } }
        compose.onNodeWithContentDescription("Codex每日记录，Hub 同步").performScrollTo().performClick()
        compose.onNodeWithText("每日额度记录").assertIsDisplayed()
        compose.onNodeWithContentDescription("2026-12-27 5 小时剩余 73%").assertIsSelected()
        screen("quota-history")
        compose.onNodeWithContentDescription("2026-12-26 5 小时剩余 86%").performClick()
        compose.onNodeWithContentDescription("2026-12-26 每周剩余 69%").assertIsSelected()
        compose.onNodeWithText("昨天").assertIsDisplayed()
        compose.onNodeWithContentDescription("下一条记录").performClick()
        compose.onNodeWithText("今天").assertIsDisplayed()
        compose.onNodeWithContentDescription("2026-12-27 5 小时剩余 73%").performTouchInput {
            swipe(center, center - Offset(width * 3f, 0f))
        }
        compose.onNodeWithContentDescription("2026-12-24 每周剩余 95%").assertIsSelected()
        compose.onNodeWithText("14 天").performClick()
        compose.onNodeWithContentDescription("2026-12-14 5 小时剩余 无记录").performClick()
        compose.onNodeWithContentDescription("2026-12-14 每周剩余 无记录").assertIsSelected()
        compose.onNodeWithContentDescription("下一条记录").performClick()
        compose.onNodeWithContentDescription("2026-12-21 每周剩余 34%").assertIsSelected()
        compose.onNodeWithText("完成").performClick()
        compose.onNodeWithText("每日额度记录").assertDoesNotExist()
    }

    @Test @Config(qualifiers = "zh-rCN-w320dp-h640dp-night-xhdpi")
    fun narrowWalletDistinguishesMissingDaysAndZeroSpend() {
        val source = Source(Service.DEEPSEEK, id = "wallet")
        val rows = (0..13).filter { it != 4 }.map { i ->
            QuotaRecord(date.minusDays(i.toLong()).toString(), at(i),
                listOf(Window("可用余额", remaining = 86.4 + 2.3 * i, currency = "CNY", metric = Metric.CREDITS)),
                Spend("CNY", today = (i * 7 % 13) * .51))
        }
        val account = Account(source.id, "deepseek", "DeepSeek", windows = rows.first().windows, spend = rows.first().spend)
        val data = Saved(listOf(Connection(source, Snapshot(now, accounts = listOf(account)), records = mapOf(account.id to rows))))
        compose.setContent { MonitorTheme { Quotas(data, now, true, {}, {}, {}, {}) } }
        compose.onNodeWithText("每日记录").performClick()
        compose.onNodeWithContentDescription("2026-12-27 当日消费 ¥0.00").assertIsSelected()
        compose.onNodeWithContentDescription("2026-12-23 可用余额 无记录").assertExists()
        screen("quota-history-dark")
        compose.onNodeWithContentDescription("上一条记录").performClick()
        compose.onNodeWithContentDescription("2026-12-26 当日消费 ¥3.57").assertIsSelected()
        compose.onNodeWithText("7 天").performClick()
        compose.onNodeWithContentDescription("2026-12-14 可用余额 ¥116.30").assertDoesNotExist()
    }

    @Test fun bothCardsIdentifyTheirCounterpartEvenAfterFiltering() {
        val key = codexKey("demo@example.org", "demo-workspace")
        val hub = Source(Service.HUB, "desktop", secret = "fixture-only")
        val direct = Source(Service.CODEX, "phone", name = "个人", secret = "example-only")
        val desktop = Account("desktop/codex/$key", "codex", "Codex", label = "办公", plan = "Plus", updated = now,
            windows = listOf(Window("5 小时", 75.0, resetsAt = now + 7200000), Window("每周", 56.0)))
        val phone = desktop.copy(id = direct.id, label = direct.name, profileKey = key,
            windows = listOf(Window("5 小时", 73.0, resetsAt = now + 7200000), Window("每周", 56.0)))
        val data = Saved(listOf(
            Connection(hub, Snapshot(now, accounts = listOf(desktop))).withRecordsFrom(null),
            Connection(direct, Snapshot(now, accounts = listOf(phone))).withRecordsFrom(null),
        )).forDisplay()
        compose.setContent { MonitorTheme { Quotas(data, now, false, {}, {}, {}, {}) } }
        compose.onNodeWithText("同一账户 · 手机直查「个人」").assertIsDisplayed()
        compose.onNodeWithText("同一账户 · Hub 同步「办公」").assertIsDisplayed()
        compose.onNodeWithText("75%").assertIsDisplayed()
        compose.onNodeWithText("73%").assertIsDisplayed()
        screen("quota-matched", dialog = false)
        compose.onNode(hasText("手机直查") and hasClickAction()).performClick()
        compose.onNodeWithText("同一账户 · Hub 同步「办公」").assertIsDisplayed()
        compose.onNodeWithText("75%").assertDoesNotExist()
        compose.onNodeWithText("每日记录").performClick()
        compose.onNodeWithContentDescription("2026-12-27 5 小时剩余 73%").assertIsSelected()
        compose.onNodeWithContentDescription("2026-12-27 5 小时剩余 75%").assertDoesNotExist()
    }

    @Test @Config(fontScale = 1.45f, qualifiers = "zh-rCN-w320dp-h640dp-xhdpi")
    fun oneReadingOnSmallPhoneWithLargeText() {
        val source = Source(Service.COPILOT, id = "small")
        val account = Account(source.id, "copilot", "GitHub Copilot", label = "家用账户",
            windows = listOf(Window("每月高级请求额度", 95.0), Window("聊天", unlimited = true)))
        val read = Reading(account, Connection(source, Snapshot(now, accounts = listOf(account))).withRecordsFrom(null))
        compose.setContent { MonitorTheme { QuotaLogButton(read, now) } }
        compose.onNodeWithText("每日记录").performClick()
        compose.onNodeWithText("目前只有一天", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("上一条记录").assertIsNotEnabled()
        compose.onNodeWithContentDescription("下一条记录").assertIsNotEnabled()
        compose.onNodeWithContentDescription("2026-12-27 每月高级请求额度剩余 95%").assertIsSelected()
        screen("quota-history-single")
        compose.onNodeWithText("14 天").performClick()
        compose.onNodeWithText("不限量").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("2026-12-27 聊天 不限量").assertIsSelected()
        compose.onNodeWithText("完成").assertIsDisplayed()
    }
}
