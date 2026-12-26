package com.noop.analytics

import com.noop.protocol.DeviceFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Faithful Kotlin mirror of Packages/StrandAnalytics/Tests/StrandAnalyticsTests/DataCompletenessAdvisorTests.swift.
 */
class DataCompletenessAdvisorTest {

    @Test
    fun whoop5ColdStartExplainsCalibrationBufferAndSpo2() {
        val assessment = DataCompletenessAdvisor.evaluate(
            DataCompletenessAdvisor.Inputs(
                deviceFamily = DeviceFamily.WHOOP5,
                hrvBaselineNights = 1,
                rhrBaselineNights = 1,
                sleepNights = 1,
                todayHrSampleCount = 1200,
                hasImportedHistory = false,
                chargeConfidence = ScoreConfidence.CALIBRATING,
                effortConfidence = ScoreConfidence.BUILDING,
                restConfidence = ScoreConfidence.BUILDING,
            ),
        )
        assertEquals(DataCompletenessAdvisor.Tier.CALIBRATING, assessment.tier)
        assertTrue(assessment.hasActionableFindings)
        assertTrue(
            assessment.findings.any {
                it.kind == DataCompletenessAdvisor.FindingKind.WHOOP5_CALIBRATION_BUFFER &&
                    it.currentCount == 1 &&
                    it.targetCount == 4
            },
        )
        assertTrue(assessment.findings.any { it.kind == DataCompletenessAdvisor.FindingKind.SPARSE_LIVE_HR_EFFORT })
        assertTrue(assessment.findings.any { it.kind == DataCompletenessAdvisor.FindingKind.SPO2_IMPORT_ONLY })
    }

    @Test
    fun completeSolidHistoryScores100WithNoFindings() {
        val assessment = DataCompletenessAdvisor.evaluate(
            DataCompletenessAdvisor.Inputs(
                deviceFamily = DeviceFamily.WHOOP5,
                hrvBaselineNights = 14,
                rhrBaselineNights = 14,
                sleepNights = 7,
                respRateNights = 7,
                skinTempNights = 7,
                spo2Nights = 7,
                todayHrSampleCount = 4000,
                hasImportedHistory = true,
                chargeConfidence = ScoreConfidence.SOLID,
                effortConfidence = ScoreConfidence.SOLID,
                restConfidence = ScoreConfidence.SOLID,
            ),
        )
        assertEquals(DataCompletenessAdvisor.Tier.COMPLETE, assessment.tier)
        assertEquals(100, assessment.completenessPercent)
        assertTrue(assessment.findings.isEmpty())
        assertFalse(assessment.hasActionableFindings)
    }

    @Test
    fun attentionIssuesRankFirstAndTriggerNeedsAttention() {
        val assessment = DataCompletenessAdvisor.evaluate(
            DataCompletenessAdvisor.Inputs(
                deviceFamily = DeviceFamily.WHOOP5,
                hrvBaselineNights = 10,
                rhrBaselineNights = 10,
                sleepNights = 7,
                todayHrSampleCount = 4000,
                hasImportedHistory = true,
                latestNightHrOnly = true,
                latestNightSparseMotion = true,
                latestNightHrvOverCounted = true,
                chargeConfidence = ScoreConfidence.BUILDING,
                effortConfidence = ScoreConfidence.SOLID,
                restConfidence = ScoreConfidence.BUILDING,
            ),
        )
        assertEquals(DataCompletenessAdvisor.Tier.NEEDS_ATTENTION, assessment.tier)
        assertEquals(
            DataCompletenessAdvisor.FindingKind.RR_OVERCOUNT_HRV_UNVERIFIED,
            assessment.findings.first().kind,
        )
        assertEquals(DataCompletenessAdvisor.Severity.ATTENTION, assessment.findings.first().severity)
        assertTrue(assessment.findings.any { it.kind == DataCompletenessAdvisor.FindingKind.HR_ONLY_SLEEP_NO_HRV_RHR })
        assertTrue(assessment.findings.any { it.kind == DataCompletenessAdvisor.FindingKind.SPARSE_MOTION_SLEEP_STAGING })
    }

    @Test
    fun whoop4DoesNotEmitWhoop5SpecificFindings() {
        val assessment = DataCompletenessAdvisor.evaluate(
            DataCompletenessAdvisor.Inputs(
                deviceFamily = DeviceFamily.WHOOP4,
                hrvBaselineNights = 2,
                rhrBaselineNights = 2,
                sleepNights = 2,
                todayHrSampleCount = 5000,
                chargeConfidence = ScoreConfidence.CALIBRATING,
                effortConfidence = ScoreConfidence.SOLID,
                restConfidence = ScoreConfidence.SOLID,
            ),
        )
        assertEquals(DataCompletenessAdvisor.Tier.CALIBRATING, assessment.tier)
        assertFalse(assessment.findings.any { it.kind == DataCompletenessAdvisor.FindingKind.WHOOP5_CALIBRATION_BUFFER })
        assertFalse(assessment.findings.any { it.kind == DataCompletenessAdvisor.FindingKind.SPO2_IMPORT_ONLY })
        assertTrue(
            assessment.findings.any {
                it.kind == DataCompletenessAdvisor.FindingKind.BASELINE_BUILDING &&
                    it.currentCount == 2 &&
                    it.targetCount == 4
            },
        )
    }
}
