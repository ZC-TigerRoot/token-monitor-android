package io.github.tokenmonitor.mobile

import io.github.tokenmonitor.mobile.data.Repository
import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.network.*
import kotlinx.coroutines.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.net.UnknownHostException
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger

class OAuthTest {
    private val time = 1_800_000_000_000L
    private val source = Source(Service.CODEX, id = "test-account", name = "home")
    private val connected = source.copy(codexOAuth = true, secret = "old-access", refreshToken = "old-refresh",
        accountId = "workspace-1", expiresAt = time - 1)
    private val usage = """{"rate_limit":{"primary_window":{"used_percent":26,"limit_window_seconds":18000}}}"""
    private val challenge = """{"user_code":"DEMO-1234","device_auth_id":"local-id","interval":"2"}"""
    private val approval = """{"authorization_code":"one+use","code_verifier":"proof/value"}"""
    private fun loginApi(fake: Fixtures, pause: suspend (Long) -> Unit = {}) = object : Fetcher by Gateway(fake, { time }) {
        override fun oauth() = ChatGptOAuth(fake, { time }, pause)
    }

    private fun jwt(account: String, user: String = "user-one"): String {
        val payload = """{"https://api.openai.com/auth":{"chatgpt_account_id":"$account","chatgpt_user_id":"$user"}}"""
        return "header." + Base64.getUrlEncoder().withoutPadding().encodeToString(payload.toByteArray()) + ".test"
    }

    @Test fun deviceLoginPollsOnlyPendingCodesThenValidatesUsageBeforeSaving() = runBlocking {
        var count = 0
        val waits = mutableListOf<Long>()
        val fake = Fixtures { query ->
            assertTrue(query.headers.isEmpty() || query.url.startsWith("https://chatgpt.com/"))
            when (query.url) {
                "https://auth.openai.com/api/accounts/deviceauth/usercode" -> {
                    assertTrue(query.body!!.contains("client_id"))
                    challenge
                }
                "https://auth.openai.com/api/accounts/deviceauth/token" -> {
                    assertTrue(query.body!!.contains("local-id"))
                    assertTrue(query.body.contains("DEMO-1234"))
                    when (++count) {
                        1 -> throw Problem("pending", 403)
                        2 -> throw Problem("pending", 404)
                        else -> approval
                    }
                }
                "https://auth.openai.com/oauth/token" -> {
                    assertEquals("application/x-www-form-urlencoded", query.type)
                    assertTrue(query.body!!.contains("code=one%2Buse"))
                    assertTrue(query.body.contains("code_verifier=proof%2Fvalue"))
                    assertTrue(query.body.contains("https%3A%2F%2Fauth.openai.com%2Fdeviceauth%2Fcallback"))
                    """{"access_token":"signed-access","refresh_token":"signed-refresh","expires_in":3600,"id_token":"${jwt("workspace-1")}"}"""
                }
                "https://chatgpt.com/backend-api/wham/usage" -> {
                    assertEquals("Bearer signed-access", query.headers["Authorization"])
                    assertEquals("workspace-1", query.headers["ChatGPT-Account-Id"])
                    usage
                }
                else -> error("Unexpected destination")
            }
        }
        val api = object : Fetcher by Gateway(fake, { time }) {
            override fun oauth() = ChatGptOAuth(fake, { time }) { waits += it }
        }
        val memory = InMemory()
        val projected = mutableListOf<Saved>()
        val repo = Repository(memory, api) { projected += it }
        repo.signIn(source) { assertEquals("DEMO-1234", it) }
        assertEquals(listOf(2000L, 2000L, 2000L), waits)
        val authorized = memory.saved.connections.single().source
        assertEquals(time + 3600000, authorized.expiresAt)
        assertEquals("signed-refresh", authorized.refreshToken)
        assertEquals("signed-access", authorized.secret)
        assertTrue(authorized.codexOAuth)
        assertEquals("user-one", authorized.oauthUserId)
        assertEquals(74.0, memory.saved.readings.single().account.windows.single().percentLeft)
        val visible = Json.encodeToString(projected) + Json.encodeToString(repo.ui.value.saved) + authorized.toString()
        assertFalse(visible.contains("signed-"))
        assertFalse(visible.contains("user-one"))
        assertFalse(visible.contains("DEMO-1234"))
        assertFalse(visible.contains("local-id"))
        assertTrue(runCatching { repo.connect(authorized.redacted().copy(codexOAuth = false)) }.isFailure)
    }

