package io.github.tokenmonitor.mobile.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import io.github.tokenmonitor.mobile.MainActivity
import io.github.tokenmonitor.mobile.MonitorApplication
import io.github.tokenmonitor.mobile.R
import io.github.tokenmonitor.mobile.data.SealedFile
import io.github.tokenmonitor.mobile.model.*
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

class UsageWidget : BaseWidget()
class QuotaWidget : BaseWidget()

internal class WidgetProvider(val receiver: Class<out BaseWidget>, val wide: Boolean, val xiaomi: Boolean = false) {
    val pending = AtomicBoolean()

    fun component(context: Context) = ComponentName(context, receiver)

    fun slots(context: Context, manager: AppWidgetManager) =
        manager.getAppWidgetIds(component(context)).map { WidgetSlot(it, wide, xiaomi) }

    fun handles(action: String?) = when (action) {
        AppWidgetManager.ACTION_APPWIDGET_UPDATE, AppWidgetManager.ACTION_APPWIDGET_OPTIONS_CHANGED,
        AppWidgetManager.ACTION_APPWIDGET_RESTORED -> true
        "miui.appwidget.action.APPWIDGET_UPDATE" -> xiaomi
        else -> false
    }
}

abstract class BaseWidget : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        // Neither the component nor instance IDs in a vendor broadcast are trusted.
        val provider = Widgets.providers.firstOrNull { it.receiver == javaClass } ?: return
        if (!provider.handles(intent.action) || !provider.pending.compareAndSet(false, true)) return
        val result = goAsync()
        executor.execute {
            try {
                provider.pending.set(false)
                Widgets.redraw(context.applicationContext, provider)
            } catch (_: RuntimeException) {
                // The launcher may disappear while updating. The next refresh repaints it.
            } finally {
                result.finish()
            }
        }
    }
    private companion object {
        val executor = Executors.newSingleThreadExecutor()
    }
}

class RefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Widgets.REFRESH) MonitorApplication.refreshOnce(context)
    }
}

internal data class WidgetSlot(val id: Int, val wide: Boolean, val xiaomi: Boolean = false) {
    val label get() = (if (xiaomi) "小米 " else "原生 ") + (if (wide) "4×2" else "2×2") + " #$id"
}

internal data class Launch(val serial: Int = 0, val action: String = "", val widgetId: Int = 0)

internal object Widgets {
    const val SETUP = "io.github.tokenmonitor.mobile.SETUP_WIDGET"
    const val OPEN_QUOTA = "io.github.tokenmonitor.mobile.OPEN_QUOTA"
    const val OPEN_USAGE = "io.github.tokenmonitor.mobile.OPEN_USAGE"
    const val REFRESH = "io.github.tokenmonitor.mobile.REFRESH"
    private const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    private val expandedSize = SizeF(420f, 190f)

    private fun storage(context: Context) = SealedFile(context, "widget", WidgetCache.serializer())
    val providers = listOf(
        WidgetProvider(QuotaWidget::class.java, wide = false),
        WidgetProvider(UsageWidget::class.java, wide = true),
    ) + extraProviders

    // Always offer the native provider, including on launchers that filter vendor entries.
    private fun pinTarget(context: Context, wide: Boolean) =
        providers.single { !it.xiaomi && it.wide == wide }.component(context)

    fun installed(context: Context): List<WidgetSlot> {
        val manager = AppWidgetManager.getInstance(context) ?: return emptyList()
        return providers.flatMap { it.slots(context, manager) }
    }

    fun pin(context: Context, wide: Boolean): Boolean = runCatching {
        val manager = AppWidgetManager.getInstance(context)
        manager.isRequestPinAppWidgetSupported &&
            manager.requestPinAppWidget(pinTarget(context, wide), Bundle(), null)
    }.getOrDefault(false)

