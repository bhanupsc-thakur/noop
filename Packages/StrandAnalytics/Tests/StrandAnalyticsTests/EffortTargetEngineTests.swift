import XCTest
@testable import StrandAnalytics

/// EffortTargetEngine tests — oracle for Android EffortTargetEngineTest.
final class EffortTargetEngineTests: XCTestCase {

    func testColdStartReturnsCalibratingBand() {
        let target = EffortTargetEngine.evaluate(.init(todayEffort: 10))
        XCTAssertEqual(target.zone, .calibrating)
        XCTAssertEqual(target.targetLow, EffortTargetEngine.calibratingLow, accuracy: 1e-9)
        XCTAssertEqual(target.targetHigh, EffortTargetEngine.calibratingHigh, accuracy: 1e-9)
        XCTAssertEqual(target.remainingLow, 10, accuracy: 1e-9)
        XCTAssertEqual(target.remainingHigh, 40, accuracy: 1e-9)
        XCTAssertEqual(target.status, .underTarget)
        XCTAssertEqual(target.confidence, .calibrating)
        XCTAssertTrue(target.limitingFactors.isEmpty)
    }

    func testPrimedHighChargePrescribesPeakPush() {
        let target = EffortTargetEngine.evaluate(.init(
            charge: 85,
            chargeConfidence: .solid,
            readinessLevel: .primed,
            acwr: 1.05,
            monotony: 1.3,
            tsb: 2.0,
            sleepDebtMin: 0,
            illnessLevel: .quiet,
            todayEffort: 20
        ))
        XCTAssertEqual(target.zone, .peakPush)
        XCTAssertEqual(target.targetLow, 58, accuracy: 1e-9)
        XCTAssertEqual(target.targetHigh, 78, accuracy: 1e-9)
        XCTAssertEqual(target.midpoint, 68, accuracy: 1e-9)
        XCTAssertEqual(target.remainingLow, 38, accuracy: 1e-9)
        XCTAssertEqual(target.remainingHigh, 58, accuracy: 1e-9)
        XCTAssertEqual(target.status, .underTarget)
        XCTAssertEqual(target.confidence, .solid)
        XCTAssertTrue(target.limitingFactors.isEmpty)
    }

    func testRaisedIllnessForcesRestorativeCap() {
        let target = EffortTargetEngine.evaluate(.init(
            charge: 75,
            chargeConfidence: .solid,
            readinessLevel: .balanced,
            illnessLevel: .raised,
            todayEffort: 25
        ))
        XCTAssertEqual(target.zone, .restorative)
        XCTAssertEqual(target.targetLow, 16, accuracy: 1e-9)
        XCTAssertEqual(target.targetHigh, 30, accuracy: 1e-9)
        XCTAssertEqual(target.status, .inZone)
        XCTAssertEqual(target.limitingFactors, [.illnessHeadsUp])
    }

    func testStackedGuardrailsClampAndReportOverTarget() {
        let target = EffortTargetEngine.evaluate(.init(
            charge: 70,
            chargeConfidence: .solid,
            acwr: 1.6,
            monotony: 2.3,
            tsb: -15.0,
            sleepDebtMin: 110.0,
            todayEffort: 45
        ))
        XCTAssertEqual(target.zone, .restorative)
        XCTAssertEqual(target.targetLow, 15, accuracy: 1e-9)
        XCTAssertEqual(target.targetHigh, 35, accuracy: 1e-9)
        XCTAssertEqual(target.remainingLow, 0, accuracy: 1e-9)
        XCTAssertEqual(target.remainingHigh, 0, accuracy: 1e-9)
        XCTAssertEqual(target.status, .overTarget)
        XCTAssertEqual(
            target.limitingFactors,
            [.acwrSpike, .monotonyHigh, .highFatigue, .sleepDebtHigh]
        )
    }

    func testLowChargeTriggersRestorativeLimiter() {
        let target = EffortTargetEngine.evaluate(.init(
            charge: 22,
            chargeConfidence: .building,
            readinessLevel: .rundown,
            todayEffort: 10
        ))
        XCTAssertEqual(target.zone, .restorative)
        XCTAssertLessThanOrEqual(target.targetHigh, EffortTargetEngine.rundownHighCap)
        XCTAssertTrue(target.limitingFactors.contains(.lowCharge))
        XCTAssertEqual(target.confidence, .building)
    }

    func testReadinessFallbackWorksWithoutCharge() {
        let target = EffortTargetEngine.evaluate(.init(
            charge: nil,
            readinessLevel: .balanced,
            todayEffort: 48
        ))
        XCTAssertNotEqual(target.zone, .calibrating)
        XCTAssertEqual(target.confidence, .building)
        XCTAssertEqual(target.status, .inZone)
    }
}