    @Test fun cancellationDoesNotExchangeOrSaveAndUnexpectedPollStatusFails() = runBlocking {
        val fake = Fixtures { if (it.url.endsWith("usercode")) challenge else throw Problem("limited", 429) }
        val waiting = CompletableDeferred<Unit>()
        val api = object : Fetcher by Gateway(fake) {
            override fun oauth() = ChatGptOAuth(fake, { time }) { awaitCancellation() }
        }
        val store = InMemory()
        val repo = Repository(store, api)
        val job = launch { repo.signIn(source) { waiting.complete(Unit) } }
        withTimeout(2000) { waiting.await() }
        job.cancelAndJoin()
        assertTrue(store.saved.connections.isEmpty())
        assertEquals(1, fake.calls.size)
        val problem = runCatching { ChatGptOAuth(fake, { time }) {}.login(source) {} }.exceptionOrNull()
        assertEquals(429, (problem as Problem).status)
        assertEquals(3, fake.calls.size)
    }

    @Test fun dnsRecoversDuringPollingAndUsageWithoutRestartingLogin() = runBlocking {
        val store = InMemory()
        val waits = mutableListOf<Long>()
        var polls = 0
        var checks = 0
        val fake = Fixtures { query ->
            assertTrue(store.saved.connections.isEmpty())
            when {
                query.url.endsWith("/usercode") -> challenge
                query.url.endsWith("/deviceauth/token") -> when (++polls) {
                    1 -> throw UnknownHostException("private network detail")
                    2 -> throw Problem("pending", 403)
                    else -> approval
                }
                query.url.endsWith("/oauth/token") -> """{"access_token":"signed-access","refresh_token":"signed-refresh"}"""
                else -> {
                    assertEquals("Bearer signed-access", query.headers["Authorization"])
                    if (++checks <= 2) throw UnknownHostException("private network detail")
                    usage
                }
            }
        }
        val codes = mutableListOf<String>()
        Repository(store, loginApi(fake) { waits += it }).signIn(source) { codes += it }
        assertEquals(listOf("DEMO-1234"), codes)
        assertEquals(1, fake.calls.count { it.url.endsWith("/usercode") })
        assertEquals(1, fake.calls.count { it.url.endsWith("/oauth/token") })
        assertEquals(3, polls)
        assertEquals(3, checks)
        assertEquals(listOf(2000L, 2000L, 2000L, 2000L, 4000L), waits)
        assertEquals("signed-refresh", store.saved.connections.single().source.refreshToken)
    }

    @Test fun persistentDnsFailuresIdentifyOnlyTheFixedDestinationAndNeverSave() = runBlocking {
        for ((path, stage, count) in listOf(
            Triple("/usercode", ChatGptOAuth.Step.CODE, 1),
            Triple("/deviceauth/token", ChatGptOAuth.Step.POLL, 4),
            Triple("/oauth/token", ChatGptOAuth.Step.EXCHANGE, 1),
            Triple("/wham/usage", ChatGptOAuth.Step.USAGE, 4),
        )) {
            val store = InMemory()
            val fake = Fixtures {
                when {
                    it.url.endsWith(path) -> throw UnknownHostException("private.internal/signed-access")
                    it.url.endsWith("/usercode") -> challenge
                    it.url.endsWith("/deviceauth/token") -> approval
                    it.url.endsWith("/oauth/token") -> """{"access_token":"signed-access"}"""
                    else -> error("Unexpected request")
                }
            }
            val failure = runCatching { Repository(store, loginApi(fake)).signIn(source) {} }.exceptionOrNull()
            val message = requireNotNull(failure).explain()
            assertTrue(message.contains(stage.action))
            assertTrue(message.contains(if (path == "/wham/usage") "chatgpt.com" else "auth.openai.com"))
            assertFalse(message.contains("private.internal"))
            assertFalse(message.contains("signed-access"))
            assertEquals(count, fake.calls.count { it.url.endsWith(path) })
            assertTrue(store.saved.connections.isEmpty())
        }
    }

    @Test fun cancellationDuringBackoffStopsPollingAndHonoursTheServerInterval() = runBlocking {
        val store = InMemory()
        val fake = Fixtures {
            if (it.url.endsWith("/usercode")) challenge.replace("\"2\"", "\"7\"")
            else throw UnknownHostException()
        }
        val waits = mutableListOf<Long>()
        val retry = CompletableDeferred<Unit>()
        val api = loginApi(fake) {
            waits += it
            if (waits.size == 2) {
                retry.complete(Unit)
                awaitCancellation()
            }
        }
        val job = launch { Repository(store, api).signIn(source) {} }
        withTimeout(2000) { retry.await() }
        job.cancelAndJoin()
        assertEquals(listOf(7000L, 7000L), waits)
        assertEquals(2, fake.calls.size)
        assertTrue(store.saved.connections.isEmpty())
    }

