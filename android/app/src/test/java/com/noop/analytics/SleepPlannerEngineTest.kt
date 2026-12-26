package com.noop.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Faithful Kotlin mirror of Packages/StrandAnalytics/Tests/StrandAnalyticsTests/SleepPlannerEngineTests.swift.
 */
class SleepPlannerEngineTest {

    @Test
    fun baselineScheduleAccountsForEfficiencyAndWindDown() {
        val plan = SleepPlannerEngine.plan(
            SleepPlannerEngine.Inputs(
                baseNeedMinutes = 480.0,
                sleepDebtMinutes = 0.0,
                todayEffort = 45.0,
                recentMeanEffort = 50.0,
                targetWakeMinuteOfDay = 420, // 07:00
                recentSleepEfficiency = 0.90,
                circadianTempMinHour = null,
                windDownLeadMinutes = 30,
            ),
        )
        assertEquals(SleepPlannerEngine.Mode.BASELINE, plan.mode)
        assertEquals(0, plan.debtRepaymentMinutes)
        assertEquals(0, plan.strainSleepBumpMinutes)
        assertEquals(480, plan.targetAsleepMinutes)
        assertEquals(533, plan.targetTimeInBedMinutes)
        assertEquals(53, plan.awakeBufferMinutes)
        assertEquals(1327, plan.recommendedBedtimeMinuteOfDay) // 22:07
        assertEquals(1297, plan.windDownStartMinuteOfDay)      // 21:37
        assertEquals(-1, plan.bedtimeDayShift)
        assertEquals(-1, plan.windDownDayShift)
        assertNull(plan.circadianDeltaMinutes)
    }

    @Test
    fun combinedDebtAndStrainRecoveryWithCircadianAlignment() {
        val plan = SleepPlannerEngine.plan(
            SleepPlannerEngine.Inputs(
                baseNeedMinutes = 480.0,
                sleepDebtMinutes = 120.0,
                todayEffort = 80.0,
                recentMeanEffort = 50.0,
                targetWakeMinuteOfDay = 420,
                recentSleepEfficiency = 0.85,
                circadianTempMinHour = 4.5, // biological wake 07:00 -> matches planned wake
                windDownLeadMinutes = 30,
            ),
        )
        assertEquals(SleepPlannerEngine.Mode.COMBINED_RECOVERY, plan.mode)
        assertEquals(60, plan.debtRepaymentMinutes)
        assertEquals(23, plan.strainSleepBumpMinutes)
        assertEquals(563, plan.targetAsleepMinutes)
        assertEquals(662, plan.targetTimeInBedMinutes)
        assertEquals(1198, plan.recommendedBedtimeMinuteOfDay) // 19:58
        assertEquals(1168, plan.windDownStartMinuteOfDay)      // 19:28
        assertEquals(0, plan.circadianDeltaMinutes)
    }

    @Test
    fun capsPreventUnrealisticSingleNightTargets() {
        val plan = SleepPlannerEngine.plan(
            SleepPlannerEngine.Inputs(
                baseNeedMinutes = 600.0,
                sleepDebtMinutes = 300.0,
                todayEffort = 100.0,
                recentMeanEffort = 20.0,
                targetWakeMinuteOfDay = 480,
                recentSleepEfficiency = 0.50, // clamped to minEfficiencyForPlan
            ),
        )
        assertEquals(SleepPlannerEngine.maxDebtRepaymentMinutes, plan.debtRepaymentMinutes)
        assertEquals(SleepPlannerEngine.maxStrainBumpMinutes, plan.strainSleepBumpMinutes)
        assertEquals(SleepPlannerEngine.maxTargetAsleepMinutes, plan.targetAsleepMinutes)
        assertEquals(SleepPlannerEngine.maxTargetTimeInBedMinutes, plan.targetTimeInBedMinutes)
        assertEquals(SleepPlannerEngine.minEfficiencyForPlan, plan.assumedEfficiency, 1e-9)
    }

    @Test
    fun tinySubActionableDebtIsIgnored() {
        val plan = SleepPlannerEngine.plan(
            SleepPlannerEngine.Inputs(
                baseNeedMinutes = 480.0,
                sleepDebtMinutes = 9.0,
                targetWakeMinuteOfDay = 420,
            ),
        )
        assertEquals(0, plan.debtRepaymentMinutes)
        assertEquals(SleepPlannerEngine.Mode.BASELINE, plan.mode)
    }

    @Test
    fun circularDeltaWrapsAcrossMidnight() {
        assertEquals(60, SleepPlannerEngine.signedCircularDeltaMinutes(1410, 30))
        assertEquals(-60, SleepPlannerEngine.signedCircularDeltaMinutes(30, 1410))
    }
}
