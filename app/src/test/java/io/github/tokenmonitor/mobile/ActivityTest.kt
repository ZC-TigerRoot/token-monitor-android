package io.github.tokenmonitor.mobile

import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.network.*
import io.github.tokenmonitor.mobile.widget.WidgetData
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class ActivityTest {
    private val now = Instant.parse("2026-07-06T15:00:00Z").toEpochMilli()
    private val source = Source(Service.HUB, url = "https://hub.example", secret = "test-only")
    private val active = """{"client":"codex","title":"private-task","latestModel":"test-model",
        "totalTokens":617,"turnEnded":true,"message":"never-keep","liveActivity":{"state":"running","observedAt":$now}}"""
    private fun snapshot(extra: String = "", link: Source = source) = Hub.stats(
        """{"periods":{"today":{"totalTokens":1000,"sessions":{"key":$active}},
            "allTime":{"totalTokens":8000,"sessions":{"old":$active}}}$extra}""".byteInputStream(), link, now)

    @Test fun currentPrivateSessionsPreferDeviceRowsAndNeverReachDiskOrWidget() {
        val device = ""","devices":[{"hostname":"Laptop","periods":{"today":{"sessions":{"key":$active,
            "other":{"client":"claude","projectLabel":"task-two","models":{"m":3}}},"sessionActivity":{
            "other":{"state":"waiting","observedAt":${now - 2000}}}}}}]"""
        val snapshot = snapshot(device)
        val data = Saved(listOf(Connection(source, snapshot)))
        val tasks = data.visibleTasks(now)
        assertEquals(2, tasks.size)
        assertEquals(listOf(TaskStatus.RUNNING, TaskStatus.WAITING), tasks.map { it.status })
        assertEquals("Laptop", tasks.first().device)
        assertEquals("private-task", tasks.first().title)
        assertEquals(617L, tasks.first().tokens)
        assertEquals("test-model", tasks.first().model)
        assertEquals("task-two", tasks.last().title)
        assertEquals("m", tasks.last().model)
        assertEquals(1, data.visibleTasks(now + 28000).size)
        assertTrue(data.visibleTasks(now + 30000).isEmpty())
        assertTrue(Saved(listOf(Connection(source, snapshot, "offline"))).visibleTasks(now).isEmpty())
        for (text in listOf(Json.encodeToString(snapshot), Json.encodeToString(WidgetData.from(data, now)))) {
            for (privateField in listOf("private-task", "task-two", "never-keep", "test-model")) assertFalse(text.contains(privateField))
        }
        assertNull(Json.decodeFromString<Snapshot>(Json.encodeToString(snapshot)).hub?.tasks)
        assertNull(snapshot(device, source.copy(publicStats = true)).hub?.tasks)
    }

    @Test fun aggregateFallbackDoesNotResurrectStaleDeviceOrOldPeriods() {
        assertEquals(1, snapshot().hub?.tasks?.size)
        val device = ""","devices":[{"stale":true,"periods":{"today":{"sessions":{"key":$active}}}}]"""
        assertTrue(snapshot(device).hub!!.tasks!!.isEmpty())
        val mixed = ""","devices":[{"stale":false},{"stale":true,"periods":{"today":{"sessions":{"key":$active}}}}]"""
        assertTrue(snapshot(mixed).hub!!.tasks!!.isEmpty())
    }

    @Test fun explicitLiveStatesDoNotConfuseRecentWaitingAndFinishedWork() {
        fun task(fields: String, offset: Long = 0): LiveTask? {
            val row = wireJson.parseToJsonElement("""{"client":"codex","lastUsedAt":${now + offset},$fields}""").obj()!!
            return taskFromSession(row, null, "PC", now)
        }
        assertEquals(TaskStatus.RECENT, task(""""title":"work"""")?.status)
        assertEquals(TaskStatus.RUNNING, task(""""turnEnded":false""")?.status)
        assertEquals(TaskStatus.WAITING, task(""""waitingForInput":true""")?.status)
        assertNull(task(""""turnEnded":true"""))
        assertNull(task(""""turnEnded":false""", -600001))
        assertNull(task(""""turnEnded":false""", 1000))
        assertNull(task(""""liveActivity":{"state":"idle","observedAt":$now}"""))
        for (flag in listOf("archived","deleted","sourceDeleted"))
            assertNull(task(""""$flag":true,"liveActivity":{"state":"running","observedAt":$now}"""))
    }

    @Test fun fastPollSkipsFullHistoryWithoutLosingChanges() = runBlocking {
        var time = now
        var version = 1
        val fixtures = Fixtures { call ->
            if (call.url.endsWith("/api/history")) """{"daily":[{"date":"2026-07-05","tokens":$version}]}"""
            else """{"periods":{"today":{"totalTokens":$version}},"historyRevision":"r$version"}"""
        }
        val api = Gateway(fixtures) { time }
        val original = api.fetch(source, null)
        version++
        time += 5000
        val fast = api.live(source, original)
        assertEquals(2L, fast.hub!!.today.tokens)
        assertEquals(1L, fast.hub!!.days.single().usage.tokens)
        assertEquals(3, fixtures.calls.size)
        time += 300000
        val next = api.live(source, fast)
        assertEquals(2L, next.hub!!.days.single().usage.tokens)
        assertEquals(5, fixtures.calls.size)
    }

    @Test fun vercelPluginKeepsItsHubIdentityWhileSharingTheDirectServiceName() {
        val account = snapshot(""","limits":{"providers":[
            {"provider":"plugin:vercel-token-pass:pass","accountKey":"instance","windows":[
                {"kind":"billing","label":"Monthly","metric":"credits","remaining":3,"limit":5,"currency":"USD"}]}]}""")
            .accounts.single()
        assertEquals(Service.VERCEL_TOKEN_PASS.title, account.title)
        assertEquals(Service.VERCEL_TOKEN_PASS.provider, account.provider)
        assertEquals("${source.id}/plugin:vercel-token-pass:pass/instance", account.id)
    }

    @Test fun supportsTheInstalledCodingPassPluginIdentifierAndReportsOmissions() {
        val result = snapshot(""","sessionDetailsOmitted":{"today":3},"limits":{"providers":[
            {"provider":"plugin:codingpass:plan","accountKey":"one","windows":[
                {"kind":"billing","label":"Monthly","used":1,"limit":4,"currency":"USD"}]}]}""")
        assertEquals(3L, result.hub?.omittedSessions)
        val account = result.accounts.single()
        assertEquals("CodingPass", account.title)
        assertEquals("codingpass", account.provider)
        assertTrue(account.id.contains("/plugin:codingpass:plan/"))
        assertEquals("每月", account.windows.single().name)
        assertEquals(75.0, account.windows.single().percentLeft)
    }
}
