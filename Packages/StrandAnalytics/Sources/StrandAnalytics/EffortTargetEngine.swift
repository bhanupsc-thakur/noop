import Foundation

// EffortTargetEngine.swift — optimal daily Effort (strain) target & remaining budget coach.
//
// Pure, deterministic, DB-free. Translates morning Charge (recovery), Readiness, ACWR,
// Foster training monotony, Banister Training Stress Balance (TSB), accumulated sleep debt,
// and multi-signal illness heads-up into an actionable daily Effort band on NOOP's canonical
// 0–100 Effort scale (UI surfaces convert to 0–21 if the user prefers the WHOOP display scale).
//
// WELLNESS / TRAINING GUIDANCE ONLY — APPROXIMATE, NOT MEDICAL ADVICE.
// Mirrors Kotlin `com.noop.analytics.EffortTargetEngine` byte-for-byte.
public enum EffortTargetEngine {

    // MARK: - Tuning constants (pinned by test; mirror Kotlin EffortTargetEngine exactly)

    /// Baseline intercept of the continuous Charge → Effort target center curve (0–100 Effort).
    public static let baseCenterIntercept: Double = 20.0
    /// Slope mapping Charge (0–100) to the Effort target center before guardrails.
    public static let baseCenterSlope: Double = 0.56
    /// Half-width (Effort points) of the nominal target band around the center.
    public static let defaultHalfWidth: Double = 10.0
    /// Minimum width (Effort points) kept between targetLow and targetHigh after capping.
    public static let minBandWidth: Double = 14.0
    /// Hard floor for targetLow on the 0–100 Effort axis.
    public static let minTargetLow: Double = 5.0
    /// Hard floor for targetHigh on the 0–100 Effort axis.
    public static let minTargetHigh: Double = 25.0
    /// Hard ceiling for targetHigh on the 0–100 Effort axis.
    public static let maxTargetHigh: Double = 88.0

    /// Cold-start exploratory range when neither Charge nor Readiness is calibrated yet.
    public static let calibratingLow: Double = 20.0
    public static let calibratingHigh: Double = 50.0

    /// Charge threshold below which a red/restorative guardrail engages.
    public static let lowChargeThreshold: Double = 34.0
    /// ACWR threshold flagging a workload spike (Gabbett 2016).
    public static let acwrSpikeThreshold: Double = 1.5
    /// ACWR threshold flagging a fast ramp-up.
    public static let acwrWatchThreshold: Double = 1.3
    /// Foster training monotony threshold flagging low day-to-day variety.
    public static let monotonyHighThreshold: Double = 2.0
    /// Banister TSB (CTL - ATL) threshold below which accumulated fatigue trims the target.
    public static let highFatigueTsbThreshold: Double = -12.0
    /// Sleep-debt magnitude (minutes) above which a sleep-debt limiter trims the target.
    public static let sleepDebtHighMinutes: Double = 90.0

    /// Upper Effort caps applied by specific guardrails.
    public static let illnessRaisedHighCap: Double = 30.0
    public static let illnessMildHighCap: Double = 55.0
    public static let lowChargeHighCap: Double = 42.0
    public static let acwrSpikeHighCap: Double = 52.0
    public static let acwrWatchHighCap: Double = 68.0
    public static let rundownHighCap: Double = 38.0
    public static let strainedHighCap: Double = 58.0

    /// Zone boundary cutoffs on the final targetHigh (0–100 Effort scale).
    public static let restorativeZoneMaxHigh: Double = 40.0
    public static let maintainZoneMaxHigh: Double = 58.0
    public static let optimalBuildZoneMaxHigh: Double = 72.0

    // MARK: - Types

    /// Recommended intensity zone for today's cardiovascular training load.
    public enum Zone: String, Equatable, Sendable, Codable {
        case calibrating
        case restorative
        case maintain
        case optimalBuild
        case peakPush
    }

    /// Live progress of today's Effort relative to the target band.
    public enum Status: String, Equatable, Sendable, Codable {
        case underTarget
        case inZone
        case overTarget
    }

    /// Locale-free physiological factors that trimmed today's target ceiling.
    public enum LimitingFactor: String, Equatable, Sendable, Codable {
        case illnessHeadsUp
        case lowCharge
        case acwrSpike
        case monotonyHigh
        case highFatigue
        case sleepDebtHigh
    }

