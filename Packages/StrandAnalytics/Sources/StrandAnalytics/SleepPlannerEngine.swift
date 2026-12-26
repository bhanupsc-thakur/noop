import Foundation

// SleepPlannerEngine.swift — dynamic optimal bedtime, time-in-bed & wind-down planner.
//
// Pure, deterministic, DB-free. Combines personal sleep need, recent sleep debt (repaid
// gradually rather than in one unrealistic marathon), today's Effort excess over personal
// norm, personal sleep efficiency (asleep / in-bed), target wake time, wind-down lead, and
// optional circadian temperature-minimum phase into tonight's concrete schedule.
//
// WELLNESS / BEHAVIOURAL PLANNING ONLY — APPROXIMATE, NOT MEDICAL ADVICE.
// Mirrors Kotlin `com.noop.analytics.SleepPlannerEngine` byte-for-byte.
public enum SleepPlannerEngine {

    // MARK: - Tuning constants (pinned by test; mirror Kotlin SleepPlannerEngine exactly)

    public static let minutesPerDay: Int = 1440
    public static let minBaseNeedMinutes: Int = 300        // 5h
    public static let maxBaseNeedMinutes: Int = 660        // 11h
    public static let defaultBaseNeedMinutes: Int = 480    // 8h
    public static let defaultWakeMinuteOfDay: Int = 420    // 07:00
    public static let defaultWindDownLeadMinutes: Int = 30
    public static let maxWindDownLeadMinutes: Int = 120

    /// Share of recent sleep debt scheduled for repayment tonight (keeps targets achievable).
    public static let debtRepaymentRate: Double = 0.50
    /// Debts smaller than this are below the actionable threshold (matches SleepDebt.minimumDebtMin).
    public static let minActionableDebtMinutes: Double = 10.0
    /// Hard cap on single-night debt repayment (minutes).
    public static let maxDebtRepaymentMinutes: Int = 90

    /// Extra sleep minutes suggested per Effort point above recent mean (0–100 scale).
    public static let strainMinutesPerEffortPoint: Double = 0.75
    /// Fallback Effort threshold when no recent mean Effort history exists yet.
    public static let highEffortSoloThreshold: Double = 65.0
    /// Hard cap on single-night strain sleep bump (minutes).
    public static let maxStrainBumpMinutes: Int = 30

    /// Caps on total planned asleep and time-in-bed durations (minutes).
    public static let maxTargetAsleepMinutes: Int = 660    // 11h
    public static let maxTargetTimeInBedMinutes: Int = 720 // 12h

    /// Fallback and bounds for personal sleep efficiency (asleep / in-bed).
    public static let defaultEfficiency: Double = 0.90
    public static let minEfficiencyForPlan: Double = 0.72
    public static let maxEfficiencyForPlan: Double = 0.98

    /// Thresholds classifying why tonight's target was bumped above baseline need.
    public static let debtModeThresholdMinutes: Int = 20
    public static let strainModeThresholdMinutes: Int = 15

    // MARK: - Types

    /// High-level focus of tonight's sleep schedule.
    public enum Mode: String, Equatable, Sendable, Codable {
        case baseline
        case debtRepayment
        case strainRecovery
        case combinedRecovery
    }

    /// Inputs for tonight's personalized sleep schedule.
    public struct Inputs: Equatable, Sendable {
        /// Personal baseline sleep need in minutes (e.g. 480 for 8h).
        public let baseNeedMinutes: Double
        /// Accumulated recent sleep debt magnitude in minutes (≥ 0; negative values treated as 0).
        public let sleepDebtMinutes: Double
        /// Today's Effort on NOOP's 0–100 scale, if available.
        public let todayEffort: Double?
        /// Recent trailing mean Effort on NOOP's 0–100 scale, if available.
        public let recentMeanEffort: Double?
        /// Desired morning wake time as minute of day in [0, 1440) (e.g. 420 = 07:00).
        public let targetWakeMinuteOfDay: Int
        /// Personal recent sleep efficiency (asleep / in-bed, 0–1), or nil to use default.
        public let recentSleepEfficiency: Double?
        /// Optional circadian temperature-minimum clock hour in [0, 24) from CircadianEngine.
        public let circadianTempMinHour: Double?
        /// Minutes before recommended bedtime to start winding down.
        public let windDownLeadMinutes: Int

