import Foundation
import WhoopProtocol
import WhoopStore

// DailyBriefEngine.swift — deterministic, zero-network daily physiological briefing & AI prompt
// context synthesizer.
//
// Combines ReadinessEngine, EffortTargetEngine, SleepPlannerEngine, TrainingLoadEngine, SleepDebt,
// RecoveryForecaster, and DataCompletenessAdvisor into one structured Daily Brief that:
//   1. Powers the offline Daily Briefing card in Coach (zero API key required), and
//   2. Formats a compact (~250–350 token) SYNTHESIZED ON-DEVICE INTELLIGENCE block for opt-in
//      BYOK AI Coach prompts so the LLM reasons from pre-computed physiology rather than guessing.
//
// Pure, deterministic, DB-free. WELLNESS ONLY — APPROXIMATE, NOT MEDICAL ADVICE.
// Mirrors Kotlin `com.noop.analytics.DailyBriefEngine` byte-for-byte.
public enum DailyBriefEngine {

    // MARK: - Tuning constants (pinned by test; mirror Kotlin DailyBriefEngine exactly)

    /// Trailing days inspected for baseline completeness counts (HRV/RHR/sleep/vitals).
    public static let recentWindowDays: Int = 30
    /// Trailing days averaged for recent personal sleep efficiency.
    public static let efficiencyWindowDays: Int = 14
    /// Trailing days averaged for recent mean Effort used by SleepPlannerEngine.
    public static let effortMeanWindowDays: Int = 14

    // MARK: - Types

    /// Inputs assembled from local on-device store and profile preferences.
    public struct Inputs: Equatable {
        public let days: [DailyMetric]
        public let today: String?
        public let deviceFamily: DeviceFamily?
        public let profileAge: Int?
        public let targetWakeMinuteOfDay: Int
        public let windDownLeadMinutes: Int
        public let todayHrSampleCount: Int
        public let hasImportedHistory: Bool
        public let illnessLevel: IllnessSignalEngine.Level?
        public let circadianTempMinHour: Double?
        public let latestNightSparseMotion: Bool
        public let latestNightHrvOverCounted: Bool

        public init(days: [DailyMetric],
                    today: String? = nil,
                    deviceFamily: DeviceFamily? = nil,
                    profileAge: Int? = nil,
                    targetWakeMinuteOfDay: Int = SleepPlannerEngine.defaultWakeMinuteOfDay,
                    windDownLeadMinutes: Int = SleepPlannerEngine.defaultWindDownLeadMinutes,
                    todayHrSampleCount: Int = 0,
                    hasImportedHistory: Bool = false,
                    illnessLevel: IllnessSignalEngine.Level? = nil,
                    circadianTempMinHour: Double? = nil,
                    latestNightSparseMotion: Bool = false,
                    latestNightHrvOverCounted: Bool = false) {
            self.days = days
            self.today = today
            self.deviceFamily = deviceFamily
            self.profileAge = profileAge
            self.targetWakeMinuteOfDay = targetWakeMinuteOfDay
            self.windDownLeadMinutes = windDownLeadMinutes
            self.todayHrSampleCount = todayHrSampleCount
            self.hasImportedHistory = hasImportedHistory
            self.illnessLevel = illnessLevel
            self.circadianTempMinHour = circadianTempMinHour
            self.latestNightSparseMotion = latestNightSparseMotion
            self.latestNightHrvOverCounted = latestNightHrvOverCounted
        }
    }

    /// Synthesized daily physiological snapshot uniting all core on-device planning engines.
    public struct Brief: Equatable {
        public let day: String?
        public let deviceFamily: DeviceFamily?
        public let charge: Double?
        public let todayEffort: Double?
        public let latestSleepMinutes: Double?
        public let latestHrv: Double?
        public let latestRhr: Int?
        public let personalSleepNeedHours: Double
        public let sleepDebtMinutes: Double
        public let readiness: ReadinessEngine.Readiness
        public let trainingLoad: TrainingLoadEngine.Result
        public let effortTarget: EffortTargetEngine.Target
        public let sleepPlan: SleepPlannerEngine.Plan
        public let recoveryForecast: RecoveryForecast?
        public let completeness: DataCompletenessAdvisor.Assessment

