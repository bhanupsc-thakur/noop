package com.noop.ui

import android.content.Context
import androidx.annotation.StringRes
import com.noop.R
import com.noop.analytics.EnergyBalanceEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import java.util.UUID

/** One locally logged meal or food item stored strictly on-device in [NoopPrefs]. */
data class FoodEntry(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val kcal: Int,
    val proteinGrams: Int,
    val carbsGrams: Int? = null,
    val fatGrams: Int? = null,
    val loggedAtMs: Long = System.currentTimeMillis(),
)

/** Customizable daily nutrition and energy-balance targets stored on-device. */
data class NutritionGoals(
    val dailyAllowanceKcal: Int = EnergyBalanceEngine.defaultDailyAllowanceKcal,
    val proteinTargetGrams: Int = EnergyBalanceEngine.defaultProteinTargetGrams,
    val workoutBurnTargetKcal: Int = EnergyBalanceEngine.defaultWorkoutBurnTargetKcal,
    val safetyBufferPercent: Int = EnergyBalanceEngine.defaultSafetyBufferPercent,
    val workoutEatBackPercent: Int = 0,
    val showOnToday: Boolean = true,
)

/** A 1-tap recently logged food entry. */
data class NutritionQuickFood(
    val id: String,
    val name: String,
    val kcal: Int,
    val proteinGrams: Int,
)

/** A localized built-in quick-add staple. */
data class NutritionStaple(
    val id: String,
    @StringRes val nameRes: Int,
    val kcal: Int,
    val proteinGrams: Int,
)

/**
 * On-device nutrition log & target store backed exclusively by SharedPreferences JSON blobs.
 *
 * Mirrors Apple's `NutritionStore`: zero network calls, zero cloud accounts, and zero Room schema
 * migrations. Emits [mutationSeq] on every write so Today and Nutrition screens recompose immediately.
 */
object NutritionStore {
    private const val GOALS_KEY = "noop.nutritionGoals"
    private const val RECENT_KEY = "noop.nutritionRecentFoods"
    private const val ENTRIES_PREFIX = "noop.nutritionEntries."
    private const val MAX_RECENT_ITEMS = 8

    private val _mutationSeq = MutableStateFlow(0)
    val mutationSeq: StateFlow<Int> = _mutationSeq.asStateFlow()

    val defaultStaples: List<NutritionStaple> = listOf(
        NutritionStaple("staple_yogurt", R.string.nutrition_staple_yogurt, 220, 20),
        NutritionStaple("staple_eggs", R.string.nutrition_staple_eggs, 360, 22),
        NutritionStaple("staple_chicken", R.string.nutrition_staple_chicken, 520, 48),
        NutritionStaple("staple_shake", R.string.nutrition_staple_shake, 150, 28),
        NutritionStaple("staple_salmon", R.string.nutrition_staple_salmon, 610, 42),
        NutritionStaple("staple_cottage", R.string.nutrition_staple_cottage, 180, 24),
        NutritionStaple("staple_steak", R.string.nutrition_staple_steak, 560, 46),
        NutritionStaple("staple_oats", R.string.nutrition_staple_oats, 410, 32),
    )

    /** Reads the saved nutrition goals, falling back to engine defaults on first run. */
    fun readGoals(context: Context): NutritionGoals {
        val raw = NoopPrefs.of(context).getString(GOALS_KEY, null) ?: return NutritionGoals()
        return runCatching {
            val o = JSONObject(raw)
            NutritionGoals(
                dailyAllowanceKcal = o.optInt("dailyAllowanceKcal", EnergyBalanceEngine.defaultDailyAllowanceKcal),
                proteinTargetGrams = o.optInt("proteinTargetGrams", EnergyBalanceEngine.defaultProteinTargetGrams),
                workoutBurnTargetKcal = o.optInt("workoutBurnTargetKcal", EnergyBalanceEngine.defaultWorkoutBurnTargetKcal),
                safetyBufferPercent = o.optInt("safetyBufferPercent", EnergyBalanceEngine.defaultSafetyBufferPercent),
                workoutEatBackPercent = o.optInt("workoutEatBackPercent", 0),
                showOnToday = o.optBoolean("showOnToday", true),
            )
        }.getOrDefault(NutritionGoals())
    }

