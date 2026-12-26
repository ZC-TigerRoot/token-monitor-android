package io.github.tokenmonitor.mobile

import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.network.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.time.Instant

class HubTest {
    private val now = Instant.parse("2026-01-10T08:00:00Z").toEpochMilli()
    private val source = Source(Service.HUB, url = "https://myhub.example/tm", secret = "example-only")
    private val stats = """{
        "historyRevision":"r1",
        "periods":{
            "today":{"totalTokens":3000000001,"costUsd":0.5,"unpricedTokens":116,
                "clients":{"codex":2000000000,"claude":1000000001},"clientCosts":{"codex":0.25},
                "models":{"m":3000000001},"outputTokens":30,"cacheReadTokens":10,
                "sessions":[{"message":"not-for-mobile"}],"projects":{"not-for-mobile":1}},
            "month":{"totalTokens":"3900000000","capabilities":{"tokenComponents":false},"outputTokens":0}},
        "limits":{"providers":[
            {"provider":"codex","accountKey":"a1","status":"ok","accountName":"home",
                "windows":[{"kind":"session","windowMinutes":300,"usedPercent":27}]},
            {"provider":"thirdparty","adapterId":"newapi-account","accountKey":"a2","status":"ok",
                "balance":{"currency":"USD","amount":0,"todaySpend":0,"monthSpend":1.35}},
            {"provider":"claude","status":"unauthorized"},
            {"provider":"gemini","status":"disabled"},
            {"provider":"kimi","status":"ok","stale":true,"accountEmail":"test@example.com",
                "windows":[{"label":"Weekly","remainingPercent":80}]}]},
        "devices":[{"hostname":"Laptop","platform":"linux","stale":true,
            "periods":{"today":{"totalTokens":3000000001,"costUsd":0.5}}}],
        "historyPreview":{"daily":[{"date":"2026-01-09","tokens":500}]}
    }"""
    private val history = """{
        "summary":{"activeDaysComplete":true},
        "dailyTotals":[{"date":"2024-10-01","tokens":810},{"date":"2026-01-09","tokens":490}],
        "daily":[
            {"date":"not-a-date","tokens":900},
            {"date":"2026-01-09","tokens":500,"cost":0.02,"perClient":{"codex":{"tokens":500,"cost":0.02}}},
            {"date":"2026-01-10","tokens":400,"cost":0.03,"activeTimeMs":1122}
        ]}"""
    private fun useServer(block: suspend (MockWebServer, Source) -> Unit) {
        MockWebServer().use { server ->
            server.start()
            val src = source.copy(url = "http://127.0.0.1:${server.port}/tm/api/stats/", allowPrivateHttp = true)
            runBlocking { block(server, src) }
        }
    }

    @Test fun privateHubRoundTripPreservesFieldsAvoidsDoubleCountingAndSkipsUnchangedHistory() = useServer { api, src ->
        api.enqueue(MockResponse().setBody(stats))
        api.enqueue(MockResponse().setBody(history))
        api.enqueue(MockResponse().setBody(stats))
        val gateway = Gateway(now = { now })
        val snapshot = gateway.fetch(src, null)
        val hub = requireNotNull(snapshot.hub)
        assertEquals(3_000_000_001L, hub.today.tokens)
        assertEquals(0.25, hub.today.clients.first().cost)
        assertEquals(30L, hub.today.output)
        assertEquals(116L, hub.today.unpriced)
        assertEquals(3_900_000_000L, hub.month?.tokens)
        assertNull(hub.month?.output)
        assertNull(hub.month?.cost)
        assertNull(hub.allTime)
        assertEquals("Laptop", hub.devices.single().name)
        assertEquals(3, hub.calendar().size)
        assertEquals(810L, hub.calendar().last().usage.tokens)
        assertEquals(hub.today, hub.calendar().first().usage)
        assertEquals(1122L, hub.calendar().first().activeMs)
        assertEquals(500L, hub.calendar()[1].usage.clients.single().tokens)
        assertEquals(4, snapshot.accounts.size)
        assertEquals(73.0, snapshot.accounts.first().windows.single().percentLeft)
        assertEquals("New API", snapshot.accounts[1].title)
        assertEquals(0.0, snapshot.accounts[1].windows.single().remaining)
        assertEquals(0.0, snapshot.accounts[1].spend?.today)
        assertFalse(snapshot.accounts[2].available)
        assertTrue(snapshot.accounts.last().stale)
        val serialized = Json.encodeToString(snapshot)
        assertFalse(serialized.contains("not-for-mobile"))
        assertFalse(serialized.contains("test@example.com"))
        assertEquals(snapshot, gateway.fetch(src, snapshot))
        assertEquals(3, api.requestCount)
        for (path in listOf("/tm/api/stats", "/tm/api/history", "/tm/api/stats")) {
            val call = api.takeRequest()
            assertEquals("GET", call.method)
            assertEquals(path, call.path)
            assertEquals("Bearer example-only", call.getHeader("Authorization"))
        }
    }

