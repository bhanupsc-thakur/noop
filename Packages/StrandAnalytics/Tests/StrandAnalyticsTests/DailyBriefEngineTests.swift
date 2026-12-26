import XCTest
import WhoopProtocol
import WhoopStore
@testable import StrandAnalytics

/// DailyBriefEngine + smart CoachSuggestions tests — oracle for Android DailyBriefEngineTest.
final class DailyBriefEngineTests: XCTestCase {

    private func metric(day: String,
                        recovery: Double? = 72,
                        strain: Double? = 50,
                        sleepMin: Double? = 450,
                        hrv: Double? = 65,
                        rhr: Int? = 54,
                        efficiency: Double? = 0.90,
                        deepMin: Double? = 90,
                        remMin: Double? = 100,
                        resp: Double? = 14.5,
                        skinTempDev: Double? = 0.1,
                        sleepHrOnly: Bool? = nil) -> DailyMetric {
        DailyMetric(
            day: day,
            totalSleepMin: sleepMin,
            efficiency: efficiency,
            deepMin: deepMin,
            remMin: remMin,
            lightMin: sleepMin.map { max(0, $0 - (deepMin ?? 0) - (remMin ?? 0)) },
            disturbances: 2,
            restingHr: rhr,
            avgHrv: hrv,
            recovery: recovery,
            strain: strain,
            exerciseCount: 1,
            spo2Pct: nil,
            skinTempDevC: skinTempDev,
            respRateBpm: resp,
            sleepHrOnly: sleepHrOnly
        )
    }

    private func contiguousHistory(days: Int) -> [DailyMetric] {
        let pattern: [Double] = [15.0, 72.0, 18.0, 68.0, 20.0, 75.0, 16.0]
        return (0..<days).map { i in
            let dayStr = String(format: "2026-03-%02d", i + 1)
            return metric(
                day: dayStr,
                recovery: i == days - 1 ? 82 : 70,
                strain: i == days - 1 ? 35 : pattern[i % pattern.count],
                sleepMin: i == days - 1 ? 460 : 470,
                hrv: i == days - 1 ? 74 : 62,
                rhr: i == days - 1 ? 52 : 55
            )
        }
    }

    func testEmptyDaysYieldsEmptyBriefAndEmptyPromptContext() {
        let brief = DailyBriefEngine.build(.init(days: [], deviceFamily: .whoop5))
        XCTAssertFalse(brief.hasData)
        XCTAssertEqual(DailyBriefEngine.promptContext(for: brief), "")
        XCTAssertEqual(CoachSuggestions.smartSuggestions(for: brief), CoachSuggestions.fallback)
    }

    func testRichHistorySynthesizesAllEnginesAndPromptContext() {
        let history = contiguousHistory(days: 20)
        let brief = DailyBriefEngine.build(.init(
            days: history,
            today: "2026-03-20",
            deviceFamily: .whoop5,
            profileAge: 30,
            targetWakeMinuteOfDay: 420,
            todayHrSampleCount: 5000,
            hasImportedHistory: false
        ))
        XCTAssertTrue(brief.hasData)
        XCTAssertEqual(brief.day, "2026-03-20")
        XCTAssertTrue(brief.trainingLoad.isAvailable)
        XCTAssertNotNil(brief.recoveryForecast)
        XCTAssertEqual(brief.effortTarget.zone, .peakPush)
        XCTAssertEqual(brief.effortTarget.status, .underTarget)
        XCTAssertGreaterThan(brief.sleepPlan.targetTimeInBedMinutes, brief.sleepPlan.targetAsleepMinutes)

        let ctx = DailyBriefEngine.promptContext(for: brief)
        XCTAssertTrue(ctx.contains("SYNTHESIZED ON-DEVICE INTELLIGENCE"))
        XCTAssertTrue(ctx.contains("Daily Effort Target (0-100):"))
        XCTAssertTrue(ctx.contains("Training Load (42d/7d):"))
        XCTAssertTrue(ctx.contains("Tonight's Sleep Plan:"))
        XCTAssertTrue(ctx.contains("Tomorrow's Charge Estimate:"))
        XCTAssertTrue(ctx.contains("Data Completeness (WHOOP 5.0/MG):"))
        XCTAssertTrue(ctx.contains("spo2ImportOnly"))

        let smart = CoachSuggestions.smartSuggestions(for: brief)
        XCTAssertTrue(smart.first?.contains("Effort target") == true)
        XCTAssertEqual(smart.last, "Analyse my sleep")

        let followUps = CoachSuggestions.followUpSuggestions(for: brief)
        XCTAssertEqual(followUps.count, 4)
        XCTAssertTrue(followUps.contains("Plan my training load for the next 7 days"))
    }

    func testWhoop5CalibratingSurfacesCalibrationSuggestion() {
        let single = [metric(day: "2026-03-01", recovery: nil, strain: 30, sleepMin: 420, hrv: 60, rhr: 55)]
        let brief = DailyBriefEngine.build(.init(
            days: single,
            deviceFamily: .whoop5,
            todayHrSampleCount: 900,
            hasImportedHistory: false
        ))
        XCTAssertEqual(brief.effortTarget.zone, .calibrating)
        XCTAssertEqual(brief.completeness.tier, .calibrating)
        let smart = CoachSuggestions.smartSuggestions(for: brief)
        XCTAssertEqual(smart.first, "Why is my Charge still calibrating on WHOOP 5.0?")
    }
}
