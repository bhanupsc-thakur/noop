import SwiftUI
import StrandAnalytics
import StrandDesign

/// Offline zero-API-key Daily Briefing card rendered at the top of Coach (both before and after
/// connecting a provider), plus compact Sleep Plan & Effort Target cards reused on Sleep & Workouts.
///
/// Purely deterministic from on-device `DailyBriefEngine.Brief`; zero network, zero telemetry,
/// 100% localized via `Strand/Resources/Localizable.xcstrings`.
struct DailyBriefCard: View {
    let brief: DailyBriefEngine.Brief
    var canAskCoach: Bool = false
    var onAskCoach: ((String) -> Void)? = nil

    @AppStorage(UnitPrefs.effortScaleKey) private var effortScaleRaw = EffortScale.hundred.rawValue
    private var effortScale: EffortScale { UnitPrefs.resolveEffortScale(effortScaleRaw) }

    var body: some View {
        if brief.hasData {
            NoopCard(padding: 16, tint: StrandPalette.chargeColor) {
                VStack(alignment: .leading, spacing: 14) {
                    headerRow
                    effortTargetBlock
                    Divider().overlay(StrandPalette.hairline)
                    sleepPlanBlock
                    if brief.completeness.tier != .complete && !brief.completeness.findings.isEmpty {
                        Divider().overlay(StrandPalette.hairline)
                        completenessBlock
                    }
                    if canAskCoach, let onAskCoach {
                        NoopButton("Ask Coach about today's brief", systemImage: "sparkles", kind: .secondary) {
                            onAskCoach(DailyBriefCopy.coachBriefPrompt(brief: brief, scale: effortScale))
                        }
                    }
                }
            }
        }
    }

    private var headerRow: some View {
        HStack(alignment: .center, spacing: 8) {
            VStack(alignment: .leading, spacing: 2) {
                Text("Daily briefing").strandOverline()
                Text("On-device · No API key needed")
                    .font(StrandFont.footnote)
                    .foregroundStyle(StrandPalette.textTertiary)
            }
            Spacer(minLength: 8)
            StatePill(DailyBriefCopy.zoneKey(brief.effortTarget.zone),
                      tone: DailyBriefCopy.zoneTone(brief.effortTarget.zone),
                      showsDot: true)
        }
    }