    /// Inputs gathered from on-device analytics engines for today.
    public struct Inputs: Equatable, Sendable {
        public let charge: Double?
        public let chargeConfidence: ScoreConfidence
        public let readinessLevel: ReadinessEngine.Level?
        public let acwr: Double?
        public let monotony: Double?
        public let tsb: Double?
        public let sleepDebtMin: Double?
        public let illnessLevel: IllnessSignalEngine.Level?
        public let todayEffort: Double?

        public init(charge: Double? = nil,
                    chargeConfidence: ScoreConfidence = .calibrating,
                    readinessLevel: ReadinessEngine.Level? = nil,
                    acwr: Double? = nil,
                    monotony: Double? = nil,
                    tsb: Double? = nil,
                    sleepDebtMin: Double? = nil,
                    illnessLevel: IllnessSignalEngine.Level? = nil,
                    todayEffort: Double? = nil) {
            self.charge = charge
            self.chargeConfidence = chargeConfidence
            self.readinessLevel = readinessLevel
            self.acwr = acwr
            self.monotony = monotony
            self.tsb = tsb
            self.sleepDebtMin = sleepDebtMin
            self.illnessLevel = illnessLevel
            self.todayEffort = todayEffort
        }
    }

    /// Daily Effort target band, remaining budget, live progress, and limiting factors.
    public struct Target: Equatable, Sendable {
        public let zone: Zone
        /// Lower bound of today's Effort target (0–100 scale, whole number).
        public let targetLow: Double
        /// Upper bound of today's Effort target (0–100 scale, whole number).
        public let targetHigh: Double
        /// Remaining Effort needed to reach targetLow (≥ 0).
        public let remainingLow: Double
        /// Remaining Effort budget before exceeding targetHigh (≥ 0).
        public let remainingHigh: Double
        public let status: Status
        /// Ordered list of active guardrails that pulled the ceiling down.
        public let limitingFactors: [LimitingFactor]
        public let confidence: ScoreConfidence

        public init(zone: Zone,
                    targetLow: Double,
                    targetHigh: Double,
                    remainingLow: Double,
                    remainingHigh: Double,
                    status: Status,
                    limitingFactors: [LimitingFactor],
                    confidence: ScoreConfidence) {
            self.zone = zone
            self.targetLow = targetLow
            self.targetHigh = targetHigh
            self.remainingLow = remainingLow
            self.remainingHigh = remainingHigh
            self.status = status
            self.limitingFactors = limitingFactors
            self.confidence = confidence
        }

        /// Midpoint of the recommended Effort target band.
        public var midpoint: Double { (targetLow + targetHigh) / 2.0 }
    }

    // MARK: - Evaluation

