package com.noop.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class EnergyBalanceEngineTest {

    @Test
    fun evaluateDayMatchesBudgetAndFatBurnMath() {
        // 1,050 raw eaten + 10% safety buffer = 1,155 effective eaten.
        // 1,500 allowed - 1,155 eaten = 345 kcal left (77% of budget).
        // 2,197 burned - 1,155 eaten = 1,042 deficit -> 1,042 / 7.7 = 135.32 g fat burned.
        val input = EnergyBalanceEngine.DayInput(
            dayKey = "2026-09-28",
            rawEatenKcal = 1050,
            proteinGrams = 40,
            burnedKcal = 2197,
            fallbackBmrKcal = 1750,
            workoutBurnKcal = 0,
            dailyAllowanceKcal = 1500,
            proteinTargetGrams = 160,
            workoutBurnTargetKcal = 254,
            safetyBufferPercent = 10,
            workoutEatBackPercent = 0,
        )

        val summary = EnergyBalanceEngine.evaluateDay(input)
        assertEquals(1155, summary.effectiveEatenKcal)
        assertEquals(1500, summary.allowedKcal)
        assertEquals(345, summary.remainingKcal)
        assertFalse(summary.isOverBudget)
        assertEquals(0.77, summary.calorieProgress, 0.001)
        assertEquals(0.25, summary.proteinProgress, 0.001)
        assertEquals(2197, summary.burnedKcal)
        assertFalse(summary.usedFallbackBurn)
        assertTrue(summary.hasFoodLogged)
        assertEquals(1042, summary.deficitKcal)
        assertEquals(135, summary.fatBurnedGrams.roundToInt())
    }

    @Test
    fun unloggedDayDoesNotFabricateFastingDeficit() {
        val input = EnergyBalanceEngine.DayInput(
            dayKey = "2026-09-25",
            rawEatenKcal = 0,
            proteinGrams = 0,
            burnedKcal = 2100,
            fallbackBmrKcal = 1750,
            workoutBurnKcal = 200,
            dailyAllowanceKcal = 1800,
            proteinTargetGrams = 150,
            workoutBurnTargetKcal = 250,
            safetyBufferPercent = 10,
            workoutEatBackPercent = 0,
        )

        val summary = EnergyBalanceEngine.evaluateDay(input)
        assertFalse(summary.hasFoodLogged)
        assertEquals(0, summary.effectiveEatenKcal)
        assertEquals(0, summary.deficitKcal)
        assertEquals(0.0, summary.fatBurnedGrams, 0.0001)
        assertEquals(1800, summary.remainingKcal)
    }

    @Test
    fun overBudgetAndSurplusFlags() {
        val input = EnergyBalanceEngine.DayInput(
            dayKey = "2026-09-27",
            rawEatenKcal = 2500,
            proteinGrams = 175,
            burnedKcal = 2100,
            fallbackBmrKcal = 1750,
            workoutBurnKcal = 300,
            dailyAllowanceKcal = 1800,
            proteinTargetGrams = 150,
            workoutBurnTargetKcal = 250,
            safetyBufferPercent = 0,
            workoutEatBackPercent = 50,
        )

        val summary = EnergyBalanceEngine.evaluateDay(input)
        assertEquals(1950, summary.allowedKcal) // 1800 + 50% of 300
        assertEquals(-550, summary.remainingKcal)
        assertTrue(summary.isOverBudget)
        assertEquals(1.0, summary.calorieProgress, 0.0001)
        assertEquals(1.0, summary.proteinProgress, 0.0001)
        assertEquals(-400, summary.deficitKcal)
        assertTrue(summary.fatBurnedGrams < 0.0)
    }

    @Test
    fun fallbackBmrAndWindowCumulativeDeficit() {
        val bmrMale = EnergyBalanceEngine.estimatedBmrKcal(weightKg = 75.0, heightCm = 178.0, age = 30, sex = "male")
        val bmrFemale = EnergyBalanceEngine.estimatedBmrKcal(weightKg = 62.0, heightCm = 165.0, age = 30, sex = "female")
        assertEquals(1718, bmrMale)
        assertEquals(1340, bmrFemale)

        val days = listOf(
            // 3 unlogged days + 4 logged days summing to 4,158 kcal deficit -> -0.54 kg
            EnergyBalanceEngine.DayInput("2026-09-22", 0, 0, 0, bmrMale, 0, 1500, 160, 254, 0, 0),
            EnergyBalanceEngine.DayInput("2026-09-23", 0, 0, 0, bmrMale, 0, 1500, 160, 254, 0, 0),
            EnergyBalanceEngine.DayInput("2026-09-24", 0, 0, 0, bmrMale, 0, 1500, 160, 254, 0, 0),
            EnergyBalanceEngine.DayInput("2026-09-25", 1100, 120, 2258, bmrMale, 300, 1500, 160, 254, 0, 0),
            EnergyBalanceEngine.DayInput("2026-09-26", 1100, 130, 2300, bmrMale, 250, 1500, 160, 254, 0, 0),
            EnergyBalanceEngine.DayInput("2026-09-27", 1400, 110, 2158, bmrMale, 100, 1500, 160, 254, 0, 0),
            EnergyBalanceEngine.DayInput("2026-09-28", 1155, 40, 2197, bmrMale, 0, 1500, 160, 254, 0, 0),
        )

        val window = EnergyBalanceEngine.evaluateWindow(days)
        assertEquals(7, window.bars.size)
        assertEquals(4, window.loggedDays)
        assertEquals(4158, window.totalDeficitKcal)
        assertEquals(-0.54, window.estimatedFatChangeKg, 0.005)
        assertEquals(0.0, window.bars[0].fillFraction, 0.0001)
        assertTrue(window.bars[0].summary.usedFallbackBurn)
        assertEquals(bmrMale, window.bars[0].summary.burnedKcal)
        assertTrue(window.bars[6].fillFraction > 0.8)
    }
}
