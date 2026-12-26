import XCTest
@testable import StrandAnalytics

final class EnergyBalanceEngineTests: XCTestCase {

    func testEvaluateDayMatchesBudgetAndFatBurnMath() {
        // 1,050 raw eaten + 10% safety buffer = 1,155 effective eaten.
        // 1,500 allowed - 1,155 eaten = 345 kcal left (77% of budget).
        // 2,197 burned - 1,155 eaten = 1,042 deficit -> 1,042 / 7.7 = 135.32 g fat burned.
        let input = EnergyBalanceEngine.DayInput(
            dayKey: "2026-09-28",
            rawEatenKcal: 1050,
            proteinGrams: 40,
            burnedKcal: 2197,
            fallbackBmrKcal: 1750,
            workoutBurnKcal: 0,
            dailyAllowanceKcal: 1500,
            proteinTargetGrams: 160,
            workoutBurnTargetKcal: 254,
            safetyBufferPercent: 10,
            workoutEatBackPercent: 0
        )

        let summary = EnergyBalanceEngine.evaluateDay(input)
        XCTAssertEqual(summary.effectiveEatenKcal, 1155)
        XCTAssertEqual(summary.allowedKcal, 1500)
        XCTAssertEqual(summary.remainingKcal, 345)
        XCTAssertFalse(summary.isOverBudget)
        XCTAssertEqual(summary.calorieProgress, 0.77, accuracy: 0.001)
        XCTAssertEqual(summary.proteinProgress, 0.25, accuracy: 0.001)
        XCTAssertEqual(summary.burnedKcal, 2197)
        XCTAssertFalse(summary.usedFallbackBurn)
        XCTAssertTrue(summary.hasFoodLogged)
        XCTAssertEqual(summary.deficitKcal, 1042)
        XCTAssertEqual(Int(summary.fatBurnedGrams.rounded()), 135)
    }

    func testUnloggedDayDoesNotFabricateFastingDeficit() {
        let input = EnergyBalanceEngine.DayInput(
            dayKey: "2026-09-25",
            rawEatenKcal: 0,
            proteinGrams: 0,
            burnedKcal: 2100,
            fallbackBmrKcal: 1750,
            workoutBurnKcal: 200,
            dailyAllowanceKcal: 1800,
            proteinTargetGrams: 150,
            workoutBurnTargetKcal: 250,
            safetyBufferPercent: 10,
            workoutEatBackPercent: 0
        )

        let summary = EnergyBalanceEngine.evaluateDay(input)
        XCTAssertFalse(summary.hasFoodLogged)
        XCTAssertEqual(summary.effectiveEatenKcal, 0)
        XCTAssertEqual(summary.deficitKcal, 0)
        XCTAssertEqual(summary.fatBurnedGrams, 0.0, accuracy: 0.0001)
        XCTAssertEqual(summary.remainingKcal, 1800)
    }

    func testOverBudgetAndSurplusFlags() {
        let input = EnergyBalanceEngine.DayInput(
            dayKey: "2026-09-27",
            rawEatenKcal: 2500,
            proteinGrams: 175,
            burnedKcal: 2100,
            fallbackBmrKcal: 1750,
            workoutBurnKcal: 300,
            dailyAllowanceKcal: 1800,
            proteinTargetGrams: 150,
            workoutBurnTargetKcal: 250,
            safetyBufferPercent: 0,
            workoutEatBackPercent: 50
        )

        let summary = EnergyBalanceEngine.evaluateDay(input)
        XCTAssertEqual(summary.allowedKcal, 1950) // 1800 + 50% of 300
        XCTAssertEqual(summary.remainingKcal, -550)
        XCTAssertTrue(summary.isOverBudget)
        XCTAssertEqual(summary.calorieProgress, 1.0, accuracy: 0.0001)
        XCTAssertEqual(summary.proteinProgress, 1.0, accuracy: 0.0001)
        XCTAssertEqual(summary.deficitKcal, -400)
        XCTAssertLessThan(summary.fatBurnedGrams, 0.0)
    }

