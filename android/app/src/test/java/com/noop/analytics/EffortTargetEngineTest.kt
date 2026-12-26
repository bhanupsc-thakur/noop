package com.noop.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Faithful Kotlin mirror of Packages/StrandAnalytics/Tests/StrandAnalyticsTests/EffortTargetEngineTests.swift.
 */
class EffortTargetEngineTest {

    @Test
    fun coldStartReturnsCalibratingBand() {
        val target = EffortTargetEngine.evaluate(EffortTargetEngine.Inputs(todayEffort = 10.0))
        assertEquals(EffortTargetEngine.Zone.CALIBRATING, target.zone)
        assertEquals(EffortTargetEngine.calibratingLow, target.targetLow, 1e-9)
        assertEquals(EffortTargetEngine.calibratingHigh, target.targetHigh, 1e-9)
        assertEquals(10.0, target.remainingLow, 1e-9)
        assertEquals(40.0, target.remainingHigh, 1e-9)
        assertEquals(EffortTargetEngine.Status.UNDER_TARGET, target.status)
        assertEquals(ScoreConfidence.CALIBRATING, target.confidence)
        assertTrue(target.limitingFactors.isEmpty())
    }

    @Test
    fun primedHighChargePrescribesPeakPush() {
        val target = EffortTargetEngine.evaluate(
            EffortTargetEngine.Inputs(
                charge = 85.0,
                chargeConfidence = ScoreConfidence.SOLID,
                readinessLevel = ReadinessEngine.Level.PRIMED,
                acwr = 1.05,
                monotony = 1.3,
                tsb = 2.0,
                sleepDebtMin = 0.0,
                illnessLevel = IllnessSignalEngine.Level.QUIET,
                todayEffort = 20.0,
            ),
        )
        assertEquals(EffortTargetEngine.Zone.PEAK_PUSH, target.zone)
        assertEquals(58.0, target.targetLow, 1e-9)
        assertEquals(78.0, target.targetHigh, 1e-9)
        assertEquals(68.0, target.midpoint, 1e-9)
        assertEquals(38.0, target.remainingLow, 1e-9)
        assertEquals(58.0, target.remainingHigh, 1e-9)
        assertEquals(EffortTargetEngine.Status.UNDER_TARGET, target.status)
        assertEquals(ScoreConfidence.SOLID, target.confidence)
        assertTrue(target.limitingFactors.isEmpty())
    }

    @Test
    fun raisedIllnessForcesRestorativeCap() {
        val target = EffortTargetEngine.evaluate(
            EffortTargetEngine.Inputs(
                charge = 75.0,
                chargeConfidence = ScoreConfidence.SOLID,
                readinessLevel = ReadinessEngine.Level.BALANCED,
                illnessLevel = IllnessSignalEngine.Level.RAISED,
                todayEffort = 25.0,
            ),
        )
        assertEquals(EffortTargetEngine.Zone.RESTORATIVE, target.zone)
        assertEquals(16.0, target.targetLow, 1e-9)
        assertEquals(30.0, target.targetHigh, 1e-9)
        assertEquals(EffortTargetEngine.Status.IN_ZONE, target.status)
        assertEquals(listOf(EffortTargetEngine.LimitingFactor.ILLNESS_HEADS_UP), target.limitingFactors)
    }

    @Test
    fun stackedGuardrailsClampAndReportOverTarget() {
        val target = EffortTargetEngine.evaluate(
            EffortTargetEngine.Inputs(
                charge = 70.0,
                chargeConfidence = ScoreConfidence.SOLID,
                acwr = 1.6,
                monotony = 2.3,
                tsb = -15.0,
                sleepDebtMin = 110.0,
                todayEffort = 45.0,
            ),
        )
        assertEquals(EffortTargetEngine.Zone.RESTORATIVE, target.zone)
        assertEquals(15.0, target.targetLow, 1e-9)
        assertEquals(35.0, target.targetHigh, 1e-9)
        assertEquals(0.0, target.remainingLow, 1e-9)
        assertEquals(0.0, target.remainingHigh, 1e-9)
        assertEquals(EffortTargetEngine.Status.OVER_TARGET, target.status)
        assertEquals(
            listOf(
                EffortTargetEngine.LimitingFactor.ACWR_SPIKE,
                EffortTargetEngine.LimitingFactor.MONOTONY_HIGH,
                EffortTargetEngine.LimitingFactor.HIGH_FATIGUE,
                EffortTargetEngine.LimitingFactor.SLEEP_DEBT_HIGH,
            ),
            target.limitingFactors,
        )
    }

    @Test
    fun lowChargeTriggersRestorativeLimiter() {
        val target = EffortTargetEngine.evaluate(
            EffortTargetEngine.Inputs(
                charge = 22.0,
                chargeConfidence = ScoreConfidence.BUILDING,
                readinessLevel = ReadinessEngine.Level.RUNDOWN,
                todayEffort = 10.0,
            ),
        )
        assertEquals(EffortTargetEngine.Zone.RESTORATIVE, target.zone)
        assertTrue(target.targetHigh <= EffortTargetEngine.rundownHighCap)
        assertTrue(EffortTargetEngine.LimitingFactor.LOW_CHARGE in target.limitingFactors)
        assertEquals(ScoreConfidence.BUILDING, target.confidence)
    }

    @Test
    fun readinessFallbackWorksWithoutCharge() {
        val target = EffortTargetEngine.evaluate(
            EffortTargetEngine.Inputs(
                charge = null,
                readinessLevel = ReadinessEngine.Level.BALANCED,
                todayEffort = 48.0,
            ),
        )
        assertNotEquals(EffortTargetEngine.Zone.CALIBRATING, target.zone)
        assertEquals(ScoreConfidence.BUILDING, target.confidence)
        assertEquals(EffortTargetEngine.Status.IN_ZONE, target.status)
    }
}
