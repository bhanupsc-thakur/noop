package com.noop.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.SetMeal
import androidx.compose.material.icons.filled.TrackChanges
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.noop.R
import com.noop.analytics.EnergyBalanceEngine
import com.noop.data.DailyMetric
import com.noop.data.WorkoutRow
import java.text.NumberFormat
import java.time.LocalDate
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private object NutritionColors {
    val mint = Color(0xFF03E095)
    val mintPill = Color(0xFF5EE3B2)
    val mintPillText = Color(0xFF062419)
    val amber = Color(0xFFF0A647)
    val coral = Color(0xFFF07249)
    val proteinBlue = Color(0xFF529CFF)
    val trackDark = Color.White.copy(alpha = 0.08f)
    val wellDark = Color.White.copy(alpha = 0.05f)
}

private fun formatGroupedInt(value: Int): String =
    NumberFormat.getIntegerInstance(Locale.getDefault()).format(value)

private fun formatSignedKg(kg: Double): String {
    if (abs(kg) < 0.005) return "0.00 kg"
    val sign = if (kg > 0) "+" else "-"
    return String.format(Locale.getDefault(), "%s%.2f kg", sign, abs(kg))
}

/**
 * Renders the two zhoop-style cards (Daily Energy Budget + Protein & Fat Burn 7-day strip)
 * directly on Today as well as inside the dedicated [NutritionScreen].
 */
