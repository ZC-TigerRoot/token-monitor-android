package io.github.tokenmonitor.mobile

import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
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
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w392dp-h852dp-xxhdpi")
class WidgetTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val now = Instant.parse("2026-05-10T06:25:00Z").toEpochMilli()
    private val data = WidgetData.from(Examples.data(now), now)

    private fun FrameLayout.resize(w: Int, h: Int) {
        val density = context.resources.displayMetrics.density
        fun spec(dp: Int) = View.MeasureSpec.makeMeasureSpec((dp * density).roundToInt(), View.MeasureSpec.EXACTLY)
        measure(spec(w), spec(h))
        layout(0, 0, measuredWidth, measuredHeight)
    }

    private fun hosted(views: RemoteViews, w: Int, h: Int): View {
        val host = FrameLayout(context)
        val view = views.apply(context, host)
        host.addView(view)
        host.resize(w, h)
        return view
    }

    private fun View.capture(imageName: String) {
        val file = File("build/reports/screens/$imageName.png")
        file.parentFile!!.mkdirs()
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        draw(Canvas(bitmap))
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun draw(wide: Boolean, w: Int, h: Int, d: WidgetData, imageName: String? = null): View {
        val view = hosted(Widgets.views(context, WidgetSlot(0, wide), d, now), w, h)
        if (imageName != null) view.capture(imageName)
        return view
    }

    private fun View.label(id: Int) = findViewById<TextView>(id).text.toString()
    private fun View.textColor(id: Int) = findViewById<TextView>(id).currentTextColor

    @Test @Config(qualifiers = "zh-rCN-w1280dp-h800dp-land-xhdpi")
    fun wideWidgetRespondsToActualHostSizeAndKeepsTapTargets() {
        val host = AppWidgetHostView(context)
        val views = Widgets.views(context, WidgetSlot(32, true), data, now)
        // Robolectric's host shadow inflates only the default layout and skips size selection.
        Shadow.directlyOn<Unit, AppWidgetHostView>(host, AppWidgetHostView::class.java, "updateAppWidget",
            ClassParameter.from(RemoteViews::class.java, views))
        for ((w, h) in listOf(344 to 160, 600 to 285, 419 to 300, 420 to 190, 640 to 189)) {
            host.resize(w, h)
            val root = host.findViewById<View>(android.R.id.background)
            assertEquals("73%", root.label(R.id.widget_value))
            assertEquals("1.28M", root.label(R.id.widget_total))
            for (id in listOf(R.id.widget_refresh, R.id.widget_provider, R.id.quota_part, R.id.usage_part)) {
                assertTrue(root.findViewById<View>(id).hasOnClickListeners())
            }
            if (w < 420 || h < 190) {
                assertNull(root.findViewById<View>(R.id.widget_periods))
                assertNull(root.findViewById<View>(R.id.widget_secondary))
                continue
            }
            root.capture(if (w == 600) "widget-4x2-tablet" else "widget-4x2-expanded-min")
            assertEquals("本月 Token", root.label(R.id.widget_month_title))
            assertEquals(compact(data.monthTokens!!), root.label(R.id.widget_month))
            assertEquals(compact(data.allTimeTokens!!), root.label(R.id.widget_lifetime))
            assertEquals("估算 $307.56", root.label(R.id.widget_lifetime_cost))
            assertEquals("每周剩余", root.label(R.id.widget_secondary_window))
            assertEquals("56%", root.label(R.id.widget_secondary_value))
            assertEquals(560, root.findViewById<ProgressBar>(R.id.widget_secondary_meter).progress)
            assertTrue(root.label(R.id.widget_secondary_meta).endsWith("重置"))
            for (id in listOf(R.id.widget_usage_title, R.id.widget_total, R.id.widget_sync, R.id.widget_cost,
                R.id.widget_month_title, R.id.widget_month, R.id.widget_month_cost, R.id.widget_lifetime_title,
                R.id.widget_lifetime, R.id.widget_lifetime_cost, R.id.widget_provider, R.id.widget_value,
                R.id.widget_window, R.id.widget_meta, R.id.widget_secondary_value, R.id.widget_secondary_window,
                R.id.widget_secondary_meta)) {
                val text = root.findViewById<TextView>(id)
                assertTrue(text.text.toString(), text.height > 0)
                assertEquals(text.text.toString(), 1, text.lineCount)
                assertEquals(text.text.toString(), 0, text.layout.getEllipsisCount(0))
                assertTrue(text.text.toString(), text.layout.height <= text.height)
            }
        }
    }

    @Test fun legacyHostsPairWidthAndHeightForEachOrientation() {
        fun layouts(minW: Int, minH: Int, maxW: Int, maxH: Int): Pair<Boolean, Boolean> {
            val options = Bundle().apply {
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, minW)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, minH)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, maxW)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, maxH)
            }
            val views = Widgets.legacyUsage(options) { Widgets.content(context, true, data, now, it) }
            fun expanded(orientation: Int): Boolean {
                val config = Configuration(context.resources.configuration).apply { this.orientation = orientation }
                val view = views.apply(context.createConfigurationContext(config), null)
                return view.findViewById<View>(R.id.widget_periods) != null
            }
            return expanded(Configuration.ORIENTATION_PORTRAIT) to expanded(Configuration.ORIENTATION_LANDSCAPE)
        }
        assertEquals(false to false, layouts(0, 0, 0, 0))
        assertEquals(false to false, layouts(344, 160, 600, 285))
        assertEquals(false to true, layouts(344, 200, 600, 285))
        assertEquals(true to false, layouts(450, 140, 600, 285))
        assertEquals(true to true, layouts(450, 200, 600, 285))
    }

    @Test @Config(qualifiers = "zh-rCN-w1280dp-h800dp-land-night-xhdpi")
    fun expandedDetailsFollowThePinnedAccountAndHideMissingOrExpiredReadingsOnReapply() {
        val saved = Examples.data(now)
        val pin = Pin(saved.readings.single { it.account.provider == "claude" }.account.id, "每周")
        val pinned = WidgetData.from(saved.copy(pin = pin), now)
        val root = hosted(Widgets.content(context, true, pinned, now, expanded = true), 600, 285)
        root.capture("widget-4x2-tablet-night")
        assertEquals("18%", root.label(R.id.widget_value))
        assertEquals("5 小时剩余", root.label(R.id.widget_secondary_window))
        assertEquals("42%", root.label(R.id.widget_secondary_value))
        assertFalse(root.findViewById<View>(R.id.widget_refresh).hasOnClickListeners())
        val stale = pinned.copy(day = "2025-10-04", hubError = true, monthCost = null, allTimeTokens = null,
            secondary = pinned.secondary!!.copy(resetsAt = now))
        Widgets.content(context, true, stale, now, expanded = true).reapply(context, root)
        assertEquals("2025-10 Token", root.label(R.id.widget_month_title))
        assertTrue(root.label(R.id.widget_sync).startsWith("缓存"))
        for (id in listOf(R.id.widget_month_cost, R.id.widget_lifetime_group, R.id.widget_secondary)) {
            assertEquals(View.GONE, root.findViewById<View>(id).visibility)
        }
        Widgets.content(context, true, WidgetData(), now, expanded = true).reapply(context, root)
        assertEquals(View.GONE, root.findViewById<View>(R.id.widget_periods).visibility)
        assertEquals("尚未连接", root.label(R.id.widget_window))
    }

    @Test fun expandedUsageKeepsUnpricedCostsAndOmitsInvalidExtraWindows() {
        val saved = Examples.data(now)
        val server = saved.server!!
        val snapshot = server.snapshot!!
        val primary = Window("每周", 15.0, resetsAt = now + 6 * 86_400_000L, detail = "private")
        val account = snapshot.accounts.first().copy(windows = listOf(
            primary, Window("上次", 99.0, resetsAt = now), Window("未上报"),
            Window("消费", used = 5.0, metric = Metric.SPEND),
        ))
        val usage = snapshot.hub!!.copy(
            month = Usage(812_340_000, 2138.40, unpriced = 100),
            allTime = Usage(8_910_000_000),
        )
        val source = server.copy(snapshot = snapshot.copy(hub = usage, accounts = listOf(account, snapshot.accounts.last())))
        val projected = WidgetData.from(Saved(listOf(source), pin = Pin(account.id, primary.name)), now)
        assertEquals("", projected.window!!.detail)
        assertNull(projected.secondary)
        val view = hosted(Widgets.content(context, true, projected, now, expanded = true), 600, 285)
        view.capture("widget-4x2-single-quota")
        assertEquals("15%", view.label(R.id.widget_value))
        assertEquals("估算 ≥ $2,138.40", view.label(R.id.widget_month_cost))
        assertEquals("8.91B", view.label(R.id.widget_lifetime))
        assertEquals(View.INVISIBLE, view.findViewById<View>(R.id.widget_lifetime_cost).visibility)
        assertEquals(view.findViewById<View>(R.id.widget_month).top, view.findViewById<View>(R.id.widget_lifetime).top)
        assertEquals("额度更新 ${now.clock(now, true)}", view.label(R.id.widget_quota_updated))
        assertEquals(View.GONE, view.findViewById<View>(R.id.widget_secondary).visibility)
    }

    @Test @Config(fontScale = 1.3f, qualifiers = "zh-rCN-w1280dp-h800dp-land-xhdpi")
    fun expandedMinimumFitsDatedCacheAndLongEstimatesWithLargerFonts() {
        val date = LocalDate.of(2025, 11, 9)
        val cached = data.copy(day = date.toString(), hubAt = date.atTime(6, 25).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
            hubError = true, monthTokens = 999_956_000, monthCost = "≥ $9,999.99")
        val card = hosted(Widgets.content(context, true, cached, now, expanded = true), 420, 190)
        assertEquals("缓存 06:25\n25/11/09", card.label(R.id.widget_sync))
        for (id in listOf(R.id.widget_sync, R.id.widget_month_title, R.id.widget_month, R.id.widget_month_cost)) {
            val text = card.findViewById<TextView>(id)
            assertTrue(text.text.toString(), text.layout.height <= text.height)
            for (line in 0 until text.lineCount) {
                assertEquals(text.text.toString(), 0, text.layout.getEllipsisCount(line))
            }
        }
    }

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

    @Test fun cachedWeeklyResetClearsLowQuotaColorOnReapply() {
        val weekly = Window("每周", percentLeft = 20.0, resetsAt = now)
        val low = data.copy(window = weekly)
        val reset = low.copy(window = weekly.copy(percentLeft = 100.0, resetsAt = now + 7 * 86_400_000L),
            quotaError = true, observedAt = now)
        for (wide in listOf(false, true)) {
            val width = if (wide) 344 else 160
            val slot = WidgetSlot(0, wide)
            val card = hosted(Widgets.views(context, slot, low, now - 1), width, 160)
            assertEquals(context.getColor(R.color.widget_alert), card.textColor(R.id.widget_value))

            Widgets.views(context, slot, reset, now).reapply(context, card)
            (card.parent as FrameLayout).resize(width, 160)
            if (!wide) card.capture("widget-weekly-reset")
            assertEquals("每周剩余", card.label(R.id.widget_window))
            assertEquals("100%", card.label(R.id.widget_value))
            assertEquals(1000, card.findViewById<ProgressBar>(R.id.widget_meter).progress)
            assertEquals("缓存 ${now.clock(now)}", card.label(R.id.widget_meta))
            assertEquals(context.getColor(R.color.widget_accent), card.textColor(R.id.widget_value))
        }
    }

    @Test @Config(qualifiers = "zh-rCN-w1280dp-h800dp-land-night-xhdpi")
    fun cachedQuotaWindowsUseTheirOwnRemainingPercent() {
        val cached = data.copy(tokens = null, quotaError = true, hubError = true,
            window = Window("5 小时", 20.0), secondary = Window("每周", 100.0))
        val expanded = hosted(Widgets.content(context, true, cached, now, expanded = true), 600, 285)
        assertEquals(context.getColor(R.color.widget_alert), expanded.textColor(R.id.widget_value))
        assertEquals(context.getColor(R.color.widget_accent), expanded.textColor(R.id.widget_secondary_value))
        assertTrue(expanded.label(R.id.widget_secondary_meta).startsWith("缓存"))

        val compact = draw(false, 160, 160, cached)
        assertEquals("100%", compact.label(R.id.widget_total))
        assertEquals(context.getColor(R.color.widget_text), compact.textColor(R.id.widget_total))
        val swapped = cached.copy(window = cached.secondary, secondary = cached.window)
        Widgets.content(context, false, swapped, now).reapply(context, compact)
        assertEquals(context.getColor(R.color.widget_accent), compact.textColor(R.id.widget_value))
        assertEquals(context.getColor(R.color.widget_alert), compact.textColor(R.id.widget_total))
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
        Widgets.content(context, false, data.copy(window = null, hubError = true), now).reapply(context, hub)
        assertEquals(context.getColor(R.color.widget_alert), hub.textColor(R.id.widget_value))
        assertEquals(context.getColor(R.color.widget_alert), hub.textColor(R.id.widget_total))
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
        assertEquals(context.getColor(R.color.widget_muted), view.textColor(R.id.widget_value))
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
    @Test fun appearanceUsesTheSelectedProviderAndResetsOnReapply() {
        val sample = Examples.data(now).copy(appearance = Appearance(ThemeColor.DEEPSEEK, true),
            widgetPins = mapOf(7 to Pin("example/claude", "每周")))
        val cache = WidgetCache.from(sample, listOf(WidgetSlot(7, false)), now)
        assertEquals(ModelAvatar.GPT, cache.default.avatar)
        assertEquals(ModelAvatar.CLAUDE, cache[7].avatar)
        assertEquals(ThemeColor.DEEPSEEK, cache[7].theme)
        for ((w, h) in listOf(120 to 110, 250 to 100, 420 to 190)) {
            fun render(value: WidgetData) = Widgets.content(context, w > 120, value, now, w >= 420)
            val card = hosted(render(cache.default), w, h)
            val avatar = card.findViewById<android.widget.ImageView>(R.id.widget_avatar)
            assertEquals(View.VISIBLE, avatar.visibility)
            fun shown() = (avatar.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
            assertTrue(ModelAvatar.GPT.portrait(context.resources).sameAs(shown()))
            assertEquals(context.getColor(R.color.widget_deepseek), card.textColor(R.id.widget_value))
            assertEquals(context.getColor(R.color.widget_deepseek),
                card.findViewById<ProgressBar>(R.id.widget_meter).progressTintList?.defaultColor)
            val label = card.findViewById<TextView>(R.id.widget_provider)
            assertEquals(0, label.layout.getEllipsisCount(0))
            card.capture("appearance-widget-$w")
            render(cache[7].copy(theme = ThemeColor.CLAUDE)).reapply(context, card)
            assertTrue(ModelAvatar.CLAUDE.portrait(context.resources).sameAs(shown()))
            assertEquals(context.getColor(R.color.widget_alert_warm), card.textColor(R.id.widget_value))
            render(data).reapply(context, card)
            assertEquals(View.GONE, avatar.visibility)
            assertNull(shown())
            assertEquals(context.getColor(R.color.widget_accent), card.textColor(R.id.widget_value))
            assertEquals(context.getColor(R.color.widget_fill),
                card.findViewById<ProgressBar>(R.id.widget_meter).progressTintList?.defaultColor)
        }
    }

    @Test @Config(qualifiers = "zh-rCN-w392dp-h852dp-night-xxhdpi")
    fun nightWidgetShowsTheChosenAccentAndNoAvatarForUnrecognizedProviders() {
        val sample = Examples.data(now).copy(appearance = Appearance(ThemeColor.GROK, true))
        val selected = WidgetData.from(sample, now)
        val view = draw(true, 344, 160, selected, "appearance-widget-night")
        assertEquals(context.getColor(R.color.widget_grok), view.textColor(R.id.widget_cost))
        assertEquals(context.getColor(R.color.widget_grok), view.textColor(R.id.widget_value))
        assertTrue(view.findViewById<View>(R.id.widget_avatar).hasOnClickListeners())
        val custom = Account("custom", "thirdparty", "GPT", windows = listOf(Window("余额", 45.0)))
        val source = Connection(Source(Service.CUSTOM), Snapshot(now, accounts = listOf(custom)))
        assertNull(WidgetData.from(sample.copy(pin = null, connections = listOf(source)), now).avatar)
    }

    @Test fun properProviderIsolationAndMetadataForSelectedFlavor() {
        val pm = context.packageManager
        val xiaomi = BuildConfig.FLAVOR == "xiaomi"
        val app = pm.getApplicationInfo(context.packageName, PackageManager.GET_META_DATA)
        assertEquals(if (xiaomi) 6 else 0, app.metaData?.getInt("miuiWidgetVersion") ?: 0)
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
