package com.noop.analytics

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure, cross-platform energy-budget, protein-target, and estimated fat-balance calculator.
 *
 * Byte-parity twin of Apple's `StrandAnalytics.EnergyBalanceEngine`. Combines on-device strap
 * expenditure (or a Mifflin-St Jeor BMR fallback when strap expenditure has not banked yet),
 * today's workout burn, and locally logged food entries into:
 * - a daily calorie allowance + remaining/over readout with optional under-reporting buffer,
 * - protein progress against a customizable daily target, and
 * - a daily estimated energy deficit (`burned - eaten`) converted to estimated fat-equivalent grams
 *   and a 7-day cumulative fat-change estimate using the standard `1 kg = 7,700 kcal` heuristic.
 *
 * Unlogged days (`rawEatenKcal <= 0`) do NOT fabricate fasting deficits: they keep
 * `hasFoodLogged = false`, `deficitKcal = 0`, `fatBurnedGrams = 0.0`, and render as empty slots
 * in the 7-day bar strip. General wellness estimation only — not medical or clinical dietary advice.
 */
object EnergyBalanceEngine {
    /** Approximate energy equivalent of 1 kg of adipose tissue in kilocalories. */
    const val kcalPerKgFat: Double = 7700.0
    /** Approximate energy equivalent of 1 g of adipose tissue in kilocalories. */
    const val kcalPerGramFat: Double = 7.7
    /** Default daily calorie allowance when the wearer has not customized a target. */
    const val defaultDailyAllowanceKcal: Int = 1800
    /** Minimum customizable daily calorie allowance. */
    const val minAllowanceKcal: Int = 800
    /** Maximum customizable daily calorie allowance. */
    const val maxAllowanceKcal: Int = 6000
    /** Default daily protein target in grams. */
    const val defaultProteinTargetGrams: Int = 150
    /** Minimum customizable daily protein target in grams. */
    const val minProteinTargetGrams: Int = 30
    /** Maximum customizable daily protein target in grams. */
    const val maxProteinTargetGrams: Int = 400
    /** Default daily workout burn target in kilocalories. */
    const val defaultWorkoutBurnTargetKcal: Int = 250
    /** Default optional under-reporting safety buffer percentage (+10%). */
    const val defaultSafetyBufferPercent: Int = 10
    /** Maximum allowed safety buffer percentage. */
    const val maxSafetyBufferPercent: Int = 30
    /** Trailing window length for the cumulative fat-balance strip. */
    const val windowDays: Int = 7
    /** Minimum scale floor (kcal) so tiny deficits do not look like full-height bars. */
    const val barScaleFloorKcal: Int = 250
    /** Minimum visible bar height fraction for a logged day with non-zero deficit/surplus. */
    const val minLoggedBarFraction: Double = 0.15
    /** Minimum plausible resting BMR clamp (kcal/day). */
    const val minBmrKcal: Double = 1000.0
    /** Maximum plausible resting BMR clamp (kcal/day). */
    const val maxBmrKcal: Double = 4500.0

    /** Inputs for a single local calendar day (`YYYY-MM-DD`). */
    data class DayInput(
        val dayKey: String,
        val rawEatenKcal: Int,
        val proteinGrams: Int,
        val burnedKcal: Int,
        val fallbackBmrKcal: Int,
        val workoutBurnKcal: Int,
        val dailyAllowanceKcal: Int,
        val proteinTargetGrams: Int,
        val workoutBurnTargetKcal: Int,
        val safetyBufferPercent: Int,
        val workoutEatBackPercent: Int,
    )

    /** Evaluated calorie budget, protein progress, and estimated fat balance for one day. */
    data class DaySummary(
        val dayKey: String,
        val rawEatenKcal: Int,
        val effectiveEatenKcal: Int,
        val safetyBufferPercent: Int,
        val proteinGrams: Int,
        val proteinTargetGrams: Int,
        val proteinProgress: Double,
        val workoutBurnKcal: Int,
        val workoutBurnTargetKcal: Int,
        val allowedKcal: Int,
        val remainingKcal: Int,
        val isOverBudget: Boolean,
        val calorieProgress: Double,
        val burnedKcal: Int,
        val usedFallbackBurn: Boolean,
        val hasFoodLogged: Boolean,
        val deficitKcal: Int,
        val fatBurnedGrams: Double,
    )

    /** One bar in the trailing 7-day deficit strip. */
    data class DayBar(
        val dayKey: String,
        val summary: DaySummary,
        val fillFraction: Double,
        val isSurplus: Boolean,
    )

    /** Trailing multi-day fat-balance summary covering up to [windowDays] days (oldest to newest). */
    data class WindowSummary(
        val bars: List<DayBar>,
        val totalDeficitKcal: Int,
        val estimatedFatChangeKg: Double,
        val loggedDays: Int,
    )

