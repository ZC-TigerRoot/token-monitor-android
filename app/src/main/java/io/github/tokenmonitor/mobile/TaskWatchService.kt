package io.github.tokenmonitor.mobile

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import io.github.tokenmonitor.mobile.model.HUB_PUSH
import io.github.tokenmonitor.mobile.model.Saved
import io.github.tokenmonitor.mobile.model.hubCadence
import io.github.tokenmonitor.mobile.model.server
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** A user-started, time-limited data sync. No boot receiver, wake lock or automatic restart. */
class TaskWatchService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val repo get() = (application as MonitorApplication).repository

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action != START) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (end.value != 0L) return START_NOT_STICKY
        val duration = intent.getIntExtra("minutes", 60).coerceIn(15, 180) * 60_000L
        val until = System.currentTimeMillis() + duration
        try {
            startForeground(Alerts.SERVICE_ID, Alerts.monitoring(this, until))
        } catch (_: RuntimeException) {
            stopSelf()
            return START_NOT_STICKY
        }
        end.value = until
        scope.launch {
            try {
                repo.load()
                val initial = repo.ui.value
                val id = initial.saved.server?.source?.id ?: return@launch
                if (!allowed(initial.saved)) return@launch
                withTimeoutOrNull(duration) {
                    val stream = launch { repo.watchHub() }
                    val poll = launch poll@{
                        while (isActive) {
                            if (!Alerts.available(this@TaskWatchService)) {
                                stopSelf()
                                return@poll
                            }
                            try { repo.refresh(id, foregroundAt = System.currentTimeMillis()) }
                            catch (e: CancellationException) { throw e }
                            catch (_: Exception) { /* Status is visible in the application. */ }
                            delay(5_000)
                        }
                    }
                    repo.ui.first { !allowed(it.saved) || it.hubGeneration != initial.hubGeneration }
                    stream.cancel()
                    poll.cancel()
                }
            } finally {
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) { stopSelf() }

    override fun onDestroy() {
        scope.cancel()
        end.value = 0L
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        private const val START = "monitor.start"
        internal const val STOP = "monitor.stop"
        private val end = MutableStateFlow(0L)
        internal val until = end.asStateFlow()
        internal fun allowed(saved: Saved) = saved.server?.source?.publicStats == false &&
            saved.hubCadence == HUB_PUSH && saved.options.alerts.taskAlerts

        internal fun start(context: Context, minutes: Int) {
            context.startForegroundService(Intent(context, TaskWatchService::class.java)
                .setAction(START).putExtra("minutes", minutes))
        }

        internal fun stop(context: Context) {
            val service = Intent(context, TaskWatchService::class.java)
            context.stopService(service)
        }
    }
}