    /** Persists clamped nutrition goals and notifies active observers. */
    fun writeGoals(context: Context, next: NutritionGoals) {
        val clamped = NutritionGoals(
            dailyAllowanceKcal = next.dailyAllowanceKcal.coerceIn(
                EnergyBalanceEngine.minAllowanceKcal,
                EnergyBalanceEngine.maxAllowanceKcal,
            ),
            proteinTargetGrams = next.proteinTargetGrams.coerceIn(
                EnergyBalanceEngine.minProteinTargetGrams,
                EnergyBalanceEngine.maxProteinTargetGrams,
            ),
            workoutBurnTargetKcal = next.workoutBurnTargetKcal.coerceIn(0, 3000),
            safetyBufferPercent = next.safetyBufferPercent.coerceIn(0, EnergyBalanceEngine.maxSafetyBufferPercent),
            workoutEatBackPercent = next.workoutEatBackPercent.coerceIn(0, 100),
            showOnToday = next.showOnToday,
        )
        val obj = JSONObject().apply {
            put("dailyAllowanceKcal", clamped.dailyAllowanceKcal)
            put("proteinTargetGrams", clamped.proteinTargetGrams)
            put("workoutBurnTargetKcal", clamped.workoutBurnTargetKcal)
            put("safetyBufferPercent", clamped.safetyBufferPercent)
            put("workoutEatBackPercent", clamped.workoutEatBackPercent)
            put("showOnToday", clamped.showOnToday)
        }
        NoopPrefs.of(context).edit().putString(GOALS_KEY, obj.toString()).apply()
        _mutationSeq.value += 1
    }