    func testFallbackBmrAndWindowCumulativeDeficit() {
        let bmrMale = EnergyBalanceEngine.estimatedBmrKcal(weightKg: 75.0, heightCm: 178.0, age: 30, sex: "male")
        let bmrFemale = EnergyBalanceEngine.estimatedBmrKcal(weightKg: 62.0, heightCm: 165.0, age: 30, sex: "female")
        XCTAssertEqual(bmrMale, 1718)
        XCTAssertEqual(bmrFemale, 1340)

        let days: [EnergyBalanceEngine.DayInput] = [
            // 3 unlogged days + 4 logged days summing to 4,158 kcal deficit -> -0.54 kg
            EnergyBalanceEngine.DayInput(dayKey: "2026-09-22", rawEatenKcal: 0, proteinGrams: 0, burnedKcal: 0, fallbackBmrKcal: bmrMale, workoutBurnKcal: 0, dailyAllowanceKcal: 1500, proteinTargetGrams: 160, workoutBurnTargetKcal: 254, safetyBufferPercent: 0, workoutEatBackPercent: 0),
            EnergyBalanceEngine.DayInput(dayKey: "2026-09-23", rawEatenKcal: 0, proteinGrams: 0, burnedKcal: 0, fallbackBmrKcal: bmrMale, workoutBurnKcal: 0, dailyAllowanceKcal: 1500, proteinTargetGrams: 160, workoutBurnTargetKcal: 254, safetyBufferPercent: 0, workoutEatBackPercent: 0),
            EnergyBalanceEngine.DayInput(dayKey: "2026-09-24", rawEatenKcal: 0, proteinGrams: 0, burnedKcal: 0, fallbackBmrKcal: bmrMale, workoutBurnKcal: 0, dailyAllowanceKcal: 1500, proteinTargetGrams: 160, workoutBurnTargetKcal: 254, safetyBufferPercent: 0, workoutEatBackPercent: 0),
            EnergyBalanceEngine.DayInput(dayKey: "2026-09-25", rawEatenKcal: 1100, proteinGrams: 120, burnedKcal: 2258, fallbackBmrKcal: bmrMale, workoutBurnKcal: 300, dailyAllowanceKcal: 1500, proteinTargetGrams: 160, workoutBurnTargetKcal: 254, safetyBufferPercent: 0, workoutEatBackPercent: 0),
            EnergyBalanceEngine.DayInput(dayKey: "2026-09-26", rawEatenKcal: 1100, proteinGrams: 130, burnedKcal: 2300, fallbackBmrKcal: bmrMale, workoutBurnKcal: 250, dailyAllowanceKcal: 1500, proteinTargetGrams: 160, workoutBurnTargetKcal: 254, safetyBufferPercent: 0, workoutEatBackPercent: 0),
            EnergyBalanceEngine.DayInput(dayKey: "2026-09-27", rawEatenKcal: 1400, proteinGrams: 110, burnedKcal: 2158, fallbackBmrKcal: bmrMale, workoutBurnKcal: 100, dailyAllowanceKcal: 1500, proteinTargetGrams: 160, workoutBurnTargetKcal: 254, safetyBufferPercent: 0, workoutEatBackPercent: 0),
            EnergyBalanceEngine.DayInput(dayKey: "2026-09-28", rawEatenKcal: 1155, proteinGrams: 40, burnedKcal: 2197, fallbackBmrKcal: bmrMale, workoutBurnKcal: 0, dailyAllowanceKcal: 1500, proteinTargetGrams: 160, workoutBurnTargetKcal: 254, safetyBufferPercent: 0, workoutEatBackPercent: 0),
        ]

        let window = EnergyBalanceEngine.evaluateWindow(days)
        XCTAssertEqual(window.bars.count, 7)
        XCTAssertEqual(window.loggedDays, 4)
        XCTAssertEqual(window.totalDeficitKcal, 4158)
        XCTAssertEqual(window.estimatedFatChangeKg, -0.54, accuracy: 0.005)
        XCTAssertEqual(window.bars[0].fillFraction, 0.0, accuracy: 0.0001)
        XCTAssertTrue(window.bars[0].summary.usedFallbackBurn)
        XCTAssertEqual(window.bars[0].summary.burnedKcal, bmrMale)
        XCTAssertGreaterThan(window.bars[6].fillFraction, 0.8)
    }
}
