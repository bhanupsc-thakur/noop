import SwiftUI
import StrandDesign
import StrandAnalytics
import WhoopStore

// MARK: - Palette helpers matching the dark frosted Energy Budget & Fat Burn aesthetic

private enum NutritionPalette {
    static let mint = Color(red: 0.01, green: 0.88, blue: 0.58)        // #03E095 ring & fat burn
    static let mintPill = Color(red: 0.37, green: 0.89, blue: 0.70)    // #5EE3B2 CTA pill
    static let mintPillText = Color(red: 0.02, green: 0.14, blue: 0.10)
    static let amber = Color(red: 0.94, green: 0.65, blue: 0.28)       // eaten / over-budget
    static let coral = Color(red: 0.94, green: 0.45, blue: 0.29)       // workout / burned flame
    static let proteinBlue = Color(red: 0.32, green: 0.62, blue: 1.00) // protein icon & bar
    static let trackDark = Color.white.opacity(0.08)
    static let wellDark = Color.white.opacity(0.05)
}

private func formatGroupedInt(_ value: Int) -> String {
    let formatter = NumberFormatter()
    formatter.numberStyle = .decimal
    formatter.maximumFractionDigits = 0
    return formatter.string(from: NSNumber(value: value)) ?? "\(value)"
}

private func formatSignedKg(_ kg: Double) -> String {
    if abs(kg) < 0.005 { return "0.00 kg" }
    let sign = kg > 0 ? "+" : "-"
    return String(format: "%@%.2f kg", sign, abs(kg))
}

private func formatEatenCaption(base: String, bufferPercent: Int) -> String {
    bufferPercent > 0 ? base + " · +" + String(bufferPercent) + "%" : base
}

// MARK: - Today Composite Section (Energy Budget + Fat Burn Cards)

/// Renders the two zhoop-style cards (Daily Energy Budget + Protein & Fat Burn 7-day strip)
/// directly on Today (Liquid and classic) as well as inside the dedicated Nutrition screen.
struct NutritionTodaySection: View {
    @EnvironmentObject var repo: Repository
    @EnvironmentObject var profile: ProfileStore
    @ObservedObject private var store = NutritionStore.shared

    let selectedDayKey: String
    /// Optional preloaded burned kcal map (`YYYY-MM-DD -> kcal`) from Today so there is no flicker.
    var preloadedBurnedByDay: [String: Int] = [:]
    /// Optional preloaded workouts from Today.
    var preloadedWorkouts: [WorkoutRow] = []
    /// When true, renders a subtle "Food log" push link to the full `NutritionView`.
    var showOpenFullLogLink: Bool = true
    /// When true (Today surfaces), hides itself if the user toggled "Show on Today" off.
    var respectShowOnTodayToggle: Bool = false
    /// Optional callback when hosted inside `NutritionView` so no nested push is shown.
    var onDayChanged: ((String) -> Void)? = nil

    @State private var loadedWorkouts: [WorkoutRow] = []
    @State private var loadedMetricsByDay: [String: DailyMetric] = [:]
    @State private var showAddFood = false
    @State private var showGoals = false
    @State private var selectedBarDayKey: String? = nil

    private var activeWorkouts: [WorkoutRow] {
        loadedWorkouts.isEmpty ? preloadedWorkouts : loadedWorkouts
    }

    private var bmrKcal: Int {
        EnergyBalanceEngine.estimatedBmrKcal(
            weightKg: profile.weightKg,
            heightCm: profile.heightCm,
            age: profile.age,
            sex: profile.sex
        )
    }

    private var workoutBurnByDay: [String: Int] {
        var totals: [String: Double] = [:]
        for w in activeWorkouts {
            guard let kcal = w.energyKcal, kcal > 0 else { continue }
            let key = NutritionStore.dayKey(forUnixSeconds: w.startTs)
            totals[key, default: 0] += kcal
        }
        return totals.mapValues { Int($0.rounded()) }
    }

    private var burnedByDay: [String: Int] {
        var map = preloadedBurnedByDay
        for d in repo.days {
            if let k = d.activeKcalEst, k > 0, map[d.day] == nil {
                map[d.day] = Int(k.rounded())
            }
        }
        for (day, row) in loadedMetricsByDay {
            if let k = row.activeKcalEst, k > 0 {
                map[day] = Int(k.rounded())
            }
        }
        return map
    }