    @Test fun timeSpentAwayStillCountsAgainstTheDeviceCodeExpiry() = runBlocking {
        val store = InMemory()
        val fake = Fixtures {
            if (it.url.endsWith("/usercode")) challenge.dropLast(1) + ""","expires_in":1}"""
            else error("Must not poll after expiry")
        }
        var visible = true
        val session = ChatGptOAuth.Session(awaitVisible = { if (!visible) awaitCancellation() })
        val failure = runCatching {
            Repository(store, loginApi(fake)).signIn(source, session) { visible = false }
        }.exceptionOrNull()
        assertEquals("设备码已过期，请重新登录", failure?.explain())
        assertEquals(1, fake.calls.size)
        assertTrue(store.saved.connections.isEmpty())
    }

    @Test fun rotatedTokensSurviveAQuotaFailureAndNeverReachUi() = runBlocking {
        val memory = InMemory(Saved(listOf(Connection(connected, Snapshot(time - 80000))), directSeconds = 30))
        val fake = Fixtures {
            if (it.url == "https://auth.openai.com/oauth/token") {
                assertTrue(it.body!!.contains("old-refresh"))
                """{"access_token":"next-access","refresh_token":"next-refresh","expires_in":3600}"""
            } else {
                assertEquals("next-refresh", memory.saved.connections.single().source.refreshToken)
                assertEquals("Bearer next-access", it.headers["Authorization"])
                throw Problem("limited", 429)
            }
        }
        val repo = Repository(memory, Gateway(fake) { time })
        repo.refresh(foregroundAt = time)
        repo.refresh(foregroundAt = time + 90000)
        assertEquals(2, fake.calls.size)
        assertEquals("next-refresh", memory.saved.connections.single().source.refreshToken)
        assertEquals("limited", repo.ui.value.saved.connections.single().error)
        assertFalse(Json.encodeToString(repo.ui.value.saved).contains("next-"))
    }

    @Test fun unauthorizedUsageRefreshesOnceAndRejectsWorkspaceChange() = runBlocking {
        val original = connected.copy(expiresAt = null)
        val memory = InMemory(Saved(listOf(Connection(original))))
        val calls = AtomicInteger()
        val api = Gateway(Fixtures { q ->
            when (calls.incrementAndGet()) {
                1 -> throw Problem("denied", 401)
                2 -> {
                    assertTrue(q.url.endsWith("/oauth/token"))
                    """{"access_token":"new-token","expires_in":3600}"""
                }
                else -> {
                    assertEquals("Bearer new-token", q.headers["Authorization"])
                    throw Problem("again", 401)
                }
            }
        }) { time }
        Repository(memory, api).refresh()
        assertEquals(3, calls.get())
        assertEquals("old-refresh", memory.saved.connections.single().source.refreshToken)
        assertEquals("again", memory.saved.connections.single().error)
        val other = ChatGptOAuth(Fixtures { """{"access_token":"${jwt("different")}"}""" })
        assertTrue(runCatching { other.renew(original) }.exceptionOrNull() is Problem)
    }

    @Test fun transportDoesNotForwardPostSecretsOnRedirect() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", "/other"))
            val failure = runCatching {
                HttpTransport().post(server.url("/exchange").toString(), """{"token":"only-once"}""")
            }.exceptionOrNull()
            assertEquals(307, (failure as Problem).status)
            assertFalse(failure.explain().contains("only-once"))
            assertEquals(1, server.requestCount)
            assertEquals("POST", server.takeRequest().method)
            server.enqueue(MockResponse().setResponseCode(503).setHeader("Retry-After", "0"))
            server.enqueue(MockResponse().setBody("{}"))
            val unavailable = runCatching {
                HttpTransport().post(server.url("/refresh").toString(), "{}")
            }.exceptionOrNull()
            assertEquals(503, (unavailable as Problem).status)
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun sharedWorkspaceKeepsHistoryOnlyForTheSameUser() = runBlocking {
        val repo = Repository(InMemory(), Gateway(Fixtures { usage }) { time })
        val first = connected.copy(oauthUserId = "user-one", expiresAt = time + 60_000)
        repo.connect(first)
        val selected = Pin(first.id, "5 小时")
        repo.pin(selected)
        repo.connect(first.copy(secret = "re-authenticated"))
        assertEquals(selected, repo.ui.value.saved.pin)
        repo.connect(first.copy(secret = "different-user", oauthUserId = "user-two"))
        assertNull(repo.ui.value.saved.pin)
        val api = ChatGptOAuth(Fixtures { """{"access_token":"${jwt("workspace-1", "user-two")}"}""" })
        assertTrue(runCatching { api.renew(first) }.exceptionOrNull() is Problem)
    }
}
