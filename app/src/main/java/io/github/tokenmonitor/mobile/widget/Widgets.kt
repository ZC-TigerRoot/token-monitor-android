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

    fun views(context: Context, slot: WidgetSlot, data: WidgetData, now: Long): RemoteViews {
        val wide = slot.wide
        fun open(action: String) = open(context, slot, action)
        return content(context, wide, data, now).apply {
            val usageOnly = !wide && data.usageOnly
            setOnClickPendingIntent(android.R.id.background, open(if (wide || usageOnly) OPEN_USAGE else OPEN_QUOTA))
            setOnClickPendingIntent(R.id.quota_part, open(if (usageOnly) OPEN_USAGE else OPEN_QUOTA))
            setOnClickPendingIntent(R.id.widget_provider, open(if (data.hasSources) SETUP else OPEN_USAGE))
            setContentDescription(R.id.widget_provider, "${data.title(wide, now)}，设置此小组件")
            setOnClickPendingIntent(R.id.widget_refresh, refreshIntent(context, slot, data.hasSources))
            setOnClickPendingIntent(R.id.usage_part, open(if (wide || data.tokens != null) OPEN_USAGE else OPEN_QUOTA))
        }
    }

    private fun WidgetData.title(wide: Boolean, now: Long) =
        if (!wide && usageOnly) usageTitle(now) else provider.ifBlank { "剩余额度" }

    // The in-app preview uses the same layout and data without any launcher actions.
    fun content(context: Context, wide: Boolean, data: WidgetData, now: Long): RemoteViews {
        val layout = if (wide) R.layout.widget_usage else R.layout.widget_quota
        return RemoteViews(context.packageName, layout).apply {
            val window = data.window
            val usageOnly = !wide && data.usageOnly
            setTextViewText(R.id.widget_provider, data.title(wide, now))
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
                setTextViewText(R.id.widget_usage_title, data.usageTitle(now))
                setTextViewText(R.id.widget_total, data.tokens?.let(::compact) ?: "—")
                setTextViewText(R.id.widget_cost, if (data.tokens == null) "连接 Hub" else "估算 ${data.cost}")
                setTextViewText(R.id.widget_sync, data.syncTime(now))
                val usage = data.contextPercent?.takeIf { !data.hubError && data.hubAt?.localDate() == now.localDate() }
                setViewVisibility(R.id.widget_context, if (usage == null) View.GONE else View.VISIBLE)
                setTextViewText(R.id.widget_context, usage?.let { "上次上下文 ${percent(it)}" })
            } else {
                val lines = data.compactLines(now)
                setViewVisibility(R.id.usage_part, if (lines.isEmpty()) View.GONE else View.VISIBLE)
                setViewVisibility(R.id.widget_second, if (lines.size > 1) View.VISIBLE else View.GONE)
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