        public init(day: String?,
                    deviceFamily: DeviceFamily?,
                    charge: Double?,
                    todayEffort: Double?,
                    latestSleepMinutes: Double?,
                    latestHrv: Double?,
                    latestRhr: Int?,
                    personalSleepNeedHours: Double,
                    sleepDebtMinutes: Double,
                    readiness: ReadinessEngine.Readiness,
                    trainingLoad: TrainingLoadEngine.Result,
                    effortTarget: EffortTargetEngine.Target,
                    sleepPlan: SleepPlannerEngine.Plan,
                    recoveryForecast: RecoveryForecast?,
                    completeness: DataCompletenessAdvisor.Assessment) {
            self.day = day
            self.deviceFamily = deviceFamily
            self.charge = charge
            self.todayEffort = todayEffort
            self.latestSleepMinutes = latestSleepMinutes
            self.latestHrv = latestHrv
            self.latestRhr = latestRhr
            self.personalSleepNeedHours = personalSleepNeedHours
            self.sleepDebtMinutes = sleepDebtMinutes
            self.readiness = readiness
            self.trainingLoad = trainingLoad
            self.effortTarget = effortTarget
            self.sleepPlan = sleepPlan
            self.recoveryForecast = recoveryForecast
            self.completeness = completeness
        }

        /// True when at least one daily metric row exists to anchor the briefing.
        public var hasData: Bool { day != nil }
    }

    // MARK: - Build

    /// Synthesize today's structured offline daily briefing from stored daily metrics.
    /// Kotlin twin: `DailyBriefEngine.build`.
    public static func build(_ inputs: Inputs) -> Brief {
        let sorted = inputs.days.sorted { $0.day < $1.day }
        let latest: DailyMetric?
        if let today = inputs.today {
            latest = sorted.first { $0.day == today } ?? sorted.last
        } else {
            latest = sorted.last
        }

        let readiness = ReadinessEngine.evaluate(days: sorted, today: inputs.today)

        let loads = sorted.map { TrainingLoadEngine.DailyLoad(day: $0.day, load: $0.strain) }
        let trainingLoad = TrainingLoadEngine.evaluate(days: loads, through: latest?.day)

        let sleepRows = sorted.compactMap { d -> Double? in
            guard let m = d.totalSleepMin, m > 0 else { return nil }
            return m
        }
        let nightlyHours = sleepRows.map { $0 / 60.0 }
        let personalNeedHours = AnalyticsEngine.Rest.personalizedNeedHours(
            nightlyHours: nightlyHours,
            age: inputs.profileAge
        )

        let debtSeries = sorted.map { (day: $0.day, totalSleepMin: $0.totalSleepMin) }
        let debtLedger = SleepDebt.ledger(series: debtSeries, needHours: personalNeedHours)
        let sleepDebtMin = debtLedger.magnitudeMin

        let recentWindow = Array(sorted.suffix(recentWindowDays))
        let hrvNights = recentWindow.compactMap { $0.avgHrv }.count
        let rhrNights = recentWindow.compactMap { $0.restingHr }.count
        let sleepNights = recentWindow.filter { ($0.totalSleepMin ?? 0) > 0 }.count
        let respNights = recentWindow.compactMap { $0.respRateBpm }.count
        let tempNights = recentWindow.compactMap { $0.skinTempDevC ?? $0.skinTempC }.count
        let spo2Nights = recentWindow.compactMap { $0.spo2Pct }.count

        let chargeConfidence: ScoreConfidence
        if latest?.recovery == nil {
            chargeConfidence = .calibrating
        } else if hrvNights >= DataCompletenessAdvisor.trustedBaselineNights {
            chargeConfidence = .solid
        } else {
            chargeConfidence = .building
        }

        let effortConfidence: ScoreConfidence
        if latest?.strain == nil {
            effortConfidence = .calibrating
        } else if inputs.todayHrSampleCount == 0 && inputs.hasImportedHistory {
            effortConfidence = .solid
        } else if inputs.todayHrSampleCount >= DataCompletenessAdvisor.solidEffortSampleTarget {
            effortConfidence = .solid
        } else {
            effortConfidence = .building
        }

        let latestStaged = ((latest?.deepMin ?? 0) + (latest?.remMin ?? 0)) > 0
        let restConfidence: ScoreConfidence
        if (latest?.totalSleepMin ?? 0) <= 0 {
            restConfidence = .calibrating
        } else if latestStaged && !inputs.latestNightSparseMotion {
            restConfidence = .solid
        } else {
            restConfidence = .building
        }

        let effortTarget = EffortTargetEngine.evaluate(.init(
            charge: latest?.recovery,
            chargeConfidence: chargeConfidence,
            readinessLevel: readiness.level,
            acwr: readiness.acwr,
            monotony: readiness.monotony,
            tsb: trainingLoad.isAvailable ? trainingLoad.balance : nil,
            sleepDebtMin: sleepDebtMin,
            illnessLevel: inputs.illnessLevel,
            todayEffort: latest?.strain
        ))

        let recentEfforts = sorted.suffix(effortMeanWindowDays).compactMap { $0.strain }
        let recentMeanEffort: Double? = recentEfforts.isEmpty
            ? nil
            : recentEfforts.reduce(0, +) / Double(recentEfforts.count)

        let recentEfficiencies = sorted.suffix(efficiencyWindowDays)
            .compactMap { normalizedEfficiency($0.efficiency) }
        let meanEfficiency: Double? = recentEfficiencies.isEmpty
            ? nil
            : recentEfficiencies.reduce(0, +) / Double(recentEfficiencies.count)

        let sleepPlan = SleepPlannerEngine.plan(.init(
            baseNeedMinutes: personalNeedHours * 60.0,
            sleepDebtMinutes: sleepDebtMin,
            todayEffort: latest?.strain,
            recentMeanEffort: recentMeanEffort,
            targetWakeMinuteOfDay: inputs.targetWakeMinuteOfDay,
            recentSleepEfficiency: meanEfficiency,
            circadianTempMinHour: inputs.circadianTempMinHour,
            windDownLeadMinutes: inputs.windDownLeadMinutes
        ))

        let recentCharges = sorted.compactMap { $0.recovery }
        let allEfforts = sorted.compactMap { $0.strain }
        let plannedSleepHours = Double(sleepPlan.targetAsleepMinutes) / 60.0
        let recoveryForecast = RecoveryForecaster.forecast(
            recentCharge: recentCharges,
            recentEffort: allEfforts,
            todayEffort: latest?.strain,
            plannedSleepHours: plannedSleepHours,
            needHours: personalNeedHours,
            needNights: nightlyHours.count
        )

        let completeness = DataCompletenessAdvisor.evaluate(.init(
            deviceFamily: inputs.deviceFamily,
            hrvBaselineNights: hrvNights,
            rhrBaselineNights: rhrNights,
            sleepNights: sleepNights,
            respRateNights: respNights,
            skinTempNights: tempNights,
            spo2Nights: spo2Nights,
            todayHrSampleCount: inputs.todayHrSampleCount,
            hasImportedHistory: inputs.hasImportedHistory,
            latestNightHrOnly: latest?.sleepHrOnly == true,
            latestNightSparseMotion: inputs.latestNightSparseMotion,
            latestNightHrvOverCounted: inputs.latestNightHrvOverCounted,
            chargeConfidence: chargeConfidence,
            effortConfidence: effortConfidence,
            restConfidence: restConfidence
        ))

        return Brief(
            day: latest?.day,
            deviceFamily: inputs.deviceFamily,
            charge: latest?.recovery,
            todayEffort: latest?.strain,
            latestSleepMinutes: latest?.totalSleepMin,
            latestHrv: latest?.avgHrv,
            latestRhr: latest?.restingHr,
            personalSleepNeedHours: personalNeedHours,
            sleepDebtMinutes: sleepDebtMin,
            readiness: readiness,
            trainingLoad: trainingLoad,
            effortTarget: effortTarget,
            sleepPlan: sleepPlan,
            recoveryForecast: recoveryForecast,
            completeness: completeness
        )
    }

