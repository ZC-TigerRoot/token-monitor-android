package io.github.tokenmonitor.mobile

import io.github.tokenmonitor.mobile.data.Repository
import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.network.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class CodingPassTest {
    private val source = Source(Service.CODINGPASS, secret = "Cookie: test=abc==;\n other=123", url = "https://untrusted.invalid")
    private val usage = """{"json":{
        "quota":{"used5hMicro":400000,"limit5hMicro":"2000000","usedWeekMicro":"5000000",
            "limitWeekMicro":"20000000","usedMicro":"8000000","limitMicro":50000000,"monthEnd":"2027-01-01T00:00:00Z"},
        "live":{"window5hStartAt":"2026-12-26T00:00:00Z","global":[
            {"layer":"global_5h","usedMicro":"1000000","limitMicro":3000000,"resetAt":"2026-12-26T05:00:00Z"},
            {"layer":"global_month","usedMicro":"12000000"}]},
        "subscription":{"planName":"Plus","periodEnd":"2027-01-01T00:00:00Z","quotaResetCredits":2,"quotaResetWeekCredits":1}
    },"meta":{}}"""

    @Test fun consoleProtocolUsesOnlyCodingPassAndPrioritizesLiveCounters() = runBlocking {
        val transport = Fixtures { call ->
            assertEquals("https://codingpass.ai", call.headers["Origin"])
            assertEquals("https://codingpass.ai/app", call.headers["Referer"])
            assertEquals("test=abc==; other=123", call.headers["Cookie"])
            assertNull(call.headers["Authorization"])
            when (call.url) {
                "https://codingpass.ai/api/auth/state" -> {
                    assertNull(call.body)
                    """{"userId":"authorized"}"""
                }
                "https://codingpass.ai/api/app/usage" -> {
                    assertEquals("""{"json":{}}""", call.body)
                    usage
                }
                "https://codingpass.ai/api/app/wallet" -> {
                    assertEquals("{}", call.body)
                    """{"balanceMicro":"2000000","monthSpentMicro":"500000","rateBps":"8000","paygEnabled":true}"""
                }
                else -> error("Unexpected destination")
            }
        }
        val api = Gateway(transport)
        val snapshot = api.fetch(source, null)
        val account = snapshot.accounts.single()
        assertEquals("CodingPass", account.title)
        assertEquals("Plus", account.plan)
        assertEquals(listOf("5 小时","每周","每月","按量钱包"), account.windows.map { it.name })
        assertEquals(listOf(50.0,75.0,76.0), account.windows.take(3).map { it.percentLeft })
        assertEquals(1.0, account.windows.first().remaining)
        assertEquals(2.5, account.windows.last().remaining)
        assertEquals(0.625, account.spend!!.month)
        assertEquals(java.time.Instant.parse("2027-01-01T00:00:00Z").toEpochMilli(), account.windows[2].resetsAt)
        assertTrue(snapshot.notice.contains("可重置整期 2 次、每周 1 次"))
        assertTrue(snapshot.notice.contains("按量计费已开启"))
        assertEquals(snapshot.accounts.first().windows, api.fetch(source, snapshot).accounts.first().windows)
        assertEquals(5, transport.calls.size)
    }

    @Test fun missingWalletIdleShortWindowAndUncappedPlans() = runBlocking {
        val api = Gateway(Fixtures { call ->
            when {
                call.url.endsWith("state") -> """{"userId":"authorized"}"""
                call.url.endsWith("usage") -> """{
                    "quota":{"limit5hMicro":1000000,"used5hMicro":0,"limitWeekMicro":0,"limitMicro":null},
                    "live":{"global":[{"layer":"global_5h","resetAt":1750000000}]}}"""
                else -> throw Problem("wallet offline", 500)
            }
        })
        val snapshot = api.fetch(source, null)
        val window = snapshot.accounts.single().windows.single()
        assertEquals(100.0, window.percentLeft)
        assertNull(window.resetsAt)
        assertEquals("窗口尚未开始", window.detail)
        assertTrue(snapshot.notice.contains("每周 不限额"))
        assertTrue(snapshot.notice.contains("每月 不限额"))
        assertTrue(snapshot.notice.contains("钱包暂不可用"))
    }

    @Test fun expiredSessionAndBadHeadersAreRejected() = runBlocking {
        for (secret in listOf("", "API-Key", "Cookie: ", "session=abc\nAuthorization: Bearer injected",
            "Cookie: name=value\u0000here", "Cookie: name=value;\nHost: a=b")) {
            assertThrows(Problem::class.java) { source.copy(secret = secret).normalized() }
        }
        val fake = Fixtures { """{"userId":null}""" }
        val problem = runCatching { Gateway(fake).fetch(source, null) }.exceptionOrNull()
        assertEquals(401, (problem as Problem).status)
        assertEquals(1, fake.calls.size)
        assertFalse(problem.explain().contains("abc"))
    }

    @Test fun cookieRotationPreservesHistoryAndPinsOnlyForTheSameVerifiedUser() = runBlocking {
        val transport = Fixtures { call ->
            when {
                call.url.endsWith("/state") && call.headers["Cookie"] == "session=other" -> """{"userId":"different"}"""
                call.url.endsWith("/state") -> """{"userId":"synthetic-member"}"""
                call.url.endsWith("/usage") -> usage
                else -> "{}"
            }
        }
        var time = java.time.Instant.parse("2026-12-24T00:00:00Z").toEpochMilli()
        val api = Gateway(transport) { time }
        val memory = InMemory()
        val repo = Repository(memory, api)
        repo.connect(source)
        val pin = Pin(source.id, "每周")
        repo.pin(pin)
        repo.pinWidget(3, pin, setOf(3))
        repo.refresh()
        assertEquals(1, transport.calls.count { it.url.endsWith("/state") })
        assertFalse(Json.encodeToString(memory.saved).contains("synthetic-member"))
        time += 86_400_000L
        val restored = Repository(memory, api)
        restored.load()
        val draft = restored.ui.value.saved.connections.single().source
        restored.connect(draft.copy(secret = "session=renewed"))
        assertEquals(2, memory.saved.connections.single().records.getValue(source.id).size)
        assertEquals(pin, memory.saved.pin)
        assertEquals(pin, memory.saved.widgetPins[3])
        assertNull(restored.ui.value.saved.readings.single().account.profileKey)
        restored.connect(draft.copy(secret = "session=other"))
        assertEquals(1, memory.saved.connections.single().records.getValue(source.id).size)
        assertNull(memory.saved.pin)
        assertTrue(memory.saved.widgetPins.isEmpty())
    }

    @Test fun oldCachesNeedOneVerifiedRefreshBeforeACookieChangeCanKeepPins() = runBlocking {
        val connection = Connection(source.normalized(), Snapshot(1, accounts = listOf(
            Account(source.id, "codingpass", "CodingPass", windows = listOf(Window("每周", 75.0)))
        )))
        val pin = Pin(source.id, "每周")
        for (refresh in listOf(false, true)) {
            val transport = Fixtures { call -> when {
                call.url.endsWith("/state") -> """{"userId":"member"}"""
                call.url.endsWith("/usage") -> usage
                else -> "{}"
            } }
            val memory = InMemory(Saved(listOf(connection), pin = pin))
            val repo = Repository(memory, Gateway(transport))
            if (refresh) repo.refresh()
            repo.connect(connection.source.redacted().copy(secret = "session=new"))
            assertEquals(if (refresh) pin else null, memory.saved.pin)
        }
    }
}