    private var dayInputs: [EnergyBalanceEngine.DayInput] {
        let _ = store.revision
        let keys = NutritionStore.trailingDayKeys(endingAt: selectedDayKey, count: EnergyBalanceEngine.windowDays)
        let goals = store.goals
        let burnedMap = burnedByDay
        let workoutMap = workoutBurnByDay
        let fallback = bmrKcal
        return keys.map { key in
            let totals = store.dayTotals(forDay: key)
            return EnergyBalanceEngine.DayInput(
                dayKey: key,
                rawEatenKcal: totals.kcal,
                proteinGrams: totals.proteinGrams,
                burnedKcal: burnedMap[key] ?? 0,
                fallbackBmrKcal: fallback,
                workoutBurnKcal: workoutMap[key] ?? 0,
                dailyAllowanceKcal: goals.dailyAllowanceKcal,
                proteinTargetGrams: goals.proteinTargetGrams,
                workoutBurnTargetKcal: goals.workoutBurnTargetKcal,
                safetyBufferPercent: goals.safetyBufferPercent,
                workoutEatBackPercent: goals.workoutEatBackPercent
            )
        }
    }

    private var todaySummary: EnergyBalanceEngine.DaySummary {
        if let lastInput = dayInputs.last {
            return EnergyBalanceEngine.evaluateDay(lastInput)
        }
        return EnergyBalanceEngine.evaluateDay(
            EnergyBalanceEngine.DayInput(
                dayKey: selectedDayKey,
                rawEatenKcal: 0,
                proteinGrams: 0,
                burnedKcal: 0,
                fallbackBmrKcal: bmrKcal,
                workoutBurnKcal: 0,
                dailyAllowanceKcal: store.goals.dailyAllowanceKcal,
                proteinTargetGrams: store.goals.proteinTargetGrams,
                workoutBurnTargetKcal: store.goals.workoutBurnTargetKcal,
                safetyBufferPercent: store.goals.safetyBufferPercent,
                workoutEatBackPercent: store.goals.workoutEatBackPercent
            )
        )
    }

    private var windowSummary: EnergyBalanceEngine.WindowSummary {
        EnergyBalanceEngine.evaluateWindow(dayInputs)
    }

    var body: some View {
        if !respectShowOnTodayToggle || store.goals.showOnToday {
            VStack(alignment: .leading, spacing: 12) {
                EnergyBudgetCard(
                    summary: todaySummary,
                    showOpenFullLogLink: showOpenFullLogLink,
                    onAddFood: { showAddFood = true },
                    onEditGoals: { showGoals = true }
                )

                FatBurnCard(
                    summary: todaySummary,
                    window: windowSummary,
                    selectedBarDayKey: $selectedBarDayKey
                )
            }
            .task(id: "\(selectedDayKey)-\(repo.refreshSeq)") {
                await loadEnergyContext()
            }
            .sheet(isPresented: $showAddFood) {
                AddFoodSheet(dayKey: selectedDayKey)
            }
            .sheet(isPresented: $showGoals) {
                NutritionGoalsSheet()
            }
        }
    }

    private func loadEnergyContext() async {
        let keys = NutritionStore.trailingDayKeys(endingAt: selectedDayKey, count: EnergyBalanceEngine.windowDays)
        guard let firstKey = keys.first, let lastKey = keys.last else { return }
        async let metricsTask = repo.dailyMetrics(fromDay: firstKey, toDay: lastKey)
        async let workoutsTask = repo.workoutRows(days: 14)
        let metrics = await metricsTask
        let workouts = await workoutsTask
        var byDay: [String: DailyMetric] = [:]
        for row in metrics { byDay[row.day] = row }
        loadedMetricsByDay = byDay
        loadedWorkouts = workouts
    }
}

// MARK: - Card 1: Daily Energy Budget + Protein + Add Food CTA

struct EnergyBudgetCard: View {
    let summary: EnergyBalanceEngine.DaySummary
    var showOpenFullLogLink: Bool = true
    let onAddFood: () -> Void
    let onEditGoals: () -> Void

    @Environment(\.colorScheme) private var scheme

    private var ringColor: Color {
        summary.isOverBudget ? NutritionPalette.amber : NutritionPalette.mint
    }

    private var remainingText: String {
        formatGroupedInt(abs(summary.remainingKcal))
    }

    private var eatenValueText: String {
        formatGroupedInt(summary.effectiveEatenKcal)
    }

    private var eatenSubtitleText: String {
        formatEatenCaption(base: String(localized: "eaten"), bufferPercent: summary.safetyBufferPercent)
    }

    private var workoutValueText: String {
        "\(formatGroupedInt(summary.workoutBurnKcal)) / \(formatGroupedInt(summary.workoutBurnTargetKcal))"
    }

    private var allowedValueText: String {
        formatGroupedInt(summary.allowedKcal)
    }

    private var proteinValueText: String {
        "\(summary.proteinGrams) / \(summary.proteinTargetGrams) g"
    }

    private var trackColor: Color {
        scheme == .dark ? NutritionPalette.trackDark : Color.black.opacity(0.08)
    }