    // MARK: - AI Prompt Context Formatter

    /// Format a compact (~250–350 token) plain-text summary of pre-computed on-device intelligence
    /// for opt-in BYOK AI Coach prompts. Returns an empty string when there is no data.
    /// Kotlin twin: `DailyBriefEngine.promptContext`.
    public static func promptContext(for brief: Brief) -> String {
        guard brief.hasData else { return "" }

        var lines: [String] = [
            "SYNTHESIZED ON-DEVICE INTELLIGENCE (pre-computed locally from the user's history - cite directly instead of recomputing):"
        ]

        // 1. Readiness + ACWR/monotony.
        var readinessParts = ["level=\(brief.readiness.level.rawValue)", "confidence=\(brief.readiness.confidence.rawValue)"]
        if let acwr = brief.readiness.acwr {
            readinessParts.append("ACWR=\(formatTwo(acwr))")
        }
        if let mono = brief.readiness.monotony {
            readinessParts.append("monotony=\(formatOne(mono))")
        }
        lines.append("  Readiness: \(readinessParts.joined(separator: ", "))")

        // 2. Daily Effort Target & remaining budget.
        let et = brief.effortTarget
        var effortLine = "  Daily Effort Target (0-100): \(roundWhole(et.targetLow))-\(roundWhole(et.targetHigh)) "
            + "(zone=\(et.zone.rawValue), status=\(et.status.rawValue), confidence=\(et.confidence.rawValue)"
        if let cur = brief.todayEffort {
            effortLine += ", today=\(formatOne(cur)), remaining=\(roundWhole(et.remainingLow))-\(roundWhole(et.remainingHigh))"
        }
        if !et.limitingFactors.isEmpty {
            let names = et.limitingFactors.map { $0.rawValue }.joined(separator: ",")
            effortLine += ", limiters=\(names)"
        }
        effortLine += ")"
        lines.append(effortLine)

        // 3. Long-horizon Banister training load (when contiguous history exists).
        if brief.trainingLoad.isAvailable,
           let ctl = brief.trainingLoad.ctl,
           let atl = brief.trainingLoad.atl,
           let tsb = brief.trainingLoad.tsb {
            lines.append("  Training Load (42d/7d): CTL=\(formatOne(ctl)), ATL=\(formatOne(atl)), "
                         + "TSB/Form=\(formatSignedOne(tsb)) (\(brief.trainingLoad.state.rawValue), "
                         + "\(brief.trainingLoad.contiguousDays)d contiguous)")
        }

        // 4. Tonight's Sleep Plan + Sleep Debt.
        let sp = brief.sleepPlan
        var sleepLine = "  Tonight's Sleep Plan: asleep=\(formatDurationMinutes(sp.targetAsleepMinutes)), "
            + "in-bed=\(formatDurationMinutes(sp.targetTimeInBedMinutes)) "
            + "(bedtime \(formatClock24(sp.recommendedBedtimeMinuteOfDay)), "
            + "wind-down \(formatClock24(sp.windDownStartMinuteOfDay)) for wake \(formatClock24(sp.targetWakeMinuteOfDay)); "
            + "need=\(formatOne(brief.personalSleepNeedHours))h, "
            + "14d-debt=\(roundWhole(brief.sleepDebtMinutes))m"
        if sp.debtRepaymentMinutes > 0 {
            sleepLine += ", +\(sp.debtRepaymentMinutes)m debt-repay"
        }
        if sp.strainSleepBumpMinutes > 0 {
            sleepLine += ", +\(sp.strainSleepBumpMinutes)m strain-bump"
        }
        if let delta = sp.circadianDeltaMinutes {
            sleepLine += ", circadian-delta=\(delta >= 0 ? "+\(delta)" : "\(delta)")m"
        }
        sleepLine += ")"
        lines.append(sleepLine)

        // 5. Tomorrow's Recovery Forecast (when calibrated).
        if let fc = brief.recoveryForecast {
            lines.append("  Tomorrow's Charge Estimate: \(roundWhole(fc.charge)) +/- \(roundWhole(fc.band)) "
                         + "(baseline \(roundWhole(fc.baseline)), assuming \(formatOne(fc.plannedSleepHours))h sleep, "
                         + "confidence=\(fc.confidence.rawValue))")
        }

        // 6. Hardware-aware data completeness (so Coach knows WHY WHOOP 5.0/MG fields are absent).
        let familyLabel: String
        switch brief.deviceFamily {
        case .whoop5: familyLabel = "WHOOP 5.0/MG"
        case .whoop4: familyLabel = "WHOOP 4.0"
        case .none: familyLabel = "wearable"
        }
        var compLine = "  Data Completeness (\(familyLabel)): \(brief.completeness.completenessPercent)% "
            + "(\(brief.completeness.tier.rawValue))"
        if !brief.completeness.findings.isEmpty {
            let tags = brief.completeness.findings.map { findingTag($0) }.joined(separator: ", ")
            compLine += " - caveats: \(tags)"
        }
        lines.append(compLine)

        return lines.joined(separator: "\n")
    }

