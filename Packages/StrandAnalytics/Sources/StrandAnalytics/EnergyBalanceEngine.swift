import Foundation

/// Pure, cross-platform energy-budget, protein-target, and estimated fat-balance calculator.
///
/// Byte-parity twin of Android's `com.noop.analytics.EnergyBalanceEngine`. Combines on-device
/// strap expenditure (or a Mifflin-St Jeor BMR fallback when strap expenditure has not banked yet),
/// today's workout burn, and locally logged food entries into:
/// - a daily calorie allowance + remaining/over readout with optional under-reporting buffer,
/// - protein progress against a customizable daily target, and
/// - a daily estimated energy deficit (`burned - eaten`) converted to estimated fat-equivalent grams
///   and a 7-day cumulative fat-change estimate using the standard `1 kg = 7,700 kcal` heuristic.
///
/// Unlogged days (`rawEatenKcal <= 0`) do NOT fabricate fasting deficits: they keep `hasFoodLogged = false`,
/// `deficitKcal = 0`, `fatBurnedGrams = 0`, and render as empty slots in the 7-day bar strip.
/// General wellness estimation only — not medical or clinical dietary advice.
public enum EnergyBalanceEngine {
    /// Approximate energy equivalent of 1 kg of adipose tissue in kilocalories.
    public static let kcalPerKgFat: Double = 7700.0
    /// Approximate energy equivalent of 1 g of adipose tissue in kilocalories.
    public static let kcalPerGramFat: Double = 7.7
    /// Default daily calorie allowance when the wearer has not customized a target.
    public static let defaultDailyAllowanceKcal: Int = 1800
    /// Minimum customizable daily calorie allowance.
    public static let minAllowanceKcal: Int = 800
    /// Maximum customizable daily calorie allowance.
    public static let maxAllowanceKcal: Int = 6000
    /// Default daily protein target in grams.
    public static let defaultProteinTargetGrams: Int = 150
    /// Minimum customizable daily protein target in grams.
    public static let minProteinTargetGrams: Int = 30
    /// Maximum customizable daily protein target in grams.
    public static let maxProteinTargetGrams: Int = 400
    /// Default daily workout burn target in kilocalories.
    public static let defaultWorkoutBurnTargetKcal: Int = 250
    /// Default optional under-reporting safety buffer percentage (+10%).
    public static let defaultSafetyBufferPercent: Int = 10
    /// Maximum allowed safety buffer percentage.
    public static let maxSafetyBufferPercent: Int = 30
    /// Trailing window length for the cumulative fat-balance strip.
    public static let windowDays: Int = 7
    /// Minimum scale floor (kcal) so tiny deficits do not look like full-height bars.
    public static let barScaleFloorKcal: Int = 250
    /// Minimum visible bar height fraction for a logged day with non-zero deficit/surplus.
    public static let minLoggedBarFraction: Double = 0.15
    /// Minimum plausible resting BMR clamp (kcal/day).
    public static let minBmrKcal: Double = 1000.0
    /// Maximum plausible resting BMR clamp (kcal/day).
    public static let maxBmrKcal: Double = 4500.0

    /// Inputs for a single local calendar day (`YYYY-MM-DD`).
    public struct DayInput: Equatable, Sendable {
        public let dayKey: String
        public let rawEatenKcal: Int
        public let proteinGrams: Int
        public let burnedKcal: Int
        public let fallbackBmrKcal: Int
        public let workoutBurnKcal: Int
        public let dailyAllowanceKcal: Int
        public let proteinTargetGrams: Int
        public let workoutBurnTargetKcal: Int
        public let safetyBufferPercent: Int
        public let workoutEatBackPercent: Int

        public init(
            dayKey: String,
            rawEatenKcal: Int,
            proteinGrams: Int,
            burnedKcal: Int,
            fallbackBmrKcal: Int,
            workoutBurnKcal: Int,
            dailyAllowanceKcal: Int,
            proteinTargetGrams: Int,
            workoutBurnTargetKcal: Int,
            safetyBufferPercent: Int,
            workoutEatBackPercent: Int
        ) {
            self.dayKey = dayKey
            self.rawEatenKcal = rawEatenKcal
            self.proteinGrams = proteinGrams
            self.burnedKcal = burnedKcal
            self.fallbackBmrKcal = fallbackBmrKcal
            self.workoutBurnKcal = workoutBurnKcal
            self.dailyAllowanceKcal = dailyAllowanceKcal
            self.proteinTargetGrams = proteinTargetGrams
            self.workoutBurnTargetKcal = workoutBurnTargetKcal
            self.safetyBufferPercent = safetyBufferPercent
            self.workoutEatBackPercent = workoutEatBackPercent
        }
    }

