import Foundation
import StrandAnalytics

/// One locally logged meal or food item stored strictly on-device (`UserDefaults`).
struct FoodEntry: Identifiable, Equatable, Codable {
    let id: UUID
    var name: String
    var kcal: Int
    var proteinGrams: Int
    var carbsGrams: Int?
    var fatGrams: Int?
    var loggedAt: Date

    init(
        id: UUID = UUID(),
        name: String,
        kcal: Int,
        proteinGrams: Int,
        carbsGrams: Int? = nil,
        fatGrams: Int? = nil,
        loggedAt: Date = Date()
    ) {
        self.id = id
        self.name = name
        self.kcal = kcal
        self.proteinGrams = proteinGrams
        self.carbsGrams = carbsGrams
        self.fatGrams = fatGrams
        self.loggedAt = loggedAt
    }
}

/// Customizable daily nutrition and energy-balance targets stored on-device.
struct NutritionGoals: Equatable, Codable {
    var dailyAllowanceKcal: Int = EnergyBalanceEngine.defaultDailyAllowanceKcal
    var proteinTargetGrams: Int = EnergyBalanceEngine.defaultProteinTargetGrams
    var workoutBurnTargetKcal: Int = EnergyBalanceEngine.defaultWorkoutBurnTargetKcal
    var safetyBufferPercent: Int = EnergyBalanceEngine.defaultSafetyBufferPercent
    var workoutEatBackPercent: Int = 0
    var showOnToday: Bool = true
}

/// A 1-tap quick-add food item (either a recently logged food or a built-in staple).
struct NutritionQuickFood: Identifiable, Equatable, Codable {
    let id: String
    let name: String
    let kcal: Int
    let proteinGrams: Int
}

/// On-device nutrition log & target store backed exclusively by `UserDefaults` JSON blobs.
///
/// Zero network requests, zero cloud sync, and zero SQLite schema migrations — mirrors the
/// per-day JSON entry pattern used by `HydrationStore`.
@MainActor
final class NutritionStore: ObservableObject {
    static let shared = NutritionStore()

    private static let goalsKey = "noop.nutritionGoals"
    private static let recentKey = "noop.nutritionRecentFoods"
    private static let entriesPrefix = "noop.nutritionEntries."
    private static let maxRecentItems = 8

    @Published private(set) var goals: NutritionGoals
    @Published private(set) var recentFoods: [NutritionQuickFood]
    @Published private(set) var revision: Int = 0

