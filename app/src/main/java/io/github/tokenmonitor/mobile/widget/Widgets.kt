package io.github.tokenmonitor.mobile.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import io.github.tokenmonitor.mobile.BuildConfig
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

abstract class BaseWidget : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        // Never trust widget IDs in external broadcasts. Re-render only our registered widgets.
        when (intent.action) {
            AppWidgetManager.ACTION_APPWIDGET_UPDATE, AppWidgetManager.ACTION_APPWIDGET_OPTIONS_CHANGED,
            AppWidgetManager.ACTION_APPWIDGET_RESTORED, "miui.appwidget.action.APPWIDGET_UPDATE" -> {
                if (!pending.compareAndSet(false, true)) return
                val result = goAsync()
                executor.execute {
                    // A launcher can be replaced or have its last widget removed during this broadcast.
                    try {
                        pending.set(false)
                        Widgets.redraw(context.applicationContext)
                    } catch (_: RuntimeException) {
                        // The next refresh will render the same local summary again.
                    } finally {
                        result.finish()
                    }
                }
            }
            else -> Unit
        }
    }
    private companion object {
        val executor = Executors.newSingleThreadExecutor()
        val pending = AtomicBoolean()
    }
}

class RefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Widgets.REFRESH) MonitorApplication.refreshOnce(context)
    }
}

internal data class WidgetSlot(val id: Int, val wide: Boolean) {
    val label get() = (if (wide) "4×2" else "2×2") + " #$id"
}

internal data class Launch(val serial: Int = 0, val action: String = "", val widgetId: Int = 0)

internal object Widgets {
    const val SETUP = "io.github.tokenmonitor.mobile.SETUP_WIDGET"
    const val OPEN_QUOTA = "io.github.tokenmonitor.mobile.OPEN_QUOTA"
    const val OPEN_USAGE = "io.github.tokenmonitor.mobile.OPEN_USAGE"
    const val REFRESH = "io.github.tokenmonitor.mobile.REFRESH"
    private const val FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

    private fun storage(context: Context) = SealedFile(context, "widget", WidgetCache.serializer())
    private fun component(context: Context, wide: Boolean) =
        ComponentName(context, if (wide) UsageWidget::class.java else QuotaWidget::class.java)

    fun installed(context: Context): List<WidgetSlot> {
        val manager = AppWidgetManager.getInstance(context) ?: return emptyList()
        return listOf(false, true).flatMap { wide ->
            manager.getAppWidgetIds(component(context, wide)).map { WidgetSlot(it, wide) }
        }
    }

    fun pin(context: Context, wide: Boolean): Boolean = runCatching {
        val manager = AppWidgetManager.getInstance(context)
        manager.isRequestPinAppWidgetSupported &&
            manager.requestPinAppWidget(component(context, wide), Bundle(), null)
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
    fun redraw(context: Context) {
        val cache = runCatching { storage(context).read() }.getOrNull() ?: WidgetCache()
        update(context, cache, installed(context))
    }

    private fun update(context: Context, cache: WidgetCache, slots: List<WidgetSlot>) {
        val manager = AppWidgetManager.getInstance(context) ?: return
        val now = System.currentTimeMillis()
        for (slot in slots) {
            manager.updateAppWidget(slot.id, views(context, slot.wide, cache[slot.id], now, slot.id))
        }
    }

    fun views(context: Context, wide: Boolean, data: WidgetData, now: Long, widgetId: Int = 0): RemoteViews {
        fun open(action: String) = PendingIntent.getActivity(context, widgetId,
            Intent(context, MainActivity::class.java).setAction(action)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP), FLAGS)
        val refresh = when {
            !data.hasSources -> open(OPEN_USAGE)
            BuildConfig.FLAVOR == "xiaomi" -> open(REFRESH)
            else -> PendingIntent.getBroadcast(context, 1,
                Intent(context, RefreshReceiver::class.java).setAction(REFRESH), FLAGS)
        }
        val layout = if (wide) R.layout.widget_usage else R.layout.widget_quota
        return RemoteViews(context.packageName, layout).apply {
            val window = data.window
            val usageOnly = !wide && data.usageOnly
            setOnClickPendingIntent(android.R.id.background, open(if (wide || usageOnly) OPEN_USAGE else OPEN_QUOTA))
            setOnClickPendingIntent(R.id.quota_part, open(if (usageOnly) OPEN_USAGE else OPEN_QUOTA))
            setOnClickPendingIntent(R.id.widget_provider, open(if (data.hasSources) SETUP else OPEN_USAGE))
            val title = if (usageOnly) data.usageTitle(now) else data.provider.ifBlank { "剩余额度" }
            setContentDescription(R.id.widget_provider, "$title，设置此小组件")
            setOnClickPendingIntent(R.id.widget_refresh, refresh)
            setTextViewText(R.id.widget_provider, title)
            val expired = window?.elapsed(now) == true
            setTextViewText(R.id.widget_value, when {
                usageOnly -> compact(requireNotNull(data.tokens))
                expired -> "—"
                else -> window?.headline(true) ?: "—"
            })
            val low = (window?.percentLeft ?: 100.0) <= 20.0
            val color = when {
                expired -> R.color.widget_muted
                low || data.quotaError || (usageOnly && data.hubError) -> R.color.widget_alert
                else -> R.color.widget_accent
            }
            setTextColor(R.id.widget_value, context.getColor(color))
            val label = when {
                usageOnly -> "估算 ${data.cost}"
                data.missingPin -> "额度不可用"
                window == null -> if (data.hasSources) "暂无额度" else "尚未连接"
                else -> window.caption()
            }
            setTextViewText(R.id.widget_window, label)
            setTextViewText(R.id.widget_meta, if (usageOnly) data.syncTime(now) else data.quotaMeta(now))
            val ratio = window?.meterValue?.takeIf { window.meter && !expired }
            setViewVisibility(R.id.widget_meter, if (ratio != null) View.VISIBLE else View.GONE)
            if (ratio != null) setProgressBar(R.id.widget_meter, 1000, (ratio * 10).roundToInt(), false)
            if (wide) {
                setOnClickPendingIntent(R.id.usage_part, open(OPEN_USAGE))
                setTextViewText(R.id.widget_usage_title, data.usageTitle(now))
                setTextViewText(R.id.widget_total, data.tokens?.let(::compact) ?: "—")
                setTextViewText(R.id.widget_cost, if (data.tokens == null) "连接 Hub" else "估算 ${data.cost}")
                setTextViewText(R.id.widget_sync, data.syncTime(now))
            } else {
                val lines = data.compactLines(now)
                setViewVisibility(R.id.usage_part, if (lines.isEmpty()) View.GONE else View.VISIBLE)
                setViewVisibility(R.id.widget_second, if (lines.size > 1) View.VISIBLE else View.GONE)
                setOnClickPendingIntent(R.id.usage_part, open(if (data.tokens == null) OPEN_QUOTA else OPEN_USAGE))
                setTextViewText(R.id.widget_usage_title, lines.firstOrNull()?.first.orEmpty())
                setTextViewText(R.id.widget_total, lines.firstOrNull()?.second.orEmpty())
                setTextViewText(R.id.widget_lifetime_title, lines.getOrNull(1)?.first.orEmpty())
                setTextViewText(R.id.widget_lifetime, lines.getOrNull(1)?.second.orEmpty())
                val tone = if (data.hubError || data.tokens == null && data.quotaError) R.color.widget_alert else R.color.widget_text
                setTextColor(R.id.widget_total, context.getColor(tone))
                setTextColor(R.id.widget_lifetime, context.getColor(tone))
            }
        }
    }
}
