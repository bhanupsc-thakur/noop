package com.noop.analytics

import kotlin.math.abs
import kotlin.math.floor

/**
 * EffortTargetEngine.kt — optimal daily Effort (strain) target & remaining budget coach.
 *
 * Pure, deterministic, DB-free. Translates morning Charge (recovery), Readiness, ACWR,
 * Foster training monotony, Banister Training Stress Balance (TSB), accumulated sleep debt,
 * and multi-signal illness heads-up into an actionable daily Effort band on NOOP's canonical
 * 0–100 Effort scale (UI surfaces convert to 0–21 if the user prefers the WHOOP display scale).
 *
 * WELLNESS / TRAINING GUIDANCE ONLY — APPROXIMATE, NOT MEDICAL ADVICE.
 * Mirrors Swift `StrandAnalytics.EffortTargetEngine` byte-for-byte.
 */
object EffortTargetEngine {

    // Tuning constants (pinned by test; mirror Swift EffortTargetEngine exactly)

    /** Baseline intercept of the continuous Charge → Effort target center curve (0–100 Effort). */
    const val baseCenterIntercept: Double = 20.0

    /** Slope mapping Charge (0–100) to the Effort target center before guardrails. */
    const val baseCenterSlope: Double = 0.56

    /** Half-width (Effort points) of the nominal target band around the center. */
    const val defaultHalfWidth: Double = 10.0

    /** Minimum width (Effort points) kept between targetLow and targetHigh after capping. */
    const val minBandWidth: Double = 14.0

    /** Hard floor for targetLow on the 0–100 Effort axis. */
    const val minTargetLow: Double = 5.0

    /** Hard floor for targetHigh on the 0–100 Effort axis. */
    const val minTargetHigh: Double = 25.0

    /** Hard ceiling for targetHigh on the 0–100 Effort axis. */
    const val maxTargetHigh: Double = 88.0

    /** Cold-start exploratory range when neither Charge nor Readiness is calibrated yet. */
    const val calibratingLow: Double = 20.0
    const val calibratingHigh: Double = 50.0

    /** Charge threshold below which a red/restorative guardrail engages. */
    const val lowChargeThreshold: Double = 34.0

    /** ACWR threshold flagging a workload spike (Gabbett 2016). */
    const val acwrSpikeThreshold: Double = 1.5

    /** ACWR threshold flagging a fast ramp-up. */
    const val acwrWatchThreshold: Double = 1.3

    /** Foster training monotony threshold flagging low day-to-day variety. */
    const val monotonyHighThreshold: Double = 2.0

    /** Banister TSB (CTL - ATL) threshold below which accumulated fatigue trims the target. */
    const val highFatigueTsbThreshold: Double = -12.0

    /** Sleep-debt magnitude (minutes) above which a sleep-debt limiter trims the target. */
    const val sleepDebtHighMinutes: Double = 90.0

    /** Upper Effort caps applied by specific guardrails. */
    const val illnessRaisedHighCap: Double = 30.0
    const val illnessMildHighCap: Double = 55.0
    const val lowChargeHighCap: Double = 42.0
    const val acwrSpikeHighCap: Double = 52.0
    const val acwrWatchHighCap: Double = 68.0
    const val rundownHighCap: Double = 38.0
    const val strainedHighCap: Double = 58.0

    /** Zone boundary cutoffs on the final targetHigh (0–100 Effort scale). */
    const val restorativeZoneMaxHigh: Double = 40.0
    const val maintainZoneMaxHigh: Double = 58.0
    const val optimalBuildZoneMaxHigh: Double = 72.0

    // Types

    /** Recommended intensity zone for today's cardiovascular training load. */
    enum class Zone(val raw: String) {
        CALIBRATING("calibrating"),
        RESTORATIVE("restorative"),
        MAINTAIN("maintain"),
        OPTIMAL_BUILD("optimalBuild"),
        PEAK_PUSH("peakPush"),
    }

    /** Live progress of today's Effort relative to the target band. */
    enum class Status(val raw: String) {
        UNDER_TARGET("underTarget"),
        IN_ZONE("inZone"),
        OVER_TARGET("overTarget"),
    }