    @Test fun reconnectsWhenAReusedSocketClosesBeforeTheNextGetReturns() = useServer { api, src ->
        // A Hub or reverse proxy may drop an idle connection without sending Connection: close.
        // Drop the second GET before its headers arrive, then serve a fresh reading on a new socket.
        val source = src.copy(service = Service.CUSTOM, url = "http://127.0.0.1:${api.port}/balance")
        api.enqueue(MockResponse().setBody("""{"data":{"balance":37.50}}"""))
        api.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        api.enqueue(MockResponse().setBody("""{"data":{"balance":35.00}}"""))
        val gateway = Gateway(now = { now })
        val initial = gateway.fetch(source, null)
        assertEquals(37.50, initial.accounts.single().windows.single().remaining)
        val updated = gateway.fetch(source, initial)
        assertEquals(35.00, updated.accounts.single().windows.single().remaining)
        assertEquals(3, api.requestCount)
        for (sequence in listOf(0, 1, 0)) {
            val request = api.takeRequest()
            assertEquals(sequence, request.sequenceNumber)
            assertEquals("GET", request.method)
            assertEquals("/balance", request.path)
            assertEquals("Bearer example-only", request.getHeader("Authorization"))
        }
    }

    @Test fun authFailureRedirectAndErrorBodiesAreNotFollowedOrShown() = useServer { api, src ->
        for (code in listOf(401, 403, 429, 500, 302, 307)) {
            api.enqueue(MockResponse().setResponseCode(code).setHeader("Location", "/private").setBody("leaked"))
            val error = runCatching { Gateway().fetch(src, null) }.exceptionOrNull()
            assertTrue(error is Problem)
            assertEquals(code, (error as Problem).status)
            assertFalse(error.explain().contains("leaked"))
            assertFalse(error.explain().contains("example-only"))
        }
        assertEquals(6, api.requestCount)
    }

    @Test fun publicWorkerDoesNotUseAuthOrPrivateHistory() = useServer { api, src ->
        api.enqueue(MockResponse().setBody(stats))
        val result = Gateway().fetch(src.copy(url = src.url.replace("/api/stats", "/api/public/stats"), publicStats = true), null)
        assertEquals(1, api.requestCount)
        val query = api.takeRequest()
        assertEquals("/tm/api/public/stats", query.path)
        assertNull(query.getHeader("Authorization"))
        assertTrue(result.accounts.all { it.label.isEmpty() && it.plan.isEmpty() })
        assertTrue(result.hub!!.devices.isEmpty())
        assertFalse(result.accounts.first().identified)
        assertFalse(result.accounts.first().id.endsWith("/a1"))
    }

    @Test fun previewAndPreviousFullHistorySurviveOutageAndAreRetried() {
        var failure = false
        var revision = "r1"
        val http = Fixtures {
            if (it.url.endsWith("/api/stats")) stats.replace("r1", revision)
            else if (failure) throw IOException("sensitive content") else history
        }
        val gateway = Gateway(http) { now }
        runBlocking {
            val before = gateway.fetch(source, null)
            revision = "r2"
            failure = true
            val noCache = gateway.fetch(source, null)
            assertEquals(500L, noCache.hub!!.days.single().usage.tokens)
            val failed = gateway.fetch(source, before)
            assertTrue(failed.hub!!.historyWarning.isNotEmpty())
            assertEquals(810L, failed.hub.days.last().usage.tokens)
            assertEquals(500L, failed.hub.days[1].usage.clients.single().tokens)
            failure = false
            val healthy = gateway.fetch(source, failed)
            assertTrue(healthy.hub!!.historyWarning.isEmpty())
            assertEquals(8, http.calls.size)
        }
    }

