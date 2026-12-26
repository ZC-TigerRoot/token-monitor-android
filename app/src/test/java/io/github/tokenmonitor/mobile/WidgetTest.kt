package io.github.tokenmonitor.mobile

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.RemoteViews
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.widget.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w392dp-h852dp-xxhdpi")
class WidgetTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val now = Instant.parse("2026-05-10T06:25:00Z").toEpochMilli()
    private val data = WidgetData.from(Examples.data(now), now)

    private fun hosted(views: RemoteViews, w: Int, h: Int): View {
        val host = FrameLayout(context)
        val view = views.apply(context, host)
        host.addView(view)
        val density = context.resources.displayMetrics.density
        fun spec(dp: Int) = View.MeasureSpec.makeMeasureSpec((dp * density).roundToInt(), View.MeasureSpec.EXACTLY)
        host.measure(spec(w), spec(h))
        host.layout(0, 0, host.measuredWidth, host.measuredHeight)
        return view
    }

    private fun draw(wide: Boolean, w: Int, h: Int, d: WidgetData, imageName: String? = null): View {
        val view = hosted(Widgets.views(context, WidgetSlot(0, wide), d, now), w, h)
        if (imageName != null) {
            val file = File("build/reports/screens/$imageName.png")
            file.parentFile!!.mkdirs()
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        return view
    }

    private fun View.label(id: Int) = findViewById<TextView>(id).text.toString()

    @Test fun compactCardAndPreviewStaySquareAndCenteredInRectangularCells() {
        val compact = Widgets.views(context, WidgetSlot(0, false), data, now)
        val preview = RemoteViews(context.packageName, R.layout.preview_quota)
        for ((w, h) in listOf(140 to 158, 160 to 160, 160 to 155, 110 to 100, 164 to 226)) {
            for (views in listOf(compact, preview)) {
                val card = hosted(views, w, h)
                val host = card.parent as FrameLayout
                assertEquals(minOf(host.width, host.height), card.width)
                assertEquals(card.width, card.height)
                assertEquals((host.width - card.width) / 2, card.left)
                assertEquals((host.height - card.height) / 2, card.top)
                assertTrue(card.findViewById<View>(R.id.widget_lifetime).height > 0)
            }
        }
        val wide = draw(true, 344, 154, data)
        val host = wide.parent as FrameLayout
        assertEquals(host.width, wide.width)
        assertEquals(host.height, wide.height)
    }

    @Test fun settingsPreviewsShowRealDataWithoutLauncherActions() {
        for (wide in listOf(false, true)) {
            val preview = hosted(Widgets.content(context, wide, data, now), if (wide) 314 else 140, 158)
            assertEquals("73%", preview.label(R.id.widget_value))
            assertEquals("1.28M", preview.label(R.id.widget_total))
            for (id in listOf(android.R.id.background, R.id.widget_refresh, R.id.widget_provider,
                R.id.quota_part, R.id.usage_part)) {
                assertFalse(preview.findViewById<View>(id).hasOnClickListeners())
            }
        }
    }

    @Test fun actualRemoteViewsShowQuotaAndUsageWithTapTargets() {
        for (wide in listOf(false, true)) {
            val view = draw(wide, if (wide) 344 else 160, 160, data,
                if (wide) "widget-4x2" else "widget-2x2")
            assertEquals("Codex", view.label(R.id.widget_provider))
            assertEquals("73%", view.label(R.id.widget_value))
            assertTrue(view.label(R.id.widget_meta).endsWith("重置"))
            assertEquals(730, view.findViewById<ProgressBar>(R.id.widget_meter).progress)
            assertTrue(view.findViewById<View>(R.id.widget_refresh).hasOnClickListeners())
            assertTrue(view.findViewById<View>(R.id.quota_part).hasOnClickListeners())
            assertEquals("1.28M", view.label(R.id.widget_total))
            assertTrue(view.findViewById<View>(R.id.usage_part).hasOnClickListeners())
            if (wide) {
                assertEquals("估算 $8.74", view.label(R.id.widget_cost))
            } else {
                assertEquals("累计 Token", view.label(R.id.widget_lifetime_title))
                assertEquals(compact(Examples.data(now).hub!!.allTime!!.tokens), view.label(R.id.widget_lifetime))
                assertTrue(view.findViewById<View>(R.id.usage_part).height > 0)
            }
        }
    }

    @Test fun compactCardFitsWeeklyResetAndLongTotalsInATallCell() {
        val weekly = data.copy(
            window = Window("每周", percentLeft = 37.0, resetsAt = Instant.parse("2027-01-03T06:25:00Z").toEpochMilli()),
            tokens = 812_340_000, allTimeTokens = 8_910_000_000,
        )
        val card = draw(false, 140, 158, weekly, "widget-compact-weekly")
        assertEquals("每周剩余", card.label(R.id.widget_window))
        assertEquals("812.34M", card.label(R.id.widget_total))
        assertEquals("8.91B", card.label(R.id.widget_lifetime))
        for (id in listOf(R.id.widget_provider, R.id.widget_value, R.id.widget_window, R.id.widget_meta,
            R.id.widget_usage_title, R.id.widget_total, R.id.widget_lifetime_title, R.id.widget_lifetime)) {
            val text = card.findViewById<TextView>(id)
            assertEquals(text.text.toString(), 1, text.lineCount)
            assertEquals(text.text.toString(), 0, text.layout.getEllipsisCount(0))
            assertTrue(text.text.toString(), text.layout.height <= text.height)
        }
    }

    @Test fun compactWidgetFitsAtMinimumAndDistinguishesHubOnlyAndQuotaOnly() {
        val smallest = draw(false, 110, 100, data, "widget-compact-min")
        for (id in listOf(R.id.widget_provider, R.id.widget_value, R.id.widget_window, R.id.widget_meta,
            R.id.widget_usage_title, R.id.widget_total, R.id.widget_lifetime_title, R.id.widget_lifetime)) {
            assertTrue(smallest.findViewById<TextView>(id).height > 0)
        }
        val hub = draw(false, 160, 154, data.copy(window = null, provider = ""), "widget-compact-hub")
        assertEquals("今日 Token", hub.label(R.id.widget_provider))
        assertEquals("1.28M", hub.label(R.id.widget_value))
        assertEquals("本月 Token", hub.label(R.id.widget_usage_title))
        val direct = draw(false, 160, 154, data.copy(tokens = null, allTimeTokens = null, monthTokens = null,
            secondary = Window("每周", percentLeft = 42.0)), "widget-compact-direct")
        assertEquals("每周剩余", direct.label(R.id.widget_usage_title))
        assertEquals("42%", direct.label(R.id.widget_total))
        assertEquals(View.GONE, direct.findViewById<View>(R.id.widget_second).visibility)
    }

    @Test @Config(qualifiers = "zh-rCN-w320dp-h640dp-night-xxhdpi")
    fun darkCompactSizesWithoutHubDoNotInventTokenCounts() {
        val wallet = WidgetData.from(Examples.data(now).copy(
            connections = Examples.data(now).connections.drop(1), pin = null), now)
        for (wide in listOf(false, true)) {
            val view = draw(wide, if (wide) 250 else 110, 100, wallet,
                if (wide) "widget-minimum-night-wide" else "widget-minimum-night")
            if (wide) assertEquals("—", view.label(R.id.widget_total))
            assertEquals("¥86.40", view.label(R.id.widget_value))
            assertEquals(View.GONE, view.findViewById<ProgressBar>(R.id.widget_meter).visibility)
        }
    }

    @Test fun noCredentialsExpiredAndStaleStates() {
        val empty = draw(false, 120, 110, WidgetData())
        assertEquals("尚未连接", empty.label(R.id.widget_window))
        val expired = data.copy(window = data.window!!.copy(resetsAt = now - 1))
        val view = draw(false, 110, 100, expired)
        assertEquals("—", view.label(R.id.widget_value))
        assertEquals("待刷新", view.label(R.id.widget_meta))
        assertEquals(View.GONE, view.findViewById<ProgressBar>(R.id.widget_meter).visibility)
        val stale = draw(true, 300, 100,
            data.copy(day = "2025-10-04", hubError = true, quotaError = true), "widget-cache")
        assertEquals("10/04 Token", stale.label(R.id.widget_usage_title))
        assertTrue(stale.label(R.id.widget_sync).startsWith("缓存"))
        assertTrue(stale.label(R.id.widget_meta).startsWith("缓存"))
        val without = Examples.data(now).copy(pin = Pin("removed", "5 小时"))
        assertNull(without.selected(now))
        assertTrue(WidgetData.from(without, now).missingPin)
    }

    @Suppress("DEPRECATION")
    @Test fun properProviderIsolationAndMetadataForSelectedFlavor() {
        val pm = context.packageManager
        val xiaomi = BuildConfig.FLAVOR == "xiaomi"
        val app = pm.getApplicationInfo(context.packageName, PackageManager.GET_META_DATA)
        assertEquals(if (xiaomi) 3 else 0, app.metaData?.getInt("miuiWidgetVersion") ?: 0)
        val refresh = pm.getReceiverInfo(ComponentName(context, RefreshReceiver::class.java), 0)
        assertFalse(refresh.exported)
        assertEquals(if (xiaomi) 4 else 2, Widgets.providers.size)
        val xmlIds = mutableSetOf<Int>()
        for (provider in Widgets.providers) {
            val info = pm.getReceiverInfo(provider.component(context), PackageManager.GET_META_DATA)
            val xml = info.metaData.getInt(AppWidgetManager.META_DATA_APPWIDGET_PROVIDER)
            assertTrue(xml != 0 && xmlIds.add(xml))
            assertEquals(provider.xiaomi, info.exported)
            assertEquals(provider.xiaomi, info.metaData.getBoolean("miuiWidget"))
            assertEquals(provider.xiaomi, provider.handles("miui.appwidget.action.APPWIDGET_UPDATE"))
            assertTrue(provider.handles(AppWidgetManager.ACTION_APPWIDGET_UPDATE))
            if (provider.xiaomi) {
                assertTrue(xiaomi)
                assertEquals(context.packageName + ":widgetProvider", info.processName)
                assertEquals(60000, info.metaData.getInt("miuiWidgetRefreshMinInterval"))
            } else {
                assertFalse(info.metaData.containsKey("miuiWidget"))
                assertFalse(info.metaData.containsKey("miuiWidgetRefresh"))
                assertEquals(if (provider.wide) R.xml.widget_usage else R.xml.widget_quota, xml)
            }
        }
    }

    @Test fun pinningAlwaysUsesOriginalAndroidComponents() {
        val manager = AppWidgetManager.getInstance(context)
        shadowOf(manager).setRequestPinAppWidgetSupported(true)
        for (wide in listOf(false, true)) {
            assertTrue(Widgets.pin(context, wide))
            val expected = if (wide) UsageWidget::class.java else QuotaWidget::class.java
            assertEquals(1, manager.getAppWidgetIds(ComponentName(context, expected)).size)
        }
        assertEquals(2, Widgets.installed(context).size)
        assertTrue(Widgets.installed(context).none { it.xiaomi })
    }

    @Test fun installedWidgetsKeepIndependentSelectionsAndRefreshActions() {
        val manager = AppWidgetManager.getInstance(context)
        val saved = Examples.data(now)
        val other = saved.readings.single { it.account.provider == "claude" }.account
        val byId = Widgets.providers.mapIndexed { index, type ->
            val id = 42 + index
            shadowOf(manager).addBoundWidget(id, AppWidgetProviderInfo().apply { provider = type.component(context) })
            id to type
        }.toMap()
        val slots = Widgets.installed(context)
        assertEquals(byId.keys, slots.map { it.id }.toSet())
        val pins = byId.filterValues { it.xiaomi }.mapValues { Pin(other.id, "每周") }
        val cache = WidgetCache.from(saved.copy(widgetPins = pins), slots, now)
        for (slot in slots) {
            val type = byId.getValue(slot.id)
            assertEquals(type.wide, slot.wide)
            assertEquals(type.xiaomi, slot.xiaomi)
            val root = Widgets.views(context, slot, cache[slot.id], now).apply(context, FrameLayout(context))
            assertEquals(if (type.xiaomi) "18%" else "73%", root.label(R.id.widget_value))
            val action = Widgets.refreshIntent(context, slot, hasSources = true)
            val intent = shadowOf(action).savedIntent
            assertEquals(Widgets.REFRESH, intent.action)
            assertEquals(type.xiaomi, action.isActivity)
            assertEquals(!type.xiaomi, action.isBroadcast)
            if (type.xiaomi) {
                assertEquals(ComponentName(context, MainActivity::class.java), intent.component)
                assertEquals(slot.id, intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1))
            } else assertEquals(ComponentName(context, RefreshReceiver::class.java), intent.component)
            val disconnected = Widgets.refreshIntent(context, slot, hasSources = false)
            assertTrue(disconnected.isActivity)
            assertEquals(Widgets.OPEN_USAGE, shadowOf(disconnected).savedIntent.action)
        }
    }
}