@Composable
fun NutritionTodaySection(
    viewModel: AppViewModel,
    selectedDayKey: String,
    preloadedBurnedByDay: Map<String, Int> = emptyMap(),
    onOpenNutrition: (() -> Unit)? = null,
    respectShowOnTodayToggle: Boolean = false,
) {
    val context = LocalContext.current
    val seq by NutritionStore.mutationSeq.collectAsStateWithLifecycle()
    val goals = remember(seq) { NutritionStore.readGoals(context) }
    if (respectShowOnTodayToggle && !goals.showOnToday) return

    val recentDays by viewModel.recentDays.collectAsStateWithLifecycle()
    val vmWorkouts by viewModel.workouts.collectAsStateWithLifecycle()

    var loadedMetrics by remember(selectedDayKey) { mutableStateOf<Map<String, DailyMetric>>(emptyMap()) }
    var loadedWorkouts by remember(selectedDayKey) { mutableStateOf<List<WorkoutRow>>(emptyList()) }
    var showAddFood by remember { mutableStateOf(false) }
    var showGoals by remember { mutableStateOf(false) }
    var selectedBarDayKey by remember(selectedDayKey) { mutableStateOf<String?>(null) }

    LaunchedEffect(selectedDayKey, recentDays.size, vmWorkouts.size) {
        val keys = NutritionStore.trailingDayKeys(selectedDayKey, EnergyBalanceEngine.windowDays)
        val firstKey = keys.firstOrNull() ?: return@LaunchedEffect
        val lastKey = keys.lastOrNull() ?: return@LaunchedEffect
        val metrics = runCatching {
            viewModel.repo.dailyMetrics(viewModel.deviceId, firstKey, lastKey)
        }.getOrDefault(emptyList())
        loadedMetrics = metrics.associateBy { it.day }

        val nowSec = System.currentTimeMillis() / 1000L
        val fromSec = nowSec - 15L * 86_400L
        val workouts = runCatching {
            viewModel.repo.workoutsUnion(viewModel.deviceId, fromSec, nowSec) +
                viewModel.repo.workouts("apple-health", fromSec, nowSec) +
                viewModel.repo.workouts("health-connect", fromSec, nowSec)
        }.getOrDefault(emptyList())
        loadedWorkouts = workouts
    }

    val profile = remember(context) { ProfileStore.from(context) }
    val bmrKcal = remember(profile.weightKg, profile.heightCm, profile.age, profile.sex) {
        EnergyBalanceEngine.estimatedBmrKcal(
            weightKg = profile.weightKg,
            heightCm = profile.heightCm,
            age = profile.age,
            sex = profile.sex,
        )
    }

    val activeWorkouts = if (loadedWorkouts.isNotEmpty()) loadedWorkouts else vmWorkouts
    val workoutBurnByDay = remember(activeWorkouts) {
        val acc = mutableMapOf<String, Double>()
        for (w in activeWorkouts) {
            val kcal = w.energyKcal ?: continue
            if (kcal <= 0.0) continue
            val dayKey = NutritionStore.dayKeyForUnixSeconds(w.startTs)
            acc[dayKey] = (acc[dayKey] ?: 0.0) + kcal
        }
        acc.mapValues { it.value.roundToInt() }
    }

    val burnedByDay = remember(preloadedBurnedByDay, recentDays, loadedMetrics) {
        val map = preloadedBurnedByDay.toMutableMap()
        for (row in recentDays) {
            val k = row.activeKcalEst
            if (k != null && k > 0.0 && !map.containsKey(row.day)) {
                map[row.day] = k.roundToInt()
            }
        }
        for ((day, row) in loadedMetrics) {
            val k = row.activeKcalEst
            if (k != null && k > 0.0) {
                map[day] = k.roundToInt()
            }
        }
        map
    }

    val dayInputs = remember(seq, selectedDayKey, goals, burnedByDay, workoutBurnByDay, bmrKcal) {
        val keys = NutritionStore.trailingDayKeys(selectedDayKey, EnergyBalanceEngine.windowDays)
        keys.map { key ->
            val (rawKcal, proteinG) = NutritionStore.dayTotals(context, key)
            EnergyBalanceEngine.DayInput(
                dayKey = key,
                rawEatenKcal = rawKcal,
                proteinGrams = proteinG,
                burnedKcal = burnedByDay[key] ?: 0,
                fallbackBmrKcal = bmrKcal,
                workoutBurnKcal = workoutBurnByDay[key] ?: 0,
                dailyAllowanceKcal = goals.dailyAllowanceKcal,
                proteinTargetGrams = goals.proteinTargetGrams,
                workoutBurnTargetKcal = goals.workoutBurnTargetKcal,
                safetyBufferPercent = goals.safetyBufferPercent,
                workoutEatBackPercent = goals.workoutEatBackPercent,
            )
        }
    }

    val todaySummary = remember(dayInputs) {
        EnergyBalanceEngine.evaluateDay(dayInputs.last())
    }
    val windowSummary = remember(dayInputs) {
        EnergyBalanceEngine.evaluateWindow(dayInputs)
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        EnergyBudgetCard(
            summary = todaySummary,
            onOpenNutrition = onOpenNutrition,
            onAddFood = { showAddFood = true },
            onEditGoals = { showGoals = true },
        )

        FatBurnCard(
            summary = todaySummary,
            window = windowSummary,
            selectedBarDayKey = selectedBarDayKey,
            onSelectBar = { key ->
                selectedBarDayKey = if (selectedBarDayKey == key) null else key
            },
        )
    }

    if (showAddFood) {
        AddFoodDialog(
            dayKey = selectedDayKey,
            editing = null,
            onDismiss = { showAddFood = false },
        )
    }

    if (showGoals) {
        NutritionGoalsDialog(
            initialGoals = goals,
            onDismiss = { showGoals = false },
            onSave = { next ->
                NutritionStore.writeGoals(context, next)
                showGoals = false
            },
        )
    }
}