    /** Locale-free physiological factors that trimmed today's target ceiling. */
    enum class LimitingFactor(val raw: String) {
        ILLNESS_HEADS_UP("illnessHeadsUp"),
        LOW_CHARGE("lowCharge"),
        ACWR_SPIKE("acwrSpike"),
        MONOTONY_HIGH("monotonyHigh"),
        HIGH_FATIGUE("highFatigue"),
        SLEEP_DEBT_HIGH("sleepDebtHigh"),
    }

    /** Inputs gathered from on-device analytics engines for today. */
    data class Inputs(
        val charge: Double? = null,
        val chargeConfidence: ScoreConfidence = ScoreConfidence.CALIBRATING,
        val readinessLevel: ReadinessEngine.Level? = null,
        val acwr: Double? = null,
        val monotony: Double? = null,
        val tsb: Double? = null,
        val sleepDebtMin: Double? = null,
        val illnessLevel: IllnessSignalEngine.Level? = null,
        val todayEffort: Double? = null,
    )

    /** Daily Effort target band, remaining budget, live progress, and limiting factors. */
    data class Target(
        val zone: Zone,
        /** Lower bound of today's Effort target (0–100 scale, whole number). */
        val targetLow: Double,
        /** Upper bound of today's Effort target (0–100 scale, whole number). */
        val targetHigh: Double,
        /** Remaining Effort needed to reach targetLow (≥ 0). */
        val remainingLow: Double,
        /** Remaining Effort budget before exceeding targetHigh (≥ 0). */
        val remainingHigh: Double,
        val status: Status,
        /** Ordered list of active guardrails that pulled the ceiling down. */
        val limitingFactors: List<LimitingFactor>,
        val confidence: ScoreConfidence,
    ) {
        /** Midpoint of the recommended Effort target band. */
        val midpoint: Double get() = (targetLow + targetHigh) / 2.0
    }

    // Evaluation