    @Synchronized
    fun publish(context: Context, saved: Saved) {
        val file = storage(context)
        val slots = installed(context)
        val cache = WidgetCache.from(saved, slots, System.currentTimeMillis())
        if (cache.default.hasSources) file.write(cache) else file.delete()
        update(context, cache, slots)
    }

    @Synchronized
    fun redraw(context: Context, provider: WidgetProvider) {
        val manager = AppWidgetManager.getInstance(context) ?: return
        val slots = provider.slots(context, manager)
        if (slots.isEmpty()) return
        val cache = runCatching { storage(context).read() }.getOrNull() ?: WidgetCache()
        update(context, cache, slots)
    }

    private fun update(context: Context, cache: WidgetCache, slots: List<WidgetSlot>) {
        val manager = AppWidgetManager.getInstance(context) ?: return
        val now = System.currentTimeMillis()
        for (slot in slots) {
            manager.updateAppWidget(slot.id, views(context, slot, cache[slot.id], now))
        }
    }

    private fun open(context: Context, slot: WidgetSlot, action: String) =
        PendingIntent.getActivity(context, slot.id,
            Intent(context, MainActivity::class.java).setAction(action)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, slot.id)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP), FLAGS)

    fun refreshIntent(context: Context, slot: WidgetSlot, hasSources: Boolean): PendingIntent = when {
        !hasSources -> open(context, slot, OPEN_USAGE)
        slot.xiaomi -> open(context, slot, REFRESH)
        else -> PendingIntent.getBroadcast(context, 1,
            Intent(context, RefreshReceiver::class.java).setAction(REFRESH), FLAGS)
    }

    fun fitsExpanded(widthDp: Float, heightDp: Float) =
        widthDp >= expandedSize.width && heightDp >= expandedSize.height

    // Older hosts report the bounds across rotations, not two independent maximums.
    internal fun legacyUsage(options: Bundle, render: (Boolean) -> RemoteViews): RemoteViews {
        val minWidth = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
        val minHeight = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
        val maxWidth = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, minWidth)
        val maxHeight = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, minHeight)
        val portrait = fitsExpanded(minWidth.toFloat(), maxHeight.toFloat())
        val landscape = fitsExpanded(maxWidth.toFloat(), minHeight.toFloat())
        return if (portrait == landscape) render(portrait) else RemoteViews(render(landscape), render(portrait))
    }

    fun views(context: Context, slot: WidgetSlot, data: WidgetData, now: Long): RemoteViews {
        val wide = slot.wide
        fun open(action: String) = open(context, slot, action)
        fun render(expanded: Boolean) = content(context, wide, data, now, expanded).apply {
            val usageOnly = !wide && data.usageOnly
            setOnClickPendingIntent(android.R.id.background, open(if (wide || usageOnly) OPEN_USAGE else OPEN_QUOTA))
            setOnClickPendingIntent(R.id.quota_part, open(if (usageOnly) OPEN_USAGE else OPEN_QUOTA))
            val setup = open(if (data.hasSources) SETUP else OPEN_USAGE)
            setOnClickPendingIntent(R.id.widget_provider, setup)
            setOnClickPendingIntent(R.id.widget_avatar, setup)
            setContentDescription(R.id.widget_provider, "${data.title(wide, now)}，设置此小组件")
            setOnClickPendingIntent(R.id.widget_refresh, refreshIntent(context, slot, data.hasSources))
            setOnClickPendingIntent(R.id.usage_part, open(if (wide || data.tokens != null) OPEN_USAGE else OPEN_QUOTA))
        }
        if (!wide) return render(false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // The host chooses again on resize, even if the launcher never sends updated options.
            return RemoteViews(mapOf(SizeF(250f, 100f) to render(false), expandedSize to render(true)))
        }
        val options = AppWidgetManager.getInstance(context)?.getAppWidgetOptions(slot.id) ?: Bundle.EMPTY
        return legacyUsage(options, ::render)
    }

    private fun WidgetData.title(wide: Boolean, now: Long) =
        if (!wide && usageOnly) usageTitle(now) else provider.ifBlank { "剩余额度" }

    private val ThemeColor.accent get() = when (this) {
        ThemeColor.GPT -> R.color.widget_accent
        ThemeColor.CLAUDE -> R.color.widget_claude
        ThemeColor.DEEPSEEK -> R.color.widget_deepseek
        ThemeColor.GROK -> R.color.widget_grok
    }

    private val ThemeColor.alert get() = when (this) {
        ThemeColor.CLAUDE, ThemeColor.GROK -> R.color.widget_alert_warm
        else -> R.color.widget_alert
    }

    private fun RemoteViews.color(context: Context, viewId: Int, resource: Int, method: String = "setTextColor") {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setColor(viewId, method, resource)
        else setInt(viewId, method, context.getColor(resource))
    }

    // The in-app preview uses the same layout and data without any launcher actions.
    fun content(context: Context, wide: Boolean, data: WidgetData, now: Long, expanded: Boolean = false): RemoteViews {
        val layout = when {
            !wide -> R.layout.widget_quota
            expanded -> R.layout.widget_usage_expanded
            else -> R.layout.widget_usage
        }
        return RemoteViews(context.packageName, layout).apply {
            val window = data.window
            val usageOnly = !wide && data.usageOnly
            val theme = data.theme
            color(context, R.id.widget_refresh, theme.accent, "setColorFilter")
            setViewVisibility(R.id.widget_avatar, if (data.avatar == null) View.GONE else View.VISIBLE)
            setImageViewBitmap(R.id.widget_avatar, data.avatar?.portrait(context.resources))
            setTextViewText(R.id.widget_provider, data.title(wide, now))
            val expired = window?.elapsed(now) == true
            setTextViewText(R.id.widget_value, when {
                usageOnly -> compact(requireNotNull(data.tokens))
                expired -> "—"
                else -> window?.headline(true) ?: "—"
            })
            val headlineColor = if (usageOnly && data.hubError) theme.alert else theme.accent
            bindMeter(context, R.id.widget_value, R.id.widget_meter, window, now, theme, data.low, headlineColor)
            val label = when {
                usageOnly -> "估算 ${data.cost}"
                data.missingPin -> "额度不可用"
                window == null -> if (data.hasSources) "暂无额度" else "尚未连接"
                else -> window.caption()
            }
            setTextViewText(R.id.widget_window, label)
            setTextViewText(R.id.widget_meta, if (usageOnly) data.syncTime(now) else data.quotaMeta(now))
            if (wide) {
                color(context, R.id.widget_cost, theme.accent)
                setTextViewText(R.id.widget_usage_title, data.usageTitle(now))
                setTextViewText(R.id.widget_total, data.tokens?.let(::compact) ?: "—")
                setTextViewText(R.id.widget_cost, if (data.tokens == null) "连接 Hub" else "估算 ${data.cost}")
                setTextViewText(R.id.widget_sync, data.syncTime(now, expanded))
                val usage = data.contextPercent?.takeIf { !data.hubError && data.hubAt?.localDate() == now.localDate() }
                setViewVisibility(R.id.widget_context, if (usage == null) View.GONE else View.VISIBLE)
                setTextViewText(R.id.widget_context, usage?.let { "上次上下文 ${percent(it)}" })
                if (expanded) bindDetails(context, data, now)
            } else {
                val lines = data.compactLines(now)
                setViewVisibility(R.id.usage_part, if (lines.isEmpty()) View.GONE else View.VISIBLE)
                setViewVisibility(R.id.widget_second, if (lines.size > 1) View.VISIBLE else View.GONE)
                setTextViewText(R.id.widget_usage_title, lines.firstOrNull()?.first.orEmpty())
                setTextViewText(R.id.widget_total, lines.firstOrNull()?.second.orEmpty())
                setTextViewText(R.id.widget_lifetime_title, lines.getOrNull(1)?.first.orEmpty())
                setTextViewText(R.id.widget_lifetime, lines.getOrNull(1)?.second.orEmpty())
                val tone = when {
                    data.tokens == null -> theme.quotaColor(data.secondary, now, R.color.widget_text, data.secondaryLow)
                    data.hubError -> theme.alert
                    else -> R.color.widget_text
                }
                color(context, R.id.widget_total, tone)
                color(context, R.id.widget_lifetime, tone)
            }
        }
    }

    // The cache timestamp indicates freshness. Only the window's own balance triggers a low-quota alert.
    private fun ThemeColor.quotaColor(window: Window?, now: Long, normal: Int, low: Boolean?) = when {
        window?.elapsed(now) == true -> R.color.widget_muted
        low ?: ((window?.percentLeft ?: 100.0) <= 20.0) -> alert
        else -> normal
    }

    private fun RemoteViews.bindMeter(context: Context, valueId: Int, meterId: Int, window: Window?,
                                      now: Long, theme: ThemeColor, low: Boolean?, normal: Int = theme.accent) {
        color(context, valueId, theme.quotaColor(window, now, normal, low))
        val ratio = window?.meterValue?.takeIf { window.meter && !window.elapsed(now) }
        setViewVisibility(meterId, if (ratio != null) View.VISIBLE else View.GONE)
        if (ratio != null) {
            setProgressBar(meterId, 1000, (ratio * 10).roundToInt(), false)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setColorStateList(meterId, "setProgressTintList",
                    if (theme == ThemeColor.GPT) R.color.widget_fill else theme.accent)
            }
        }
    }

    private fun RemoteViews.bindDetails(context: Context, data: WidgetData, now: Long) {
        fun show(id: Int, visible: Boolean) = setViewVisibility(id, if (visible) View.VISIBLE else View.GONE)
        // Keep the two token amounts on the same baseline when only one period has a price.
        val hasCosts = (data.monthTokens != null && data.monthCost != null) ||
            (data.allTimeTokens != null && data.allTimeCost != null)
        fun period(group: Int, valueId: Int, costId: Int, tokens: Long?, cost: String?) {
            show(group, tokens != null)
            setTextViewText(valueId, tokens?.let(::compact))
            setViewVisibility(costId, when {
                !hasCosts -> View.GONE
                cost == null -> View.INVISIBLE
                else -> View.VISIBLE
            })
            setTextViewText(costId, cost?.let { "估算 $it" })
        }
        show(R.id.widget_periods, data.monthTokens != null || data.allTimeTokens != null)
        setTextViewText(R.id.widget_month_title, data.monthTitle(now))
        period(R.id.widget_month_group, R.id.widget_month, R.id.widget_month_cost, data.monthTokens, data.monthCost)
        period(R.id.widget_lifetime_group, R.id.widget_lifetime, R.id.widget_lifetime_cost, data.allTimeTokens, data.allTimeCost)

        val other = data.secondary?.takeIf { data.window != null && !it.elapsed(now) }
        show(R.id.widget_secondary, other != null)
        // With one timed window, show the quota reading's own age separately from the Hub sync.
        val updated = data.observedAt?.takeIf {
            other == null && !data.quotaError && (data.window?.resetsAt ?: 0) > now
        }
        show(R.id.widget_quota_updated, updated != null)
        setTextViewText(R.id.widget_quota_updated, updated?.let { "额度更新 ${it.clock(now, true)}" })
        if (other != null) {
            setTextViewText(R.id.widget_secondary_window, other.caption())
            setTextViewText(R.id.widget_secondary_value, other.headline(true))
            setTextViewText(R.id.widget_secondary_meta, data.quotaMeta(now, other))
            bindMeter(context, R.id.widget_secondary_value, R.id.widget_secondary_meter, other, now, data.theme, data.secondaryLow)
        }
    }
}