    /// Compute today's optimal Effort target band and remaining strain budget.
    /// Kotlin twin: `EffortTargetEngine.evaluate`.
    public static func evaluate(_ inputs: Inputs) -> Target {
        let usableReadiness = inputs.readinessLevel != nil && inputs.readinessLevel != .insufficient
        let current = max(inputs.todayEffort ?? 0.0, 0.0)

        // Cold-start honesty: neither Charge nor Readiness has enough history to prescribe a sharp band.
        if inputs.charge == nil && !usableReadiness {
            let low = calibratingLow
            let high = calibratingHigh
            return Target(
                zone: .calibrating,
                targetLow: low,
                targetHigh: high,
                remainingLow: max(0.0, low - current),
                remainingHigh: max(0.0, high - current),
                status: progressStatus(todayEffort: inputs.todayEffort, low: low, high: high),
                limitingFactors: [],
                confidence: .calibrating
            )
        }

        let effectiveCharge = clamp(
            inputs.charge ?? fallbackCharge(for: inputs.readinessLevel),
            0.0,
            100.0
        )

        var center = baseCenterIntercept + baseCenterSlope * effectiveCharge
        var highCap = maxTargetHigh
        var limiters: [LimitingFactor] = []

        // Guardrail 1: Multi-signal illness heads-up or logged unwell state.
        let illnessStrong = inputs.illnessLevel == .raised || inputs.illnessLevel == .alreadyUnwell
        if illnessStrong {
            limiters.append(.illnessHeadsUp)
            highCap = min(highCap, illnessRaisedHighCap)
            center -= 24.0
        } else if inputs.illnessLevel == .mild {
            limiters.append(.illnessHeadsUp)
            highCap = min(highCap, illnessMildHighCap)
            center -= 10.0
        }

        // Guardrail 2: Low morning Charge (red zone).
        if effectiveCharge < lowChargeThreshold {
            limiters.append(.lowCharge)
            highCap = min(highCap, lowChargeHighCap)
            center -= 8.0
        }

        // Guardrail 3: Acute:chronic workload ratio spike or rapid ramp.
        if let acwr = inputs.acwr, acwr.isFinite {
            if acwr >= acwrSpikeThreshold {
                limiters.append(.acwrSpike)
                highCap = min(highCap, acwrSpikeHighCap)
                center -= 14.0
            } else if acwr >= acwrWatchThreshold {
                limiters.append(.acwrSpike)
                highCap = min(highCap, acwrWatchHighCap)
                center -= 7.0
            }
        }

        // Guardrail 4: High Foster training monotony (low day-to-day variety).
        if let mono = inputs.monotony, mono.isFinite, mono >= monotonyHighThreshold {
            limiters.append(.monotonyHigh)
            center -= 6.0
        }

        // Guardrail 5: Deep accumulated Banister fatigue (negative TSB).
        if let tsb = inputs.tsb, tsb.isFinite, tsb <= highFatigueTsbThreshold {
            limiters.append(.highFatigue)
            center -= 8.0
        }

        // Guardrail 6: Meaningful recent sleep debt.
        if let debt = inputs.sleepDebtMin, debt.isFinite, debt >= sleepDebtHighMinutes {
            limiters.append(.sleepDebtHigh)
            center -= 6.0
        }

        // Readiness ceiling alignment.
        if inputs.readinessLevel == .rundown {
            highCap = min(highCap, rundownHighCap)
        } else if inputs.readinessLevel == .strained {
            highCap = min(highCap, strainedHighCap)
        }

        let rawHigh = min(center + defaultHalfWidth, highCap)
        let targetHigh = roundWhole(clamp(rawHigh, minTargetHigh, maxTargetHigh))
        let rawLow = min(center - defaultHalfWidth, targetHigh - minBandWidth)
        let targetLow = roundWhole(clamp(rawLow, minTargetLow, targetHigh - minBandWidth))

        let zone: Zone
        if illnessStrong || targetHigh <= restorativeZoneMaxHigh {
            zone = .restorative
        } else if targetHigh <= maintainZoneMaxHigh {
            zone = .maintain
        } else if targetHigh <= optimalBuildZoneMaxHigh {
            zone = .optimalBuild
        } else {
            zone = .peakPush
        }

        let confidence: ScoreConfidence
        if inputs.charge != nil {
            confidence = inputs.chargeConfidence == .calibrating ? .building : inputs.chargeConfidence
        } else {
            confidence = .building
        }

        return Target(
            zone: zone,
            targetLow: targetLow,
            targetHigh: targetHigh,
            remainingLow: roundWhole(max(0.0, targetLow - current)),
            remainingHigh: roundWhole(max(0.0, targetHigh - current)),
            status: progressStatus(todayEffort: inputs.todayEffort, low: targetLow, high: targetHigh),
            limitingFactors: limiters,
            confidence: confidence
        )
    }

    // MARK: - Helpers

    private static func fallbackCharge(for level: ReadinessEngine.Level?) -> Double {
        switch level {
        case .primed: return 75.0
        case .balanced: return 52.0
        case .strained: return 35.0
        case .rundown: return 20.0
        case .insufficient, .none: return 50.0
        }
    }

    private static func progressStatus(todayEffort: Double?, low: Double, high: Double) -> Status {
        guard let effort = todayEffort, effort.isFinite else { return .underTarget }
        if effort < low { return .underTarget }
        if effort <= high { return .inZone }
        return .overTarget
    }

    private static func clamp(_ x: Double, _ lo: Double, _ hi: Double) -> Double {
        if x < lo { return lo }
        if x > hi { return hi }
        return x
    }

    private static func roundWhole(_ x: Double) -> Double {
        x.rounded(.toNearestOrAwayFromZero)
    }
}
