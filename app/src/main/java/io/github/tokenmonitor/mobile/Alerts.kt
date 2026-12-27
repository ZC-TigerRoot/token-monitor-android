package io.github.tokenmonitor.mobile

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.widget.Widgets

internal object Alerts {
    const val OPEN_LEDGER = "io.github.tokenmonitor.mobile.OPEN_LEDGER"
    const val OPEN_TASKS = "io.github.tokenmonitor.mobile.OPEN_TASKS"
    const val OPEN_BUDGET = "io.github.tokenmonitor.mobile.OPEN_BUDGET"
    const val SERVICE_ID = 8100
    private const val LEDGER_ID = 8300
    private const val STATUS = "monitoring"
    private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    private var lastOptions: Pair<Boolean, Boolean>? = null
    private var lastSources: Set<String>? = null

    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)
    private val Topic.channel get() = "monitor." + name.lowercase()
    private val Topic.id get() = 8200 + ordinal

    fun available(context: Context) = (Build.VERSION.SDK_INT < 33 ||
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
        manager(context).areNotificationsEnabled()

    fun channels(context: Context) {
        manager(context).createNotificationChannels(Topic.entries.map {
            NotificationChannel(it.channel, it.title, NotificationManager.IMPORTANCE_DEFAULT)
        } + NotificationChannel(STATUS, "后台任务监控", NotificationManager.IMPORTANCE_LOW))
    }

    fun reconcile(context: Context, data: Saved) {
        val current = data.options.privacy to data.options.alerts.enabled
        val ids = data.connections.map { it.source.id }.toSet()
        if (lastOptions != current || lastSources != ids) {
            if (current.first || !current.second || ids.isEmpty() || lastSources?.any { it !in ids } == true) {
                Topic.entries.forEach { manager(context).cancel(it.id) }
                manager(context).cancel(LEDGER_ID)
            }
            lastOptions = current
            lastSources = ids
        }
    }

    private fun open(context: Context, action: String): PendingIntent =
        PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java)
            .setAction(action).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP), FLAGS)

    fun post(context: Context, events: List<Signal>) {
        if (events.isEmpty() || !available(context)) return
        channels(context)
        for ((key, batch) in events.groupBy { it.topic to it.ledger }) {
            val (topic, ledger) = key
            val route = when (topic) {
                Topic.TASK -> OPEN_TASKS
                Topic.QUOTA -> Widgets.OPEN_QUOTA
                Topic.BUDGET -> OPEN_BUDGET
                Topic.RENEWAL -> if (ledger) OPEN_LEDGER else Widgets.OPEN_QUOTA
            }
            val first = batch.first()
            val card = Notification.Builder(context, topic.channel)
                .setSmallIcon(R.drawable.ic_monitor_mark)
                .setVisibility(Notification.VISIBILITY_SECRET)
                .setContentTitle(if (batch.size == 1) first.title else "${topic.title} · ${batch.size} 项")
                .setContentText(if (batch.size == 1) first.body else first.title)
                .setContentIntent(open(context, route))
                .setAutoCancel(true)
            if (batch.size > 1) {
                val lines = Notification.InboxStyle()
                batch.take(6).forEach { lines.addLine("${it.title} · ${it.body}") }
                card.setStyle(lines)
            } else card.setStyle(Notification.BigTextStyle().bigText(first.body))
            manager(context).notify(if (ledger) LEDGER_ID else topic.id, card.build())
        }
    }

    fun monitoring(context: Context, until: Long): Notification {
        channels(context)
        val stop = PendingIntent.getService(context, 0,
            Intent(context, TaskWatchService::class.java).setAction(TaskWatchService.STOP), FLAGS)
        return Notification.Builder(context, STATUS)
            .setSmallIcon(R.drawable.ic_monitor_mark).setContentTitle("正在监控电脑任务")
            .setContentText("私有 Hub · ${until.clock()} 停止")
            .setContentIntent(open(context, Widgets.OPEN_USAGE))
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .addAction(Notification.Action.Builder(null, "停止监控", stop).build())
            .setOngoing(true).setOnlyAlertOnce(true).build()
    }
}