    /// Evaluated calorie budget, protein progress, and estimated fat balance for one day.
    public struct DaySummary: Equatable, Sendable {
        public let dayKey: String
        public let rawEatenKcal: Int
        public let effectiveEatenKcal: Int
        public let safetyBufferPercent: Int
        public let proteinGrams: Int
        public let proteinTargetGrams: Int
        public let proteinProgress: Double
        public let workoutBurnKcal: Int
        public let workoutBurnTargetKcal: Int
        public let allowedKcal: Int
        public let remainingKcal: Int
        public let isOverBudget: Bool
        public let calorieProgress: Double
        public let burnedKcal: Int
        public let usedFallbackBurn: Bool
        public let hasFoodLogged: Bool
        public let deficitKcal: Int
        public let fatBurnedGrams: Double

        public init(
            dayKey: String,
            rawEatenKcal: Int,
            effectiveEatenKcal: Int,
            safetyBufferPercent: Int,
            proteinGrams: Int,
            proteinTargetGrams: Int,
            proteinProgress: Double,
            workoutBurnKcal: Int,
            workoutBurnTargetKcal: Int,
            allowedKcal: Int,
            remainingKcal: Int,
            isOverBudget: Bool,
            calorieProgress: Double,
            burnedKcal: Int,
            usedFallbackBurn: Bool,
            hasFoodLogged: Bool,
            deficitKcal: Int,
            fatBurnedGrams: Double
        ) {
            self.dayKey = dayKey
            self.rawEatenKcal = rawEatenKcal
            self.effectiveEatenKcal = effectiveEatenKcal
            self.safetyBufferPercent = safetyBufferPercent
            self.proteinGrams = proteinGrams
            self.proteinTargetGrams = proteinTargetGrams
            self.proteinProgress = proteinProgress
            self.workoutBurnKcal = workoutBurnKcal
            self.workoutBurnTargetKcal = workoutBurnTargetKcal
            self.allowedKcal = allowedKcal
            self.remainingKcal = remainingKcal
            self.isOverBudget = isOverBudget
            self.calorieProgress = calorieProgress
            self.burnedKcal = burnedKcal
            self.usedFallbackBurn = usedFallbackBurn
            self.hasFoodLogged = hasFoodLogged
            self.deficitKcal = deficitKcal
            self.fatBurnedGrams = fatBurnedGrams
        }
    }

    /// One bar in the trailing 7-day deficit strip.
    public struct DayBar: Equatable, Sendable {
        public let dayKey: String
        public let summary: DaySummary
        public let fillFraction: Double
        public let isSurplus: Bool

        public init(dayKey: String, summary: DaySummary, fillFraction: Double, isSurplus: Bool) {
            self.dayKey = dayKey
            self.summary = summary
            self.fillFraction = fillFraction
            self.isSurplus = isSurplus
        }
    }

    /// Trailing multi-day fat-balance summary covering up to `windowDays` days (oldest to newest).
    public struct WindowSummary: Equatable, Sendable {
        public let bars: [DayBar]
        public let totalDeficitKcal: Int
        public let estimatedFatChangeKg: Double
        public let loggedDays: Int

        public init(bars: [DayBar], totalDeficitKcal: Int, estimatedFatChangeKg: Double, loggedDays: Int) {
            self.bars = bars
            self.totalDeficitKcal = totalDeficitKcal
            self.estimatedFatChangeKg = estimatedFatChangeKg
            self.loggedDays = loggedDays
        }
    }

    /// Mifflin-St Jeor resting basal metabolic rate fallback (kcal/day) used only when strap
    /// expenditure has not banked yet for a day.
    public static func estimatedBmrKcal(
        weightKg: Double,
        heightCm: Double,
        age: Int,
        sex: String
    ) -> Int {
        let safeWeight = weightKg > 0.0 ? weightKg : 75.0
        let safeHeight = heightCm > 0.0 ? heightCm : 175.0
        let safeAge = age > 0 ? Double(age) : 30.0
        let base = 10.0 * safeWeight + 6.25 * safeHeight - 5.0 * safeAge
        let normalizedSex = sex.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let offset: Double
        if normalizedSex == "male" {
            offset = 5.0
        } else if normalizedSex == "female" {
            offset = -161.0
        } else {
            offset = -78.0
        }
        let clamped = min(maxBmrKcal, max(minBmrKcal, base + offset))
        return Int(clamped.rounded())
    }

