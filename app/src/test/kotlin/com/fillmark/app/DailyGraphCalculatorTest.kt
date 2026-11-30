package com.fillmark.app

import com.fillmark.app.core.DisplayUnit
import com.fillmark.app.data.local.entity.HydrationRecordEntity
import com.fillmark.app.domain.DailyGraphCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class DailyGraphCalculatorTest {

    private val zoneId = ZoneId.of("UTC")
    private val testDate = LocalDate.of(2026, 11, 7)

    private fun timeToMillis(hour: Int, minute: Int): Long {
        return testDate.atTime(LocalTime.of(hour, minute))
            .atZone(zoneId)
            .toInstant()
            .toEpochMilli()
    }

    private fun createRecord(id: String, hour: Int, minute: Int, volumeMl: Double): HydrationRecordEntity {
        return HydrationRecordEntity(
            id = id,
            timestamp = timeToMillis(hour, minute),
            volumeMl = volumeMl,
            hydrationFactor = 1.0,
            drinkType = "Water",
            iconKey = "water_drop",
            lastModified = timeToMillis(hour, minute)
        )
    }

    @Test
    fun testCumulativeMode_withEntries() {
        val records = listOf(
            createRecord("1", 9, 0, 300.0),
            createRecord("2", 12, 0, 500.0),
            createRecord("3", 16, 0, 400.0)
        )

        val result = DailyGraphCalculator.calculate(
            records = records,
            date = testDate,
            zoneId = zoneId,
            targetMl = 2400.0,
            wakingHoursStart = "07:00",
            wakingHoursEnd = "23:00",
            wakingPacingEnabled = true,
            displayUnit = DisplayUnit.METRIC_ML
        )

        assertTrue(result.hasTarget)
        assertEquals(2400.0, result.targetVolumeMl, 0.01)
        assertEquals(7.0f, result.wakingHoursStart ?: 0f, 0.01f)
        assertEquals(23.0f, result.wakingHoursEnd ?: 0f, 0.01f)
        assertEquals(1200.0, result.totalIntakeMl, 0.01)
        assertTrue(result.hasEntries)

        // Points: starts at 0.0, then 3 entries
        assertEquals(4, result.points.size)
        // Point 0: 0h, 0ml
        assertEquals(0.0f, result.points[0].hourOfDay, 0.01f)
        assertEquals(0.0, result.points[0].value, 0.01)
        // Point 1: 9h, 300ml
        assertEquals(9.0f, result.points[1].hourOfDay, 0.01f)
        assertEquals(300.0, result.points[1].value, 0.01)
        // Point 2: 12h, 800ml
        assertEquals(12.0f, result.points[2].hourOfDay, 0.01f)
        assertEquals(800.0, result.points[2].value, 0.01)
        // Point 3: 16h, 1200ml
        assertEquals(16.0f, result.points[3].hourOfDay, 0.01f)
        assertEquals(1200.0, result.points[3].value, 0.01)
    }

    @Test
    fun testCumulativeMode_noEntries() {
        val result = DailyGraphCalculator.calculate(
            records = emptyList(),
            date = testDate,
            zoneId = zoneId,
            targetMl = 2500.0,
            wakingHoursStart = "07:00",
            wakingHoursEnd = "23:00",
            wakingPacingEnabled = true,
            displayUnit = DisplayUnit.METRIC_ML
        )

        assertTrue(result.hasTarget)
        assertFalse(result.hasEntries)
        assertEquals(1, result.points.size)
        assertEquals(0.0f, result.points[0].hourOfDay, 0.01f)
        assertEquals(0.0, result.points[0].value, 0.01)
    }

    @Test
    fun testCumulativeMode_noWakingHours() {
        val result = DailyGraphCalculator.calculate(
            records = emptyList(),
            date = testDate,
            zoneId = zoneId,
            targetMl = 2400.0,
            wakingHoursStart = "07:00",
            wakingHoursEnd = "23:00",
            wakingPacingEnabled = false,
            displayUnit = DisplayUnit.METRIC_ML
        )

        assertTrue(result.hasTarget)
        assertNull(result.wakingHoursStart)
        assertNull(result.wakingHoursEnd)
    }

    @Test
    fun testCumulativeMode_noTarget() {
        val records = listOf(createRecord("1", 10, 0, 500.0))
        val result = DailyGraphCalculator.calculate(
            records = records,
            date = testDate,
            zoneId = zoneId,
            targetMl = 0.0,
            wakingHoursStart = "07:00",
            wakingHoursEnd = "23:00",
            wakingPacingEnabled = true,
            displayUnit = DisplayUnit.METRIC_ML
        )

        assertFalse(result.hasTarget)
        assertEquals(0.0, result.targetVolumeMl, 0.01)
    }

    @Test
    fun testCumulative_clusteringWithin5Minutes() {
        val records = listOf(
            createRecord("1", 10, 0, 250.0),
            createRecord("2", 10, 2, 250.0) // 2 minutes later -> clustered to 500ml at 10:02
        )

        val result = DailyGraphCalculator.calculate(
            records = records,
            date = testDate,
            zoneId = zoneId,
            targetMl = 2400.0,
            wakingHoursStart = "07:00",
            wakingHoursEnd = "23:00",
            wakingPacingEnabled = true,
            displayUnit = DisplayUnit.METRIC_ML
        )

        // Baseline (0.0h, 0.0) + 1 clustered drink event at 10:02 (500ml)
        assertEquals(2, result.points.size)
        assertEquals(0.0f, result.points[0].hourOfDay, 0.01f)
        assertEquals(0.0, result.points[0].value, 0.01)
        assertEquals(10.0f + 2.0f / 60.0f, result.points[1].hourOfDay, 0.01f)
        assertEquals(500.0, result.points[1].value, 0.01)
        assertEquals(500.0, result.totalIntakeMl, 0.01)
    }
}

