package com.noop.analytics

import com.noop.data.DailyMetric
import com.noop.protocol.DeviceFamily
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor

/**
 * DailyBriefEngine.kt — deterministic, zero-network daily physiological briefing & AI prompt
 * context synthesizer.
 *
 * Combines ReadinessEngine, EffortTargetEngine, SleepPlannerEngine, TrainingLoadEngine, SleepDebt,
 * RecoveryForecaster, and DataCompletenessAdvisor into one structured Daily Brief that:
 *   1. Powers the offline Daily Briefing card in Coach (zero API key required), and
 *   2. Formats a compact (~250–350 token) SYNTHESIZED ON-DEVICE INTELLIGENCE block for opt-in
 *      BYOK AI Coach prompts so the LLM reasons from pre-computed physiology rather than guessing.
 *
 * Pure, deterministic, DB-free. WELLNESS ONLY — APPROXIMATE, NOT MEDICAL ADVICE.
 * Mirrors Swift `StrandAnalytics.DailyBriefEngine` byte-for-byte.
 */
object DailyBriefEngine {

    // Tuning constants (pinned by test; mirror Swift DailyBriefEngine exactly)

    /** Trailing days inspected for baseline completeness counts (HRV/RHR/sleep/vitals). */
    const val recentWindowDays: Int = 30

    /** Trailing days averaged for recent personal sleep efficiency. */
    const val efficiencyWindowDays: Int = 14

    /** Trailing days averaged for recent mean Effort used by SleepPlannerEngine. */
    const val effortMeanWindowDays: Int = 14

    // Types

    /** Inputs assembled from local on-device store and profile preferences. */
    data class Inputs(
        val days: List<DailyMetric>,
        val today: String? = null,
        val deviceFamily: DeviceFamily? = null,
        val profileAge: Int? = null,
        val targetWakeMinuteOfDay: Int = SleepPlannerEngine.defaultWakeMinuteOfDay,
        val windDownLeadMinutes: Int = SleepPlannerEngine.defaultWindDownLeadMinutes,
        val todayHrSampleCount: Int = 0,
        val hasImportedHistory: Boolean = false,
        val illnessLevel: IllnessSignalEngine.Level? = null,
        val circadianTempMinHour: Double? = null,
        val latestNightSparseMotion: Boolean = false,
        val latestNightHrvOverCounted: Boolean = false,
    )

    /** Synthesized daily physiological snapshot uniting all core on-device planning engines. */
    data class Brief(
        val day: String?,
        val deviceFamily: DeviceFamily?,
        val charge: Double?,
        val todayEffort: Double?,
        val latestSleepMinutes: Double?,
        val latestHrv: Double?,
        val latestRhr: Int?,
        val personalSleepNeedHours: Double,
        val sleepDebtMinutes: Double,
        val readiness: ReadinessEngine.Readiness,
        val trainingLoad: TrainingLoadEngine.Result,
        val effortTarget: EffortTargetEngine.Target,
        val sleepPlan: SleepPlannerEngine.Plan,
        val recoveryForecast: RecoveryForecast?,
        val completeness: DataCompletenessAdvisor.Assessment,
    ) {
        /** True when at least one daily metric row exists to anchor the briefing. */
        val hasData: Boolean get() = day != null
    }

    // Build