    /**
     * Mifflin-St Jeor resting basal metabolic rate fallback (kcal/day) used only when strap
     * expenditure has not banked yet for a day.
     */
    fun estimatedBmrKcal(
        weightKg: Double,
        heightCm: Double,
        age: Int,
        sex: String,
    ): Int {
        val safeWeight = if (weightKg > 0.0) weightKg else 75.0
        val safeHeight = if (heightCm > 0.0) heightCm else 175.0
        val safeAge = if (age > 0) age.toDouble() else 30.0
        val base = 10.0 * safeWeight + 6.25 * safeHeight - 5.0 * safeAge
        val normalizedSex = sex.trim().lowercase()
        val offset = when (normalizedSex) {
            "male" -> 5.0
            "female" -> -161.0
            else -> -78.0
        }
        val clamped = min(maxBmrKcal, max(minBmrKcal, base + offset))
        return clamped.roundToInt()
    }

    /** Evaluates one calendar day's calorie budget, protein progress, and estimated fat balance. */
    fun evaluateDay(input: DayInput): DaySummary {
        val rawEaten = max(0, input.rawEatenKcal)
        val bufferPct = min(maxSafetyBufferPercent, max(0, input.safetyBufferPercent))
        val effectiveEaten = if (rawEaten == 0) {
            0
        } else {
            (rawEaten.toDouble() * (1.0 + bufferPct.toDouble() / 100.0)).roundToInt()
        }

        val workoutBurn = max(0, input.workoutBurnKcal)
        val workoutGoal = max(0, input.workoutBurnTargetKcal)
        val baseAllowance = min(maxAllowanceKcal, max(minAllowanceKcal, input.dailyAllowanceKcal))
        val eatBackPct = min(100, max(0, input.workoutEatBackPercent))
        val eatBackBonus = (workoutBurn.toDouble() * eatBackPct.toDouble() / 100.0).roundToInt()
        val allowed = baseAllowance + eatBackBonus
        val remaining = allowed - effectiveEaten
        val isOver = remaining < 0
        val calProgress = if (allowed > 0) {
            min(1.0, max(0.0, effectiveEaten.toDouble() / allowed.toDouble()))
        } else {
            0.0
        }

        val protein = max(0, input.proteinGrams)
        val proteinTarget = min(maxProteinTargetGrams, max(minProteinTargetGrams, input.proteinTargetGrams))
        val proteinProg = min(1.0, max(0.0, protein.toDouble() / proteinTarget.toDouble()))

        val usedFallback = input.burnedKcal <= 0
        val resolvedBurned = if (usedFallback) {
            max(0, input.fallbackBmrKcal) + workoutBurn
        } else {
            max(input.burnedKcal, workoutBurn)
        }

        val hasLogged = rawEaten > 0
        val deficit = if (hasLogged) (resolvedBurned - effectiveEaten) else 0
        val fatGrams = if (hasLogged) (deficit.toDouble() / kcalPerGramFat) else 0.0

        return DaySummary(
            dayKey = input.dayKey,
            rawEatenKcal = rawEaten,
            effectiveEatenKcal = effectiveEaten,
            safetyBufferPercent = bufferPct,
            proteinGrams = protein,
            proteinTargetGrams = proteinTarget,
            proteinProgress = proteinProg,
            workoutBurnKcal = workoutBurn,
            workoutBurnTargetKcal = workoutGoal,
            allowedKcal = allowed,
            remainingKcal = remaining,
            isOverBudget = isOver,
            calorieProgress = calProgress,
            burnedKcal = resolvedBurned,
            usedFallbackBurn = usedFallback,
            hasFoodLogged = hasLogged,
            deficitKcal = deficit,
            fatBurnedGrams = fatGrams,
        )
    }

    /** Evaluates a trailing multi-day window (oldest to newest) for the 7-day fat-balance strip. */
    fun evaluateWindow(days: List<DayInput>): WindowSummary {
        val slice = if (days.size > windowDays) days.takeLast(windowDays) else days
        val summaries = slice.map { evaluateDay(it) }

        var maxAbsDeficit = barScaleFloorKcal
        var totalDeficit = 0
        var loggedDays = 0

        for (s in summaries) {
            if (s.hasFoodLogged) {
                loggedDays += 1
                totalDeficit += s.deficitKcal
                val magnitude = abs(s.deficitKcal)
                if (magnitude > maxAbsDeficit) {
                    maxAbsDeficit = magnitude
                }
            }
        }

        val bars = summaries.map { s ->
            if (!s.hasFoodLogged) {
                DayBar(dayKey = s.dayKey, summary = s, fillFraction = 0.0, isSurplus = false)
            } else {
                val rawFrac = abs(s.deficitKcal).toDouble() / maxAbsDeficit.toDouble()
                val fill = if (s.deficitKcal == 0) {
                    minLoggedBarFraction
                } else {
                    min(1.0, max(minLoggedBarFraction, rawFrac))
                }
                DayBar(
                    dayKey = s.dayKey,
                    summary = s,
                    fillFraction = fill,
                    isSurplus = s.deficitKcal < 0,
                )
            }
        }

        val fatChangeKg = if (loggedDays > 0) (-totalDeficit.toDouble() / kcalPerKgFat) else 0.0
        return WindowSummary(
            bars = bars,
            totalDeficitKcal = totalDeficit,
            estimatedFatChangeKg = fatChangeKg,
            loggedDays = loggedDays,
        )
    }
}