    /**
     * Compute today's optimal Effort target band and remaining strain budget.
     * Mirrors Swift `EffortTargetEngine.evaluate`.
     */
    fun evaluate(inputs: Inputs): Target {
        val usableReadiness = inputs.readinessLevel != null &&
            inputs.readinessLevel != ReadinessEngine.Level.INSUFFICIENT
        val current = maxOf(inputs.todayEffort ?: 0.0, 0.0)

        // Cold-start honesty: neither Charge nor Readiness has enough history to prescribe a sharp band.
        if (inputs.charge == null && !usableReadiness) {
            val low = calibratingLow
            val high = calibratingHigh
            return Target(
                zone = Zone.CALIBRATING,
                targetLow = low,
                targetHigh = high,
                remainingLow = maxOf(0.0, low - current),
                remainingHigh = maxOf(0.0, high - current),
                status = progressStatus(inputs.todayEffort, low, high),
                limitingFactors = emptyList(),
                confidence = ScoreConfidence.CALIBRATING,
            )
        }

        val effectiveCharge = clamp(
            inputs.charge ?: fallbackCharge(inputs.readinessLevel),
            0.0,
            100.0,
        )

        var center = baseCenterIntercept + baseCenterSlope * effectiveCharge
        var highCap = maxTargetHigh
        val limiters = mutableListOf<LimitingFactor>()

        // Guardrail 1: Multi-signal illness heads-up or logged unwell state.
        val illnessStrong = inputs.illnessLevel == IllnessSignalEngine.Level.RAISED ||
            inputs.illnessLevel == IllnessSignalEngine.Level.ALREADY_UNWELL
        if (illnessStrong) {
            limiters.add(LimitingFactor.ILLNESS_HEADS_UP)
            highCap = minOf(highCap, illnessRaisedHighCap)
            center -= 24.0
        } else if (inputs.illnessLevel == IllnessSignalEngine.Level.MILD) {
            limiters.add(LimitingFactor.ILLNESS_HEADS_UP)
            highCap = minOf(highCap, illnessMildHighCap)
            center -= 10.0
        }

        // Guardrail 2: Low morning Charge (red zone).
        if (effectiveCharge < lowChargeThreshold) {
            limiters.add(LimitingFactor.LOW_CHARGE)
            highCap = minOf(highCap, lowChargeHighCap)
            center -= 8.0
        }

        // Guardrail 3: Acute:chronic workload ratio spike or rapid ramp.
        val acwr = inputs.acwr
        if (acwr != null && acwr.isFinite()) {
            if (acwr >= acwrSpikeThreshold) {
                limiters.add(LimitingFactor.ACWR_SPIKE)
                highCap = minOf(highCap, acwrSpikeHighCap)
                center -= 14.0
            } else if (acwr >= acwrWatchThreshold) {
                limiters.add(LimitingFactor.ACWR_SPIKE)
                highCap = minOf(highCap, acwrWatchHighCap)
                center -= 7.0
            }
        }

        // Guardrail 4: High Foster training monotony (low day-to-day variety).
        val mono = inputs.monotony
        if (mono != null && mono.isFinite() && mono >= monotonyHighThreshold) {
            limiters.add(LimitingFactor.MONOTONY_HIGH)
            center -= 6.0
        }

        // Guardrail 5: Deep accumulated Banister fatigue (negative TSB).
        val tsb = inputs.tsb
        if (tsb != null && tsb.isFinite() && tsb <= highFatigueTsbThreshold) {
            limiters.add(LimitingFactor.HIGH_FATIGUE)
            center -= 8.0
        }

        // Guardrail 6: Meaningful recent sleep debt.
        val debt = inputs.sleepDebtMin
        if (debt != null && debt.isFinite() && debt >= sleepDebtHighMinutes) {
            limiters.add(LimitingFactor.SLEEP_DEBT_HIGH)
            center -= 6.0
        }

        // Readiness ceiling alignment.
        if (inputs.readinessLevel == ReadinessEngine.Level.RUNDOWN) {
            highCap = minOf(highCap, rundownHighCap)
        } else if (inputs.readinessLevel == ReadinessEngine.Level.STRAINED) {
            highCap = minOf(highCap, strainedHighCap)
        }

        val rawHigh = minOf(center + defaultHalfWidth, highCap)
        val targetHigh = roundWhole(clamp(rawHigh, minTargetHigh, maxTargetHigh))
        val rawLow = minOf(center - defaultHalfWidth, targetHigh - minBandWidth)
        val targetLow = roundWhole(clamp(rawLow, minTargetLow, targetHigh - minBandWidth))

        val zone = when {
            illnessStrong || targetHigh <= restorativeZoneMaxHigh -> Zone.RESTORATIVE
            targetHigh <= maintainZoneMaxHigh -> Zone.MAINTAIN
            targetHigh <= optimalBuildZoneMaxHigh -> Zone.OPTIMAL_BUILD
            else -> Zone.PEAK_PUSH
        }

        val confidence = if (inputs.charge != null) {
            if (inputs.chargeConfidence == ScoreConfidence.CALIBRATING) {
                ScoreConfidence.BUILDING
            } else {
                inputs.chargeConfidence
            }
        } else {
            ScoreConfidence.BUILDING
        }

        return Target(
            zone = zone,
            targetLow = targetLow,
            targetHigh = targetHigh,
            remainingLow = roundWhole(maxOf(0.0, targetLow - current)),
            remainingHigh = roundWhole(maxOf(0.0, targetHigh - current)),
            status = progressStatus(inputs.todayEffort, targetLow, targetHigh),
            limitingFactors = limiters,
            confidence = confidence,
        )
    }

    // Helpers

    private fun fallbackCharge(level: ReadinessEngine.Level?): Double = when (level) {
        ReadinessEngine.Level.PRIMED -> 75.0
        ReadinessEngine.Level.BALANCED -> 52.0
        ReadinessEngine.Level.STRAINED -> 35.0
        ReadinessEngine.Level.RUNDOWN -> 20.0
        ReadinessEngine.Level.INSUFFICIENT, null -> 50.0
    }

    private fun progressStatus(todayEffort: Double?, low: Double, high: Double): Status {
        if (todayEffort == null || !todayEffort.isFinite()) return Status.UNDER_TARGET
        if (todayEffort < low) return Status.UNDER_TARGET
        if (todayEffort <= high) return Status.IN_ZONE
        return Status.OVER_TARGET
    }

    private fun clamp(x: Double, lo: Double, hi: Double): Double {
        if (x < lo) return lo
        if (x > hi) return hi
        return x
    }

    private fun roundWhole(x: Double): Double {
        val sign = if (x < 0.0) -1.0 else 1.0
        return sign * floor(abs(x) + 0.5)
    }
}