    /**
     * Synthesize today's structured offline daily briefing from stored daily metrics.
     * Mirrors Swift `DailyBriefEngine.build`.
     */
    fun build(inputs: Inputs): Brief {
        val sorted = inputs.days.sortedBy { it.day }
        val latest = if (inputs.today != null) {
            sorted.firstOrNull { it.day == inputs.today } ?: sorted.lastOrNull()
        } else {
            sorted.lastOrNull()
        }

        val readiness = ReadinessEngine.evaluate(days = sorted, today = inputs.today)

        val loads = sorted.map { TrainingLoadEngine.DailyLoad(it.day, it.strain) }
        val trainingLoad = TrainingLoadEngine.evaluate(days = loads, through = latest?.day)

        val sleepRows = sorted.mapNotNull { d ->
            val m = d.totalSleepMin
            if (m != null && m > 0.0) m else null
        }
        val nightlyHours = sleepRows.map { it / 60.0 }
        val personalNeedHours = RestScorer.personalizedNeedHours(
            nightlyHours = nightlyHours,
            age = inputs.profileAge,
        )

        val debtSeries = sorted.map { it.day to it.totalSleepMin }
        val debtLedger = SleepDebt.ledger(series = debtSeries, needHours = personalNeedHours)
        val sleepDebtMin = debtLedger.magnitudeMin

        val recentWindow = sorted.takeLast(recentWindowDays)
        val hrvNights = recentWindow.count { it.avgHrv != null }
        val rhrNights = recentWindow.count { it.restingHr != null }
        val sleepNights = recentWindow.count { (it.totalSleepMin ?: 0.0) > 0.0 }
        val respNights = recentWindow.count { it.respRateBpm != null }
        val tempNights = recentWindow.count { (it.skinTempDevC ?: it.skinTempC) != null }
        val spo2Nights = recentWindow.count { it.spo2Pct != null }

        val chargeConfidence = when {
            latest?.recovery == null -> ScoreConfidence.CALIBRATING
            hrvNights >= DataCompletenessAdvisor.trustedBaselineNights -> ScoreConfidence.SOLID
            else -> ScoreConfidence.BUILDING
        }

        val effortConfidence = when {
            latest?.strain == null -> ScoreConfidence.CALIBRATING
            inputs.todayHrSampleCount == 0 && inputs.hasImportedHistory -> ScoreConfidence.SOLID
            inputs.todayHrSampleCount >= DataCompletenessAdvisor.solidEffortSampleTarget -> ScoreConfidence.SOLID
            else -> ScoreConfidence.BUILDING
        }

        val latestStaged = ((latest?.deepMin ?: 0.0) + (latest?.remMin ?: 0.0)) > 0.0
        val restConfidence = when {
            (latest?.totalSleepMin ?: 0.0) <= 0.0 -> ScoreConfidence.CALIBRATING
            latestStaged && !inputs.latestNightSparseMotion -> ScoreConfidence.SOLID
            else -> ScoreConfidence.BUILDING
        }

        val effortTarget = EffortTargetEngine.evaluate(
            EffortTargetEngine.Inputs(
                charge = latest?.recovery,
                chargeConfidence = chargeConfidence,
                readinessLevel = readiness.level,
                acwr = readiness.acwr,
                monotony = readiness.monotony,
                tsb = if (trainingLoad.isAvailable) trainingLoad.balance else null,
                sleepDebtMin = sleepDebtMin,
                illnessLevel = inputs.illnessLevel,
                todayEffort = latest?.strain,
            ),
        )

        val recentEfforts = sorted.takeLast(effortMeanWindowDays).mapNotNull { it.strain }
        val recentMeanEffort = if (recentEfforts.isEmpty()) {
            null
        } else {
            recentEfforts.sum() / recentEfforts.size.toDouble()
        }

        val recentEfficiencies = sorted.takeLast(efficiencyWindowDays)
            .mapNotNull { normalizedEfficiency(it.efficiency) }
        val meanEfficiency = if (recentEfficiencies.isEmpty()) {
            null
        } else {
            recentEfficiencies.sum() / recentEfficiencies.size.toDouble()
        }

        val sleepPlan = SleepPlannerEngine.plan(
            SleepPlannerEngine.Inputs(
                baseNeedMinutes = personalNeedHours * 60.0,
                sleepDebtMinutes = sleepDebtMin,
                todayEffort = latest?.strain,
                recentMeanEffort = recentMeanEffort,
                targetWakeMinuteOfDay = inputs.targetWakeMinuteOfDay,
                recentSleepEfficiency = meanEfficiency,
                circadianTempMinHour = inputs.circadianTempMinHour,
                windDownLeadMinutes = inputs.windDownLeadMinutes,
            ),
        )

        val recentCharges = sorted.mapNotNull { it.recovery }
        val allEfforts = sorted.mapNotNull { it.strain }
        val plannedSleepHours = sleepPlan.targetAsleepMinutes.toDouble() / 60.0
        val recoveryForecast = RecoveryForecaster.forecast(
            recentCharge = recentCharges,
            recentEffort = allEfforts,
            todayEffort = latest?.strain,
            plannedSleepHours = plannedSleepHours,
            needHours = personalNeedHours,
            needNights = nightlyHours.size,
        )

        val completeness = DataCompletenessAdvisor.evaluate(
            DataCompletenessAdvisor.Inputs(
                deviceFamily = inputs.deviceFamily,
                hrvBaselineNights = hrvNights,
                rhrBaselineNights = rhrNights,
                sleepNights = sleepNights,
                respRateNights = respNights,
                skinTempNights = tempNights,
                spo2Nights = spo2Nights,
                todayHrSampleCount = inputs.todayHrSampleCount,
                hasImportedHistory = inputs.hasImportedHistory,
                latestNightHrOnly = latest?.sleepHrOnly == true,
                latestNightSparseMotion = inputs.latestNightSparseMotion,
                latestNightHrvOverCounted = inputs.latestNightHrvOverCounted,
                chargeConfidence = chargeConfidence,
                effortConfidence = effortConfidence,
                restConfidence = restConfidence,
            ),
        )

        return Brief(
            day = latest?.day,
            deviceFamily = inputs.deviceFamily,
            charge = latest?.recovery,
            todayEffort = latest?.strain,
            latestSleepMinutes = latest?.totalSleepMin,
            latestHrv = latest?.avgHrv,
            latestRhr = latest?.restingHr,
            personalSleepNeedHours = personalNeedHours,
            sleepDebtMinutes = sleepDebtMin,
            readiness = readiness,
            trainingLoad = trainingLoad,
            effortTarget = effortTarget,
            sleepPlan = sleepPlan,
            recoveryForecast = recoveryForecast,
            completeness = completeness,
        )
    }

