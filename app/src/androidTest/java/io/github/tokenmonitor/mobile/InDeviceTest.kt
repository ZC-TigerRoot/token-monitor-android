package io.github.tokenmonitor.mobile

import android.content.Context
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.tokenmonitor.mobile.data.*
import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.network.Gateway
import io.github.tokenmonitor.mobile.widget.WidgetData
import io.github.tokenmonitor.mobile.widget.Widgets
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.InetAddress
import java.util.UUID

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

    @Test fun remoteViewsCanInflateAndPopulateOnThisAndroidVersion() {
        val now = System.currentTimeMillis()
        val d = WidgetData.from(Examples.data(now), now)
        instrumentation.runOnMainSync {
            for (wide in listOf(false, true)) {
                val root = Widgets.views(context, wide, d, now).apply(context, FrameLayout(context))
                assertEquals("73%", root.findViewById<TextView>(R.id.widget_value).text.toString())
                assertTrue(root.findViewById<View>(R.id.widget_refresh).hasOnClickListeners())
                assertEquals("1.28M", root.findViewById<TextView>(R.id.widget_total).text.toString())
                if (!wide) {
                    assertEquals("累计 Token", root.findViewById<TextView>(R.id.widget_lifetime_title).text.toString())
                    assertEquals(compact(requireNotNull(d.allTimeTokens)), root.findViewById<TextView>(R.id.widget_lifetime).text.toString())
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