/** Card 1: Circular calorie budget ring, 3-row metric stack, protein bar, and `+ Add food` pill. */
@Composable
fun EnergyBudgetCard(
    summary: EnergyBalanceEngine.DaySummary,
    onOpenNutrition: (() -> Unit)? = null,
    onAddFood: () -> Unit,
    onEditGoals: () -> Unit,
) {
    val trackColor = if (Palette.isLight) Color.Black.copy(alpha = 0.08f) else NutritionColors.trackDark
    val ringColor = if (summary.isOverBudget) NutritionColors.amber else NutritionColors.mint
    val animatedCalProgress by animateFloatAsState(
        targetValue = summary.calorieProgress.toFloat(),
        animationSpec = tween(durationMillis = 450),
    )
    val animatedProteinProgress by animateFloatAsState(
        targetValue = summary.proteinProgress.toFloat(),
        animationSpec = tween(durationMillis = 400),
    )

    val remainingText = formatGroupedInt(abs(summary.remainingKcal))
    val eatenText = formatGroupedInt(summary.effectiveEatenKcal)
    val eatenWord = stringResource(R.string.nutrition_eaten)
    val eatenSubtitle = if (summary.safetyBufferPercent > 0) {
        "$eatenWord · +${summary.safetyBufferPercent}%"
    } else {
        eatenWord
    }
    val workoutText = "${formatGroupedInt(summary.workoutBurnKcal)} / ${formatGroupedInt(summary.workoutBurnTargetKcal)}"
    val allowedText = formatGroupedInt(summary.allowedKcal)
    val proteinText = "${summary.proteinGrams} / ${summary.proteinTargetGrams} g"

    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Overline(stringResource(R.string.nutrition_energy_overline))
                Spacer(Modifier.weight(1f))
                if (onOpenNutrition != null) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClick = onOpenNutrition)
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            stringResource(R.string.nutrition_food_log),
                            style = NoopType.caption.copy(fontWeight = FontWeight.SemiBold),
                            color = Palette.textTertiary,
                        )
                        Icon(
                            Icons.Filled.ChevronRight,
                            contentDescription = null,
                            tint = Palette.textTertiary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                }
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(trackColor)
                        .clickable(onClick = onEditGoals),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.Tune,
                        contentDescription = stringResource(R.string.nutrition_edit_targets),
                        tint = Palette.textSecondary,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }

            // Ring + 3 right-hand metrics
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Box(
                    modifier = Modifier.size(118.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val stroke = 11.dp.toPx()
                        val inset = stroke / 2f
                        val arcSize = Size(size.width - stroke, size.height - stroke)
                        val topLeft = Offset(inset, inset)
                        drawArc(
                            color = trackColor,
                            startAngle = 0f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = stroke, cap = StrokeCap.Round),
                        )
                        if (animatedCalProgress > 0.001f) {
                            drawArc(
                                color = ringColor,
                                startAngle = -90f,
                                sweepAngle = 360f * animatedCalProgress,
                                useCenter = false,
                                topLeft = topLeft,
                                size = arcSize,
                                style = Stroke(width = stroke, cap = StrokeCap.Round),
                            )
                        }
                    }

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(horizontal = 12.dp),
                    ) {
                        Text(
                            text = remainingText,
                            style = NoopType.title2.copy(fontSize = 27.sp, fontWeight = FontWeight.Bold),
                            color = Palette.textPrimary,
                            maxLines = 1,
                        )
                        Text(
                            text = stringResource(
                                if (summary.isOverBudget) R.string.nutrition_kcal_over else R.string.nutrition_kcal_left,
                            ),
                            style = NoopType.caption,
                            color = if (summary.isOverBudget) NutritionColors.amber else Palette.textTertiary,
                            maxLines = 1,
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    EnergyMetricRow(
                        icon = Icons.Filled.Restaurant,
                        tint = NutritionColors.amber,
                        value = eatenText,
                        caption = eatenSubtitle,
                    )
                    EnergyMetricRow(
                        icon = Icons.Filled.LocalFireDepartment,
                        tint = NutritionColors.coral,
                        value = workoutText,
                        caption = stringResource(R.string.nutrition_workout_burn),
                    )
                    EnergyMetricRow(
                        icon = Icons.Filled.TrackChanges,
                        tint = NutritionColors.mint,
                        value = allowedText,
                        caption = stringResource(R.string.nutrition_allowed),
                        onClick = onEditGoals,
                    )
                }
            }

            // Protein bar
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Filled.SetMeal,
                        contentDescription = null,
                        tint = NutritionColors.proteinBlue,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.nutrition_protein),
                        style = NoopType.subhead.copy(fontWeight = FontWeight.SemiBold),
                        color = NutritionColors.proteinBlue,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = proteinText,
                        style = NoopType.subhead.copy(fontWeight = FontWeight.SemiBold),
                        color = Palette.textPrimary,
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(CircleShape)
                        .background(trackColor),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(animatedProteinProgress.coerceIn(0f, 1f))
                            .clip(CircleShape)
                            .background(NutritionColors.proteinBlue),
                    )
                }
            }

            // Full-width mint "+ Add food" pill CTA
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .clip(CircleShape)
                    .background(NutritionColors.mintPill)
                    .clickable(onClick = onAddFood),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Filled.Add,
                    contentDescription = null,
                    tint = NutritionColors.mintPillText,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.nutrition_add_food),
                    style = NoopType.body.copy(fontWeight = FontWeight.SemiBold),
                    color = NutritionColors.mintPillText,
                )
            }
        }
    }
}

