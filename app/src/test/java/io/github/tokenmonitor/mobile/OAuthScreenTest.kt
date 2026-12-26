package io.github.tokenmonitor.mobile

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import io.github.tokenmonitor.mobile.data.Repository
import io.github.tokenmonitor.mobile.model.Service
import io.github.tokenmonitor.mobile.model.Source
import io.github.tokenmonitor.mobile.network.ChatGptOAuth
import io.github.tokenmonitor.mobile.network.Fetcher
import io.github.tokenmonitor.mobile.network.Gateway
import io.github.tokenmonitor.mobile.ui.DeviceLogin
import io.github.tokenmonitor.mobile.ui.EditorSession
import io.github.tokenmonitor.mobile.ui.MonitorTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.net.UnknownHostException
import java.time.Duration
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "zh-rCN-w392dp-h852dp-xxhdpi")
class OAuthScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val pollDue = CompletableDeferred<Unit>()
    private val offline = AtomicBoolean(false)
    private val store = InMemory()
    private val editor = EditorSession()
    private val fake = Fixtures {
        when {
            it.url.endsWith("/usercode") -> """{"user_code":"TEST-5678","device_auth_id":"test-id"}"""
            it.url.endsWith("/deviceauth/token") -> """{"authorization_code":"test-code","code_verifier":"proof"}"""
            it.url.endsWith("/oauth/token") -> """{"access_token":"test-access"}"""
            offline.get() -> throw UnknownHostException("private.internal")
            else -> """{"rate_limit":{"primary_window":{"used_percent":28,"limit_window_seconds":18000}}}"""
        }
    }

    private fun start() {
        val repo = Repository(store, object : Fetcher by Gateway(fake) {
            override fun oauth() = ChatGptOAuth(fake, pause = { pollDue.await() })
        })
        compose.setContent { MonitorTheme { DeviceLogin(editor) } }
        compose.runOnIdle { editor.authorize(repo, Source(Service.CODEX)) }
        compose.onNodeWithText("TEST-5678").assertIsDisplayed()
    }

    private fun waitForState(condition: () -> Boolean) {
        val main = shadowOf(Looper.getMainLooper())
        compose.waitUntil(5000) {
            main.idle()
            condition()
        }
    }

    @Test fun leavingForBrowserSuspendsPollingAndReturningFinishesTheSameLogin() {
        start()
        val scenario = compose.activityRule.scenario
        scenario.moveToState(Lifecycle.State.CREATED)
        compose.runOnUiThread { pollDue.complete(Unit) }
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, fake.calls.size)
        assertTrue(store.saved.connections.isEmpty())
        scenario.moveToState(Lifecycle.State.RESUMED)
        waitForState { !editor.pending }
        assertTrue(editor.error, editor.connected)
        assertEquals(4, fake.calls.size)
        assertEquals(1, store.saved.connections.size)
        compose.onNodeWithText("TEST-5678").assertDoesNotExist()
        compose.onNodeWithText("test-access", substring = true).assertDoesNotExist()
    }

    @Test fun usageCanBeRetriedAfterNetworkSettingsChangeWithoutAnotherAuthorization() {
        offline.set(true)
        start()
        pollDue.complete(Unit)
        waitForState { editor.canRetryUsage }
        assertTrue(store.saved.connections.isEmpty())
        compose.onNodeWithText("chatgpt.com", substring = true).assertIsDisplayed()
        compose.onNodeWithText("private.internal", substring = true).assertDoesNotExist()
        compose.onNodeWithText("TEST-5678").assertDoesNotExist()
        compose.onNodeWithText("test-access", substring = true).assertDoesNotExist()
        offline.set(false)
        compose.onNodeWithText("重试验证额度").performClick()
        waitForState { !editor.pending }
        assertTrue(editor.error, editor.connected)
        assertEquals(1, store.saved.connections.size)
        assertEquals(1, fake.calls.count { it.url.endsWith("/oauth/token") })
        assertEquals(5, fake.calls.count { it.url.endsWith("/wham/usage") })
    }

    @Test fun cancellingWhileWaitingForNetworkDiscardsTheUnverifiedAccount() {
        offline.set(true)
        start()
        pollDue.complete(Unit)
        waitForState { editor.canRetryUsage }
        compose.onNodeWithText("取消登录").performClick()
        compose.runOnIdle { editor.retryUsage() }
        assertFalse(editor.pending)
        assertFalse(editor.canRetryUsage)
        assertTrue(store.saved.connections.isEmpty())
        assertEquals(4, fake.calls.count { it.url.endsWith("/wham/usage") })
    }

    @Test fun unansweredRetryPromptExpiresAndCannotSaveTheUnverifiedAccount() {
        offline.set(true)
        start()
        pollDue.complete(Unit)
        waitForState { editor.canRetryUsage }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(121))
        waitForState { !editor.pending }
        assertFalse(editor.canRetryUsage)
        assertFalse(editor.connected)
        assertTrue(editor.error.contains("chatgpt.com"))
        assertTrue(store.saved.connections.isEmpty())
    }
}
