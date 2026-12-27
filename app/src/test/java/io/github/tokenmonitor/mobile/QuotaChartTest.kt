package io.github.tokenmonitor.mobile

import io.github.tokenmonitor.mobile.model.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class QuotaChartTest {
    private val end = LocalDate.of(2026, 1, 3)
    private fun row(ago: Long, vararg windows: Window, spend: Spend? = null, time: Long = 1) =
        QuotaRecord(end.minusDays(ago).toString(), time, windows.toList(), spend)

    @Test fun calendarKeepsGapsZerosAndLatestReadingAcrossYearBoundary() {
        val chart = listOf(
            row(5, Window("短时", 12.0)), row(2, Window("周", 0.0)),
            row(0, Window("周", 20.0), Window("短时", 61.0), time = 2),
            row(0, Window("周", 99.0)), row(14, Window("过期", 10.0)),
        ).quotaChart(end)
        assertEquals(14, chart.days.size)
        assertEquals("2025-12-21", chart.days.first().date.toString())
        assertNull(chart.days[12].record)
        assertEquals(listOf("周剩余", "短时剩余"), chart.series.map { it.title })
        val week = chart.series.first()
        assertEquals(0.0, week.low, 0.0)
        assertEquals(100.0, week.high, 0.0)
        assertEquals("0%", week.points[11]?.label)
        assertNull(week.points[12])
        assertEquals("20%", week.points[13]?.label)
        assertEquals(.2f, week.fraction(20.0), .001f)
        assertNull(chart.series.last().points[11])
        assertEquals(2, chart.series.last().points.count { it != null })
    }

    @Test fun balanceAndSpendUseTheirOwnUnitsAndCanCrossZero() {
        fun credits(value: Double, currency: String) =
            Window("余额", 83.0, remaining = value, metric = Metric.CREDITS, currency = currency)
        val chart = listOf(
            row(1, credits(-2.0, "USD"), spend = Spend("USD", today = 0.0)),
            row(0, credits(3.0, "CNY"), credits(6.0, "USD"),
                Window("额外", 80.0, used = 1.75, currency = "USD", metric = Metric.SPEND),
                Window("短时", 24.0, remaining = 48.0, currency = "CNY"),
                spend = Spend("USD", today = 2.5, week = 6.0, month = 8.0, lifetime = 12.0)),
        ).quotaChart(end, 7)
        val usd = chart.series.single { it.title == "余额" && it.currency == "USD" }
        assertEquals(.25f, usd.fraction(0.0), .0001f)
        assertEquals("$-2.00", usd.points[5]?.label)
        assertEquals("$6.00", usd.points[6]?.label)
        assertFalse(usd.bars)
        assertNull(chart.series.first().points[5])
        assertEquals("¥3.00", chart.series.first().points[6]?.label)
        assertEquals("24%", chart.series.single { it.percent }.points[6]?.label)
        val bars = chart.series.filter { it.bars }
        assertEquals(listOf(1.75, 2.5, 6.0, 8.0, 12.0), bars.map { it.points[6]?.value })
        assertTrue(bars.all { it.low == 0.0 })
        assertEquals("$0.00", bars[1].points[5]?.label)
    }

    @Test fun readingsAreNotConvertedToSpendingOrUnlimitedPercentages() {
        val chart = listOf(
            row(1, Window("用量", 40.0)),
            row(0, Window("用量", unlimited = true), Window("其他", 0.0), Window("其他", 53.0),
                Window("余额", remaining = 0.0, metric = Metric.CREDITS),
                Window("已用比例", 40.0, metric = Metric.SPEND)),
        ).quotaChart(end)
        val unlimited = chart.series.first().points.last()
        assertEquals("不限量", unlimited?.label)
        assertNull(unlimited?.value)
        assertEquals(40.0, chart.series.first().points[12]?.value)
        assertEquals(listOf("0%", "53%"), chart.series.filter { it.title.startsWith("其他") }.map { it.points.last()?.label })
        assertEquals(0f, chart.series.single { it.title == "余额" }.fraction(0.0), 0f)
        assertEquals("60%", chart.series.single { it.bars }.points.last()?.label)
        assertTrue(listOf(row(0, spend = Spend("CNY", month = 20.0))).quotaChart(end).series.single().bars)
    }
}