    // AI Prompt Context Formatter

    /**
     * Format a compact (~250–350 token) plain-text summary of pre-computed on-device intelligence
     * for opt-in BYOK AI Coach prompts. Returns an empty string when there is no data.
     * Mirrors Swift `DailyBriefEngine.promptContext`.
     */
    fun promptContext(brief: Brief): String {
        if (!brief.hasData) return ""

        val lines = mutableListOf(
            "SYNTHESIZED ON-DEVICE INTELLIGENCE (pre-computed locally from the user's history - cite directly instead of recomputing):",
        )

        // 1. Readiness + ACWR/monotony.
        val readinessParts = mutableListOf(
            "level=${brief.readiness.level.name.lowercase(Locale.US)}",
            "confidence=${brief.readiness.confidence.raw}",
        )
        brief.readiness.acwr?.let { readinessParts.add("ACWR=${formatTwo(it)}") }
        brief.readiness.monotony?.let { readinessParts.add("monotony=${formatOne(it)}") }
        lines.add("  Readiness: ${readinessParts.joinToString(", ")}")

        // 2. Daily Effort Target & remaining budget.
        val et = brief.effortTarget
        val effortLine = StringBuilder()
            .append("  Daily Effort Target (0-100): ")
            .append(roundWhole(et.targetLow))
            .append("-")
            .append(roundWhole(et.targetHigh))
            .append(" (zone=").append(et.zone.raw)
            .append(", status=").append(et.status.raw)
            .append(", confidence=").append(et.confidence.raw)
        brief.todayEffort?.let { cur ->
            effortLine.append(", today=").append(formatOne(cur))
                .append(", remaining=").append(roundWhole(et.remainingLow))
                .append("-").append(roundWhole(et.remainingHigh))
        }
        if (et.limitingFactors.isNotEmpty()) {
            val names = et.limitingFactors.joinToString(",") { it.raw }
            effortLine.append(", limiters=").append(names)
        }
        effortLine.append(")")
        lines.add(effortLine.toString())

        // 3. Long-horizon Banister training load (when contiguous history exists).
        val ctl = brief.trainingLoad.ctl
        val atl = brief.trainingLoad.atl
        val tsb = brief.trainingLoad.tsb
        if (brief.trainingLoad.isAvailable && ctl != null && atl != null && tsb != null) {
            lines.add(
                "  Training Load (42d/7d): CTL=${formatOne(ctl)}, ATL=${formatOne(atl)}, " +
                    "TSB/Form=${formatSignedOne(tsb)} (${brief.trainingLoad.state.name.lowercase(Locale.US)}, " +
                    "${brief.trainingLoad.contiguousDays}d contiguous)",
            )
        }

        // 4. Tonight's Sleep Plan + Sleep Debt.
        val sp = brief.sleepPlan
        val sleepLine = StringBuilder()
            .append("  Tonight's Sleep Plan: asleep=").append(formatDurationMinutes(sp.targetAsleepMinutes))
            .append(", in-bed=").append(formatDurationMinutes(sp.targetTimeInBedMinutes))
            .append(" (bedtime ").append(formatClock24(sp.recommendedBedtimeMinuteOfDay))
            .append(", wind-down ").append(formatClock24(sp.windDownStartMinuteOfDay))
            .append(" for wake ").append(formatClock24(sp.targetWakeMinuteOfDay))
            .append("; need=").append(formatOne(brief.personalSleepNeedHours)).append("h")
            .append(", 14d-debt=").append(roundWhole(brief.sleepDebtMinutes)).append("m")
        if (sp.debtRepaymentMinutes > 0) {
            sleepLine.append(", +").append(sp.debtRepaymentMinutes).append("m debt-repay")
        }
        if (sp.strainSleepBumpMinutes > 0) {
            sleepLine.append(", +").append(sp.strainSleepBumpMinutes).append("m strain-bump")
        }
        sp.circadianDeltaMinutes?.let { delta ->
            val signStr = if (delta >= 0) "+$delta" else "$delta"
            sleepLine.append(", circadian-delta=").append(signStr).append("m")
        }
        sleepLine.append(")")
        lines.add(sleepLine.toString())

        // 5. Tomorrow's Recovery Forecast (when calibrated).
        brief.recoveryForecast?.let { fc ->
            lines.add(
                "  Tomorrow's Charge Estimate: ${roundWhole(fc.charge)} +/- ${roundWhole(fc.band)} " +
                    "(baseline ${roundWhole(fc.baseline)}, assuming ${formatOne(fc.plannedSleepHours)}h sleep, " +
                    "confidence=${fc.confidence.raw})",
            )
        }

        // 6. Hardware-aware data completeness (so Coach knows WHY WHOOP 5.0/MG fields are absent).
        val familyLabel = when (brief.deviceFamily) {
            DeviceFamily.WHOOP5 -> "WHOOP 5.0/MG"
            DeviceFamily.WHOOP4 -> "WHOOP 4.0"
            null -> "wearable"
        }
        val compLine = StringBuilder()
            .append("  Data Completeness (").append(familyLabel).append("): ")
            .append(brief.completeness.completenessPercent).append("% (")
            .append(brief.completeness.tier.raw).append(")")
        if (brief.completeness.findings.isNotEmpty()) {
            val tags = brief.completeness.findings.joinToString(", ") { findingTag(it) }
            compLine.append(" - caveats: ").append(tags)
        }
        lines.add(compLine.toString())

        return lines.joinToString("\n")
    }

