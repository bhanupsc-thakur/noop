package com.noop.analytics

import com.noop.protocol.DeviceFamily
import kotlin.math.abs
import kotlin.math.floor

/**
 * DataCompletenessAdvisor.kt — hardware-aware signal completeness & WHOOP 5.0/MG advisor.
 *
 * Pure, deterministic, DB-free. Inspects strap family (WHOOP 5.0/MG, WHOOP 4.0, or non-WHOOP),
 * recent valid baseline night counts, latest-night signal quality flags, and score confidences
 * to explain honestly WHY a metric is Calibrating, Building, or absent — and what concrete
 * local step (wear overnight, tighten strap fit, sync daily, or import history) resolves it.
 *
 * Mirrors Swift `StrandAnalytics.DataCompletenessAdvisor` byte-for-byte.
 */
object DataCompletenessAdvisor {

    // Tuning constants (pinned by test; mirror Swift DataCompletenessAdvisor exactly)

    /** Minimum valid HRV nights before Charge unlocks (provisional baseline). */
    const val provisionalBaselineNights: Int = 4

    /** Valid HRV/RHR nights for a trusted/solid baseline. */
    const val trustedBaselineNights: Int = 14

    /** Recent sleep nights counted toward full sleep-history completeness. */
    const val sleepHistoryTargetNights: Int = 7

    /** Solid Effort HR sample count threshold (matches ScoreConfidence.solidHrSamples). */
    const val solidEffortSampleTarget: Int = ScoreConfidence.solidHrSamples

    // Completeness score weights (sum = 100).
    const val weightHrvBaseline: Double = 35.0
    const val weightRhrBaseline: Double = 20.0
    const val weightSleepHistory: Double = 20.0
    const val weightEffortCoverage: Double = 15.0
    const val weightRespSignal: Double = 5.0
    const val weightSkinTempSignal: Double = 5.0

    // Types

    /** Overall data completeness tier for the active wearable + store. */
    enum class Tier(val raw: String) {
        COMPLETE("complete"),
        CALIBRATING("calibrating"),
        PARTIAL("partial"),
        NEEDS_ATTENTION("needsAttention"),
    }

    /** Relative urgency of a diagnostic finding. */
    enum class Severity(val raw: String) {
        INFO("info"),
        ADVISORY("advisory"),
        ATTENTION("attention"),
    }

    /** Locale-free diagnostic finding identities rendered by the UI and AI Coach context. */
    enum class FindingKind(val raw: String) {
        WHOOP5_CALIBRATION_BUFFER("whoop5CalibrationBuffer"),
        BASELINE_BUILDING("baselineBuilding"),
        HR_ONLY_SLEEP_NO_HRV_RHR("hrOnlySleepNoHrvRhr"),
        SPARSE_MOTION_SLEEP_STAGING("sparseMotionSleepStaging"),
        RR_OVERCOUNT_HRV_UNVERIFIED("rrOvercountHrvUnverified"),
        SPARSE_LIVE_HR_EFFORT("sparseLiveHrEffort"),
        SPO2_IMPORT_ONLY("spo2ImportOnly"),
    }

    /** One structured completeness finding with optional progress counters (e.g. 2 of 4 nights). */
    data class Finding(
        val kind: FindingKind,
        val severity: Severity,
        val currentCount: Int? = null,
        val targetCount: Int? = null,
    )

    /** Snapshot of hardware identity, recent valid night counts, and latest-night signal flags. */
    data class Inputs(
        /** Active WHOOP family (WHOOP4 / WHOOP5), or null for non-WHOOP wearables (e.g. Oura). */
        val deviceFamily: DeviceFamily? = null,
        val hrvBaselineNights: Int = 0,
        val rhrBaselineNights: Int = 0,
        val sleepNights: Int = 0,
        val respRateNights: Int = 0,
        val skinTempNights: Int = 0,
        val spo2Nights: Int = 0,
        val todayHrSampleCount: Int = 0,
        val hasImportedHistory: Boolean = false,
        val latestNightHrOnly: Boolean = false,
        val latestNightSparseMotion: Boolean = false,
        val latestNightHrvOverCounted: Boolean = false,
        val chargeConfidence: ScoreConfidence = ScoreConfidence.CALIBRATING,
        val effortConfidence: ScoreConfidence = ScoreConfidence.CALIBRATING,
        val restConfidence: ScoreConfidence = ScoreConfidence.CALIBRATING,
    )

    /** Evaluated completeness score, tier, and ordered findings. */
    data class Assessment(
        val tier: Tier,
        /** Weighted signal completeness percentage in [0, 100]. */
        val completenessPercent: Int,
        /** Ordered diagnostic findings (highest severity / most actionable first). */
        val findings: List<Finding>,
    ) {
        /** True when there is at least one attention or advisory item worth surfacing proactively. */
        val hasActionableFindings: Boolean
            get() = findings.any { it.severity == Severity.ATTENTION || it.severity == Severity.ADVISORY }
    }

    // Evaluation

