package io.github.tokenmonitor.mobile.updates

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import androidx.core.content.edit
import androidx.work.*
import io.github.tokenmonitor.mobile.BuildConfig
import io.github.tokenmonitor.mobile.MonitorApplication
import io.github.tokenmonitor.mobile.network.Problem
import io.github.tokenmonitor.mobile.network.explain
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

internal enum class UpdateStep { IDLE, CHECKING, DOWNLOADING, VERIFYING }

internal data class UpdateState(
    val automatic: Boolean,
    val autoDownload: Boolean,
    val checkedAt: Long,
    val release: Release?,
    val ready: Boolean,
    val postponed: Boolean = false,
    val step: UpdateStep = UpdateStep.IDLE,
    val progress: Int? = null,
    val error: String = "",
)

/** Shared by the foreground and WorkManager. Never reads account data or starts an activity. */
internal class AppUpdates(
    private val context: Context,
    private val github: GitHubReleases = GitHubReleases(),
    val canInstall: Boolean = !BuildConfig.DEBUG,
    private val unmetered: () -> Boolean = {
        context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered == false
    },
    private val verify: (Context, File, Release) -> Unit = ::verifyArchive,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val prefs = context.getSharedPreferences("github-updates", Context.MODE_PRIVATE)
    private val cache = File(context.cacheDir, "updates")
    private val verified = File(cache, "verified")
    private fun apk(release: Release) = File(verified, "${release.sha256}.apk")
    private val running = AtomicReference<Job?>()
    // User-started transfers survive dismissing the sheet and recreating the activity.
    private val actions = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val state = MutableStateFlow(restore())
    val ui = state.asStateFlow()

    private fun restore(): UpdateState {
        val version = prefs.getString("version", null).orEmpty()
        val sameBuild = prefs.getString("build", null) == "${BuildConfig.FLAVOR}-${BuildConfig.VERSION_CODE}"
        val release = if (sameBuild && isNewer(version)) runCatching {
            Release(version, prefs.getString("sha256", null).orEmpty())
        }.getOrNull() else null
        val checked = if (sameBuild) prefs.getLong("checked", 0L) else 0L
        return UpdateState(canInstall && prefs.getBoolean("automatic", true), prefs.getBoolean("download", true),
            checked, release, release != null && apk(release).isFile,
            postponed = checked > 0 && checked == prefs.getLong("postponed", 0L))
    }

    fun setAutomatic(enabled: Boolean) {
        prefs.edit { putBoolean("automatic", enabled) }
        state.update { it.copy(automatic = enabled && canInstall) }
    }

    fun setAutoDownload(enabled: Boolean) {
        prefs.edit { putBoolean("download", enabled) }
        state.update { it.copy(autoDownload = enabled) }
    }

    fun postpone() {
        prefs.edit { putLong("postponed", state.value.checkedAt) }
        state.update { it.copy(postponed = true) }
    }

    fun checkNow() { actions.launch { check(manual = true) } }
    fun downloadNow() { actions.launch { download() } }

    // Without any connections the welcome page offers a manual check and the demo stays offline.
    fun schedule(connected: Boolean) {
        if (!canInstall) return
        // Foreground checks still work when the OS has disabled background scheduling.
        val manager = try { WorkManager.getInstance(context) } catch (_: IllegalStateException) { return }
        if (!connected || !state.value.automatic) {
            manager.cancelUniqueWork(WORK)
            return
        }
        val request = PeriodicWorkRequestBuilder<UpdateWorker>(1, TimeUnit.DAYS)
            .setInitialDelay(1, TimeUnit.DAYS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        manager.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    private fun clean(keep: Release?) {
        val file = keep?.let(::apk)
        verified.listFiles()?.filter { it != file }?.forEach { it.delete() }
        File(cache, "partial.apk").delete()
    }

    private suspend fun <T> operation(block: suspend () -> T): T? = withContext(Dispatchers.IO) {
        if (!running.compareAndSet(null, coroutineContext.job)) return@withContext null
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            coroutineContext.ensureActive()
            state.update { it.copy(error = e.explain()) }
            null
        } finally {
            state.update { it.copy(step = UpdateStep.IDLE, progress = null) }
            running.set(null)
        }
    }

    private fun recent(at: Long, interval: Long) = at > 0 && now() - at in 0 until interval

    suspend fun check(manual: Boolean = false) = operation {
        if (!manual && !state.value.automatic) return@operation
        clean(state.value.release)
        val shouldCheck = manual || !recent(state.value.checkedAt, TimeUnit.DAYS.toMillis(1))
        if (shouldCheck) {
            if (!manual && recent(prefs.getLong("attempt", 0L), TimeUnit.HOURS.toMillis(1))) return@operation
            prefs.edit { putLong("attempt", now()) }
            state.update { it.copy(step = UpdateStep.CHECKING, error = "") }
            val release = github.latest()
            val checked = now()
            clean(release)
            prefs.edit {
                putString("build", "${BuildConfig.FLAVOR}-${BuildConfig.VERSION_CODE}")
                putLong("checked", checked)
                putString("version", release?.version)
                putString("sha256", release?.sha256)
            }
            state.update { it.copy(checkedAt = checked, release = release,
                ready = release != null && apk(release).isFile, postponed = false) }
        }
        val snapshot = state.value
        val release = snapshot.release ?: return@operation
        if (snapshot.ready && !apk(release).isFile) state.update { it.copy(ready = false) }
        if (!manual && !state.value.ready && snapshot.automatic && snapshot.autoDownload && unmetered() &&
            !recent(prefs.getLong("transfer", 0L), TimeUnit.HOURS.toMillis(1))) {
            prefs.edit { putLong("transfer", now()) }
            fetch(release, automatic = true)
        }
    }

    suspend fun download() = operation {
        val release = state.value.release ?: return@operation
        if (canInstall && !state.value.ready) fetch(release, automatic = false)
    }

    fun cancel() { running.get()?.cancel() }

    private suspend fun fetch(release: Release, automatic: Boolean) {
        state.update { it.copy(step = UpdateStep.DOWNLOADING, progress = null, error = "", ready = false) }
        if (!verified.isDirectory && !verified.mkdirs()) throw Problem("无法保存安装包，请检查剩余存储空间")
        val partial = File(cache, "partial.apk")
        try {
            github.download(release, partial) { progress ->
                if (automatic && (!state.value.automatic || !state.value.autoDownload || !unmetered())) {
                    throw Problem("自动下载已暂停，可手动下载")
                }
                if (progress != state.value.progress) state.update { it.copy(progress = progress) }
            }
            validate(partial, release)
            currentCoroutineContext().ensureActive()
            if (!partial.renameTo(apk(release))) throw Problem("无法保存安装包，请检查剩余存储空间")
            state.update { it.copy(ready = true) }
        } finally {
            partial.delete()
        }
    }

    private fun validate(file: File, release: Release) {
        state.update { it.copy(step = UpdateStep.VERIFYING, error = "") }
        verifyChecksum(file, release)
        verify(context, file, release)
    }

    // Recheck the private cache after returning from Android's install-source settings.
    suspend fun prepareInstall(release: Release): Intent? = operation {
        if (!canInstall || release != state.value.release || !state.value.ready) return@operation null
        val file = apk(release)
        try {
            validate(file, release)
        } catch (e: Exception) {
            file.delete()
            state.update { it.copy(ready = false) }
            throw e
        }
        installerIntent(context, file)
    }

    private companion object {
        const val WORK = "monitor.github.updates"
    }
}

class UpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        (applicationContext as MonitorApplication).updates.check()
        return Result.success()
    }
}