    private var effortTargetBlock: some View {
        let et = brief.effortTarget
        let lowText = UnitFormatter.effortDisplay(et.targetLow, scale: effortScale)
        let highText = UnitFormatter.effortDisplay(et.targetHigh, scale: effortScale)
        let rangeText = "\(lowText)–\(highText)"
        let remHighText = UnitFormatter.effortDisplay(et.remainingHigh, scale: effortScale)
        return VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .firstTextBaseline) {
                Text("Effort target")
                    .font(StrandFont.subhead)
                    .foregroundStyle(StrandPalette.textSecondary)
                Spacer(minLength: 8)
                Text(rangeText)
                    .font(StrandFont.bodyNumber)
                    .foregroundStyle(StrandPalette.textPrimary)
            }
            HStack(spacing: 10) {
                Text(DailyBriefCopy.statusKey(et.status))
                    .font(StrandFont.footnote)
                    .foregroundStyle(DailyBriefCopy.statusColor(et.status))
                if et.remainingHigh > 0 {
                    Text("·")
                        .font(StrandFont.footnote)
                        .foregroundStyle(StrandPalette.textTertiary)
                    Text("Remaining")
                        .font(StrandFont.footnote)
                        .foregroundStyle(StrandPalette.textTertiary)
                    Text(remHighText)
                        .font(StrandFont.captionNumber)
                        .foregroundStyle(StrandPalette.textSecondary)
                }
                Spacer(minLength: 0)
            }
            if !et.limitingFactors.isEmpty {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 6) {
                        ForEach(et.limitingFactors, id: \.rawValue) { factor in
                            Text(DailyBriefCopy.limiterKey(factor))
                                .font(StrandFont.footnote)
                                .foregroundStyle(StrandPalette.statusWarning)
                                .padding(.horizontal, 8)
                                .padding(.vertical, 4)
                                .background(StrandPalette.surfaceInset, in: Capsule(style: .continuous))
                                .overlay(Capsule(style: .continuous).strokeBorder(StrandPalette.hairline, lineWidth: 1))
                        }
                    }
                }
            }
        }
    }

    private var sleepPlanBlock: some View {
        let sp = brief.sleepPlan
        return VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .firstTextBaseline) {
                Text("Sleep plan")
                    .font(StrandFont.subhead)
                    .foregroundStyle(StrandPalette.textSecondary)
                Spacer(minLength: 8)
                Text(DailyBriefCopy.durationText(sp.targetAsleepMinutes))
                    .font(StrandFont.bodyNumber)
                    .foregroundStyle(StrandPalette.restColor)
            }
            HStack(spacing: 12) {
                briefMetricCell(title: "Bedtime", value: DailyBriefCopy.clockLabel(sp.recommendedBedtimeMinuteOfDay))
                briefMetricCell(title: "Wind-down", value: DailyBriefCopy.clockLabel(sp.windDownStartMinuteOfDay))
                briefMetricCell(title: "Time in bed", value: DailyBriefCopy.durationText(sp.targetTimeInBedMinutes))
                briefMetricCell(title: "Wake", value: DailyBriefCopy.clockLabel(sp.targetWakeMinuteOfDay))
            }
        }
    }

    private var completenessBlock: some View {
        let comp = brief.completeness
        let pct = Double(comp.completenessPercent) / 100.0
        return VStack(alignment: .leading, spacing: 6) {
            HStack {
                Text("Data completeness")
                    .font(StrandFont.footnote)
                    .foregroundStyle(StrandPalette.textSecondary)
                Spacer(minLength: 8)
                Text("\(comp.completenessPercent)%")
                    .font(StrandFont.captionNumber)
                    .foregroundStyle(StrandPalette.textPrimary)
            }
            LiquidTube(frac: min(1, max(0, pct)),
                       tint: comp.tier == .needsAttention ? StrandPalette.statusWarning : StrandPalette.accent,
                       height: 6,
                       animated: false)
            if let top = comp.findings.first {
                Text(DailyBriefCopy.findingMessage(top))
                    .font(StrandFont.footnote)
                    .foregroundStyle(StrandPalette.textTertiary)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
    }

    private func briefMetricCell(title: LocalizedStringKey, value: String) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title)
                .font(StrandFont.footnote)
                .foregroundStyle(StrandPalette.textTertiary)
                .lineLimit(1)
            Text(value)
                .font(StrandFont.captionNumber)
                .foregroundStyle(StrandPalette.textPrimary)
                .lineLimit(1)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// Compact Tonight's Sleep Plan card surfaced on SleepView.
struct SleepPlanCompactCard: View {
    let plan: SleepPlannerEngine.Plan

    var body: some View {
        VStack(alignment: .leading, spacing: NoopMetrics.gap) {
            SectionHeader("Tonight's sleep plan", overline: "Sleep plan")
            NoopCard(padding: 16, tint: StrandPalette.restColor) {
                VStack(alignment: .leading, spacing: 12) {
                    HStack(spacing: 12) {
                        planCell(title: "Bedtime", value: DailyBriefCopy.clockLabel(plan.recommendedBedtimeMinuteOfDay), accent: StrandPalette.restColor)
                        planCell(title: "Wind-down", value: DailyBriefCopy.clockLabel(plan.windDownStartMinuteOfDay), accent: StrandPalette.textPrimary)
                        planCell(title: "Target sleep", value: DailyBriefCopy.durationText(plan.targetAsleepMinutes), accent: StrandPalette.textPrimary)
                        planCell(title: "Time in bed", value: DailyBriefCopy.durationText(plan.targetTimeInBedMinutes), accent: StrandPalette.textSecondary)
                    }
                }
            }
        }
    }

    private func planCell(title: LocalizedStringKey, value: String, accent: Color) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title)
                .font(StrandFont.footnote)
                .foregroundStyle(StrandPalette.textTertiary)
                .lineLimit(1)
            Text(value)
                .font(StrandFont.captionNumber)
                .foregroundStyle(accent)
                .lineLimit(1)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// Compact Daily Effort Target banner surfaced on WorkoutsView.
struct EffortTargetBannerCard: View {
    let target: EffortTargetEngine.Target
    let effortScale: EffortScale

    var body: some View {
        let lowText = UnitFormatter.effortDisplay(target.targetLow, scale: effortScale)
        let highText = UnitFormatter.effortDisplay(target.targetHigh, scale: effortScale)
        let rangeText = "\(lowText)–\(highText)"
        let remHighText = UnitFormatter.effortDisplay(target.remainingHigh, scale: effortScale)
        NoopCard(padding: 14, tint: StrandPalette.effortColor) {
            VStack(alignment: .leading, spacing: 8) {
                HStack(alignment: .center, spacing: 8) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Daily effort target").strandOverline()
                        Text(rangeText)
                            .font(StrandFont.title2)
                            .foregroundStyle(StrandPalette.textPrimary)
                    }
                    Spacer(minLength: 8)
                    StatePill(DailyBriefCopy.zoneKey(target.zone),
                              tone: DailyBriefCopy.zoneTone(target.zone),
                              showsDot: true)
                }
                HStack(spacing: 8) {
                    Text(DailyBriefCopy.statusKey(target.status))
                        .font(StrandFont.footnote)
                        .foregroundStyle(DailyBriefCopy.statusColor(target.status))
                    if target.remainingHigh > 0 {
                        Text("·").font(StrandFont.footnote).foregroundStyle(StrandPalette.textTertiary)
                        Text("Remaining").font(StrandFont.footnote).foregroundStyle(StrandPalette.textTertiary)
                        Text(remHighText).font(StrandFont.captionNumber).foregroundStyle(StrandPalette.textSecondary)
                    }
                    Spacer(minLength: 0)
                }
            }
        }
    }
}

