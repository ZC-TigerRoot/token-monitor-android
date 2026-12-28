package io.github.tokenmonitor.mobile

import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.view.View
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.tokenmonitor.mobile.data.*
import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.network.Fetcher
import io.github.tokenmonitor.mobile.network.Gateway
import io.github.tokenmonitor.mobile.network.Problem
import io.github.tokenmonitor.mobile.network.hubKey
import io.github.tokenmonitor.mobile.ui.shareImage
import io.github.tokenmonitor.mobile.widget.WidgetData
import io.github.tokenmonitor.mobile.widget.WidgetSlot
import io.github.tokenmonitor.mobile.widget.Widgets
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class InDeviceTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context: Context get() = instrumentation.targetContext

    private class TestVault(context: Context, name: String) : Storage {
        private val file = SealedFile(context, name, Saved.serializer())
        override fun read() = file.read() ?: Saved()
        override fun write(value: Saved) = file.write(value)
        override fun clear() = file.delete()
    }

    @Test fun cookieReplacementAndOfflineRemovalSurviveEncryptedReload() = runBlocking<Unit> {
        val filename = "test-cookie-${UUID.randomUUID()}"
        val store = TestVault(context, filename)
        val source = Source(Service.CODINGPASS, name = "个人", secret = "session=old")
        val pin = Pin(source.id, "每周")
        val fake = Fetcher { selected, _ ->
            if (selected.secret == "session=expired") throw Problem("登录失效", 401)
            Snapshot(System.currentTimeMillis(), accounts = listOf(
                Account(selected.id, "codingpass", "CodingPass", windows = listOf(Window("每周", 75.0)),
                    profileKey = hubKey("codingpass", "test-user"))
            ))
        }
        try {
            val original = Repository(store, fake)
            original.connect(source)
            original.pin(pin)
            val editor = Repository(TestVault(context, filename), fake)
            editor.load()
            val draft = editor.ui.value.saved.connections.single().source
            assertEquals("", draft.secret)
            assertTrue(runCatching { editor.connect(draft.copy(secret = "session=expired")) }.exceptionOrNull() is Problem)
            assertEquals(source, store.read().connections.single().source)
            editor.connect(draft.copy(secret = "Cookie: session=new;\nother=value"))
            val saved = store.read()
            assertEquals(source.copy(secret = "session=new; other=value"), saved.connections.single().source)
            assertEquals(pin, saved.pin)
            val offline = Repository(TestVault(context, filename), Fetcher { _, _ -> error("Unexpected request") })
            offline.load()
            offline.remove(source.id)
            val removed = store.read()
            assertTrue(removed.connections.isEmpty())
            assertNull(removed.pin)
        } finally {
            store.clear()
        }
    }

    @Test fun reportIsSharedAsPngThroughAReadOnlyContentGrant() {
        val now = System.currentTimeMillis()
        val today = now.localDate()
        val report = Examples.data(now).monthlyReport(java.time.YearMonth.from(today), today, true)!!
        val intent = context.shareImage(report, ThemeColor.CLAUDE)
        assertEquals(Intent.ACTION_SEND, intent.action)
        assertEquals("image/png", intent.type)
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals(0, intent.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        val uri = requireNotNull(intent.clipData).getItemAt(0).uri
        try {
            assertEquals("content", uri.scheme)
            assertEquals(context.packageName + ".reports", uri.authority)
            val shared = context.contentResolver.openInputStream(uri).use { android.graphics.BitmapFactory.decodeStream(it) }
            assertEquals(1080, shared.width)
            shared.recycle()
        } finally {
            context.contentResolver.delete(uri, null, null)
        }
    }

    @Test fun backgroundWatchReceivesAnInputRequestAndStopsFromTheNotification() = runBlocking<Unit> {
        val app = context.applicationContext as MonitorApplication
        val repo = app.repository
        repo.load()
        val original = repo.ui.value.saved
        org.junit.Assume.assumeTrue(original.connections.isEmpty() && !repo.ui.value.locked && Alerts.available(context))
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        val gate = CountDownLatch(1)
        MockWebServer().use { api ->
            api.start(InetAddress.getByName("127.0.0.1"), 0)
            val source = Source(Service.HUB, url = "http://127.0.0.1:${api.port}", secret = "watch-fixture",
                allowPrivateHttp = true)
            api.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.path == "/api/stats/stream") {
                        gate.await(10, TimeUnit.SECONDS)
                        val now = System.currentTimeMillis()
                        val frame = """{"type":"stats","stats":{"periods":{"today":{"totalTokens":303,"sessions":{
                            "watch":{"client":"codex","title":"secret-test-title","lastUsedAt":$now,"turnEnded":false,
                            "waitingForInput":true}}}}}}""".replace("\n", "")
                        return MockResponse().setHeader("Content-Type", "text/event-stream")
                            .setBody("event: snapshot\ndata: $frame\n\n")
                    }
                    return if (request.path == "/api/stats")
                        MockResponse().setBody("""{"periods":{"today":{"totalTokens":7}}}""")
                    else MockResponse().setResponseCode(404)
                }
            }
            try {
                repo.schedule(0)
                repo.foregroundInterval(true, HUB_PUSH)
                repo.updateOptions { it.copy(alerts = AlertSettings(enabled = true)) }
                repo.connect(source)
                val activity = instrumentation.startActivitySync(
                    Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                try {
                    instrumentation.runOnMainSync { TaskWatchService.start(activity, 30) }
                    withTimeout(8000) { TaskWatchService.until.first { it > 0L } }
                } finally {
                    instrumentation.runOnMainSync { activity.finish() }
                }
                withTimeout(8000) { while (!activity.isDestroyed) delay(50) }
                gate.countDown()
                withTimeout(12000) { repo.ui.first { it.saved.visibleTasks(System.currentTimeMillis()).any { task ->
                    task.status == TaskStatus.WAITING
                } } }
                withTimeout(8000) {
                    while (manager.activeNotifications.none { it.notification.channelId == "monitor.task" }) delay(80)
                }
                val notifications = manager.activeNotifications
                val alert = notifications.first { it.notification.channelId == "monitor.task" }.notification
                assertTrue(alert.extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.contains("等待输入") == true)
                assertFalse(alert.extras.toString().contains("secret-test-title"))
                notifications.first { it.id == Alerts.SERVICE_ID }.notification.actions.single().actionIntent.send()
                withTimeout(8000) { TaskWatchService.until.first { it == 0L } }
            } finally {
                gate.countDown()
                TaskWatchService.stop(context)
                repo.remove(source.id)
                repo.updateOptions { original.options }
                repo.foregroundInterval(true, original.hubSeconds)
                repo.schedule(original.intervalMinutes)
            }
        }
    }

    @Test fun realKeyStorePrivateHttpReloadAndOfflineRecovery() {
        val filename = "test-${UUID.randomUUID()}"
        val cache = File(context.noBackupFilesDir, "$filename.bin")
        val credential = UUID.randomUUID().toString()
        val store = TestVault(context, filename)
        try {
            MockWebServer().use { api ->
                api.start(InetAddress.getByName("127.0.0.1"), 0)
                val source = Source(Service.CUSTOM, url = "http://127.0.0.1:${api.port}/balance",
                    secret = credential, allowPrivateHttp = true)
                val ok = """{"data":{"balance":"8.12"}}"""
                api.enqueue(MockResponse().setBody(ok))
                api.enqueue(MockResponse().setResponseCode(401).setBody("redacted error text"))
                api.enqueue(MockResponse().setBody("""{"data":{"balance":"7.54"}}"""))
                runBlocking {
                    val original = Repository(store, Gateway())
                    original.connect(source)
                    assertTrue(cache.isFile)
                    assertFalse(cache.readBytes().toString(Charsets.ISO_8859_1).contains(credential))
                    assertEquals("", original.ui.value.saved.connections.single().source.secret)
                    val next = Repository(TestVault(context, filename), Gateway())
                    next.load()
                    assertFalse(next.ui.value.locked)
                    assertEquals(8.12, next.ui.value.saved.readings.single().account.windows.single().remaining)
                    next.refresh()
                    assertTrue(next.ui.value.saved.readings.single().cached)
                    assertFalse(next.ui.value.saved.connections.single().error.contains("redacted error text"))
                    assertEquals(8.12, next.ui.value.saved.readings.single().account.windows.single().remaining)
                    next.refresh()
                    assertFalse(next.ui.value.saved.readings.single().cached)
                    assertEquals(7.54, next.ui.value.saved.readings.single().account.windows.single().remaining)
                    assertEquals(3, api.requestCount)
                    repeat(3) {
                        val request = api.takeRequest()
                        assertEquals("GET", request.method)
                        assertEquals("Bearer $credential", request.getHeader("Authorization"))
                    }
                    next.reset()
                    assertFalse(cache.exists())
                }
            }
        } finally {
            store.clear()
        }
    }

    @Test fun closedKeepAliveDoesNotRequireAnotherRefreshTap() {
        MockWebServer().use { api ->
            api.start(InetAddress.getByName("127.0.0.1"), 0)
            val source = Source(Service.CUSTOM, url = "http://127.0.0.1:${api.port}/balance",
                secret = UUID.randomUUID().toString(), allowPrivateHttp = true)
            // Close a keep-alive socket without warning, as a short server idle timeout would do.
            api.enqueue(MockResponse().setBody("""{"data":{"balance":"37.50"}}""")
                .setSocketPolicy(SocketPolicy.DISCONNECT_AT_END))
            api.enqueue(MockResponse().setBody("""{"data":{"balance":"35.00"}}"""))
            val gateway = Gateway()
            runBlocking {
                val first = gateway.fetch(source, null)
                val second = gateway.fetch(source, first)
                assertEquals(37.50, first.accounts.single().windows.single().remaining)
                assertEquals(35.00, second.accounts.single().windows.single().remaining)
            }
            assertEquals(2, api.requestCount)
            repeat(2) {
                val request = api.takeRequest()
                assertEquals(0, request.sequenceNumber)
                assertEquals("/balance", request.path)
                assertEquals("Bearer ${source.secret}", request.getHeader("Authorization"))
            }
        }
    }

    @Suppress("DEPRECATION")
    @Test fun systemDiscoversNativeWidgetsSeparatelyFromXiaomiWidgets() {
        val appId = context.packageName
        val prefix = "io.github.tokenmonitor.mobile.widget."
        val layouts = mutableMapOf(
            prefix + "QuotaWidget" to R.layout.widget_quota,
            prefix + "UsageWidget" to R.layout.widget_usage,
        )
        val xiaomi = if (BuildConfig.FLAVOR == "xiaomi") mapOf(
            prefix + "XiaomiQuotaWidget" to R.layout.widget_quota,
            prefix + "XiaomiUsageWidget" to R.layout.widget_usage,
        ) else emptyMap()
        layouts.putAll(xiaomi)

        fun receivers(action: String) = context.packageManager.queryBroadcastReceivers(
            Intent(action).setPackage(appId), PackageManager.GET_META_DATA
        ).associate { it.activityInfo.name to it.activityInfo }

        val providers = receivers(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
        assertEquals(layouts.keys, providers.keys)
        assertEquals(xiaomi.keys, receivers("miui.appwidget.action.APPWIDGET_UPDATE").keys)
        providers.forEach { (name, receiver) ->
            val metadata = requireNotNull(receiver.metaData) { name }
            assertTrue(name, metadata.getInt(AppWidgetManager.META_DATA_APPWIDGET_PROVIDER) != 0)
            assertEquals(name, name in xiaomi, receiver.exported)
            if (name in xiaomi) {
                assertEquals(name, "$appId:widgetProvider", receiver.processName)
                assertTrue(name, metadata.getBoolean("miuiWidget"))
                assertEquals(name, "exposure", metadata.getString("miuiWidgetRefresh"))
                assertEquals(name, 60_000, metadata.getInt("miuiWidgetRefreshMinInterval"))
            } else {
                assertEquals(name, appId, receiver.processName)
                assertFalse(name, metadata.containsKey("miuiWidget"))
                assertFalse(name, metadata.containsKey("miuiWidgetRefresh"))
            }
        }

        // Package installation can finish just before AppWidgetService reindexes the providers.
        val manager = requireNotNull(AppWidgetManager.getInstance(context))
        fun homeWidgets() = manager.getInstalledProvidersForPackage(appId, Process.myUserHandle())
            .filter { it.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN != 0 }
            .associate { it.provider.className to it.initialLayout }
        val deadline = SystemClock.elapsedRealtime() + 5_000
        var discovered = homeWidgets()
        while (discovered != layouts && SystemClock.elapsedRealtime() < deadline) {
            SystemClock.sleep(100)
            discovered = homeWidgets()
        }
        assertEquals(layouts, discovered)
    }

    @Test fun appearanceReloadsFromTheVaultAndUpdatesExistingCards() {
        val store = TestVault(context, "test-${UUID.randomUUID()}")
        val now = System.currentTimeMillis()
        try {
            val appearance = Appearance(ThemeColor.DEEPSEEK, animeMode = true)
            val restored = runBlocking {
                val original = Repository(store, Gateway())
                original.load()
                original.updateAppearance { appearance }
                val next = Repository(store, Gateway())
                next.load()
                next.ui.value.saved
            }
            assertEquals(Saved(appearance = appearance), restored)
            val sample = Examples.data(now)
            val themed = WidgetData.from(sample.copy(appearance = restored.appearance), now)
            instrumentation.runOnMainSync {
                for ((wide, expanded) in listOf(false to false, true to false, true to true)) {
                    fun render(value: WidgetData) = Widgets.content(context, wide, value, now, expanded)
                    val card = render(themed).apply(context, null)
                    val avatar = card.findViewById<android.widget.ImageView>(R.id.widget_avatar)
                    assertEquals(View.VISIBLE, avatar.visibility)
                    assertNotNull(avatar.drawable)
                    val value = card.findViewById<TextView>(R.id.widget_value)
                    assertEquals(context.getColor(R.color.widget_deepseek), value.currentTextColor)
                    render(WidgetData.from(sample, now)).reapply(context, card)
                    assertEquals(View.GONE, avatar.visibility)
                    assertEquals(context.getColor(R.color.widget_accent), value.currentTextColor)
                }
            }
        } finally {
            store.clear()
        }
    }

    @Test fun remoteViewsCanInflateAndPopulateOnThisAndroidVersion() {
        val now = System.currentTimeMillis()
        val d = WidgetData.from(Examples.data(now), now)
        val installed = AppWidgetManager.getInstance(context)
            .getInstalledProvidersForPackage(context.packageName, Process.myUserHandle())
        instrumentation.runOnMainSync {
            for (provider in Widgets.providers) {
                val wide = provider.wide
                val slot = WidgetSlot(0, wide, provider.xiaomi)
                val host = AppWidgetHostView(context)
                host.setAppWidget(slot.id, installed.single { it.provider == provider.component(context) })
                host.updateAppWidget(Widgets.views(context, slot, d, now))
                val density = context.resources.displayMetrics.density
                val width = ((if (wide) 314 else 140) * density).toInt()
                val height = (158 * density).toInt()
                fun exact(px: Int) = View.MeasureSpec.makeMeasureSpec(px, View.MeasureSpec.EXACTLY)
                fun resize(w: Int, h: Int): View {
                    host.measure(exact(w + host.paddingLeft + host.paddingRight),
                        exact(h + host.paddingTop + host.paddingBottom))
                    host.layout(0, 0, host.measuredWidth, host.measuredHeight)
                    return host.findViewById(android.R.id.background)
                }
                val root = resize(width, height)
                assertEquals(width, root.width)
                assertEquals(if (wide) height else width, root.height)
                assertEquals(host.paddingTop + (height - root.height) / 2, root.top)
                assertEquals("73%", root.findViewById<TextView>(R.id.widget_value).text.toString())
                assertTrue(root.findViewById<View>(R.id.widget_refresh).hasOnClickListeners())
                assertEquals("1.28M", root.findViewById<TextView>(R.id.widget_total).text.toString())
                if (!wide) {
                    assertEquals("累计 Token", root.findViewById<TextView>(R.id.widget_lifetime_title).text.toString())
                    assertEquals(compact(requireNotNull(d.allTimeTokens)), root.findViewById<TextView>(R.id.widget_lifetime).text.toString())
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    assertNull(root.findViewById<View>(R.id.widget_periods))
                    val large = resize((600 * density).toInt(), (285 * density).toInt())
                    assertEquals(compact(requireNotNull(d.monthTokens)), large.findViewById<TextView>(R.id.widget_month).text.toString())
                    assertEquals("56%", large.findViewById<TextView>(R.id.widget_secondary_value).text.toString())
                    assertTrue(large.findViewById<View>(R.id.widget_refresh).hasOnClickListeners())
                    assertNull(resize(width, height).findViewById<View>(R.id.widget_periods))
                }
            }
        }
    }

    @Test fun pushUpdatesTheScreenButTaskTitlesAreNeverRestoredFromTheVault() {
        val store = TestVault(context, "test-${UUID.randomUUID()}")
        try {
            MockWebServer().use { api ->
                api.start(InetAddress.getByName("127.0.0.1"), 0)
                val source = Source(Service.HUB, url = "http://127.0.0.1:${api.port}", secret = "test-only",
                    allowPrivateHttp = true)
                val start = System.currentTimeMillis()
                store.write(Saved(listOf(Connection(source, Snapshot(start, HubUsage(Usage(100),
                    date = start.localDate().toString()))))))
                val stats = """{"periods":{"today":{"totalTokens":200,"sessions":{
                    "one":{"client":"codex","turnEnded":false,"lastUsedAt":$start,"title":"private-test-task"}}}}}""".replace("\n", "")
                val frame = """{"type":"stats","stats":$stats}"""
                api.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream")
                    .setBody("event: snapshot\ndata: $frame\n\n"))
                runBlocking {
                    val repo = Repository(store, Gateway())
                    val job = launch { repo.watchHub() }
                    try {
                        val state = withTimeout(8000) { repo.ui.first { it.saved.hub?.today?.tokens == 200L } }
                        assertEquals("private-test-task", state.saved.visibleTasks(System.currentTimeMillis()).single().title)
                        assertEquals(200L, store.read().hub?.today?.tokens)
                        assertNull(store.read().hub?.tasks)
                        assertEquals("/api/stats/stream", api.takeRequest().path)
                    } finally {
                        job.cancel()
                    }
                }
            }
        } finally {
            store.clear()
        }
    }
}
