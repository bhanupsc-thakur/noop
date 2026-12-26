package com.noop.analytics

import kotlin.math.abs
import kotlin.math.floor

/**
 * SleepPlannerEngine.kt — dynamic optimal bedtime, time-in-bed & wind-down planner.
 *
 * Pure, deterministic, DB-free. Combines personal sleep need, recent sleep debt (repaid
 * gradually rather than in one unrealistic marathon), today's Effort excess over personal
 * norm, personal sleep efficiency (asleep / in-bed), target wake time, wind-down lead, and
 * optional circadian temperature-minimum phase into tonight's concrete schedule.
 *
 * WELLNESS / BEHAVIOURAL PLANNING ONLY — APPROXIMATE, NOT MEDICAL ADVICE.
 * Mirrors Swift `StrandAnalytics.SleepPlannerEngine` byte-for-byte.
 */
object SleepPlannerEngine {

    // Tuning constants (pinned by test; mirror Swift SleepPlannerEngine exactly)

    const val minutesPerDay: Int = 1440
    const val minBaseNeedMinutes: Int = 300        // 5h
    const val maxBaseNeedMinutes: Int = 660        // 11h
    const val defaultBaseNeedMinutes: Int = 480    // 8h
    const val defaultWakeMinuteOfDay: Int = 420    // 07:00
    const val defaultWindDownLeadMinutes: Int = 30
    const val maxWindDownLeadMinutes: Int = 120

    /** Share of recent sleep debt scheduled for repayment tonight (keeps targets achievable). */
    const val debtRepaymentRate: Double = 0.50

    /** Debts smaller than this are below the actionable threshold (matches SleepDebt.minimumDebtMin). */
    const val minActionableDebtMinutes: Double = 10.0

    /** Hard cap on single-night debt repayment (minutes). */
    const val maxDebtRepaymentMinutes: Int = 90

    /** Extra sleep minutes suggested per Effort point above recent mean (0–100 scale). */
    const val strainMinutesPerEffortPoint: Double = 0.75

    /** Fallback Effort threshold when no recent mean Effort history exists yet. */
    const val highEffortSoloThreshold: Double = 65.0

    /** Hard cap on single-night strain sleep bump (minutes). */
    const val maxStrainBumpMinutes: Int = 30

    /** Caps on total planned asleep and time-in-bed durations (minutes). */
    const val maxTargetAsleepMinutes: Int = 660    // 11h
    const val maxTargetTimeInBedMinutes: Int = 720 // 12h

    /** Fallback and bounds for personal sleep efficiency (asleep / in-bed). */
    const val defaultEfficiency: Double = 0.90
    const val minEfficiencyForPlan: Double = 0.72
    const val maxEfficiencyForPlan: Double = 0.98

    /** Thresholds classifying why tonight's target was bumped above baseline need. */
    const val debtModeThresholdMinutes: Int = 20
    const val strainModeThresholdMinutes: Int = 15

    // Types

    /** High-level focus of tonight's sleep schedule. */
    enum class Mode(val raw: String) {
        BASELINE("baseline"),
        DEBT_REPAYMENT("debtRepayment"),
        STRAIN_RECOVERY("strainRecovery"),
        COMBINED_RECOVERY("combinedRecovery"),
    }

    /** Inputs for tonight's personalized sleep schedule. */
    data class Inputs(
        /** Personal baseline sleep need in minutes (e.g. 480 for 8h). */
        val baseNeedMinutes: Double = defaultBaseNeedMinutes.toDouble(),
        /** Accumulated recent sleep debt magnitude in minutes (≥ 0; negative values treated as 0). */
        val sleepDebtMinutes: Double = 0.0,
        /** Today's Effort on NOOP's 0–100 scale, if available. */
        val todayEffort: Double? = null,
        /** Recent trailing mean Effort on NOOP's 0–100 scale, if available. */
        val recentMeanEffort: Double? = null,
        /** Desired morning wake time as minute of day in [0, 1440) (e.g. 420 = 07:00). */
        val targetWakeMinuteOfDay: Int = defaultWakeMinuteOfDay,
        /** Personal recent sleep efficiency (asleep / in-bed, 0–1), or null to use default. */
        val recentSleepEfficiency: Double? = null,
        /** Optional circadian temperature-minimum clock hour in [0, 24) from CircadianEngine. */
        val circadianTempMinHour: Double? = null,
        /** Minutes before recommended bedtime to start winding down. */
        val windDownLeadMinutes: Int = defaultWindDownLeadMinutes,
    )

