package com.noop.analytics

import com.noop.data.DailyMetric
import com.noop.protocol.DeviceFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * Faithful Kotlin mirror of Packages/StrandAnalytics/Tests/StrandAnalyticsTests/DailyBriefEngineTests.swift.
 */
class DailyBriefEngineTest {

    private fun metric(
        day: String,
        recovery: Double? = 72.0,
        strain: Double? = 50.0,
        sleepMin: Double? = 450.0,
        hrv: Double? = 65.0,
        rhr: Int? = 54,
        efficiency: Double? = 0.90,
        deepMin: Double? = 90.0,
        remMin: Double? = 100.0,
        resp: Double? = 14.5,
        skinTempDev: Double? = 0.1,
        sleepHrOnly: Boolean? = null,
    ): DailyMetric = DailyMetric(
        deviceId = "test",
        day = day,
        totalSleepMin = sleepMin,
        efficiency = efficiency,
        deepMin = deepMin,
        remMin = remMin,
        lightMin = sleepMin?.let { maxOf(0.0, it - (deepMin ?: 0.0) - (remMin ?: 0.0)) },
        disturbances = 2,
        restingHr = rhr,
        avgHrv = hrv,
        recovery = recovery,
        strain = strain,
        exerciseCount = 1,
        spo2Pct = null,
        skinTempDevC = skinTempDev,
        respRateBpm = resp,
        sleepHrOnly = sleepHrOnly,
    )

    private fun contiguousHistory(days: Int): List<DailyMetric> {
        val pattern = listOf(15.0, 72.0, 18.0, 68.0, 20.0, 75.0, 16.0)
        return (0 until days).map { i ->
            val dayStr = String.format(Locale.US, "2026-03-%02d", i + 1)
            metric(
                day = dayStr,
                recovery = if (i == days - 1) 82.0 else 70.0,
                strain = if (i == days - 1) 35.0 else pattern[i % pattern.size],
                sleepMin = if (i == days - 1) 460.0 else 470.0,
                hrv = if (i == days - 1) 74.0 else 62.0,
                rhr = if (i == days - 1) 52 else 55,
            )
        }
    }

    @Test
    fun emptyDaysYieldsEmptyBriefAndEmptyPromptContext() {
        val brief = DailyBriefEngine.build(
            DailyBriefEngine.Inputs(days = emptyList(), deviceFamily = DeviceFamily.WHOOP5),
        )
        assertFalse(brief.hasData)
        assertEquals("", DailyBriefEngine.promptContext(brief))
        assertEquals(CoachSuggestions.fallback, CoachSuggestions.smartSuggestions(brief))
    }

    @Test
    fun richHistorySynthesizesAllEnginesAndPromptContext() {
        val history = contiguousHistory(days = 20)
        val brief = DailyBriefEngine.build(
            DailyBriefEngine.Inputs(
                days = history,
                today = "2026-03-20",
                deviceFamily = DeviceFamily.WHOOP5,
                profileAge = 30,
                targetWakeMinuteOfDay = 420,
                todayHrSampleCount = 5000,
                hasImportedHistory = false,
            ),
        )
        assertTrue(brief.hasData)
        assertEquals("2026-03-20", brief.day)
        assertTrue(brief.trainingLoad.isAvailable)
        assertNotNull(brief.recoveryForecast)
        assertEquals(EffortTargetEngine.Zone.PEAK_PUSH, brief.effortTarget.zone)
        assertEquals(EffortTargetEngine.Status.UNDER_TARGET, brief.effortTarget.status)
        assertTrue(brief.sleepPlan.targetTimeInBedMinutes > brief.sleepPlan.targetAsleepMinutes)

        val ctx = DailyBriefEngine.promptContext(brief)
        assertTrue(ctx.contains("SYNTHESIZED ON-DEVICE INTELLIGENCE"))
        assertTrue(ctx.contains("Daily Effort Target (0-100):"))
        assertTrue(ctx.contains("Training Load (42d/7d):"))
        assertTrue(ctx.contains("Tonight's Sleep Plan:"))
        assertTrue(ctx.contains("Tomorrow's Charge Estimate:"))
        assertTrue(ctx.contains("Data Completeness (WHOOP 5.0/MG):"))
        assertTrue(ctx.contains("spo2ImportOnly"))

        val smart = CoachSuggestions.smartSuggestions(brief)
        assertTrue(smart.first().contains("Effort target"))
        assertEquals("Analyse my sleep", smart.last())

        val followUps = CoachSuggestions.followUpSuggestions(brief)
        assertEquals(4, followUps.size)
        assertTrue("Plan my training load for the next 7 days" in followUps)
    }

    @Test
    fun whoop5CalibratingSurfacesCalibrationSuggestion() {
        val single = listOf(
            metric(day = "2026-03-01", recovery = null, strain = 30.0, sleepMin = 420.0, hrv = 60.0, rhr = 55),
        )
        val brief = DailyBriefEngine.build(
            DailyBriefEngine.Inputs(
                days = single,
                deviceFamily = DeviceFamily.WHOOP5,
                todayHrSampleCount = 900,
                hasImportedHistory = false,
            ),
        )
        assertEquals(EffortTargetEngine.Zone.CALIBRATING, brief.effortTarget.zone)
        assertEquals(DataCompletenessAdvisor.Tier.CALIBRATING, brief.completeness.tier)
        val smart = CoachSuggestions.smartSuggestions(brief)
        assertEquals("Why is my Charge still calibrating on WHOOP 5.0?", smart.first())
    }
}
