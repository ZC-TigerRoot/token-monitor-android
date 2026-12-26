package io.github.tokenmonitor.mobile

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.lifecycleScope
import io.github.tokenmonitor.mobile.ui.MonitorApp
import io.github.tokenmonitor.mobile.ui.MonitorTheme
import io.github.tokenmonitor.mobile.widget.Launch
import io.github.tokenmonitor.mobile.widget.Widgets
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val repo get() = (application as MonitorApplication).repository
    private val route = mutableStateOf(Launch())
    private var forceRefresh = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) setRoute(intent)
        setContent { MonitorTheme { MonitorApp(repo, route.value) } }
    }

    private fun setRoute(intent: Intent) {
        val id = if (intent.action == Widgets.SETUP) intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0) else 0
        route.value = Launch(route.value.serial + 1, intent.action.orEmpty(), id)
        forceRefresh = intent.action == Widgets.REFRESH
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        setRoute(intent)
        if (forceRefresh) trigger()
    }

    override fun onStart() {
        super.onStart()
        trigger()
    }

    private fun trigger() {
        val olderThan = if (forceRefresh) null else System.currentTimeMillis() - 5 * 60_000L
        forceRefresh = false
        lifecycleScope.launch {
            try {
                repo.refresh(onlyIfOlderThan = olderThan)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The repository exposes locked-storage state, source errors and last good snapshots.
            }
        }
    }
}