    /**
     * Assess current hardware-aware data completeness and explain any gaps honestly.
     * Mirrors Swift `DataCompletenessAdvisor.evaluate`.
     */
    fun evaluate(inputs: Inputs): Assessment {
        val hrvN = maxOf(0, inputs.hrvBaselineNights)
        val rhrN = maxOf(0, inputs.rhrBaselineNights)
        val sleepN = maxOf(0, inputs.sleepNights)
        val respN = maxOf(0, inputs.respRateNights)
        val tempN = maxOf(0, inputs.skinTempNights)
        val spo2N = maxOf(0, inputs.spo2Nights)
        val hrSamples = maxOf(0, inputs.todayHrSampleCount)
        val isWhoop5 = inputs.deviceFamily == DeviceFamily.WHOOP5

        val findings = mutableListOf<Finding>()

        // 1. Attention-level signal issues on the latest night.
        if (inputs.latestNightHrvOverCounted) {
            findings.add(Finding(FindingKind.RR_OVERCOUNT_HRV_UNVERIFIED, Severity.ATTENTION))
        }
        if (inputs.latestNightHrOnly) {
            findings.add(Finding(FindingKind.HR_ONLY_SLEEP_NO_HRV_RHR, Severity.ATTENTION))
        }

        // 2. Baseline calibration progress (WHOOP 5/MG buffer caveat vs general baseline ramp).
        if (hrvN < provisionalBaselineNights) {
            if (isWhoop5 && !inputs.hasImportedHistory) {
                findings.add(
                    Finding(
                        kind = FindingKind.WHOOP5_CALIBRATION_BUFFER,
                        severity = Severity.ADVISORY,
                        currentCount = hrvN,
                        targetCount = provisionalBaselineNights,
                    ),
                )
            } else {
                findings.add(
                    Finding(
                        kind = FindingKind.BASELINE_BUILDING,
                        severity = Severity.ADVISORY,
                        currentCount = hrvN,
                        targetCount = provisionalBaselineNights,
                    ),
                )
            }
        } else if (hrvN < trustedBaselineNights || inputs.chargeConfidence == ScoreConfidence.BUILDING) {
            findings.add(
                Finding(
                    kind = FindingKind.BASELINE_BUILDING,
                    severity = Severity.INFO,
                    currentCount = minOf(hrvN, trustedBaselineNights),
                    targetCount = trustedBaselineNights,
                ),
            )
        }

        // 3. Staging and live-HR density advisories.
        if (inputs.latestNightSparseMotion) {
            findings.add(Finding(FindingKind.SPARSE_MOTION_SLEEP_STAGING, Severity.ADVISORY))
        }
        if (hrSamples < solidEffortSampleTarget && inputs.effortConfidence != ScoreConfidence.SOLID) {
            findings.add(
                Finding(
                    kind = FindingKind.SPARSE_LIVE_HR_EFFORT,
                    severity = if (hrSamples == 0) Severity.ADVISORY else Severity.INFO,
                    currentCount = hrSamples,
                    targetCount = solidEffortSampleTarget,
                ),
            )
        }

        // 4. WHOOP 5.0/MG SpO2 transparency (BLE-only 5/MG relies on WHOOP export for SpO2).
        if (isWhoop5 && spo2N == 0 && !inputs.hasImportedHistory) {
            findings.add(Finding(FindingKind.SPO2_IMPORT_ONLY, Severity.INFO))
        }

        // Weighted completeness score (0–100).
        val hrvFrac = minOf(hrvN.toDouble() / trustedBaselineNights.toDouble(), 1.0)
        val rhrFrac = minOf(rhrN.toDouble() / trustedBaselineNights.toDouble(), 1.0)
        val sleepFrac = minOf(sleepN.toDouble() / sleepHistoryTargetNights.toDouble(), 1.0)
        val effortFrac = if (inputs.effortConfidence == ScoreConfidence.SOLID) {
            1.0
        } else {
            minOf(hrSamples.toDouble() / solidEffortSampleTarget.toDouble(), 1.0)
        }
        val respScore = if (respN > 0) weightRespSignal else 0.0
        val tempScore = if (tempN > 0) weightSkinTempSignal else 0.0

        val rawPct = hrvFrac * weightHrvBaseline +
            rhrFrac * weightRhrBaseline +
            sleepFrac * weightSleepHistory +
            effortFrac * weightEffortCoverage +
            respScore +
            tempScore
        val roundedPct = floor(abs(rawPct) + 0.5).toInt()
        val completenessPercent = minOf(100, maxOf(0, roundedPct))

        val hasAttention = findings.any { it.severity == Severity.ATTENTION }
        val tier = when {
            hasAttention -> Tier.NEEDS_ATTENTION
            hrvN < provisionalBaselineNights ||
                inputs.chargeConfidence == ScoreConfidence.CALIBRATING -> Tier.CALIBRATING
            completenessPercent >= 85 &&
                inputs.chargeConfidence == ScoreConfidence.SOLID &&
                inputs.effortConfidence == ScoreConfidence.SOLID &&
                inputs.restConfidence == ScoreConfidence.SOLID -> Tier.COMPLETE
            else -> Tier.PARTIAL
        }

        return Assessment(
            tier = tier,
            completenessPercent = completenessPercent,
            findings = findings,
        )
    }
}
