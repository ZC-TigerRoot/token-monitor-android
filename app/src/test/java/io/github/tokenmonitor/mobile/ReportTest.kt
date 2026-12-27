package io.github.tokenmonitor.mobile

import io.github.tokenmonitor.mobile.model.*
import io.github.tokenmonitor.mobile.widget.WidgetData
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

class ReportTest {
    private val day = LocalDate.of(2026, 12, 27)
    private val now = day.atTime(11, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val month = YearMonth.from(day)
    private val demo by lazy { Examples.data(now) }

    @Test fun fullIntervalsOnlyAndNeverTreatMissingCostsAsFree() {
        val start = day.minusDays(6)
        val days = (0L..13L).map { i ->
            Day(day.minusDays(i).toString(), Usage(if (i < 7) 100 else 50, if (i < 7) 12.0 else 6.0),
                2000, if (i < 7) 2 else 0)
        }
        assertEquals("+100%", days.comparePeriods(start, day, 0)?.label)
        assertEquals("+100%", days.comparePeriods(start, day, 1)?.label)
        assertEquals("持平", days.comparePeriods(start, day, 2)?.label)
        assertEquals("上期为零", days.comparePeriods(start, day, 3)?.label)
        assertNull(days.drop(1).comparePeriods(start, day, 0))
        assertNull((days.drop(1) + days[0].copy(usage = Usage(10, null))).comparePeriods(start, day, 1))
        assertNull((days.drop(1) + days[0].copy(usage = Usage(10, 3.0, unpriced = 4))).comparePeriods(start, day, 1))
        assertEquals("−50%", days.reversed().mapIndexed { i, row -> row.copy(date = days[i].date) }
            .comparePeriods(start, day, 0)?.label)
    }

    @Test fun leapMonthAndCurrentMonthUseComparableCalendarDays() {
        val feb = YearMonth.of(2024, 2)
        val march = feb.plusMonths(1)
        val days = (1..29).map { Day(feb.atDay(it).toString(), Usage(1)) } +
            (1..31).map { Day(march.atDay(it).toString(), Usage(if (it > 29) 1000 else 2)) }
        assertEquals(PeriodDelta(58.0, 29.0), days.monthDelta(march, march.atEndOfMonth(), 0))
        assertEquals(PeriodDelta(8.0, 4.0), days.monthDelta(march, march.atDay(4), 0))
        assertNull(days.drop(1).monthDelta(march, march.atDay(4), 0))
    }

    @Test fun monthlyReportPrefersAuthoritativeTotalsAndReflectsUserOptions() {
        val baseline = demo.monthlyReport(month, day, true)!!
        assertTrue(baseline.sample)
        assertEquals(demo.hub!!.month!!.tokens, baseline.tokens)
        assertTrue(baseline.rank.isNotEmpty())
        assertNotNull(baseline.costLabel)
        assertEquals(demo.hub!!.today.tokens, baseline.series[26])
        assertNull(baseline.series[27])
        assertTrue(month in demo.reportMonths())
        val config = ReportOptions(showCost = false, showRanking = false, showComparison = false)
        val info = demo.copy(options = MonitorOptions(report = config)).monthlyReport(month, day, false)!!
        assertNull(info.costLabel)
        assertTrue(info.rank.isEmpty())
        assertNull(info.comparison)
        assertNull(demo.monthlyReport(month.plusMonths(1), day, false))
    }

    @Test fun explicitExportSchemaNeverWritesCredentialsOrArbitraryStrings() {
        val secret = "SHOULD_NEVER_LEAK"
        val source = Source(Service.CUSTOM, secret, name = secret, url = "https://$secret.invalid", secret = secret)
        val window = Window("=HYPERLINK($secret)", 15.0, remaining = 234.0, currency = "USD", detail = secret)
        val account = Account(secret, secret, secret, secret, windows = listOf(window), spend = Spend("USD", 12.0))
        val link = Connection(source, Snapshot(now, accounts = listOf(account))).withRecordsFrom(null)
        val rows = demo.copy(connections = demo.connections + link).reportRows(month)
        assertTrue(rows.all { it.date.startsWith("2026-12") })
        assertTrue(rows.any { it.remaining == 234.0 })
        assertTrue(rows.any { it.kind == "spend" && it.used == 12.0 })
        val json = ByteArrayOutputStream().also { writeReportRows(rows, ReportFormat.JSON, it) }.toString("UTF-8")
        val csv = ByteArrayOutputStream().also { writeReportRows(rows, ReportFormat.CSV, it) }.toString("UTF-8")
        for (word in listOf(secret, "HYPERLINK", "优化首页加载速度", "MacBook Pro", "personal", "local-example")) {
            assertFalse(json.contains(word))
            assertFalse(csv.contains(word))
        }
        assertEquals(rows, Json.decodeFromString<List<ReportRow>>(json))
        assertEquals(rows.size + 1, csv.trimEnd().lines().size)
        assertTrue(csv.startsWith("\uFEFFkind,date,tokens,estimatedUsd"))
        val quoting = ByteArrayOutputStream().also {
            writeReportRows(listOf(ReportRow("quota", "date", service = "=\"1,2\"")), ReportFormat.CSV, it)
        }.toString("UTF-8")
        assertTrue(quoting.contains("\"'=\"\"1,2\"\"\""))
    }

    @Test fun privacyMaskCoversDevicesHistoryTasksProfilesWidgetAndAllExportFormats() {
        val original = demo.copy(options = MonitorOptions(privacy = true, alerts = AlertSettings(dailyBudget = 234.51)))
        val data = original.privateView()
        val reports = original.reportRows(null)
        assertTrue(reports.none { it.estimatedUsd != null || it.remaining != null || it.used != null || it.currency != null })
        assertTrue(reports.any { it.remainingPct != null })
        assertNull(original.monthlyReport(month, day, true)?.costLabel)
        assertTrue(original.monthlyReport(month, day, true)!!.rank.isEmpty())
        assertNull(data.hub!!.privateData)
        assertTrue(data.hub!!.devices.isEmpty())
        assertTrue(data.visibleTasks(now).all { it.title.startsWith("任务 ") && it.session?.cost == null })
        assertTrue(data.hub!!.calendar().none { it.usage.cost != null })
        assertNull(data.options.alerts.dailyBudget)
        val text = Json.encodeToString(data) + Json.encodeToString(WidgetData.from(original, now))
        for (word in listOf("8.74", "86.4", "MacBook Pro", "示例服务器", "234.51", "personal")) assertFalse(word, text.contains(word))
        assertEquals(8.74, original.hub!!.today.cost)
    }
}
