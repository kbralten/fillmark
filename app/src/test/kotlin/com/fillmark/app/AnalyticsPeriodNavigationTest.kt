package com.fillmark.app

import com.fillmark.app.core.DisplayUnit
import com.fillmark.app.data.local.entity.HydrationRecordEntity
import com.fillmark.app.domain.DailyGraphCalculator
import com.fillmark.app.ui.analytics.AnalyticsViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class AnalyticsPeriodNavigationTest {

    private val zoneId = ZoneId.of("UTC")
    private val today = LocalDate.of(2026, 11, 7)

    @Test
    fun testPastDayCalculation() {
        val yesterday = today.minusDays(1)
        val yesterdayRecord = HydrationRecordEntity(
            id = "yest1",
            timestamp = yesterday.atTime(10, 0).atZone(zoneId).toInstant().toEpochMilli(),
            volumeMl = 500.0,
            hydrationFactor = 1.0,
            drinkType = "Water",
            iconKey = "water_drop",
            lastModified = yesterday.atTime(10, 0).atZone(zoneId).toInstant().toEpochMilli()
        )

        val result = DailyGraphCalculator.calculate(
            records = listOf(yesterdayRecord),
            date = yesterday,
            zoneId = zoneId,
            targetMl = 2500.0,
            wakingHoursStart = "07:00",
            wakingHoursEnd = "23:00",
            wakingPacingEnabled = true,
            displayUnit = DisplayUnit.METRIC_ML
        )

        assertTrue(result.hasEntries)
        assertFalse(result.isToday)
        assertEquals(500.0, result.totalIntakeMl, 0.01)
        assertEquals(2, result.points.size)
        assertEquals(0.0, result.points[0].value, 0.01)
        assertEquals(500.0, result.points[1].value, 0.01)
        assertEquals(10.0f, result.points[1].hourOfDay, 0.01f)
    }

    @Test
    fun testTodayExcludesPastDayRecords() {
        val yesterday = today.minusDays(1)
        val yesterdayRecord = HydrationRecordEntity(
            id = "yest1",
            timestamp = yesterday.atTime(10, 0).atZone(zoneId).toInstant().toEpochMilli(),
            volumeMl = 500.0,
            hydrationFactor = 1.0,
            drinkType = "Water",
            iconKey = "water_drop",
            lastModified = yesterday.atTime(10, 0).atZone(zoneId).toInstant().toEpochMilli()
        )

        val result = DailyGraphCalculator.calculate(
            records = listOf(yesterdayRecord),
            date = today,
            zoneId = zoneId,
            targetMl = 2500.0,
            wakingHoursStart = "07:00",
            wakingHoursEnd = "23:00",
            wakingPacingEnabled = true,
            displayUnit = DisplayUnit.METRIC_ML
        )

        // Today has 0 entries because the record was from yesterday
        assertEquals(0.0, result.totalIntakeMl, 0.01)
        assertEquals(1, result.points.size) // only baseline (0,0)
    }

    @Test
    fun testIsTodayFlagForCurrentDate() {
        val realToday = LocalDate.now(zoneId)
        val result = DailyGraphCalculator.calculate(
            records = emptyList(),
            date = realToday,
            zoneId = zoneId,
            targetMl = 2500.0,
            wakingHoursStart = "07:00",
            wakingHoursEnd = "23:00",
            wakingPacingEnabled = true,
            displayUnit = DisplayUnit.METRIC_ML
        )
        assertTrue(result.isToday)
    }

    @Test
    fun testMultiWeekSummaryCountsActualDaysGoalMetAndPerDayTargets() {
        // 1 week period ending on 2026-11-07 (2026-11-01 through 2026-11-07)
        // Default target 2000 ml, with Nov 3 overridden to 1500 ml
        fun recordOn(date: LocalDate, ml: Double) = HydrationRecordEntity(
            id = date.toString(),
            timestamp = date.atTime(12, 0).atZone(zoneId).toInstant().toEpochMilli(),
            volumeMl = ml,
            hydrationFactor = 1.0,
            drinkType = "WATER",
            iconKey = null,
            lastModified = 1000L
        )

        val records = listOf(
            recordOn(LocalDate.of(2026, 11, 1), 2200.0), // meets 2000 -> YES
            recordOn(LocalDate.of(2026, 11, 2), 2000.0), // meets 2000 -> YES
            recordOn(LocalDate.of(2026, 11, 3), 1600.0), // meets custom 1500 -> YES
            recordOn(LocalDate.of(2026, 11, 4), 1000.0)  // below 2000 -> NO
        )

        val targetsMap = mapOf(
            LocalDate.of(2026, 11, 3).format(DateTimeFormatter.ISO_LOCAL_DATE) to 1500.0
        )

        val summary = AnalyticsViewModel.computeMultiWeekSummary(
            records = records,
            numWeeks = 1,
            offset = 0,
            today = today,
            zoneId = zoneId,
            defaultTargetMl = 2000.0,
            allTargetsMap = targetsMap
        )

        // Previously `met * 7` would have reported 0 or 7 instead of actual 3 days
        assertEquals(3, summary.daysGoalMet)
        assertEquals(7, summary.totalDays)
        assertEquals(6800.0, summary.totalVolumeMl, 0.01)
        assertEquals(6800.0 / 7.0, summary.averageDailyVolumeMl, 0.01)
        assertEquals(1, summary.bars.size)
        // Average target for the week = (6 * 2000 + 1500) / 7
        assertEquals((6 * 2000.0 + 1500.0) / 7.0, summary.bars[0].targetMl, 0.01)
    }

    @Test
    fun `52-week multi-week summary aggregates ~5000 records accurately`() {
        val zone = java.time.ZoneId.of("UTC")
        val today = java.time.LocalDate.of(2026, 11, 22) // Sunday -> exact 52-week alignment
        val numWeeks = 52
        val totalDays = numWeeks * 7 // 364 days
        val startDate = today.minusDays((totalDays - 1).toLong())

        // Generate 14 records per day (~5,096 records total): alternating 150ml and 160ml -> 2170ml/day on even days, 14*100=1400ml on odd days
        val records = ArrayList<com.fillmark.app.data.local.entity.HydrationRecordEntity>(totalDays * 14)
        var expectedTotalMl = 0.0
        var expectedGoalMetDays = 0
        for (dayIdx in 0 until totalDays) {
            val date = startDate.plusDays(dayIdx.toLong())
            val isGoalMetDay = dayIdx % 2 == 0
            val perRecordMl = if (isGoalMetDay) 155.0 else 100.0 // 14 * 155 = 2170 >= 2000; 14 * 100 = 1400 < 2000
            if (isGoalMetDay) expectedGoalMetDays++
            val baseMillis = date.atStartOfDay(zone).toInstant().toEpochMilli()
            for (r in 0 until 14) {
                records.add(
                    com.fillmark.app.data.local.entity.HydrationRecordEntity(
                        id = "rec-$dayIdx-$r",
                        timestamp = baseMillis + (r + 1) * 3_600_000L,
                        volumeMl = perRecordMl,
                        hydrationFactor = 1.0,
                        drinkType = "WATER"
                    )
                )
                expectedTotalMl += perRecordMl
            }
        }

        val summary = com.fillmark.app.ui.analytics.AnalyticsViewModel.computeMultiWeekSummary(
            records = records,
            numWeeks = numWeeks,
            offset = 0,
            today = today,
            zoneId = zone,
            defaultTargetMl = 2000.0,
            allTargetsMap = emptyMap(),
            hydrationFactorsEnabled = true
        )

        assertEquals(totalDays, summary.totalDays)
        assertEquals(expectedGoalMetDays, summary.daysGoalMet)
        assertEquals(expectedTotalMl, summary.totalVolumeMl, 0.01)
        assertEquals(expectedTotalMl / totalDays.toDouble(), summary.averageDailyVolumeMl, 0.01)
        assertEquals(numWeeks, summary.bars.size)
        summary.bars.forEach { bar ->
            assertEquals(2000.0, bar.targetMl, 0.01)
        }
    }

    private fun recordOn(date: LocalDate, ml: Double, idSuffix: String = "") = HydrationRecordEntity(
        id = "$date$idSuffix",
        timestamp = date.atTime(12, 0).atZone(zoneId).toInstant().toEpochMilli(),
        volumeMl = ml,
        hydrationFactor = 1.0,
        drinkType = "WATER",
        iconKey = null,
        lastModified = 1000L
    )

    @Test
    fun `daily period summary ignores leading empty days but keeps mid and trailing empty days`() {
        // 7-day window: Nov 1..Nov 7 (today = Nov 7).
        // First log on Nov 5 (Nov 1..4 are leading 0-entry days -> ignored).
        // Nov 5: 2200ml (met), Nov 6: 0ml (mid-period gap -> counted), Nov 7: 1400ml (not met).
        val start = LocalDate.of(2026, 11, 1)
        val end = LocalDate.of(2026, 11, 7)
        val records = listOf(
            recordOn(LocalDate.of(2026, 11, 5), 2200.0),
            recordOn(LocalDate.of(2026, 11, 7), 1400.0)
        )

        val summary = AnalyticsViewModel.computeDailyPeriodSummary(
            records = records,
            periodStart = start,
            periodEnd = end,
            today = today,
            zoneId = zoneId,
            defaultTargetMl = 2000.0,
            allTargetsMap = emptyMap(),
            labelForDate = { d, _ -> d.dayOfMonth.toString() }
        )

        assertEquals(7, summary.bars.size)
        assertEquals(3, summary.totalDays)
        assertEquals(1, summary.daysGoalMet)
        assertEquals(3600.0, summary.totalVolumeMl, 0.01)
        assertEquals(3600.0 / 3.0, summary.averageDailyVolumeMl, 0.01)
        assertEquals(2, summary.periodRecords.size)
    }

    @Test
    fun `daily period summary ignores future days and future-dated records`() {
        // Period Nov 4..Nov 10 while today is Nov 7 (Nov 8..10 are future days).
        val start = LocalDate.of(2026, 11, 4)
        val end = LocalDate.of(2026, 11, 10)
        val records = listOf(
            recordOn(LocalDate.of(2026, 11, 5), 2000.0),
            recordOn(LocalDate.of(2026, 11, 6), 2500.0),
            recordOn(LocalDate.of(2026, 11, 9), 5000.0) // future record -> ignored
        )

        val summary = AnalyticsViewModel.computeDailyPeriodSummary(
            records = records,
            periodStart = start,
            periodEnd = end,
            today = today,
            zoneId = zoneId,
            defaultTargetMl = 2000.0,
            allTargetsMap = emptyMap(),
            labelForDate = { d, _ -> d.dayOfMonth.toString() }
        )

        // Active range is Nov 5..Nov 7 (3 days), ignoring leading Nov 4 and future Nov 8..10.
        assertEquals(7, summary.bars.size)
        assertEquals(0.0, summary.bars[5].valueMl, 0.01) // Nov 9 bar ignores future record
        assertEquals(3, summary.totalDays)
        assertEquals(2, summary.daysGoalMet)
        assertEquals(4500.0, summary.totalVolumeMl, 0.01)
        assertEquals(4500.0 / 3.0, summary.averageDailyVolumeMl, 0.01)
        assertEquals(2, summary.periodRecords.size)
    }

    @Test
    fun `daily period summary with zero entries returns zero days and zero average`() {
        val summary = AnalyticsViewModel.computeDailyPeriodSummary(
            records = emptyList(),
            periodStart = today.minusDays(6),
            periodEnd = today,
            today = today,
            zoneId = zoneId,
            defaultTargetMl = 2000.0,
            allTargetsMap = emptyMap(),
            labelForDate = { d, _ -> d.dayOfMonth.toString() }
        )

        assertEquals(7, summary.bars.size)
        assertEquals(0, summary.totalDays)
        assertEquals(0, summary.daysGoalMet)
        assertEquals(0.0, summary.totalVolumeMl, 0.01)
        assertEquals(0.0, summary.averageDailyVolumeMl, 0.01)
        assertTrue(summary.periodRecords.isEmpty())
    }

    @Test
    fun `multi-week summary started mid-year ignores leading empty weeks and leading empty days`() {
        // 52-week period ending on today (Nov 7). User started 10 days ago (Oct 29).
        // First active week (Oct 25..Oct 31) has 3 active days (Oct 29, 30, 31).
        // Final week (Nov 1..Nov 7) has 7 active days. Total active = 10 days.
        val oct29 = today.minusDays(9)
        val oct30 = today.minusDays(8)
        val nov7 = today
        val records = listOf(
            recordOn(oct29, 2400.0), // met
            recordOn(oct30, 2100.0), // met
            recordOn(nov7, 1500.0)   // not met
        )

        val summary = AnalyticsViewModel.computeMultiWeekSummary(
            records = records,
            numWeeks = 52,
            offset = 0,
            today = today,
            zoneId = zoneId,
            defaultTargetMl = 2000.0,
            allTargetsMap = emptyMap()
        )

        assertEquals(52, summary.bars.size)
        assertEquals(10, summary.totalDays)
        assertEquals(2, summary.daysGoalMet)
        assertEquals(6000.0, summary.totalVolumeMl, 0.01)
        assertEquals(6000.0 / 10.0, summary.averageDailyVolumeMl, 0.01)
        // Week 50 (index 50): Oct 25..Oct 31 -> 3 active days, 4500ml -> 1500ml/day
        assertEquals(4500.0 / 3.0, summary.bars[50].valueMl, 0.01)
        // Week 51 (index 51): Nov 1..Nov 7 -> 7 active days, 1500ml -> 1500/7 ml/day
        assertEquals(1500.0 / 7.0, summary.bars[51].valueMl, 0.01)
    }

    @Test
    fun `multi-week summary ignores future days in final week`() {
        // 2-week window ending on Nov 10 while today is Nov 7:
        // Week 0: Oct 28..Nov 3, Week 1: Nov 4..Nov 10 (Nov 8..10 are future).
        // First log on Nov 2 -> active range is Nov 2..Nov 7 (2 days in Week 0, 4 days in Week 1).
        val endOfPeriod = LocalDate.of(2026, 11, 10)
        val records = listOf(
            recordOn(LocalDate.of(2026, 11, 2), 2000.0), // met
            recordOn(LocalDate.of(2026, 11, 3), 2200.0), // met
            recordOn(LocalDate.of(2026, 11, 5), 2400.0), // met
            recordOn(LocalDate.of(2026, 11, 9), 9000.0)  // future -> ignored
        )

        val summary = AnalyticsViewModel.computeMultiWeekSummary(
            records = records,
            numWeeks = 2,
            offset = 0,
            today = today,
            zoneId = zoneId,
            defaultTargetMl = 2000.0,
            allTargetsMap = emptyMap(),
            endOfPeriod = endOfPeriod
        )

        assertEquals(2, summary.bars.size)
        assertEquals(6, summary.totalDays)
        assertEquals(3, summary.daysGoalMet)
        assertEquals(6600.0, summary.totalVolumeMl, 0.01)
        assertEquals(6600.0 / 6.0, summary.averageDailyVolumeMl, 0.01)
        assertEquals(4200.0 / 2.0, summary.bars[0].valueMl, 0.01)
        assertEquals(2400.0 / 4.0, summary.bars[1].valueMl, 0.01)
    }

    @Test
    fun `multi-week summary with zero entries returns zero days and zero average`() {
        val summary = AnalyticsViewModel.computeMultiWeekSummary(
            records = emptyList(),
            numWeeks = 12,
            offset = 0,
            today = today,
            zoneId = zoneId,
            defaultTargetMl = 2000.0,
            allTargetsMap = emptyMap()
        )

        assertEquals(12, summary.bars.size)
        assertEquals(0, summary.totalDays)
        assertEquals(0, summary.daysGoalMet)
        assertEquals(0.0, summary.totalVolumeMl, 0.01)
        assertEquals(0.0, summary.averageDailyVolumeMl, 0.01)
    }
}