/// Shared formatting & localization helpers for DailyBriefCard / SleepPlanCompactCard / EffortTargetBannerCard.
enum DailyBriefCopy {
    private static let clockFmt: DateFormatter = {
        let f = DateFormatter()
        f.locale = Locale.current
        f.setLocalizedDateFormatFromTemplate("jmm")
        return f
    }()

    static func clockLabel(_ minuteOfDay: Int) -> String {
        let m = SleepPlannerEngine.wrapMinuteOfDay(minuteOfDay)
        var comps = Calendar.current.dateComponents([.year, .month, .day], from: Date())
        comps.hour = m / 60
        comps.minute = m % 60
        if let d = Calendar.current.date(from: comps) {
            return clockFmt.string(from: d)
        }
        return String(format: "%02d:%02d", m / 60, m % 60)
    }

    static func durationText(_ minutes: Int) -> String {
        let clamped = max(0, minutes)
        let h = clamped / 60
        let m = clamped % 60
        return m == 0 ? "\(h)h" : "\(h)h \(m)m"
    }

    static func zoneKey(_ zone: EffortTargetEngine.Zone) -> LocalizedStringKey {
        switch zone {
        case .calibrating: return "Calibrating"
        case .restorative: return "Restorative"
        case .maintain: return "Maintain"
        case .optimalBuild: return "Optimal build"
        case .peakPush: return "Peak push"
        }
    }

    static func zoneTone(_ zone: EffortTargetEngine.Zone) -> StrandTone {
        switch zone {
        case .calibrating: return .neutral
        case .restorative: return .warning
        case .maintain: return .accent
        case .optimalBuild: return .positive
        case .peakPush: return .positive
        }
    }

    static func statusKey(_ status: EffortTargetEngine.Status) -> LocalizedStringKey {
        switch status {
        case .underTarget: return "Below target"
        case .inZone: return "In target zone"
        case .overTarget: return "Above target"
        }
    }

    static func statusColor(_ status: EffortTargetEngine.Status) -> Color {
        switch status {
        case .underTarget: return StrandPalette.textSecondary
        case .inZone: return StrandPalette.statusPositive
        case .overTarget: return StrandPalette.statusWarning
        }
    }

    static func limiterKey(_ factor: EffortTargetEngine.LimitingFactor) -> LocalizedStringKey {
        switch factor {
        case .illnessHeadsUp: return "Heads-up signal"
        case .lowCharge: return "Low Charge"
        case .acwrSpike: return "Load spike"
        case .monotonyHigh: return "Low variety"
        case .highFatigue: return "High fatigue"
        case .sleepDebtHigh: return "Sleep debt"
        }
    }

    static func findingMessage(_ finding: DataCompletenessAdvisor.Finding) -> String {
        let cur = finding.currentCount ?? 0
        let target = finding.targetCount ?? 4
        switch finding.kind {
        case .whoop5CalibrationBuffer:
            return String(localized: "WHOOP 5.0/MG holds a short onboard buffer (\(cur)/\(target) baseline nights). Wear overnight and sync daily, or import your WHOOP export.")
        case .baselineBuilding:
            return String(localized: "Building personal baseline (\(cur)/\(target) nights). Scores sharpen over your first two weeks.")
        case .hrOnlySleepNoHrvRhr:
            return String(localized: "Last night recorded heart rate only — tighten strap fit for overnight HRV and resting HR.")
        case .sparseMotionSleepStaging:
            return String(localized: "Last night's sleep used sparse motion data, so stage confidence is reduced.")
        case .rrOvercountHrvUnverified:
            return String(localized: "Overnight R-R beat counts exceeded the verification gate, so HRV was withheld.")
        case .sparseLiveHrEffort:
            return String(localized: "Today's Effort is based on a thin HR window so far — keep wearing the strap to sharpen it.")
        case .spo2ImportOnly:
            return String(localized: "Blood oxygen on WHOOP 5.0/MG arrives via WHOOP data export rather than live Bluetooth.")
        }
    }

    static func coachBriefPrompt(brief: DailyBriefEngine.Brief, scale: EffortScale) -> String {
        let lo = UnitFormatter.effortDisplay(brief.effortTarget.targetLow, scale: scale)
        let hi = UnitFormatter.effortDisplay(brief.effortTarget.targetHigh, scale: scale)
        let bed = clockLabel(brief.sleepPlan.recommendedBedtimeMinuteOfDay)
        return "Give me a specific workout and recovery plan around today's \(lo)–\(hi) Effort target and \(bed) bedtime."
    }
}
