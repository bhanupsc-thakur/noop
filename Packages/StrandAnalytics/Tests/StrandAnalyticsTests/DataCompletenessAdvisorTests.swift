import XCTest
import WhoopProtocol
@testable import StrandAnalytics

/// DataCompletenessAdvisor tests — oracle for Android DataCompletenessAdvisorTest.
final class DataCompletenessAdvisorTests: XCTestCase {

    func testWhoop5ColdStartExplainsCalibrationBufferAndSpo2() {
        let assessment = DataCompletenessAdvisor.evaluate(.init(
            deviceFamily: .whoop5,
            hrvBaselineNights: 1,
            rhrBaselineNights: 1,
            sleepNights: 1,
            todayHrSampleCount: 1200,
            hasImportedHistory: false,
            chargeConfidence: .calibrating,
            effortConfidence: .building,
            restConfidence: .building
        ))
        XCTAssertEqual(assessment.tier, .calibrating)
        XCTAssertTrue(assessment.hasActionableFindings)
        XCTAssertTrue(assessment.findings.contains {
            $0.kind == .whoop5CalibrationBuffer && $0.currentCount == 1 && $0.targetCount == 4
        })
        XCTAssertTrue(assessment.findings.contains { $0.kind == .sparseLiveHrEffort })
        XCTAssertTrue(assessment.findings.contains { $0.kind == .spo2ImportOnly })
    }

    func testCompleteSolidHistoryScores100WithNoFindings() {
        let assessment = DataCompletenessAdvisor.evaluate(.init(
            deviceFamily: .whoop5,
            hrvBaselineNights: 14,
            rhrBaselineNights: 14,
            sleepNights: 7,
            respRateNights: 7,
            skinTempNights: 7,
            spo2Nights: 7,
            todayHrSampleCount: 4000,
            hasImportedHistory: true,
            chargeConfidence: .solid,
            effortConfidence: .solid,
            restConfidence: .solid
        ))
        XCTAssertEqual(assessment.tier, .complete)
        XCTAssertEqual(assessment.completenessPercent, 100)
        XCTAssertTrue(assessment.findings.isEmpty)
        XCTAssertFalse(assessment.hasActionableFindings)
    }

    func testAttentionIssuesRankFirstAndTriggerNeedsAttention() {
        let assessment = DataCompletenessAdvisor.evaluate(.init(
            deviceFamily: .whoop5,
            hrvBaselineNights: 10,
            rhrBaselineNights: 10,
            sleepNights: 7,
            todayHrSampleCount: 4000,
            hasImportedHistory: true,
            latestNightHrOnly: true,
            latestNightSparseMotion: true,
            latestNightHrvOverCounted: true,
            chargeConfidence: .building,
            effortConfidence: .solid,
            restConfidence: .building
        ))
        XCTAssertEqual(assessment.tier, .needsAttention)
        XCTAssertEqual(assessment.findings.first?.kind, .rrOvercountHrvUnverified)
        XCTAssertEqual(assessment.findings.first?.severity, .attention)
        XCTAssertTrue(assessment.findings.contains { $0.kind == .hrOnlySleepNoHrvRhr })
        XCTAssertTrue(assessment.findings.contains { $0.kind == .sparseMotionSleepStaging })
    }

    func testWhoop4DoesNotEmitWhoop5SpecificFindings() {
        let assessment = DataCompletenessAdvisor.evaluate(.init(
            deviceFamily: .whoop4,
            hrvBaselineNights: 2,
            rhrBaselineNights: 2,
            sleepNights: 2,
            todayHrSampleCount: 5000,
            chargeConfidence: .calibrating,
            effortConfidence: .solid,
            restConfidence: .solid
        ))
        XCTAssertEqual(assessment.tier, .calibrating)
        XCTAssertFalse(assessment.findings.contains { $0.kind == .whoop5CalibrationBuffer })
        XCTAssertFalse(assessment.findings.contains { $0.kind == .spo2ImportOnly })
        XCTAssertTrue(assessment.findings.contains {
            $0.kind == .baselineBuilding && $0.currentCount == 2 && $0.targetCount == 4
        })
    }
}