    /** Actionable tonight's sleep schedule derived from Inputs. */
    data class Plan(
        val mode: Mode,
        val baseNeedMinutes: Int,
        val debtRepaymentMinutes: Int,
        val strainSleepBumpMinutes: Int,
        val targetAsleepMinutes: Int,
        val targetTimeInBedMinutes: Int,
        val assumedEfficiency: Double,
        val targetWakeMinuteOfDay: Int,
        val recommendedBedtimeMinuteOfDay: Int,
        val windDownStartMinuteOfDay: Int,
        /** Day offset of bedtime relative to the wake day (-1 = previous evening, 0 = same day). */
        val bedtimeDayShift: Int,
        /** Day offset of wind-down start relative to the wake day. */
        val windDownDayShift: Int,
        /**
         * Signed offset (minutes, [-720, 720]) of recommended bedtime vs circadian biological bedtime.
         * Positive means later than biological clock; negative means earlier. Null if phase unavailable.
         */
        val circadianDeltaMinutes: Int?,
    ) {
        /** Planned extra in-bed buffer beyond asleep duration (latency + brief awakenings). */
        val awakeBufferMinutes: Int get() = maxOf(0, targetTimeInBedMinutes - targetAsleepMinutes)
    }

    // Planning

    /**
     * Build tonight's optimal bedtime, wind-down time, and sleep-duration target.
     * Mirrors Swift `SleepPlannerEngine.plan`.
     */
    fun plan(inputs: Inputs): Plan {
        val baseRaw = if (inputs.baseNeedMinutes.isFinite()) {
            inputs.baseNeedMinutes
        } else {
            defaultBaseNeedMinutes.toDouble()
        }
        val baseNeed = clampInt(roundToInt(baseRaw), minBaseNeedMinutes, maxBaseNeedMinutes)

        val debtClean = if (inputs.sleepDebtMinutes.isFinite() &&
            inputs.sleepDebtMinutes >= minActionableDebtMinutes
        ) {
            inputs.sleepDebtMinutes
        } else {
            0.0
        }
        val debtRepayment = minOf(maxDebtRepaymentMinutes, roundToInt(debtClean * debtRepaymentRate))

        val today = inputs.todayEffort
        val meanEff = inputs.recentMeanEffort
        val strainBump = if (today != null && today.isFinite() && today > 0.0) {
            if (meanEff != null && meanEff.isFinite() && meanEff >= 0.0) {
                val excess = maxOf(0.0, today - meanEff)
                minOf(maxStrainBumpMinutes, roundToInt(excess * strainMinutesPerEffortPoint))
            } else if (today > highEffortSoloThreshold) {
                val excess = today - highEffortSoloThreshold
                minOf(maxStrainBumpMinutes, roundToInt(excess * strainMinutesPerEffortPoint))
            } else {
                0
            }
        } else {
            0
        }

        val targetAsleep = minOf(maxTargetAsleepMinutes, baseNeed + debtRepayment + strainBump)

        val e = inputs.recentSleepEfficiency
        val effRaw = if (e != null && e.isFinite() && e > 0.0) e else defaultEfficiency
        val assumedEff = clampDouble(effRaw, minEfficiencyForPlan, maxEfficiencyForPlan)
        val rawTib = roundToInt(targetAsleep.toDouble() / assumedEff)
        val targetTib = minOf(maxTargetTimeInBedMinutes, maxOf(targetAsleep, rawTib))

        val wake = wrapMinuteOfDay(inputs.targetWakeMinuteOfDay)
        val lead = clampInt(inputs.windDownLeadMinutes, 0, maxWindDownLeadMinutes)

        val bedtimeRaw = wake - targetTib
        val windDownRaw = bedtimeRaw - lead
        val recommendedBedtime = wrapMinuteOfDay(bedtimeRaw)
        val windDownStart = wrapMinuteOfDay(windDownRaw)
        val bedtimeShift = floorDiv(bedtimeRaw, minutesPerDay)
        val windDownShift = floorDiv(windDownRaw, minutesPerDay)

        val tempMinHour = inputs.circadianTempMinHour
        val circadianDelta = if (tempMinHour != null && tempMinHour.isFinite()) {
            val bioWakeHours = tempMinHour + CircadianEngine.cbtMinBeforeWakeHours
            val bioBedtimeHours = bioWakeHours - (targetTib.toDouble() / 60.0)
            val bioBedtimeMin = wrapMinuteOfDay(roundToInt(bioBedtimeHours * 60.0))
            signedCircularDeltaMinutes(bioBedtimeMin, recommendedBedtime)
        } else {
            null
        }

        val hasDebtMode = debtRepayment >= debtModeThresholdMinutes
        val hasStrainMode = strainBump >= strainModeThresholdMinutes
        val mode = when {
            hasDebtMode && hasStrainMode -> Mode.COMBINED_RECOVERY
            hasDebtMode -> Mode.DEBT_REPAYMENT
            hasStrainMode -> Mode.STRAIN_RECOVERY
            else -> Mode.BASELINE
        }

        return Plan(
            mode = mode,
            baseNeedMinutes = baseNeed,
            debtRepaymentMinutes = debtRepayment,
            strainSleepBumpMinutes = strainBump,
            targetAsleepMinutes = targetAsleep,
            targetTimeInBedMinutes = targetTib,
            assumedEfficiency = assumedEff,
            targetWakeMinuteOfDay = wake,
            recommendedBedtimeMinuteOfDay = recommendedBedtime,
            windDownStartMinuteOfDay = windDownStart,
            bedtimeDayShift = bedtimeShift,
            windDownDayShift = windDownShift,
            circadianDeltaMinutes = circadianDelta,
        )
    }