    var body: some View {
        NoopCard {
            VStack(alignment: .leading, spacing: 18) {
                HStack(spacing: 8) {
                    Text("Energy")
                        .strandOverline()
                    Spacer(minLength: 8)
                    if showOpenFullLogLink {
                        NavigationLink(value: TabRoute.nutrition) {
                            HStack(spacing: 3) {
                                Text("Food log")
                                    .font(StrandFont.footnote.weight(.semibold))
                                Image(systemName: "chevron.right")
                                    .font(.system(size: 10, weight: .semibold))
                            }
                            .foregroundStyle(StrandPalette.textTertiary)
                        }
                        .buttonStyle(.plain)
                    }
                    Button(action: onEditGoals) {
                        Image(systemName: "slider.horizontal.3")
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundStyle(StrandPalette.textSecondary)
                            .frame(width: 28, height: 28)
                            .background(trackColor, in: Circle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(Text("Edit nutrition targets"))
                }

                // Top row: Circular calorie ring on the left, 3 compact metric rows on the right
                HStack(alignment: .center, spacing: 20) {
                    ZStack {
                        Circle()
                            .stroke(trackColor, lineWidth: 11)
                        Circle()
                            .trim(from: 0, to: CGFloat(summary.calorieProgress))
                            .stroke(
                                ringColor,
                                style: StrokeStyle(lineWidth: 11, lineCap: .round)
                            )
                            .rotationEffect(.degrees(-90))
                            .animation(.easeOut(duration: 0.45), value: summary.calorieProgress)

                        VStack(spacing: 2) {
                            Text(remainingText)
                                .font(.system(size: 28, weight: .bold, design: .rounded).monospacedDigit())
                                .foregroundStyle(StrandPalette.textPrimary)
                                .minimumScaleFactor(0.7)
                                .lineLimit(1)
                            if summary.isOverBudget {
                                Text("kcal over")
                                    .font(StrandFont.footnote)
                                    .foregroundStyle(NutritionPalette.amber)
                            } else {
                                Text("kcal left")
                                    .font(StrandFont.footnote)
                                    .foregroundStyle(StrandPalette.textTertiary)
                            }
                        }
                        .padding(.horizontal, 12)
                    }
                    .frame(width: 118, height: 118)

                    VStack(alignment: .leading, spacing: 12) {
                        metricRow(
                            icon: "fork.knife",
                            tint: NutritionPalette.amber,
                            value: eatenValueText,
                            caption: eatenSubtitleText
                        )
                        metricRow(
                            icon: "flame.fill",
                            tint: NutritionPalette.coral,
                            value: workoutValueText,
                            caption: String(localized: "workout burn")
                        )
                        Button(action: onEditGoals) {
                            metricRow(
                                icon: "scope",
                                tint: NutritionPalette.mint,
                                value: allowedValueText,
                                caption: String(localized: "allowed")
                            )
                        }
                        .buttonStyle(.plain)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }

                // Protein bar row
                VStack(alignment: .leading, spacing: 8) {
                    HStack(spacing: 6) {
                        Image(systemName: "fish.fill")
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundStyle(NutritionPalette.proteinBlue)
                        Text("Protein")
                            .font(StrandFont.subhead.weight(.semibold))
                            .foregroundStyle(NutritionPalette.proteinBlue)
                        Spacer(minLength: 8)
                        Text(proteinValueText)
                            .font(StrandFont.subhead.weight(.semibold).monospacedDigit())
                            .foregroundStyle(StrandPalette.textPrimary)
                    }

                    GeometryReader { geo in
                        ZStack(alignment: .leading) {
                            Capsule()
                                .fill(trackColor)
                            Capsule()
                                .fill(NutritionPalette.proteinBlue)
                                .frame(width: max(0, geo.size.width * CGFloat(summary.proteinProgress)))
                                .animation(.easeOut(duration: 0.4), value: summary.proteinProgress)
                        }
                    }
                    .frame(height: 6)
                }

                // Full-width mint "+ Add food" CTA pill
                Button(action: onAddFood) {
                    HStack(spacing: 6) {
                        Image(systemName: "plus")
                            .font(.system(size: 15, weight: .bold))
                        Text("Add food")
                            .font(StrandFont.body.weight(.semibold))
                    }
                    .foregroundStyle(NutritionPalette.mintPillText)
                    .frame(maxWidth: .infinity)
                    .frame(height: 46)
                    .background(NutritionPalette.mintPill, in: Capsule())
                }
                .buttonStyle(.plain)
            }
        }
    }

    private func metricRow(icon: String, tint: Color, value: String, caption: String) -> some View {
        HStack(spacing: 10) {
            Image(systemName: icon)
                .font(.system(size: 13, weight: .semibold))
                .foregroundStyle(tint)
                .frame(width: 28, height: 28)
                .background(tint.opacity(0.16), in: Circle())
            VStack(alignment: .leading, spacing: 1) {
                Text(value)
                    .font(StrandFont.body.weight(.semibold).monospacedDigit())
                    .foregroundStyle(StrandPalette.textPrimary)
                    .lineLimit(1)
                Text(caption)
                    .font(StrandFont.footnote)
                    .foregroundStyle(StrandPalette.textTertiary)
                    .lineLimit(1)
            }
        }
    }
}

// MARK: - Card 2: Fat Burn Equation + 7-Day Deficit Strip

struct FatBurnCard: View {
    let summary: EnergyBalanceEngine.DaySummary
    let window: EnergyBalanceEngine.WindowSummary
    @Binding var selectedBarDayKey: String?

    @Environment(\.colorScheme) private var scheme

    private var wellColor: Color {
        scheme == .dark ? NutritionPalette.wellDark : Color.black.opacity(0.05)
    }

    private var conversionBadgeText: String {
        "1 kg = \(formatGroupedInt(Int(EnergyBalanceEngine.kcalPerKgFat))) kcal"
    }

    private var burnedText: String { formatGroupedInt(summary.burnedKcal) }
    private var eatenText: String { formatGroupedInt(summary.effectiveEatenKcal) }
    private var deficitAbsText: String { formatGroupedInt(abs(summary.deficitKcal)) }
    private var fatGramsText: String { "\(formatGroupedInt(Int(abs(summary.fatBurnedGrams).rounded()))) g" }
    private var sevenDayDeltaText: String { formatSignedKg(window.estimatedFatChangeKg) }
    private var isSurplusToday: Bool { summary.hasFoodLogged && summary.deficitKcal < 0 }
    private var isSevenDaySurplus: Bool { window.loggedDays > 0 && window.estimatedFatChangeKg > 0.005 }

    private var selectedBar: EnergyBalanceEngine.DayBar? {
        guard let key = selectedBarDayKey else { return nil }
        return window.bars.first(where: { $0.dayKey == key })
    }

    var body: some View {
        NoopCard {
            VStack(alignment: .leading, spacing: 16) {
                // Header: FAT + "1 kg = 7,700 kcal" badge
                HStack(spacing: 8) {
                    Text("FAT")
                        .strandOverline()
                    Spacer(minLength: 8)
                    Text(conversionBadgeText)
                        .font(StrandFont.footnote.weight(.medium).monospacedDigit())
                        .foregroundStyle(StrandPalette.textTertiary)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 4)
                        .background(wellColor, in: Capsule())
                }

                // 3-box equation row: burned − eaten = deficit
                HStack(spacing: 6) {
                    equationBox(
                        icon: "flame.fill",
                        iconTint: NutritionPalette.coral,
                        value: burnedText,
                        label: String(localized: "burned"),
                        background: wellColor,
                        labelColor: StrandPalette.textTertiary
                    )

                    Text("−")
                        .font(StrandFont.subhead.weight(.semibold))
                        .foregroundStyle(StrandPalette.textTertiary)

                    equationBox(
                        icon: "fork.knife",
                        iconTint: NutritionPalette.amber,
                        value: eatenText,
                        label: String(localized: "eaten"),
                        background: wellColor,
                        labelColor: StrandPalette.textTertiary
                    )

                    Text("=")
                        .font(StrandFont.subhead.weight(.semibold))
                        .foregroundStyle(StrandPalette.textTertiary)

                    equationBox(
                        icon: isSurplusToday ? "arrow.up" : "arrow.down",
                        iconTint: summary.hasFoodLogged
                            ? (isSurplusToday ? NutritionPalette.amber : NutritionPalette.mint)
                            : StrandPalette.textTertiary,
                        value: deficitAbsText,
                        label: isSurplusToday ? String(localized: "surplus") : String(localized: "deficit"),
                        background: summary.hasFoodLogged
                            ? (isSurplusToday ? NutritionPalette.amber.opacity(0.14) : NutritionPalette.mint.opacity(0.14))
                            : wellColor,
                        labelColor: summary.hasFoodLogged
                            ? (isSurplusToday ? NutritionPalette.amber : NutritionPalette.mint)
                            : StrandPalette.textTertiary
                    )
                }

                // Hero fat burned today line
                HStack(alignment: .firstTextBaseline, spacing: 8) {
                    Image(systemName: "drop.fill")
                        .font(.system(size: 16, weight: .bold))
                        .foregroundStyle(
                            summary.hasFoodLogged
                                ? (isSurplusToday ? NutritionPalette.amber : NutritionPalette.mint)
                                : StrandPalette.textTertiary
                        )

                    Text(fatGramsText)
                        .font(.system(size: 30, weight: .bold, design: .rounded).monospacedDigit())
                        .foregroundStyle(
                            summary.hasFoodLogged
                                ? (isSurplusToday ? NutritionPalette.amber : NutritionPalette.mint)
                                : StrandPalette.textPrimary
                        )

                    if !summary.hasFoodLogged {
                        Text("Log food to estimate fat burn")
                            .font(StrandFont.footnote)
                            .foregroundStyle(StrandPalette.textTertiary)
                            .lineLimit(2)
                    } else if isSurplusToday {
                        Text("fat surplus today")
                            .font(StrandFont.subhead)
                            .foregroundStyle(StrandPalette.textSecondary)
                    } else {
                        Text("fat burned today")
                            .font(StrandFont.subhead)
                            .foregroundStyle(StrandPalette.textSecondary)
                    }
                }

                // 7-day strip header + interactive bars
                VStack(alignment: .leading, spacing: 10) {
                    HStack {
                        Text("7 days")
                            .font(StrandFont.caption)
                            .foregroundStyle(StrandPalette.textTertiary)
                        Spacer()
                        Text(sevenDayDeltaText)
                            .font(StrandFont.subhead.weight(.semibold).monospacedDigit())
                            .foregroundStyle(
                                window.loggedDays == 0
                                    ? StrandPalette.textTertiary
                                    : (isSevenDaySurplus ? NutritionPalette.amber : NutritionPalette.mint)
                            )
                    }

                    HStack(alignment: .bottom, spacing: 8) {
                        ForEach(Array(window.bars.enumerated()), id: \.element.dayKey) { idx, bar in
                            let isLast = idx == window.bars.count - 1
                            let isSelected = selectedBarDayKey == bar.dayKey
                            let dayInitial = NutritionStore.weekdayInitial(forDayKey: bar.dayKey)
                            Button {
                                withAnimation(.easeOut(duration: 0.2)) {
                                    selectedBarDayKey = isSelected ? nil : bar.dayKey
                                }
                            } label: {
                                VStack(spacing: 6) {
                                    GeometryReader { geo in
                                        ZStack(alignment: .bottom) {
                                            RoundedRectangle(cornerRadius: 14, style: .continuous)
                                                .fill(wellColor)
                                            if bar.fillFraction > 0 {
                                                RoundedRectangle(cornerRadius: 14, style: .continuous)
                                                    .fill(bar.isSurplus ? NutritionPalette.amber : NutritionPalette.mint)
                                                    .frame(height: max(12, geo.size.height * CGFloat(bar.fillFraction)))
                                            }
                                        }
                                        .overlay(
                                            RoundedRectangle(cornerRadius: 14, style: .continuous)
                                                .stroke(
                                                    isSelected ? Color.white.opacity(0.6) : Color.clear,
                                                    lineWidth: 1.5
                                                )
                                        )
                                    }
                                    .frame(height: 54)

                                    Text(dayInitial)
                                        .font(StrandFont.footnote.weight(isLast || isSelected ? .bold : .medium))
                                        .foregroundStyle(
                                            isLast || isSelected
                                                ? StrandPalette.textPrimary
                                                : StrandPalette.textTertiary
                                        )
                                }
                                .frame(maxWidth: .infinity)
                            }
                            .buttonStyle(.plain)
                        }
                    }

                    if let bar = selectedBar {
                        selectedBarCaption(bar)
                    }
                }
            }
        }
    }

    @ViewBuilder
    private func selectedBarCaption(_ bar: EnergyBalanceEngine.DayBar) -> some View {
        let dayLabel = NutritionStore.shortDayLabel(forDayKey: bar.dayKey)
        if !bar.summary.hasFoodLogged {
            let line = "\(dayLabel) · \(String(localized: "No food logged"))"
            Text(line)
                .font(StrandFont.footnote)
                .foregroundStyle(StrandPalette.textTertiary)
                .frame(maxWidth: .infinity, alignment: .leading)
        } else {
            let grams = formatGroupedInt(Int(abs(bar.summary.fatBurnedGrams).rounded()))
            let kind = bar.isSurplus ? String(localized: "surplus") : String(localized: "deficit")
            let line = "\(dayLabel) · \(formatGroupedInt(bar.summary.burnedKcal)) − \(formatGroupedInt(bar.summary.effectiveEatenKcal)) = \(formatGroupedInt(abs(bar.summary.deficitKcal))) \(kind) (\(grams) g)"
            Text(line)
                .font(StrandFont.footnote.monospacedDigit())
                .foregroundStyle(bar.isSurplus ? NutritionPalette.amber : NutritionPalette.mint)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private func equationBox(
        icon: String,
        iconTint: Color,
        value: String,
        label: String,
        background: Color,
        labelColor: Color
    ) -> some View {
        VStack(spacing: 4) {
            Image(systemName: icon)
                .font(.system(size: 11, weight: .bold))
                .foregroundStyle(iconTint)
            Text(value)
                .font(StrandFont.body.weight(.bold).monospacedDigit())
                .foregroundStyle(StrandPalette.textPrimary)
                .lineLimit(1)
                .minimumScaleFactor(0.75)
            Text(label)
                .font(StrandFont.footnote)
                .foregroundStyle(labelColor)
                .lineLimit(1)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 10)
        .padding(.horizontal, 6)
        .background(background, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
    }
}

// MARK: - Dedicated Nutrition Screen (Full Food Log + Cards)

struct NutritionView: View {
    @EnvironmentObject var repo: Repository
    @EnvironmentObject var profile: ProfileStore
    @ObservedObject private var store = NutritionStore.shared

    @State private var selectedDayKey: String = Repository.logicalDayKey(Date())
    @State private var showAddFood = false
    @State private var editingEntry: FoodEntry? = nil
    @State private var showGoals = false

    private var entries: [FoodEntry] {
        let _ = store.revision
        return store.entries(forDay: selectedDayKey)
    }

    private var dayLabel: String {
        NutritionStore.shortDayLabel(forDayKey: selectedDayKey)
    }

    var body: some View {
        ScreenScaffold(
            title: "Nutrition",
            subtitle: "Energy budget, protein, and local food log",
            onRefresh: { await repo.refresh() },
            topBackground: liquidScaffoldSky()
        ) {
            VStack(alignment: .leading, spacing: 14) {
                dayStepperBar

                NutritionTodaySection(
                    selectedDayKey: selectedDayKey,
                    showOpenFullLogLink: false
                )

                foodLogSection

                Text("Energy deficit and fat-equivalent figures use the 1 kg = 7,700 kcal estimate for general wellness tracking, not medical or dietary advice.")
                    .font(StrandFont.footnote)
                    .foregroundStyle(StrandPalette.textTertiary)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .sheet(isPresented: $showAddFood) {
            AddFoodSheet(dayKey: selectedDayKey)
        }
        .sheet(item: $editingEntry) { entry in
            AddFoodSheet(dayKey: selectedDayKey, editing: entry)
        }
        .sheet(isPresented: $showGoals) {
            NutritionGoalsSheet()
        }
    }

    private var dayStepperBar: some View {
        HStack {
            Button { shiftDay(-1) } label: {
                Image(systemName: "chevron.left")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(StrandPalette.textSecondary)
                    .frame(width: 32, height: 32)
                    .background(NutritionPalette.trackDark, in: Circle())
            }
            .buttonStyle(.plain)

            Spacer()

            Text(dayLabel)
                .font(StrandFont.subhead.weight(.semibold))
                .foregroundStyle(StrandPalette.textPrimary)

            Spacer()

            let todayKey = Repository.logicalDayKey(Date())
            Button { shiftDay(1) } label: {
                Image(systemName: "chevron.right")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(selectedDayKey >= todayKey ? StrandPalette.textTertiary.opacity(0.4) : StrandPalette.textSecondary)
                    .frame(width: 32, height: 32)
                    .background(NutritionPalette.trackDark, in: Circle())
            }
            .buttonStyle(.plain)
            .disabled(selectedDayKey >= todayKey)
        }
    }

    private var foodLogSection: some View {
        NoopCard {
            VStack(alignment: .leading, spacing: 12) {
                HStack {
                    Text("Food log")
                        .strandOverline()
                    Spacer()
                    Button(action: { showGoals = true }) {
                        Text("Targets")
                            .font(StrandFont.caption.weight(.semibold))
                            .foregroundStyle(StrandPalette.accent)
                    }
                    .buttonStyle(.plain)
                }

                if entries.isEmpty {
                    VStack(spacing: 8) {
                        Text("No meals logged for this day yet")
                            .font(StrandFont.subhead)
                            .foregroundStyle(StrandPalette.textSecondary)
                        Text("Tap + Add food above to log calories and protein locally on your device.")
                            .font(StrandFont.footnote)
                            .foregroundStyle(StrandPalette.textTertiary)
                            .multilineTextAlignment(.center)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 14)
                } else {
                    VStack(spacing: 0) {
                        ForEach(Array(entries.enumerated()), id: \.element.id) { idx, entry in
                            HStack(spacing: 12) {
                                Button {
                                    editingEntry = entry
                                } label: {
                                    HStack(spacing: 12) {
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(entry.name)
                                                .font(StrandFont.body.weight(.medium))
                                                .foregroundStyle(StrandPalette.textPrimary)
                                            let meta = "\(formatGroupedInt(entry.kcal)) kcal · \(entry.proteinGrams) g"
                                            Text(meta)
                                                .font(StrandFont.caption.monospacedDigit())
                                                .foregroundStyle(StrandPalette.textTertiary)
                                        }
                                        Spacer()
                                    }
                                    .contentShape(Rectangle())
                                }
                                .buttonStyle(.plain)

                                Button(role: .destructive) {
                                    store.deleteEntry(dayKey: selectedDayKey, id: entry.id)
                                } label: {
                                    Image(systemName: "trash")
                                        .font(.system(size: 13))
                                        .foregroundStyle(StrandPalette.textTertiary)
                                        .frame(width: 30, height: 30)
                                }
                                .buttonStyle(.plain)
                                .accessibilityLabel(Text("Delete meal"))
                            }
                            .padding(.vertical, 10)

                            if idx < entries.count - 1 {
                                Divider().opacity(0.25)
                            }
                        }
                    }
                }
            }
        }
    }

    private func shiftDay(_ delta: Int) {
        let formatter = DateFormatter()
        formatter.calendar = Calendar(identifier: .gregorian)
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = .current
        formatter.dateFormat = "yyyy-MM-dd"
        let current = formatter.date(from: selectedDayKey) ?? Date()
        if let next = Calendar.current.date(byAdding: .day, value: delta, to: current) {
            selectedDayKey = formatter.string(from: next)
        }
    }
}

// MARK: - Add / Edit Food Sheet

private struct AddFoodSheet: View {
    @Environment(\.dismiss) private var dismiss
    @ObservedObject private var store = NutritionStore.shared

    let dayKey: String
    var editing: FoodEntry? = nil

    @State private var name: String = ""
    @State private var kcalText: String = ""
    @State private var proteinText: String = ""

    private var parsedKcal: Int? {
        guard let v = Int(kcalText.trimmingCharacters(in: .whitespacesAndNewlines)), v > 0 else { return nil }
        return v
    }

    private var parsedProtein: Int {
        max(0, Int(proteinText.trimmingCharacters(in: .whitespacesAndNewlines)) ?? 0)
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    VStack(alignment: .leading, spacing: 10) {
                        Text("Meal details")
                            .strandOverline()

                        TextField("Meal name (e.g. Chicken bowl)", text: $name)
                            .textFieldStyle(.roundedBorder)

                        HStack(spacing: 12) {
                            VStack(alignment: .leading, spacing: 4) {
                                Text("Calories (kcal)")
                                    .font(StrandFont.caption)
                                    .foregroundStyle(StrandPalette.textSecondary)
                                TextField("450", text: $kcalText)
                                    .textFieldStyle(.roundedBorder)
                                    #if os(iOS)
                                    .keyboardType(.numberPad)
                                    #endif
                            }

                            VStack(alignment: .leading, spacing: 4) {
                                Text("Protein (g)")
                                    .font(StrandFont.caption)
                                    .foregroundStyle(StrandPalette.textSecondary)
                                TextField("35", text: $proteinText)
                                    .textFieldStyle(.roundedBorder)
                                    #if os(iOS)
                                    .keyboardType(.numberPad)
                                    #endif
                            }
                        }

                        Button(action: saveCurrent) {
                            Text(editing == nil ? "Save food" : "Update meal")
                                .font(StrandFont.body.weight(.semibold))
                                .foregroundStyle(NutritionPalette.mintPillText)
                                .frame(maxWidth: .infinity)
                                .frame(height: 44)
                                .background(
                                    parsedKcal == nil ? NutritionPalette.mintPill.opacity(0.35) : NutritionPalette.mintPill,
                                    in: Capsule()
                                )
                        }
                        .buttonStyle(.plain)
                        .disabled(parsedKcal == nil)
                    }

                    if editing == nil && !store.recentFoods.isEmpty {
                        quickAddSection(title: String(localized: "Recent foods"), items: store.recentFoods)
                    }

                    if editing == nil {
                        quickAddSection(title: String(localized: "Quick staples"), items: NutritionStore.defaultStaples)
                    }
                }
                .padding(20)
            }
            .background(StrandPalette.surfaceBase.ignoresSafeArea())
            .navigationTitle(editing == nil ? Text("Add food") : Text("Edit meal"))
            #if os(iOS)
            .navigationBarTitleDisplayMode(.inline)
            #endif
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
            }
            .onAppear {
                if let entry = editing {
                    name = entry.name
                    kcalText = "\(entry.kcal)"
                    proteinText = "\(entry.proteinGrams)"
                }
            }
        }
        #if os(macOS)
        .frame(minWidth: 420, minHeight: 480)
        #endif
    }

    private func quickAddSection(title: String, items: [NutritionQuickFood]) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(title)
                .strandOverline()

            LazyVGrid(columns: [GridItem(.adaptive(minimum: 150), spacing: 10)], spacing: 10) {
                ForEach(items) { item in
                    Button {
                        store.addEntry(dayKey: dayKey, name: item.name, kcal: item.kcal, proteinGrams: item.proteinGrams)
                        dismiss()
                    } label: {
                        VStack(alignment: .leading, spacing: 4) {
                            Text(item.name)
                                .font(StrandFont.subhead.weight(.medium))
                                .foregroundStyle(StrandPalette.textPrimary)
                                .lineLimit(1)
                            let detail = "\(item.kcal) kcal · \(item.proteinGrams) g"
                            Text(detail)
                                .font(StrandFont.footnote.monospacedDigit())
                                .foregroundStyle(NutritionPalette.mint)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(12)
                        .background(StrandPalette.surfaceRaised, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                    }
                    .buttonStyle(.plain)
                }
            }
        }
    }

    private func saveCurrent() {
        guard let kcal = parsedKcal else { return }
        if var existing = editing {
            existing.name = name
            existing.kcal = kcal
            existing.proteinGrams = parsedProtein
            store.updateEntry(dayKey: dayKey, entry: existing)
        } else {
            store.addEntry(dayKey: dayKey, name: name, kcal: kcal, proteinGrams: parsedProtein)
        }
        dismiss()
    }
}

// MARK: - Nutrition Targets & Buffer Settings Sheet

private struct NutritionGoalsSheet: View {
    @Environment(\.dismiss) private var dismiss
    @ObservedObject private var store = NutritionStore.shared

    @State private var allowance: Int = EnergyBalanceEngine.defaultDailyAllowanceKcal
    @State private var proteinTarget: Int = EnergyBalanceEngine.defaultProteinTargetGrams
    @State private var workoutBurnGoal: Int = EnergyBalanceEngine.defaultWorkoutBurnTargetKcal
    @State private var useSafetyBuffer: Bool = true
    @State private var workoutEatBackPercent: Int = 0
    @State private var showOnToday: Bool = true

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Stepper(value: $allowance, in: EnergyBalanceEngine.minAllowanceKcal...EnergyBalanceEngine.maxAllowanceKcal, step: 50) {
                        HStack {
                            Text("Daily calorie target")
                            Spacer()
                            let label = "\(formatGroupedInt(allowance)) kcal"
                            Text(label)
                                .foregroundStyle(StrandPalette.textSecondary)
                                .monospacedDigit()
                        }
                    }

                    Stepper(value: $proteinTarget, in: EnergyBalanceEngine.minProteinTargetGrams...EnergyBalanceEngine.maxProteinTargetGrams, step: 5) {
                        HStack {
                            Text("Daily protein target")
                            Spacer()
                            let label = "\(proteinTarget) g"
                            Text(label)
                                .foregroundStyle(StrandPalette.textSecondary)
                                .monospacedDigit()
                        }
                    }

                    Stepper(value: $workoutBurnGoal, in: 0...2000, step: 25) {
                        HStack {
                            Text("Workout burn goal")
                            Spacer()
                            let label = "\(formatGroupedInt(workoutBurnGoal)) kcal"
                            Text(label)
                                .foregroundStyle(StrandPalette.textSecondary)
                                .monospacedDigit()
                        }
                    }
                } header: {
                    Text("Daily targets")
                }

                Section {
                    Toggle("Apply +10% eaten buffer", isOn: $useSafetyBuffer)

                    Picker("Workout eat-back", selection: $workoutEatBackPercent) {
                        Text("0%").tag(0)
                        Text("50%").tag(50)
                        Text("100%").tag(100)
                    }

                    Toggle("Show on Today", isOn: $showOnToday)
                } header: {
                    Text("Tracking options")
                } footer: {
                    Text("The optional +10% eaten buffer helps account for everyday portion under-estimation.")
                }
            }
            .navigationTitle(Text("Nutrition targets"))
            #if os(iOS)
            .navigationBarTitleDisplayMode(.inline)
            #endif
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        store.updateGoals(
                            NutritionGoals(
                                dailyAllowanceKcal: allowance,
                                proteinTargetGrams: proteinTarget,
                                workoutBurnTargetKcal: workoutBurnGoal,
                                safetyBufferPercent: useSafetyBuffer ? EnergyBalanceEngine.defaultSafetyBufferPercent : 0,
                                workoutEatBackPercent: workoutEatBackPercent,
                                showOnToday: showOnToday
                            )
                        )
                        dismiss()
                    }
                }
            }
            .onAppear {
                let g = store.goals
                allowance = g.dailyAllowanceKcal
                proteinTarget = g.proteinTargetGrams
                workoutBurnGoal = g.workoutBurnTargetKcal
                useSafetyBuffer = g.safetyBufferPercent > 0
                workoutEatBackPercent = g.workoutEatBackPercent
                showOnToday = g.showOnToday
            }
        }
        #if os(macOS)
        .frame(minWidth: 420, minHeight: 420)
        #endif
    }
}
