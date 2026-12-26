import Foundation
import WhoopProtocol

// DataCompletenessAdvisor.swift — hardware-aware signal completeness & WHOOP 5.0/MG advisor.
//
// Pure, deterministic, DB-free. Inspects strap family (WHOOP 5.0/MG, WHOOP 4.0, or non-WHOOP),
// recent valid baseline night counts, latest-night signal quality flags, and score confidences
// to explain honestly WHY a metric is Calibrating, Building, or absent — and what concrete
// local step (wear overnight, tighten strap fit, sync daily, or import history) resolves it.
//
// Mirrors Kotlin `com.noop.analytics.DataCompletenessAdvisor` byte-for-byte.
public enum DataCompletenessAdvisor {

    // MARK: - Tuning constants (pinned by test; mirror Kotlin DataCompletenessAdvisor exactly)

    /// Minimum valid HRV nights before Charge unlocks (provisional baseline).
    public static let provisionalBaselineNights: Int = 4
    /// Valid HRV/RHR nights for a trusted/solid baseline.
    public static let trustedBaselineNights: Int = 14
    /// Recent sleep nights counted toward full sleep-history completeness.
    public static let sleepHistoryTargetNights: Int = 7
    /// Solid Effort HR sample count threshold (matches ScoreConfidence.solidEffortReadings).
    public static let solidEffortSampleTarget: Int = ScoreConfidence.solidEffortReadings

    // Completeness score weights (sum = 100).
    public static let weightHrvBaseline: Double = 35.0
    public static let weightRhrBaseline: Double = 20.0
    public static let weightSleepHistory: Double = 20.0
    public static let weightEffortCoverage: Double = 15.0
    public static let weightRespSignal: Double = 5.0
    public static let weightSkinTempSignal: Double = 5.0

    // MARK: - Types

    /// Overall data completeness tier for the active wearable + store.
    public enum Tier: String, Equatable, Sendable, Codable {
        case complete
        case calibrating
        case partial
        case needsAttention
    }

    /// Relative urgency of a diagnostic finding.
    public enum Severity: String, Equatable, Sendable, Codable {
        case info
        case advisory
        case attention
    }

    /// Locale-free diagnostic finding identities rendered by the UI and AI Coach context.
    public enum FindingKind: String, Equatable, Sendable, Codable {
        case whoop5CalibrationBuffer
        case baselineBuilding
        case hrOnlySleepNoHrvRhr
        case sparseMotionSleepStaging
        case rrOvercountHrvUnverified
        case sparseLiveHrEffort
        case spo2ImportOnly
    }

    /// One structured completeness finding with optional progress counters (e.g. 2 of 4 nights).
    public struct Finding: Equatable, Sendable {
        public let kind: FindingKind
        public let severity: Severity
        public let currentCount: Int?
        public let targetCount: Int?

        public init(kind: FindingKind,
                    severity: Severity,
                    currentCount: Int? = nil,
                    targetCount: Int? = nil) {
            self.kind = kind
            self.severity = severity
            self.currentCount = currentCount
            self.targetCount = targetCount
        }
    }

    /// Snapshot of hardware identity, recent valid night counts, and latest-night signal flags.
    public struct Inputs: Equatable, Sendable {
        /// Active WHOOP family (.whoop4 / .whoop5), or nil for non-WHOOP wearables (e.g. Oura).
        public let deviceFamily: DeviceFamily?
        public let hrvBaselineNights: Int
        public let rhrBaselineNights: Int
        public let sleepNights: Int
        public let respRateNights: Int
        public let skinTempNights: Int
        public let spo2Nights: Int
        public let todayHrSampleCount: Int
        public let hasImportedHistory: Bool
        public let latestNightHrOnly: Bool
        public let latestNightSparseMotion: Bool
        public let latestNightHrvOverCounted: Bool
        public let chargeConfidence: ScoreConfidence
        public let effortConfidence: ScoreConfidence
        public let restConfidence: ScoreConfidence

        public init(deviceFamily: DeviceFamily? = nil,
                    hrvBaselineNights: Int = 0,
                    rhrBaselineNights: Int = 0,
                    sleepNights: Int = 0,
                    respRateNights: Int = 0,
                    skinTempNights: Int = 0,
                    spo2Nights: Int = 0,
                    todayHrSampleCount: Int = 0,
                    hasImportedHistory: Bool = false,
                    latestNightHrOnly: Bool = false,
                    latestNightSparseMotion: Bool = false,
                    latestNightHrvOverCounted: Bool = false,
                    chargeConfidence: ScoreConfidence = .calibrating,
                    effortConfidence: ScoreConfidence = .calibrating,
                    restConfidence: ScoreConfidence = .calibrating) {
            self.deviceFamily = deviceFamily
            self.hrvBaselineNights = hrvBaselineNights
            self.rhrBaselineNights = rhrBaselineNights
            self.sleepNights = sleepNights
            self.respRateNights = respRateNights
            self.skinTempNights = skinTempNights
            self.spo2Nights = spo2Nights
            self.todayHrSampleCount = todayHrSampleCount
            self.hasImportedHistory = hasImportedHistory
            self.latestNightHrOnly = latestNightHrOnly
            self.latestNightSparseMotion = latestNightSparseMotion
            self.latestNightHrvOverCounted = latestNightHrvOverCounted
            self.chargeConfidence = chargeConfidence
            self.effortConfidence = effortConfidence
            self.restConfidence = restConfidence
        }
    }