    /** All logged entries for a local calendar day (`YYYY-MM-DD`), newest first. */
    fun entries(context: Context, dayKey: String): List<FoodEntry> {
        val raw = NoopPrefs.of(context).getString(ENTRIES_PREFIX + dayKey, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        FoodEntry(
                            id = o.optString("id", UUID.randomUUID().toString()),
                            name = o.optString("name", ""),
                            kcal = o.optInt("kcal", 0),
                            proteinGrams = o.optInt("proteinGrams", 0),
                            carbsGrams = if (o.has("carbsGrams") && !o.isNull("carbsGrams")) o.optInt("carbsGrams") else null,
                            fatGrams = if (o.has("fatGrams") && !o.isNull("fatGrams")) o.optInt("fatGrams") else null,
                            loggedAtMs = o.optLong("loggedAtMs", 0L),
                        ),
                    )
                }
            }.sortedByDescending { it.loggedAtMs }
        }.getOrDefault(emptyList())
    }

    /** Raw logged `(kcal, proteinGrams)` totals for a local calendar day (`YYYY-MM-DD`). */
    fun dayTotals(context: Context, dayKey: String): Pair<Int, Int> {
        val rows = entries(context, dayKey)
        var kcal = 0
        var protein = 0
        for (r in rows) {
            kcal += r.kcal.coerceAtLeast(0)
            protein += r.proteinGrams.coerceAtLeast(0)
        }
        return kcal to protein
    }

    /** Recently logged foods (up to 8, most recent first). */
    fun recentFoods(context: Context): List<NutritionQuickFood> {
        val raw = NoopPrefs.of(context).getString(RECENT_KEY, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        NutritionQuickFood(
                            id = o.optString("id", "$i"),
                            name = o.optString("name", ""),
                            kcal = o.optInt("kcal", 0),
                            proteinGrams = o.optInt("proteinGrams", 0),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    /** Appends a new meal entry for [dayKey] and records it in the recent-foods list. */
    fun addEntry(
        context: Context,
        dayKey: String,
        name: String,
        kcal: Int,
        proteinGrams: Int,
        carbsGrams: Int? = null,
        fatGrams: Int? = null,
    ) {
        val fallbackName = context.getString(R.string.nutrition_quick_meal)
        val finalName = name.trim().ifEmpty { fallbackName }
        val safeKcal = kcal.coerceIn(1, 10_000)
        val safeProtein = proteinGrams.coerceIn(0, 500)
        val entry = FoodEntry(
            name = finalName,
            kcal = safeKcal,
            proteinGrams = safeProtein,
            carbsGrams = carbsGrams?.coerceIn(0, 1000),
            fatGrams = fatGrams?.coerceIn(0, 500),
        )
        val current = entries(context, dayKey).toMutableList()
        current.add(0, entry)
        persistEntries(context, dayKey, current)
        recordRecent(context, finalName, safeKcal, safeProtein)
        _mutationSeq.value += 1
    }

    /** Replaces an existing entry in [dayKey] by matching [FoodEntry.id]. */
    fun updateEntry(context: Context, dayKey: String, entry: FoodEntry) {
        val current = entries(context, dayKey).toMutableList()
        val idx = current.indexOfFirst { it.id == entry.id }
        if (idx < 0) return
        val fallbackName = context.getString(R.string.nutrition_quick_meal)
        current[idx] = entry.copy(
            name = entry.name.trim().ifEmpty { fallbackName },
            kcal = entry.kcal.coerceIn(1, 10_000),
            proteinGrams = entry.proteinGrams.coerceIn(0, 500),
        )
        persistEntries(context, dayKey, current)
        _mutationSeq.value += 1
    }

    /** Removes one entry by [id] from [dayKey]. */
    fun deleteEntry(context: Context, dayKey: String, id: String) {
        val next = entries(context, dayKey).filterNot { it.id == id }
        persistEntries(context, dayKey, next)
        _mutationSeq.value += 1
    }

    private fun persistEntries(context: Context, dayKey: String, rows: List<FoodEntry>) {
        val prefs = NoopPrefs.of(context)
        val key = ENTRIES_PREFIX + dayKey
        if (rows.isEmpty()) {
            prefs.edit().remove(key).apply()
            return
        }
        val arr = JSONArray()
        for (row in rows) {
            arr.put(
                JSONObject().apply {
                    put("id", row.id)
                    put("name", row.name)
                    put("kcal", row.kcal)
                    put("proteinGrams", row.proteinGrams)
                    if (row.carbsGrams != null) put("carbsGrams", row.carbsGrams)
                    if (row.fatGrams != null) put("fatGrams", row.fatGrams)
                    put("loggedAtMs", row.loggedAtMs)
                },
            )
        }
        prefs.edit().putString(key, arr.toString()).apply()
    }

    private fun recordRecent(context: Context, name: String, kcal: Int, proteinGrams: Int) {
        val normalizedId = "${name.lowercase(Locale.US)}_${kcal}_${proteinGrams}"
        val next = mutableListOf(NutritionQuickFood(normalizedId, name, kcal, proteinGrams))
        for (existing in recentFoods(context)) {
            if (!existing.name.equals(name, ignoreCase = true) && next.size < MAX_RECENT_ITEMS) {
                next.add(existing)
            }
        }
        val arr = JSONArray()
        for (item in next) {
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("name", item.name)
                    put("kcal", item.kcal)
                    put("proteinGrams", item.proteinGrams)
                },
            )
        }
        NoopPrefs.of(context).edit().putString(RECENT_KEY, arr.toString()).apply()
    }

    /** Returns [count] local `YYYY-MM-DD` keys in ascending chronological order ending on [endingAt]. */
    fun trailingDayKeys(endingAt: String, count: Int = EnergyBalanceEngine.windowDays): List<String> {
        val anchor = runCatching { LocalDate.parse(endingAt) }.getOrElse { LocalDate.now() }
        val safeCount = count.coerceAtLeast(1)
        return (safeCount - 1 downTo 0).map { anchor.minusDays(it.toLong()).toString() }
    }

    /** Single-letter localized weekday initial (e.g. "T", "W", "T", "F", "S", "S", "M") for [dayKey]. */
    fun weekdayInitial(dayKey: String): String {
        val date = runCatching { LocalDate.parse(dayKey) }.getOrNull() ?: return ""
        return date.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault()).uppercase(Locale.getDefault())
    }

    /** Short localized date caption (e.g. "Mon, Sep 28") for tapping a day bar in the 7-day strip. */
    fun shortDayLabel(dayKey: String): String {
        val date = runCatching { LocalDate.parse(dayKey) }.getOrNull() ?: return dayKey
        val fmt = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.getDefault())
        return date.format(fmt)
    }

    /** Local `YYYY-MM-DD` key for a Unix timestamp in seconds. */
    fun dayKeyForUnixSeconds(ts: Long): String =
        Instant.ofEpochSecond(ts).atZone(ZoneId.systemDefault()).toLocalDate().toString()
}