    // Helpers

    private fun normalizedEfficiency(raw: Double?): Double? {
        if (raw == null || !raw.isFinite() || raw <= 0.0) return null
        val e = if (raw > 1.5) raw / 100.0 else raw
        return if (e > 0.0 && e <= 1.0) e else null
    }

    private fun formatClock24(minuteOfDay: Int): String {
        val m = SleepPlannerEngine.wrapMinuteOfDay(minuteOfDay)
        return String.format(Locale.US, "%02d:%02d", m / 60, m % 60)
    }

    private fun formatDurationMinutes(minutes: Int): String {
        val clamped = maxOf(0, minutes)
        val h = clamped / 60
        val m = clamped % 60
        return if (m == 0) "${h}h" else "${h}h ${m}m"
    }

    private fun formatOne(value: Double): String = String.format(Locale.US, "%.1f", value)

    private fun formatTwo(value: Double): String = String.format(Locale.US, "%.2f", value)

    private fun formatSignedOne(value: Double): String = String.format(Locale.US, "%+.1f", value)

    private fun roundWhole(value: Double): Int {
        val sign = if (value < 0.0) -1 else 1
        return sign * floor(abs(value) + 0.5).toInt()
    }

    private fun findingTag(finding: DataCompletenessAdvisor.Finding): String {
        val cur = finding.currentCount
        val target = finding.targetCount
        return if (cur != null && target != null) {
            "${finding.kind.raw}($cur/$target)"
        } else {
            finding.kind.raw
        }
    }
}