    /// Evaluated completeness score, tier, and ordered findings.
    public struct Assessment: Equatable, Sendable {
        public let tier: Tier
        /// Weighted signal completeness percentage in [0, 100].
        public let completenessPercent: Int
        /// Ordered diagnostic findings (highest severity / most actionable first).
        public let findings: [Finding]

        public init(tier: Tier, completenessPercent: Int, findings: [Finding]) {
            self.tier = tier
            self.completenessPercent = completenessPercent
            self.findings = findings
        }

        /// True when there is at least one attention or advisory item worth surfacing proactively.
        public var hasActionableFindings: Bool {
            findings.contains { $0.severity == .attention || $0.severity == .advisory }
        }
    }

    // MARK: - Evaluation

    /// Assess current hardware-aware data completeness and explain any gaps honestly.
    /// Kotlin twin: `DataCompletenessAdvisor.evaluate`.
    public static func evaluate(_ inputs: Inputs) -> Assessment {
        let hrvN = max(0, inputs.hrvBaselineNights)
        let rhrN = max(0, inputs.rhrBaselineNights)
        let sleepN = max(0, inputs.sleepNights)
        let respN = max(0, inputs.respRateNights)
        let tempN = max(0, inputs.skinTempNights)
        let spo2N = max(0, inputs.spo2Nights)
        let hrSamples = max(0, inputs.todayHrSampleCount)
        let isWhoop5 = inputs.deviceFamily == .whoop5

        var findings: [Finding] = []

        // 1. Attention-level signal issues on the latest night.
        if inputs.latestNightHrvOverCounted {
            findings.append(Finding(kind: .rrOvercountHrvUnverified, severity: .attention))
        }
        if inputs.latestNightHrOnly {
            findings.append(Finding(kind: .hrOnlySleepNoHrvRhr, severity: .attention))
        }

        // 2. Baseline calibration progress (WHOOP 5/MG buffer caveat vs general baseline ramp).
        if hrvN < provisionalBaselineNights {
            if isWhoop5 && !inputs.hasImportedHistory {
                findings.append(Finding(
                    kind: .whoop5CalibrationBuffer,
                    severity: .advisory,
                    currentCount: hrvN,
                    targetCount: provisionalBaselineNights
                ))
            } else {
                findings.append(Finding(
                    kind: .baselineBuilding,
                    severity: .advisory,
                    currentCount: hrvN,
                    targetCount: provisionalBaselineNights
                ))
            }
        } else if hrvN < trustedBaselineNights || inputs.chargeConfidence == .building {
            findings.append(Finding(
                kind: .baselineBuilding,
                severity: .info,
                currentCount: min(hrvN, trustedBaselineNights),
                targetCount: trustedBaselineNights
            ))
        }

        // 3. Staging and live-HR density advisories.
        if inputs.latestNightSparseMotion {
            findings.append(Finding(kind: .sparseMotionSleepStaging, severity: .advisory))
        }
        if hrSamples < solidEffortSampleTarget && inputs.effortConfidence != .solid {
            findings.append(Finding(
                kind: .sparseLiveHrEffort,
                severity: hrSamples == 0 ? .advisory : .info,
                currentCount: hrSamples,
                targetCount: solidEffortSampleTarget
            ))
        }

        // 4. WHOOP 5.0/MG SpO2 transparency (BLE-only 5/MG relies on WHOOP export for SpO2).
        if isWhoop5 && spo2N == 0 && !inputs.hasImportedHistory {
            findings.append(Finding(kind: .spo2ImportOnly, severity: .info))
        }

        // Weighted completeness score (0–100).
        let hrvFrac = min(Double(hrvN) / Double(trustedBaselineNights), 1.0)
        let rhrFrac = min(Double(rhrN) / Double(trustedBaselineNights), 1.0)
        let sleepFrac = min(Double(sleepN) / Double(sleepHistoryTargetNights), 1.0)
        let effortFrac = inputs.effortConfidence == .solid
            ? 1.0
            : min(Double(hrSamples) / Double(solidEffortSampleTarget), 1.0)
        let respScore = respN > 0 ? weightRespSignal : 0.0
        let tempScore = tempN > 0 ? weightSkinTempSignal : 0.0

        let rawPct = hrvFrac * weightHrvBaseline
            + rhrFrac * weightRhrBaseline
            + sleepFrac * weightSleepHistory
            + effortFrac * weightEffortCoverage
            + respScore
            + tempScore
        let completenessPercent = min(100, max(0, Int(rawPct.rounded(.toNearestOrAwayFromZero))))

        let hasAttention = findings.contains { $0.severity == .attention }
        let tier: Tier
        if hasAttention {
            tier = .needsAttention
        } else if hrvN < provisionalBaselineNights || inputs.chargeConfidence == .calibrating {
            tier = .calibrating
        } else if completenessPercent >= 85
            && inputs.chargeConfidence == .solid
            && inputs.effortConfidence == .solid
            && inputs.restConfidence == .solid {
            tier = .complete
        } else {
            tier = .partial
        }

        return Assessment(tier: tier, completenessPercent: completenessPercent, findings: findings)
    }
}