    /// Evaluates one calendar day's calorie budget, protein progress, and estimated fat balance.
    public static func evaluateDay(_ input: DayInput) -> DaySummary {
        let rawEaten = max(0, input.rawEatenKcal)
        let bufferPct = min(maxSafetyBufferPercent, max(0, input.safetyBufferPercent))
        let effectiveEaten = rawEaten == 0
            ? 0
            : Int((Double(rawEaten) * (1.0 + Double(bufferPct) / 100.0)).rounded())

        let workoutBurn = max(0, input.workoutBurnKcal)
        let workoutGoal = max(0, input.workoutBurnTargetKcal)
        let baseAllowance = min(maxAllowanceKcal, max(minAllowanceKcal, input.dailyAllowanceKcal))
        let eatBackPct = min(100, max(0, input.workoutEatBackPercent))
        let eatBackBonus = Int((Double(workoutBurn) * Double(eatBackPct) / 100.0).rounded())
        let allowed = baseAllowance + eatBackBonus
        let remaining = allowed - effectiveEaten
        let isOver = remaining < 0
        let calProgress = allowed > 0
            ? min(1.0, max(0.0, Double(effectiveEaten) / Double(allowed)))
            : 0.0

        let protein = max(0, input.proteinGrams)
        let proteinTarget = min(maxProteinTargetGrams, max(minProteinTargetGrams, input.proteinTargetGrams))
        let proteinProg = min(1.0, max(0.0, Double(protein) / Double(proteinTarget)))

        let usedFallback = input.burnedKcal <= 0
        let resolvedBurned = usedFallback
            ? max(0, input.fallbackBmrKcal) + workoutBurn
            : max(input.burnedKcal, workoutBurn)

        let hasLogged = rawEaten > 0
        let deficit = hasLogged ? (resolvedBurned - effectiveEaten) : 0
        let fatGrams = hasLogged ? (Double(deficit) / kcalPerGramFat) : 0.0

        return DaySummary(
            dayKey: input.dayKey,
            rawEatenKcal: rawEaten,
            effectiveEatenKcal: effectiveEaten,
            safetyBufferPercent: bufferPct,
            proteinGrams: protein,
            proteinTargetGrams: proteinTarget,
            proteinProgress: proteinProg,
            workoutBurnKcal: workoutBurn,
            workoutBurnTargetKcal: workoutGoal,
            allowedKcal: allowed,
            remainingKcal: remaining,
            isOverBudget: isOver,
            calorieProgress: calProgress,
            burnedKcal: resolvedBurned,
            usedFallbackBurn: usedFallback,
            hasFoodLogged: hasLogged,
            deficitKcal: deficit,
            fatBurnedGrams: fatGrams
        )
    }

    /// Evaluates a trailing multi-day window (oldest to newest) for the 7-day fat-balance strip.
    public static func evaluateWindow(_ days: [DayInput]) -> WindowSummary {
        let slice = days.count > windowDays ? Array(days.suffix(windowDays)) : days
        let summaries = slice.map { evaluateDay($0) }

        var maxAbsDeficit = barScaleFloorKcal
        var totalDeficit = 0
        var loggedDays = 0

        for s in summaries {
            if s.hasFoodLogged {
                loggedDays += 1
                totalDeficit += s.deficitKcal
                let magnitude = abs(s.deficitKcal)
                if magnitude > maxAbsDeficit {
                    maxAbsDeficit = magnitude
                }
            }
        }

        let bars: [DayBar] = summaries.map { s in
            if !s.hasFoodLogged {
                return DayBar(dayKey: s.dayKey, summary: s, fillFraction: 0.0, isSurplus: false)
            }
            let rawFrac = Double(abs(s.deficitKcal)) / Double(maxAbsDeficit)
            let fill = s.deficitKcal == 0
                ? minLoggedBarFraction
                : min(1.0, max(minLoggedBarFraction, rawFrac))
            return DayBar(
                dayKey: s.dayKey,
                summary: s,
                fillFraction: fill,
                isSurplus: s.deficitKcal < 0
            )
        }

        let fatChangeKg = loggedDays > 0 ? (-Double(totalDeficit) / kcalPerKgFat) : 0.0
        return WindowSummary(
            bars: bars,
            totalDeficitKcal: totalDeficit,
            estimatedFatChangeKg: fatChangeKg,
            loggedDays: loggedDays
        )
    }
}