    @Test fun rejectsInvalidTotalsAndInvalidBodies() {
        for (body in listOf("{}", """{"periods":{"today":{"totalTokens":-1}}}""", "<html>denied</html>")) {
            val err = runCatching { Hub.stats(body.byteInputStream(), source, now) }.exceptionOrNull()
            assertNotNull(err)
            assertFalse(err!!.explain().contains("denied"))
        }
        val validZero = Hub.stats("""{"periods":{"today":{"totalTokens":0,"costUsd":0}}}""".byteInputStream(), source, now)
        assertEquals(0L, validZero.hub!!.today.tokens)
        assertEquals(0.0, validZero.hub.today.cost)
        assertTrue(validZero.accounts.isEmpty())
    }

    @Test fun explicitPrivateHttpOnlyAndCredentialNormalization() {
        for (address in listOf("http://127.0.0.1:8833", "http://10.0.0.3", "http://172.31.20.2",
            "http://192.168.0.1", "http://100.64.20.1", "http://[fd00::1]")) {
            val raw = source.copy(url = address)
            assertThrows(Problem::class.java) { raw.normalized() }
            assertEquals(address, raw.copy(allowPrivateHttp = true).normalized().url)
        }
        for (address in listOf("https://name:password@a.example", "https://host?secret=123", "https://host#token",
            "http://domain.example", "http://8.8.8.8", "http://[fc::1]", "http://[fd0::1]", "http://100.63.1.2", "http://172.32.0.1",
            "file:///config", "https://host\\bad", "https://host name", "not a link")) {
            assertThrows(Problem::class.java) { source.copy(url = address, allowPrivateHttp = true).normalized() }
        }
        assertEquals("only", source.copy(secret = " Authorization: Bearer only ").normalized().secret)
        assertEquals("", source.copy(publicStats = true).normalized().secret)
        assertFalse(source.toString().contains("example-only"))
        for (bad in listOf("", "one\ntwo", "one two", "汉字", "p".repeat(17000)))
            assertThrows(Problem::class.java) { source.copy(secret = bad).normalized() }
        for (bad in listOf("data..balance", "__proto__", "items[0].value"))
            assertThrows(Problem::class.java) { source.copy(service = Service.CUSTOM, mapping = Mapping(bad)).normalized() }
    }

    @Test fun responseLimitAppliesBothToChunkedAndDeclaredLength() = useServer { api, src ->
        for (response in listOf(MockResponse().setChunkedBody("123456", 3), MockResponse().setBody("123456"))) {
            api.enqueue(response)
            val problem = runCatching { HttpTransport().get(src.url, emptyMap(), 5) { it.readBytes() } }.exceptionOrNull()
            assertTrue(problem is Problem)
        }
        assertEquals("12345", BoundedStream("12345".byteInputStream(), 5).readBytes().decodeToString())
    }

    @Test fun unambiguousDeviceDatesWinOverPhoneTimezone() {
        val day = now.localDate()
        fun device(date: String, end: Long) =
            """{"periodWindows":{"today":{"key":"$date","endsAt":$end}}}"""
        fun read(devices: String) = Hub.stats(
            """{"periods":{"today":{"totalTokens":10}},"devices":[$devices]}""".byteInputStream(), source, now
        ).hub!!
        val nearby = device(day.minusDays(1).toString(), now + 60000)
        val current = device(day.toString(), now + 60000)
        val expired = device(day.minusDays(1).toString(), now - 1000)
        assertEquals(day.minusDays(1).toString(), read(nearby).date)
        assertEquals(day.toString(), read("$current,$expired").date)
        assertFalse(read("$current,$expired").mixedDates)
        assertTrue(read("$current,$nearby").mixedDates)
        assertEquals(day.toString(), read(device("invalid", now + 10000)).date)
    }

    @Test fun proxyPrefixesEndingInApiRemainStableAcrossConnectionEdits() {
        val value = source.copy(url = "https://host.example/api/api/stats").normalized().normalized()
        assertEquals("https://host.example/api", value.baseUrl)
        assertTrue(source.copy(url = "https://example.org/api/stats").normalized()
            .sameDestination(source.copy(url = "https://example.org/").normalized()))
    }
}
