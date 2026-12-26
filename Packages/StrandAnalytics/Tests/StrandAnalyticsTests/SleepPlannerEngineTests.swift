import XCTest
@testable import StrandAnalytics

/// SleepPlannerEngine tests — oracle for Android SleepPlannerEngineTest.
final class SleepPlannerEngineTests: XCTestCase {

    func testBaselineScheduleAccountsForEfficiencyAndWindDown() {
        let plan = SleepPlannerEngine.plan(.init(
            baseNeedMinutes: 480,
            sleepDebtMinutes: 0,
            todayEffort: 45,
            recentMeanEffort: 50,
            targetWakeMinuteOfDay: 420, // 07:00
            recentSleepEfficiency: 0.90,
            circadianTempMinHour: nil,
            windDownLeadMinutes: 30
        ))
        XCTAssertEqual(plan.mode, .baseline)
        XCTAssertEqual(plan.debtRepaymentMinutes, 0)
        XCTAssertEqual(plan.strainSleepBumpMinutes, 0)
        XCTAssertEqual(plan.targetAsleepMinutes, 480)
        XCTAssertEqual(plan.targetTimeInBedMinutes, 533)
        XCTAssertEqual(plan.awakeBufferMinutes, 53)
        XCTAssertEqual(plan.recommendedBedtimeMinuteOfDay, 1327) // 22:07
        XCTAssertEqual(plan.windDownStartMinuteOfDay, 1297)      // 21:37
        XCTAssertEqual(plan.bedtimeDayShift, -1)
        XCTAssertEqual(plan.windDownDayShift, -1)
        XCTAssertNil(plan.circadianDeltaMinutes)
    }

    func testCombinedDebtAndStrainRecoveryWithCircadianAlignment() {
        let plan = SleepPlannerEngine.plan(.init(
            baseNeedMinutes: 480,
            sleepDebtMinutes: 120,
            todayEffort: 80,
            recentMeanEffort: 50,
            targetWakeMinuteOfDay: 420,
            recentSleepEfficiency: 0.85,
            circadianTempMinHour: 4.5, // biological wake 07:00 -> matches planned wake
            windDownLeadMinutes: 30
        ))
        XCTAssertEqual(plan.mode, .combinedRecovery)
        XCTAssertEqual(plan.debtRepaymentMinutes, 60)
        XCTAssertEqual(plan.strainSleepBumpMinutes, 23)
        XCTAssertEqual(plan.targetAsleepMinutes, 563)
        XCTAssertEqual(plan.targetTimeInBedMinutes, 662)
        XCTAssertEqual(plan.recommendedBedtimeMinuteOfDay, 1198) // 19:58
        XCTAssertEqual(plan.windDownStartMinuteOfDay, 1168)      // 19:28
        XCTAssertEqual(plan.circadianDeltaMinutes, 0)
    }

    func testCapsPreventUnrealisticSingleNightTargets() {
        let plan = SleepPlannerEngine.plan(.init(
            baseNeedMinutes: 600,
            sleepDebtMinutes: 300,
            todayEffort: 100,
            recentMeanEffort: 20,
            targetWakeMinuteOfDay: 480,
            recentSleepEfficiency: 0.50 // clamped to minEfficiencyForPlan
        ))
        XCTAssertEqual(plan.debtRepaymentMinutes, SleepPlannerEngine.maxDebtRepaymentMinutes)
        XCTAssertEqual(plan.strainSleepBumpMinutes, SleepPlannerEngine.maxStrainBumpMinutes)
        XCTAssertEqual(plan.targetAsleepMinutes, SleepPlannerEngine.maxTargetAsleepMinutes)
        XCTAssertEqual(plan.targetTimeInBedMinutes, SleepPlannerEngine.maxTargetTimeInBedMinutes)
        XCTAssertEqual(plan.assumedEfficiency, SleepPlannerEngine.minEfficiencyForPlan, accuracy: 1e-9)
    }

    func testTinySubActionableDebtIsIgnored() {
        let plan = SleepPlannerEngine.plan(.init(
            baseNeedMinutes: 480,
            sleepDebtMinutes: 9.0,
            targetWakeMinuteOfDay: 420
        ))
        XCTAssertEqual(plan.debtRepaymentMinutes, 0)
        XCTAssertEqual(plan.mode, .baseline)
    }

    func testCircularDeltaWrapsAcrossMidnight() {
        XCTAssertEqual(SleepPlannerEngine.signedCircularDeltaMinutes(from: 1410, to: 30), 60)
        XCTAssertEqual(SleepPlannerEngine.signedCircularDeltaMinutes(from: 30, to: 1410), -60)
    }
}