        public init(baseNeedMinutes: Double = Double(SleepPlannerEngine.defaultBaseNeedMinutes),
                    sleepDebtMinutes: Double = 0.0,
                    todayEffort: Double? = nil,
                    recentMeanEffort: Double? = nil,
                    targetWakeMinuteOfDay: Int = SleepPlannerEngine.defaultWakeMinuteOfDay,
                    recentSleepEfficiency: Double? = nil,
                    circadianTempMinHour: Double? = nil,
                    windDownLeadMinutes: Int = SleepPlannerEngine.defaultWindDownLeadMinutes) {
            self.baseNeedMinutes = baseNeedMinutes
            self.sleepDebtMinutes = sleepDebtMinutes
            self.todayEffort = todayEffort
            self.recentMeanEffort = recentMeanEffort
            self.targetWakeMinuteOfDay = targetWakeMinuteOfDay
            self.recentSleepEfficiency = recentSleepEfficiency
            self.circadianTempMinHour = circadianTempMinHour
            self.windDownLeadMinutes = windDownLeadMinutes
        }
    }

    /// Actionable tonight's sleep schedule derived from Inputs.
    public struct Plan: Equatable, Sendable {
        public let mode: Mode
        public let baseNeedMinutes: Int
        public let debtRepaymentMinutes: Int
        public let strainSleepBumpMinutes: Int
        public let targetAsleepMinutes: Int
        public let targetTimeInBedMinutes: Int
        public let assumedEfficiency: Double
        public let targetWakeMinuteOfDay: Int
        public let recommendedBedtimeMinuteOfDay: Int
        public let windDownStartMinuteOfDay: Int
        /// Day offset of bedtime relative to the wake day (-1 = previous evening, 0 = same day).
        public let bedtimeDayShift: Int
        /// Day offset of wind-down start relative to the wake day.
        public let windDownDayShift: Int
        /// Signed offset (minutes, [-720, 720]) of recommended bedtime vs circadian biological bedtime.
        /// Positive means later than biological clock; negative means earlier. Nil if phase unavailable.
        public let circadianDeltaMinutes: Int?

        public init(mode: Mode,
                    baseNeedMinutes: Int,
                    debtRepaymentMinutes: Int,
                    strainSleepBumpMinutes: Int,
                    targetAsleepMinutes: Int,
                    targetTimeInBedMinutes: Int,
                    assumedEfficiency: Double,
                    targetWakeMinuteOfDay: Int,
                    recommendedBedtimeMinuteOfDay: Int,
                    windDownStartMinuteOfDay: Int,
                    bedtimeDayShift: Int,
                    windDownDayShift: Int,
                    circadianDeltaMinutes: Int?) {
            self.mode = mode
            self.baseNeedMinutes = baseNeedMinutes
            self.debtRepaymentMinutes = debtRepaymentMinutes
            self.strainSleepBumpMinutes = strainSleepBumpMinutes
            self.targetAsleepMinutes = targetAsleepMinutes
            self.targetTimeInBedMinutes = targetTimeInBedMinutes
            self.assumedEfficiency = assumedEfficiency
            self.targetWakeMinuteOfDay = targetWakeMinuteOfDay
            self.recommendedBedtimeMinuteOfDay = recommendedBedtimeMinuteOfDay
            self.windDownStartMinuteOfDay = windDownStartMinuteOfDay
            self.bedtimeDayShift = bedtimeDayShift
            self.windDownDayShift = windDownDayShift
            self.circadianDeltaMinutes = circadianDeltaMinutes
        }

        /// Planned extra in-bed buffer beyond asleep duration (latency + brief awakenings).
        public var awakeBufferMinutes: Int { max(0, targetTimeInBedMinutes - targetAsleepMinutes) }
    }

    // MARK: - Planning

