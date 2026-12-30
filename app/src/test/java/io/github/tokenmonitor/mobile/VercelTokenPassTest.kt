package io.github.tokenmonitor.mobile

import io.github.tokenmonitor.mobile.data.Repository
import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.network.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class VercelTokenPassTest {
    private val source = Source(Service.VERCEL_TOKEN_PASS, secret = " Bearer test-only ", url = "https://unused.invalid")
    private val now = Instant.parse("2026-12-20T01:00:00Z").toEpochMilli()
    private val noWindow = """{"token_pass":{"remaining":"2.5","window":null}}"""

    private fun read(body: String, grant: Double = 0.0) = runBlocking {
        Gateway(Fixtures { body }) { now }.fetch(source.copy(monthlyGrant = grant), null)
    }

    @Test fun oneGatewayGetReturnsTwoIndependentUsdWindows() = runBlocking {
        val transport = Fixtures {
            """{"balance":999,"total_used":123,"token_pass":{
                "remaining":"18.25","resets_at":"2027-01-01T00:00:00.000Z",
                "window":{"limit":"5.00","used":1.2,"resets_at":"2026-12-20T12:30:00+08:00"}}}"""
        }
        val snapshot = Gateway(transport) { now }.fetch(source.copy(monthlyGrant = 100.0), null)
        val request = transport.calls.single()
        assertEquals("https://ai-gateway.vercel.sh/v1/credits", request.url)
        assertEquals("Bearer test-only", request.headers["Authorization"])
        assertNull(request.body)
        assertFalse(Json.encodeToString(snapshot).contains("test-only"))
        val account = snapshot.accounts.single()
        assertEquals("Vercel Token Pass", account.title)
        assertEquals("团队共享", account.plan)
        assertNull(account.spend)
        assertEquals(listOf("月度余额", "5 小时额度"), account.windows.map { it.name })
        assertTrue(account.windows.all { it.currency == "USD" && it.metric == Metric.CREDITS && it.meter })
        val (month, session) = account.windows
        assertEquals(18.25, month.remaining)
        assertEquals(25.0, month.limit)
        assertEquals(6.75, month.used)
        assertEquals(73.0, month.percentLeft)
        assertTrue(month.detail.contains("推算"))
        assertEquals(Instant.parse("2027-01-01T00:00:00Z").toEpochMilli(), month.resetsAt)
        assertEquals(3.8, session.remaining)
        assertEquals(5.0, session.limit)
        assertEquals(1.2, session.used)
        assertEquals(76.0, session.percentLeft)
        assertEquals(Instant.parse("2026-12-20T04:30:00Z").toEpochMilli(), session.resetsAt)
        assertEquals("3小时30分后重置", session.resetDescription(now))
    }

    @Test fun missingWindowUsesOnlyAConsistentOptionalGrant() {
        for (grant in listOf(0.0, 2.0)) {
            val shot = read(noWindow, grant)
            val month = shot.accounts.single().windows.single()
            assertEquals(2.5, month.remaining)
            assertNull(month.used)
            assertNull(month.limit)
            assertNull(month.percentLeft)
            assertFalse(month.meter)
            assertTrue(shot.notice.contains("尚未开启"))
        }
        val manual = read(noWindow, 10.0).accounts.single().windows.single()
        assertEquals(25.0, manual.percentLeft)
        assertEquals(7.5, manual.used)
        assertTrue(manual.detail.contains("手动"))
        val conflict = read("""{"token_pass":{"remaining":11,"window":{"limit":2,"used":3}}}""", 20.0)
        val (month, session) = conflict.accounts.single().windows
        assertNull(month.limit)
        assertEquals(0.0, session.remaining)
        assertEquals(3.0, session.used)
    }

    @Test fun idleAndPartialWindowsDoNotInventAmountsOrResetTimes() {
        val shot = read("""{"token_pass":{"remaining":0,"resets_at":1777777777,
            "window":{"limit":"0.7","used":"0","started_at":null,"resets_at":null}}}""")
        val (month, session) = shot.accounts.single().windows
        assertEquals(0.0, month.percentLeft)
        assertEquals(100.0, session.percentLeft)
        assertNull(month.resetsAt)
        assertNull(session.resetsAt)
        assertTrue(session.detail.contains("首次请求"))
        assertTrue(shot.notice.contains("不能超过月度余额"))

        val partial = read("""{"token_pass":{"remaining":null,"window":{"used":"0.2","limit":0.3}}}""")
        assertEquals(0.1, partial.accounts.single().windows.single().remaining)
        assertTrue(partial.notice.contains("月度余额暂不可用"))
        val noSpent = read("""{"token_pass":{"remaining":3,"window":{"limit":2}}}""")
        assertEquals(10.0, noSpent.accounts.single().windows.single().limit)
        assertTrue(noSpent.notice.contains("5 小时额度暂不可用"))
    }

    @Test fun explicitNoPassIsNotABrokenResponseOrAnOrdinaryBalance() {
        val shot = read("""{"balance":999,"token_pass":null}""")
        assertFalse(shot.accounts.single().hasReading)
        assertTrue(shot.notice.contains("未开通"))
        for (body in listOf("""{"balance":123}""", """{"token_pass":{"window":{"limit":1,"used":0}}}""",
            """{"error":{"message":"private-test-data"},"token_pass":{"remaining":1}}""",
            """{"token_pass":{"remaining":-1}}""", """{"token_pass":{"remaining":"1e5"}}""",
            """{"token_pass":{"remaining":"NaN"}}""", """{"token_pass":{"remaining":false}}""",
            """{"token_pass":{"remaining":9007199254740992}}""")) {
            val problem = assertThrows(Problem::class.java) { read(body) }
            assertFalse(problem.explain().contains("private-test-data"))
        }
        for (bad in listOf(-1.0, Double.NaN, Double.POSITIVE_INFINITY)) {
            assertThrows(Problem::class.java) { source.copy(monthlyGrant = bad).normalized() }
        }
    }

    @Test fun editingGrantKeepsHistoryAndPinsButChangingTheKeyDoesNot() = runBlocking {
        var time = now
        val memory = InMemory()
        val repo = Repository(memory, Gateway(Fixtures { noWindow }) { time })
        repo.connect(source)
        val pin = Pin(source.id, "月度余额")
        repo.pin(pin)
        time += 86_400_000L
        val draft = repo.ui.value.saved.connections.single().source
        repo.connect(draft.copy(monthlyGrant = 5.0))
        assertEquals(pin, memory.saved.pin)
        assertEquals(2, memory.saved.connections.single().records.getValue(source.id).size)
        val saved = Json.decodeFromString<Saved>(Json.encodeToString(memory.saved))
        assertEquals(5.0, saved.connections.single().source.monthlyGrant, 0.0)
        val masked = saved.copy(options = saved.options.copy(privacy = true)).privateView()
        assertEquals(0.0, masked.connections.single().source.monthlyGrant, 0.0)
        assertEquals("Vercel Token Pass", masked.readings.single().account.title)
        val hidden = masked.readings.single().account.windows.single()
        assertNull(hidden.remaining)
        assertTrue(hidden.detail.isBlank())
        repo.connect(draft.copy(secret = "different-key"))
        assertNull(memory.saved.pin)
        assertEquals(1, memory.saved.connections.single().records.getValue(source.id).size)
    }
}