    private let defaults: UserDefaults

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
        if let data = defaults.data(forKey: Self.goalsKey),
           let decoded = try? JSONDecoder().decode(NutritionGoals.self, from: data) {
            self.goals = decoded
        } else {
            self.goals = NutritionGoals()
        }
        if let data = defaults.data(forKey: Self.recentKey),
           let decoded = try? JSONDecoder().decode([NutritionQuickFood].self, from: data) {
            self.recentFoods = decoded
        } else {
            self.recentFoods = []
        }
    }

    /// Built-in high-protein & everyday quick-add staples localized for the user's language.
    static var defaultStaples: [NutritionQuickFood] {
        [
            NutritionQuickFood(id: "staple_yogurt", name: String(localized: "Greek yogurt & berries"), kcal: 220, proteinGrams: 20),
            NutritionQuickFood(id: "staple_eggs", name: String(localized: "Eggs & toast"), kcal: 360, proteinGrams: 22),
            NutritionQuickFood(id: "staple_chicken", name: String(localized: "Chicken & rice bowl"), kcal: 520, proteinGrams: 48),
            NutritionQuickFood(id: "staple_shake", name: String(localized: "Protein shake"), kcal: 150, proteinGrams: 28),
            NutritionQuickFood(id: "staple_salmon", name: String(localized: "Salmon & rice"), kcal: 610, proteinGrams: 42),
            NutritionQuickFood(id: "staple_cottage", name: String(localized: "Cottage cheese bowl"), kcal: 180, proteinGrams: 24),
            NutritionQuickFood(id: "staple_steak", name: String(localized: "Steak & greens"), kcal: 560, proteinGrams: 46),
            NutritionQuickFood(id: "staple_oats", name: String(localized: "Protein oatmeal"), kcal: 410, proteinGrams: 32),
        ]
    }

    /// All logged entries for a local calendar day (`YYYY-MM-DD`), newest first.
    func entries(forDay dayKey: String) -> [FoodEntry] {
        guard let data = defaults.data(forKey: Self.entriesPrefix + dayKey),
              let decoded = try? JSONDecoder().decode([FoodEntry].self, from: data) else {
            return []
        }
        return decoded.sorted { $0.loggedAt > $1.loggedAt }
    }

    /// Raw logged kcal and protein totals for a local calendar day (`YYYY-MM-DD`).
    func dayTotals(forDay dayKey: String) -> (kcal: Int, proteinGrams: Int) {
        let rows = entries(forDay: dayKey)
        let kcal = rows.reduce(0) { $0 + max(0, $1.kcal) }
        let protein = rows.reduce(0) { $0 + max(0, $1.proteinGrams) }
        return (kcal, protein)
    }

    /// Appends a new meal entry for `dayKey` and records it at the front of the recent-foods list.
    func addEntry(
        dayKey: String,
        name: String,
        kcal: Int,
        proteinGrams: Int,
        carbsGrams: Int? = nil,
        fatGrams: Int? = nil
    ) {
        let cleanName = name.trimmingCharacters(in: .whitespacesAndNewlines)
        let finalName = cleanName.isEmpty ? String(localized: "Quick meal") : cleanName
        let safeKcal = max(1, min(10_000, kcal))
        let safeProtein = max(0, min(500, proteinGrams))
        let entry = FoodEntry(
            name: finalName,
            kcal: safeKcal,
            proteinGrams: safeProtein,
            carbsGrams: carbsGrams.map { max(0, min(1000, $0)) },
            fatGrams: fatGrams.map { max(0, min(500, $0)) }
        )
        var current = entries(forDay: dayKey)
        current.insert(entry, at: 0)
        persistEntries(current, forDay: dayKey)
        recordRecent(name: finalName, kcal: safeKcal, proteinGrams: safeProtein)
        revision += 1
    }

    /// Replaces an existing entry in `dayKey` by matching `id`.
    func updateEntry(dayKey: String, entry: FoodEntry) {
        var current = entries(forDay: dayKey)
        guard let idx = current.firstIndex(where: { $0.id == entry.id }) else { return }
        let cleanName = entry.name.trimmingCharacters(in: .whitespacesAndNewlines)
        var sanitized = entry
        sanitized.name = cleanName.isEmpty ? String(localized: "Quick meal") : cleanName
        sanitized.kcal = max(1, min(10_000, entry.kcal))
        sanitized.proteinGrams = max(0, min(500, entry.proteinGrams))
        current[idx] = sanitized
        persistEntries(current, forDay: dayKey)
        revision += 1
    }

    /// Removes one entry by id from `dayKey`.
    func deleteEntry(dayKey: String, id: UUID) {
        var current = entries(forDay: dayKey)
        current.removeAll { $0.id == id }
        persistEntries(current, forDay: dayKey)
        revision += 1
    }

    /// Persists updated calorie, protein, buffer, and Today-visibility targets.
    func updateGoals(_ next: NutritionGoals) {
        var clamped = next
        clamped.dailyAllowanceKcal = min(
            EnergyBalanceEngine.maxAllowanceKcal,
            max(EnergyBalanceEngine.minAllowanceKcal, next.dailyAllowanceKcal)
        )
        clamped.proteinTargetGrams = min(
            EnergyBalanceEngine.maxProteinTargetGrams,
            max(EnergyBalanceEngine.minProteinTargetGrams, next.proteinTargetGrams)
        )
        clamped.workoutBurnTargetKcal = min(3000, max(0, next.workoutBurnTargetKcal))
        clamped.safetyBufferPercent = min(
            EnergyBalanceEngine.maxSafetyBufferPercent,
            max(0, next.safetyBufferPercent)
        )
        clamped.workoutEatBackPercent = min(100, max(0, next.workoutEatBackPercent))
        goals = clamped
        if let data = try? JSONEncoder().encode(clamped) {
            defaults.set(data, forKey: Self.goalsKey)
        }
        revision += 1
    }

    private func persistEntries(_ rows: [FoodEntry], forDay dayKey: String) {
        let key = Self.entriesPrefix + dayKey
        if rows.isEmpty {
            defaults.removeObject(forKey: key)
        } else if let data = try? JSONEncoder().encode(rows) {
            defaults.set(data, forKey: key)
        }
    }

    private func recordRecent(name: String, kcal: Int, proteinGrams: Int) {
        let normalizedId = "\(name.lowercased())_\(kcal)_\(proteinGrams)"
        let item = NutritionQuickFood(id: normalizedId, name: name, kcal: kcal, proteinGrams: proteinGrams)
        var next = recentFoods.filter { $0.name.lowercased() != name.lowercased() }
        next.insert(item, at: 0)
        if next.count > Self.maxRecentItems {
            next = Array(next.prefix(Self.maxRecentItems))
        }
        recentFoods = next
        if let data = try? JSONEncoder().encode(next) {
            defaults.set(data, forKey: Self.recentKey)
        }
    }

    // MARK: - Local Day Key Helpers

    private static let dayFormatter: DateFormatter = {
        let f = DateFormatter()
        f.calendar = Calendar(identifier: .gregorian)
        f.locale = Locale(identifier: "en_US_POSIX")
        f.timeZone = .current
        f.dateFormat = "yyyy-MM-dd"
        return f
    }()

    private static let shortDayFormatter: DateFormatter = {
        let f = DateFormatter()
        f.locale = .current
        f.timeZone = .current
        f.setLocalizedDateFormatFromTemplate("EEE MMM d")
        return f
    }()

    /// Returns `count` local `YYYY-MM-DD` keys in ascending chronological order ending on `endingAt`.
    static func trailingDayKeys(endingAt dayKey: String, count: Int = EnergyBalanceEngine.windowDays) -> [String] {
        let cal = Calendar.current
        let anchor = dayFormatter.date(from: dayKey) ?? Date()
        let safeCount = max(1, count)
        return (0..<safeCount).reversed().compactMap { offset in
            guard let d = cal.date(byAdding: .day, value: -offset, to: anchor) else { return nil }
            return dayFormatter.string(from: d)
        }
    }

    /// Single-letter localized weekday initial (e.g. "T", "W", "T", "F", "S", "S", "M") for a day key.
    static func weekdayInitial(forDayKey dayKey: String) -> String {
        guard let date = dayFormatter.date(from: dayKey) else { return "" }
        let idx = Calendar.current.component(.weekday, from: date) - 1
        let symbols = Calendar.current.veryShortStandaloneWeekdaySymbols
        guard idx >= 0, idx < symbols.count else { return "" }
        return symbols[idx].uppercased()
    }

    /// Short localized date caption (e.g. "Mon, Sep 28") for tapping a day bar in the 7-day strip.
    static func shortDayLabel(forDayKey dayKey: String) -> String {
        guard let date = dayFormatter.date(from: dayKey) else { return dayKey }
        return shortDayFormatter.string(from: date)
    }

    /// Local `YYYY-MM-DD` key for a Unix timestamp in seconds.
    static func dayKey(forUnixSeconds ts: Int) -> String {
        dayFormatter.string(from: Date(timeIntervalSince1970: TimeInterval(ts)))
    }
}