    // MARK: - Helpers

    private static func normalizedEfficiency(_ raw: Double?) -> Double? {
        guard var e = raw, e.isFinite, e > 0 else { return nil }
        if e > 1.5 { e /= 100.0 }
        guard e > 0, e <= 1.0 else { return nil }
        return e
    }

    private static func formatClock24(_ minuteOfDay: Int) -> String {
        let m = SleepPlannerEngine.wrapMinuteOfDay(minuteOfDay)
        return String(format: "%02d:%02d", m / 60, m % 60)
    }

    private static func formatDurationMinutes(_ minutes: Int) -> String {
        let clamped = max(0, minutes)
        let h = clamped / 60
        let m = clamped % 60
        return m == 0 ? "\(h)h" : "\(h)h \(m)m"
    }

    private static func formatOne(_ value: Double) -> String {
        String(format: "%.1f", value)
    }

    private static func formatTwo(_ value: Double) -> String {
        String(format: "%.2f", value)
    }

    private static func formatSignedOne(_ value: Double) -> String {
        String(format: "%+.1f", value)
    }

    private static func roundWhole(_ value: Double) -> Int {
        Int(value.rounded(.toNearestOrAwayFromZero))
    }

    private static func findingTag(_ finding: DataCompletenessAdvisor.Finding) -> String {
        if let cur = finding.currentCount, let target = finding.targetCount {
            return "\(finding.kind.rawValue)(\(cur)/\(target))"
        }
        return finding.kind.rawValue
    }
}