    /// Build tonight's optimal bedtime, wind-down time, and sleep-duration target.
    /// Kotlin twin: `SleepPlannerEngine.plan`.
    public static func plan(_ inputs: Inputs) -> Plan {
        let baseRaw = inputs.baseNeedMinutes.isFinite ? inputs.baseNeedMinutes : Double(defaultBaseNeedMinutes)
        let baseNeed = clampInt(roundToInt(baseRaw), minBaseNeedMinutes, maxBaseNeedMinutes)

        let debtClean = (inputs.sleepDebtMinutes.isFinite && inputs.sleepDebtMinutes >= minActionableDebtMinutes)
            ? inputs.sleepDebtMinutes : 0.0
        let debtRepayment = min(maxDebtRepaymentMinutes, roundToInt(debtClean * debtRepaymentRate))

        let strainBump: Int
        if let today = inputs.todayEffort, today.isFinite, today > 0 {
            if let meanEff = inputs.recentMeanEffort, meanEff.isFinite, meanEff >= 0 {
                let excess = max(0.0, today - meanEff)
                strainBump = min(maxStrainBumpMinutes, roundToInt(excess * strainMinutesPerEffortPoint))
            } else if today > highEffortSoloThreshold {
                let excess = today - highEffortSoloThreshold
                strainBump = min(maxStrainBumpMinutes, roundToInt(excess * strainMinutesPerEffortPoint))
            } else {
                strainBump = 0
            }
        } else {
            strainBump = 0
        }

        let targetAsleep = min(maxTargetAsleepMinutes, baseNeed + debtRepayment + strainBump)

        let effRaw: Double
        if let e = inputs.recentSleepEfficiency, e.isFinite, e > 0 {
            effRaw = e
        } else {
            effRaw = defaultEfficiency
        }
        let assumedEff = clampDouble(effRaw, minEfficiencyForPlan, maxEfficiencyForPlan)
        let rawTib = roundToInt(Double(targetAsleep) / assumedEff)
        let targetTib = min(maxTargetTimeInBedMinutes, max(targetAsleep, rawTib))

        let wake = wrapMinuteOfDay(inputs.targetWakeMinuteOfDay)
        let lead = clampInt(inputs.windDownLeadMinutes, 0, maxWindDownLeadMinutes)

        let bedtimeRaw = wake - targetTib
        let windDownRaw = bedtimeRaw - lead
        let recommendedBedtime = wrapMinuteOfDay(bedtimeRaw)
        let windDownStart = wrapMinuteOfDay(windDownRaw)
        let bedtimeShift = floorDiv(bedtimeRaw, minutesPerDay)
        let windDownShift = floorDiv(windDownRaw, minutesPerDay)

        let circadianDelta: Int?
        if let tempMinHour = inputs.circadianTempMinHour, tempMinHour.isFinite {
            let bioWakeHours = tempMinHour + CircadianEngine.cbtMinBeforeWakeHours
            let bioBedtimeHours = bioWakeHours - (Double(targetTib) / 60.0)
            let bioBedtimeMin = wrapMinuteOfDay(roundToInt(bioBedtimeHours * 60.0))
            circadianDelta = signedCircularDeltaMinutes(from: bioBedtimeMin, to: recommendedBedtime)
        } else {
            circadianDelta = nil
        }

        let hasDebtMode = debtRepayment >= debtModeThresholdMinutes
        let hasStrainMode = strainBump >= strainModeThresholdMinutes
        let mode: Mode
        if hasDebtMode && hasStrainMode {
            mode = .combinedRecovery
        } else if hasDebtMode {
            mode = .debtRepayment
        } else if hasStrainMode {
            mode = .strainRecovery
        } else {
            mode = .baseline
        }

        return Plan(
            mode: mode,
            baseNeedMinutes: baseNeed,
            debtRepaymentMinutes: debtRepayment,
            strainSleepBumpMinutes: strainBump,
            targetAsleepMinutes: targetAsleep,
            targetTimeInBedMinutes: targetTib,
            assumedEfficiency: assumedEff,
            targetWakeMinuteOfDay: wake,
            recommendedBedtimeMinuteOfDay: recommendedBedtime,
            windDownStartMinuteOfDay: windDownStart,
            bedtimeDayShift: bedtimeShift,
            windDownDayShift: windDownShift,
            circadianDeltaMinutes: circadianDelta
        )
    }

    // MARK: - Helpers

    /// Wrap any signed minute offset into [0, 1440).
    /// Kotlin twin: `SleepPlannerEngine.wrapMinuteOfDay`.
    public static func wrapMinuteOfDay(_ minute: Int) -> Int {
        let r = minute % minutesPerDay
        return r < 0 ? r + minutesPerDay : r
    }

    /// Shortest signed difference (to - from) on a 24h clock, in [-720, 720].
    /// Kotlin twin: `SleepPlannerEngine.signedCircularDeltaMinutes`.
    public static func signedCircularDeltaMinutes(from: Int, to: Int) -> Int {
        var diff = wrapMinuteOfDay(to) - wrapMinuteOfDay(from)
        if diff > minutesPerDay / 2 { diff -= minutesPerDay }
        if diff < -minutesPerDay / 2 { diff += minutesPerDay }
        return diff
    }

    private static func floorDiv(_ a: Int, _ b: Int) -> Int {
        let q = a / b
        let r = a % b
        return (r != 0 && ((a < 0) != (b < 0))) ? q - 1 : q
    }

    private static func clampInt(_ x: Int, _ lo: Int, _ hi: Int) -> Int {
        min(max(x, lo), hi)
    }

    private static func clampDouble(_ x: Double, _ lo: Double, _ hi: Double) -> Double {
        if x < lo { return lo }
        if x > hi { return hi }
        return x
    }

    private static func roundToInt(_ x: Double) -> Int {
        Int(x.rounded(.toNearestOrAwayFromZero))
    }
}