    // Helpers

    /**
     * Wrap any signed minute offset into [0, 1440).
     * Mirrors Swift `SleepPlannerEngine.wrapMinuteOfDay`.
     */
    fun wrapMinuteOfDay(minute: Int): Int {
        val r = minute % minutesPerDay
        return if (r < 0) r + minutesPerDay else r
    }

    /**
     * Shortest signed difference (to - from) on a 24h clock, in [-720, 720].
     * Mirrors Swift `SleepPlannerEngine.signedCircularDeltaMinutes`.
     */
    fun signedCircularDeltaMinutes(from: Int, to: Int): Int {
        var diff = wrapMinuteOfDay(to) - wrapMinuteOfDay(from)
        if (diff > minutesPerDay / 2) diff -= minutesPerDay
        if (diff < -minutesPerDay / 2) diff += minutesPerDay
        return diff
    }

    private fun floorDiv(a: Int, b: Int): Int {
        val q = a / b
        val r = a % b
        return if (r != 0 && ((a < 0) != (b < 0))) q - 1 else q
    }

    private fun clampInt(x: Int, lo: Int, hi: Int): Int = minOf(maxOf(x, lo), hi)

    private fun clampDouble(x: Double, lo: Double, hi: Double): Double {
        if (x < lo) return lo
        if (x > hi) return hi
        return x
    }

    private fun roundToInt(x: Double): Int {
        val sign = if (x < 0.0) -1 else 1
        return sign * floor(abs(x) + 0.5).toInt()
    }
}