@Composable
private fun EnergyMetricRow(
    icon: ImageVector,
    tint: Color,
    value: String,
    caption: String,
    onClick: (() -> Unit)? = null,
) {
    val rowMod = if (onClick != null) {
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
    } else {
        Modifier.fillMaxWidth()
    }
    Row(
        modifier = rowMod,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(tint.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(14.dp),
            )
        }
        Column {
            Text(
                text = value,
                style = NoopType.body.copy(fontWeight = FontWeight.SemiBold),
                color = Palette.textPrimary,
                maxLines = 1,
            )
            Text(
                text = caption,
                style = NoopType.caption,
                color = Palette.textTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Card 2: `FAT` burn equation (`burned - eaten = deficit`), hero grams readout, and 7-day strip. */
@Composable
fun FatBurnCard(
    summary: EnergyBalanceEngine.DaySummary,
    window: EnergyBalanceEngine.WindowSummary,
    selectedBarDayKey: String?,
    onSelectBar: (String) -> Unit,
) {
    val wellColor = if (Palette.isLight) Color.Black.copy(alpha = 0.05f) else NutritionColors.wellDark
    val isSurplusToday = summary.hasFoodLogged && summary.deficitKcal < 0
    val isSevenDaySurplus = window.loggedDays > 0 && window.estimatedFatChangeKg > 0.005

    val conversionBadge = "1 kg = ${formatGroupedInt(EnergyBalanceEngine.kcalPerKgFat.roundToInt())} kcal"
    val burnedText = formatGroupedInt(summary.burnedKcal)
    val eatenText = formatGroupedInt(summary.effectiveEatenKcal)
    val deficitText = formatGroupedInt(abs(summary.deficitKcal))
    val fatGramsText = "${formatGroupedInt(abs(summary.fatBurnedGrams).roundToInt())} g"
    val sevenDayDelta = formatSignedKg(window.estimatedFatChangeKg)
    val selectedBar = window.bars.firstOrNull { it.dayKey == selectedBarDayKey }

    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            // Header row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Overline(stringResource(R.string.nutrition_fat_overline))
                Spacer(Modifier.weight(1f))
                Text(
                    text = conversionBadge,
                    style = NoopType.caption.copy(fontWeight = FontWeight.Medium),
                    color = Palette.textTertiary,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(wellColor)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }

            // 3-box equation row: burned − eaten = deficit
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                EquationBox(
                    modifier = Modifier.weight(1f),
                    icon = Icons.Filled.LocalFireDepartment,
                    iconTint = NutritionColors.coral,
                    value = burnedText,
                    label = stringResource(R.string.nutrition_burned),
                    background = wellColor,
                    labelColor = Palette.textTertiary,
                )
                Text("−", style = NoopType.subhead, color = Palette.textTertiary)
                EquationBox(
                    modifier = Modifier.weight(1f),
                    icon = Icons.Filled.Restaurant,
                    iconTint = NutritionColors.amber,
                    value = eatenText,
                    label = stringResource(R.string.nutrition_eaten),
                    background = wellColor,
                    labelColor = Palette.textTertiary,
                )
                Text("=", style = NoopType.subhead, color = Palette.textTertiary)
                EquationBox(
                    modifier = Modifier.weight(1f),
                    icon = if (isSurplusToday) Icons.Filled.ArrowUpward else Icons.Filled.ArrowDownward,
                    iconTint = when {
                        !summary.hasFoodLogged -> Palette.textTertiary
                        isSurplusToday -> NutritionColors.amber
                        else -> NutritionColors.mint
                    },
                    value = deficitText,
                    label = stringResource(
                        if (isSurplusToday) R.string.nutrition_surplus else R.string.nutrition_deficit,
                    ),
                    background = when {
                        !summary.hasFoodLogged -> wellColor
                        isSurplusToday -> NutritionColors.amber.copy(alpha = 0.14f)
                        else -> NutritionColors.mint.copy(alpha = 0.14f)
                    },
                    labelColor = when {
                        !summary.hasFoodLogged -> Palette.textTertiary
                        isSurplusToday -> NutritionColors.amber
                        else -> NutritionColors.mint
                    },
                )
            }

            // Hero fat-burned today line
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val heroTint = when {
                    !summary.hasFoodLogged -> Palette.textTertiary
                    isSurplusToday -> NutritionColors.amber
                    else -> NutritionColors.mint
                }
                Icon(
                    Icons.Filled.WaterDrop,
                    contentDescription = null,
                    tint = heroTint,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = fatGramsText,
                    style = NoopType.title1.copy(fontSize = 30.sp, fontWeight = FontWeight.Bold),
                    color = if (summary.hasFoodLogged) heroTint else Palette.textPrimary,
                )
                Text(
                    text = stringResource(
                        when {
                            !summary.hasFoodLogged -> R.string.nutrition_log_to_estimate_fat
                            isSurplusToday -> R.string.nutrition_fat_surplus_today
                            else -> R.string.nutrition_fat_burned_today
                        },
                    ),
                    style = NoopType.subhead,
                    color = if (summary.hasFoodLogged) Palette.textSecondary else Palette.textTertiary,
                )
            }

            // 7-day bar strip
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.nutrition_seven_days),
                        style = NoopType.caption,
                        color = Palette.textTertiary,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = sevenDayDelta,
                        style = NoopType.subhead.copy(fontWeight = FontWeight.SemiBold),
                        color = when {
                            window.loggedDays == 0 -> Palette.textTertiary
                            isSevenDaySurplus -> NutritionColors.amber
                            else -> NutritionColors.mint
                        },
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    window.bars.forEachIndexed { idx, bar ->
                        val isLast = idx == window.bars.lastIndex
                        val isSelected = selectedBarDayKey == bar.dayKey
                        val initial = NutritionStore.weekdayInitial(bar.dayKey)
                        val barShape = RoundedCornerShape(14.dp)

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onSelectBar(bar.dayKey) },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(54.dp)
                                    .clip(barShape)
                                    .background(wellColor)
                                    .border(
                                        width = if (isSelected) 1.5.dp else 0.dp,
                                        color = if (isSelected) Color.White.copy(alpha = 0.6f) else Color.Transparent,
                                        shape = barShape,
                                    ),
                                contentAlignment = Alignment.BottomCenter,
                            ) {
                                if (bar.fillFraction > 0.0) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .fillMaxHeight(bar.fillFraction.toFloat().coerceIn(0.22f, 1f))
                                            .clip(barShape)
                                            .background(
                                                if (bar.isSurplus) NutritionColors.amber else NutritionColors.mint,
                                            ),
                                    )
                                }
                            }
                            Text(
                                text = initial,
                                style = NoopType.caption.copy(
                                    fontWeight = if (isLast || isSelected) FontWeight.Bold else FontWeight.Medium,
                                ),
                                color = if (isLast || isSelected) Palette.textPrimary else Palette.textTertiary,
                            )
                        }
                    }
                }

                if (selectedBar != null) {
                    val label = NutritionStore.shortDayLabel(selectedBar.dayKey)
                    val detailText = if (!selectedBar.summary.hasFoodLogged) {
                        "$label · ${stringResource(R.string.nutrition_no_food_logged)}"
                    } else {
                        val grams = formatGroupedInt(abs(selectedBar.summary.fatBurnedGrams).roundToInt())
                        val kind = stringResource(
                            if (selectedBar.isSurplus) R.string.nutrition_surplus else R.string.nutrition_deficit,
                        )
                        "$label · ${formatGroupedInt(selectedBar.summary.burnedKcal)} − ${formatGroupedInt(selectedBar.summary.effectiveEatenKcal)} = ${formatGroupedInt(abs(selectedBar.summary.deficitKcal))} $kind ($grams g)"
                    }
                    Text(
                        text = detailText,
                        style = NoopType.caption,
                        color = when {
                            !selectedBar.summary.hasFoodLogged -> Palette.textTertiary
                            selectedBar.isSurplus -> NutritionColors.amber
                            else -> NutritionColors.mint
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun EquationBox(
    modifier: Modifier,
    icon: ImageVector,
    iconTint: Color,
    value: String,
    label: String,
    background: Color,
    labelColor: Color,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(background)
            .padding(vertical = 10.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(13.dp),
        )
        Text(
            text = value,
            style = NoopType.body.copy(fontWeight = FontWeight.Bold),
            color = Palette.textPrimary,
            maxLines = 1,
        )
        Text(
            text = label,
            style = NoopType.caption,
            color = labelColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Dedicated Nutrition screen with day switcher, Energy + Fat Burn cards, and full editable food log. */
@Composable
fun NutritionScreen(viewModel: AppViewModel) {
    val context = LocalContext.current
    val seq by NutritionStore.mutationSeq.collectAsStateWithLifecycle()
    val todayKey = remember { LocalDate.now().toString() }
    var selectedDayKey by remember { mutableStateOf(todayKey) }
    var editingEntry by remember { mutableStateOf<FoodEntry?>(null) }
    var showGoals by remember { mutableStateOf(false) }

    val entries = remember(seq, selectedDayKey) { NutritionStore.entries(context, selectedDayKey) }
    val goals = remember(seq) { NutritionStore.readGoals(context) }
    val showDayCycleBackground = remember { NoopPrefs.showDayCycleBackground(context) }
    val skyBehindCards = remember { NoopPrefs.skyBehindCards(context) }

    ScreenScaffold(
        title = stringResource(R.string.nav_nutrition),
        subtitle = stringResource(R.string.nutrition_screen_subtitle),
        topBackground = if (showDayCycleBackground) {
            { LiquidScreenSky(fillHeight = skyBehindCards) }
        } else null,
        fullBleedBackground = skyBehindCards,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            // Day selector strip
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = {
                    val cur = runCatching { LocalDate.parse(selectedDayKey) }.getOrElse { LocalDate.now() }
                    selectedDayKey = cur.minusDays(1).toString()
                }) {
                    Icon(Icons.Filled.ChevronLeft, contentDescription = null, tint = Palette.textSecondary)
                }
                Text(
                    text = NutritionStore.shortDayLabel(selectedDayKey),
                    style = NoopType.subhead.copy(fontWeight = FontWeight.SemiBold),
                    color = Palette.textPrimary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    enabled = selectedDayKey < todayKey,
                    onClick = {
                        val cur = runCatching { LocalDate.parse(selectedDayKey) }.getOrElse { LocalDate.now() }
                        val next = cur.plusDays(1)
                        val todayDate = LocalDate.now()
                        selectedDayKey = if (next.isAfter(todayDate)) todayDate.toString() else next.toString()
                    },
                ) {
                    Icon(
                        Icons.Filled.ChevronRight,
                        contentDescription = null,
                        tint = if (selectedDayKey < todayKey) Palette.textSecondary else Palette.textTertiary.copy(alpha = 0.35f),
                    )
                }
            }

            NutritionTodaySection(
                viewModel = viewModel,
                selectedDayKey = selectedDayKey,
                onOpenNutrition = null,
            )

            // Today's food log card
            NoopCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Overline(stringResource(R.string.nutrition_food_log))
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { showGoals = true }) {
                            Text(
                                text = stringResource(R.string.nutrition_targets_button),
                                style = NoopType.caption.copy(fontWeight = FontWeight.SemiBold),
                                color = Palette.accent,
                            )
                        }
                    }

                    if (entries.isEmpty()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.nutrition_empty_title),
                                style = NoopType.subhead,
                                color = Palette.textSecondary,
                                textAlign = TextAlign.Center,
                            )
                            Text(
                                text = stringResource(R.string.nutrition_empty_body),
                                style = NoopType.footnote,
                                color = Palette.textTertiary,
                                textAlign = TextAlign.Center,
                            )
                        }
                    } else {
                        entries.forEachIndexed { idx, entry ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { editingEntry = entry }
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = entry.name,
                                        style = NoopType.body.copy(fontWeight = FontWeight.Medium),
                                        color = Palette.textPrimary,
                                    )
                                    val meta = "${formatGroupedInt(entry.kcal)} kcal · ${entry.proteinGrams} g"
                                    Text(
                                        text = meta,
                                        style = NoopType.caption,
                                        color = Palette.textTertiary,
                                    )
                                }
                                IconButton(onClick = { NutritionStore.deleteEntry(context, selectedDayKey, entry.id) }) {
                                    Icon(
                                        Icons.Filled.DeleteOutline,
                                        contentDescription = stringResource(R.string.nutrition_delete_meal),
                                        tint = Palette.textTertiary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                            if (idx < entries.lastIndex) {
                                HorizontalDivider(color = Palette.textTertiary.copy(alpha = 0.15f))
                            }
                        }
                    }
                }
            }

            Text(
                text = stringResource(R.string.nutrition_disclaimer),
                style = NoopType.footnote,
                color = Palette.textTertiary,
            )
        }
    }

    val editTarget = editingEntry
    if (editTarget != null) {
        AddFoodDialog(
            dayKey = selectedDayKey,
            editing = editTarget,
            onDismiss = { editingEntry = null },
        )
    }

    if (showGoals) {
        NutritionGoalsDialog(
            initialGoals = goals,
            onDismiss = { showGoals = false },
            onSave = { next ->
                NutritionStore.writeGoals(context, next)
                showGoals = false
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddFoodDialog(
    dayKey: String,
    editing: FoodEntry?,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var name by remember(editing) { mutableStateOf(editing?.name ?: "") }
    var kcalText by remember(editing) { mutableStateOf(editing?.kcal?.toString() ?: "") }
    var proteinText by remember(editing) { mutableStateOf(editing?.proteinGrams?.toString() ?: "") }
    val recent = remember { NutritionStore.recentFoods(context) }

    val parsedKcal = kcalText.trim().toIntOrNull()?.takeIf { it > 0 }
    val parsedProtein = (proteinText.trim().toIntOrNull() ?: 0).coerceAtLeast(0)

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = NutritionColors.mint,
        unfocusedBorderColor = Palette.textTertiary.copy(alpha = 0.35f),
        focusedTextColor = Palette.textPrimary,
        unfocusedTextColor = Palette.textPrimary,
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.surfaceRaised,
        titleContentColor = Palette.textPrimary,
        textContentColor = Palette.textPrimary,
        title = {
            Text(
                stringResource(if (editing == null) R.string.nutrition_add_food else R.string.nutrition_edit_meal),
                style = NoopType.title2,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.nutrition_meal_name_hint)) },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedTextField(
                        value = kcalText,
                        onValueChange = { kcalText = it.filter(Char::isDigit).take(5) },
                        label = { Text(stringResource(R.string.nutrition_calories_label)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = fieldColors,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = proteinText,
                        onValueChange = { proteinText = it.filter(Char::isDigit).take(3) },
                        label = { Text(stringResource(R.string.nutrition_protein_label)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = fieldColors,
                        modifier = Modifier.weight(1f),
                    )
                }

                if (editing == null && recent.isNotEmpty()) {
                    Overline(stringResource(R.string.nutrition_recent_foods))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        recent.forEach { item ->
                            QuickFoodChip(
                                title = item.name,
                                subtitle = "${item.kcal} kcal · ${item.proteinGrams} g",
                                onClick = {
                                    NutritionStore.addEntry(context, dayKey, item.name, item.kcal, item.proteinGrams)
                                    onDismiss()
                                },
                            )
                        }
                    }
                }

                if (editing == null) {
                    Overline(stringResource(R.string.nutrition_quick_staples))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        NutritionStore.defaultStaples.forEach { staple ->
                            val stapleTitle = stringResource(staple.nameRes)
                            QuickFoodChip(
                                title = stapleTitle,
                                subtitle = "${staple.kcal} kcal · ${staple.proteinGrams} g",
                                onClick = {
                                    NutritionStore.addEntry(context, dayKey, stapleTitle, staple.kcal, staple.proteinGrams)
                                    onDismiss()
                                },
                            )
                        }
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.nutrition_cancel), color = Palette.textSecondary)
            }
        },
        confirmButton = {
            TextButton(
                enabled = parsedKcal != null,
                onClick = {
                    val kcal = parsedKcal ?: return@TextButton
                    if (editing != null) {
                        NutritionStore.updateEntry(
                            context,
                            dayKey,
                            editing.copy(name = name, kcal = kcal, proteinGrams = parsedProtein),
                        )
                    } else {
                        NutritionStore.addEntry(context, dayKey, name, kcal, parsedProtein)
                    }
                    onDismiss()
                },
            ) {
                Text(
                    stringResource(if (editing == null) R.string.nutrition_save_food else R.string.nutrition_update_meal),
                    color = if (parsedKcal != null) NutritionColors.mint else Palette.textTertiary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        },
    )
}

@Composable
private fun QuickFoodChip(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(NutritionColors.wellDark)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Text(
            text = title,
            style = NoopType.caption.copy(fontWeight = FontWeight.SemiBold),
            color = Palette.textPrimary,
            maxLines = 1,
        )
        Text(
            text = subtitle,
            style = NoopType.caption,
            color = NutritionColors.mint,
            maxLines = 1,
        )
    }
}

@Composable
private fun NutritionGoalsDialog(
    initialGoals: NutritionGoals,
    onDismiss: () -> Unit,
    onSave: (NutritionGoals) -> Unit,
) {
    var allowanceText by remember(initialGoals) { mutableStateOf(initialGoals.dailyAllowanceKcal.toString()) }
    var proteinText by remember(initialGoals) { mutableStateOf(initialGoals.proteinTargetGrams.toString()) }
    var workoutGoalText by remember(initialGoals) { mutableStateOf(initialGoals.workoutBurnTargetKcal.toString()) }
    var useBuffer by remember(initialGoals) { mutableStateOf(initialGoals.safetyBufferPercent > 0) }
    var eatBackPercent by remember(initialGoals) { mutableIntStateOf(initialGoals.workoutEatBackPercent) }
    var showOnToday by remember(initialGoals) { mutableStateOf(initialGoals.showOnToday) }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = NutritionColors.mint,
        unfocusedBorderColor = Palette.textTertiary.copy(alpha = 0.35f),
        focusedTextColor = Palette.textPrimary,
        unfocusedTextColor = Palette.textPrimary,
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.surfaceRaised,
        titleContentColor = Palette.textPrimary,
        textContentColor = Palette.textPrimary,
        title = {
            Text(stringResource(R.string.nutrition_targets_title), style = NoopType.title2)
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = allowanceText,
                    onValueChange = { allowanceText = it.filter(Char::isDigit).take(4) },
                    label = { Text(stringResource(R.string.nutrition_daily_calorie_target)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = proteinText,
                    onValueChange = { proteinText = it.filter(Char::isDigit).take(3) },
                    label = { Text(stringResource(R.string.nutrition_daily_protein_target)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = workoutGoalText,
                    onValueChange = { workoutGoalText = it.filter(Char::isDigit).take(4) },
                    label = { Text(stringResource(R.string.nutrition_workout_burn_goal)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    colors = fieldColors,
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.nutrition_apply_buffer),
                        style = NoopType.subhead,
                        color = Palette.textPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(checked = useBuffer, onCheckedChange = { useBuffer = it })
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.nutrition_workout_eat_back),
                        style = NoopType.subhead,
                        color = Palette.textPrimary,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(0, 50, 100).forEach { pct ->
                            val selected = eatBackPercent == pct
                            val label = "$pct%"
                            Text(
                                text = label,
                                style = NoopType.caption.copy(fontWeight = FontWeight.SemiBold),
                                color = if (selected) NutritionColors.mintPillText else Palette.textSecondary,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(if (selected) NutritionColors.mintPill else NutritionColors.wellDark)
                                    .clickable { eatBackPercent = pct }
                                    .padding(horizontal = 14.dp, vertical = 7.dp),
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.nutrition_show_on_today),
                        style = NoopType.subhead,
                        color = Palette.textPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(checked = showOnToday, onCheckedChange = { showOnToday = it })
                }

                Text(
                    text = stringResource(R.string.nutrition_buffer_helper),
                    style = NoopType.caption,
                    color = Palette.textTertiary,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.nutrition_cancel), color = Palette.textSecondary)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val nextAllowance = allowanceText.toIntOrNull() ?: initialGoals.dailyAllowanceKcal
                val nextProtein = proteinText.toIntOrNull() ?: initialGoals.proteinTargetGrams
                val nextWorkoutGoal = workoutGoalText.toIntOrNull() ?: initialGoals.workoutBurnTargetKcal
                onSave(
                    NutritionGoals(
                        dailyAllowanceKcal = nextAllowance,
                        proteinTargetGrams = nextProtein,
                        workoutBurnTargetKcal = nextWorkoutGoal,
                        safetyBufferPercent = if (useBuffer) EnergyBalanceEngine.defaultSafetyBufferPercent else 0,
                        workoutEatBackPercent = eatBackPercent,
                        showOnToday = showOnToday,
                    ),
                )
            }) {
                Text(
                    stringResource(R.string.nutrition_save),
                    color = NutritionColors.mint,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        },
    )
}
