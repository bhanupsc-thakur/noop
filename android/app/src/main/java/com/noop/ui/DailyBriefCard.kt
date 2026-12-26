package com.noop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.noop.R
import com.noop.analytics.DailyBriefEngine
import com.noop.analytics.DataCompletenessAdvisor
import com.noop.analytics.EffortTargetEngine
import com.noop.analytics.SleepPlannerEngine
import java.util.Calendar

/**
 * Offline zero-API-key Daily Briefing card rendered at the top of [CoachScreen] (both before and
 * after connecting a provider), plus compact Sleep Plan & Effort Target cards reused on Sleep &
 * Workouts. Purely deterministic from [DailyBriefEngine.Brief]; zero network, zero telemetry.
 */
@Composable
fun DailyBriefCard(
    brief: DailyBriefEngine.Brief,
    canAskCoach: Boolean = false,
    onAskCoach: ((String) -> Unit)? = null,
) {
    if (!brief.hasData) return
    val context = LocalContext.current
    val effortScale = UnitPrefs.effortScale(context)
    val et = brief.effortTarget
    val sp = brief.sleepPlan
    val comp = brief.completeness
    val lowText = UnitFormatter.effortDisplay(et.targetLow, effortScale)
    val highText = UnitFormatter.effortDisplay(et.targetHigh, effortScale)
    val remHighText = UnitFormatter.effortDisplay(et.remainingHigh, effortScale)

    val rangeText = "$lowText–$highText"
    val pctText = "${comp.completenessPercent}%"

    NoopCard(padding = 16.dp, tint = Palette.chargeColor) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Overline(uiString(R.string.brief_title))
                    Text(
                        uiString(R.string.brief_offline_badge),
                        style = NoopType.footnote,
                        color = Palette.textTertiary,
                    )
                }
                StatePill(
                    title = briefZoneLabel(et.zone),
                    tone = briefZoneTone(et.zone),
                    showsDot = true,
                )
            }

            // Effort target band + status + active guardrails.
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        uiString(R.string.brief_effort_target),
                        style = NoopType.subhead,
                        color = Palette.textSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        rangeText,
                        style = NoopType.bodyNumber,
                        color = Palette.textPrimary,
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        briefStatusLabel(et.status),
                        style = NoopType.footnote,
                        color = briefStatusColor(et.status),
                    )
                    if (et.remainingHigh > 0.0) {
                        Text("·", style = NoopType.footnote, color = Palette.textTertiary)
                        Text(
                            uiString(R.string.brief_remaining),
                            style = NoopType.footnote,
                            color = Palette.textTertiary,
                        )
                        Text(
                            remHighText,
                            style = NoopType.captionNumber,
                            color = Palette.textSecondary,
                        )
                    }
                }
                if (et.limitingFactors.isNotEmpty()) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        et.limitingFactors.forEach { factor ->
                            val chipShape = RoundedCornerShape(50)
                            Text(
                                briefLimiterLabel(factor),
                                style = NoopType.footnote,
                                color = Palette.statusWarning,
                                modifier = Modifier
                                    .clip(chipShape)
                                    .background(Palette.surfaceInset)
                                    .border(1.dp, Palette.hairline, chipShape)
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = Palette.hairline)

            // Tonight's sleep plan schedule.
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        uiString(R.string.brief_sleep_plan),
                        style = NoopType.subhead,
                        color = Palette.textSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        briefDurationLabel(sp.targetAsleepMinutes),
                        style = NoopType.bodyNumber,
                        color = Palette.restColor,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    BriefMetricCell(
                        title = uiString(R.string.brief_bedtime),
                        value = briefClockLabel(context, sp.recommendedBedtimeMinuteOfDay),
                        modifier = Modifier.weight(1f),
                    )
                    BriefMetricCell(
                        title = uiString(R.string.brief_wind_down),
                        value = briefClockLabel(context, sp.windDownStartMinuteOfDay),
                        modifier = Modifier.weight(1f),
                    )
                    BriefMetricCell(
                        title = uiString(R.string.brief_time_in_bed),
                        value = briefDurationLabel(sp.targetTimeInBedMinutes),
                        modifier = Modifier.weight(1f),
                    )
                    BriefMetricCell(
                        title = uiString(R.string.brief_wake),
                        value = briefClockLabel(context, sp.targetWakeMinuteOfDay),
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            // Hardware-aware data completeness (WHOOP 5.0/MG caveats).
            if (comp.tier != DataCompletenessAdvisor.Tier.COMPLETE && comp.findings.isNotEmpty()) {
                HorizontalDivider(color = Palette.hairline)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            uiString(R.string.brief_data_completeness),
                            style = NoopType.footnote,
                            color = Palette.textSecondary,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            pctText,
                            style = NoopType.captionNumber,
                            color = Palette.textPrimary,
                        )
                    }
                    val barColor = if (comp.tier == DataCompletenessAdvisor.Tier.NEEDS_ATTENTION) {
                        Palette.statusWarning
                    } else {
                        Palette.accent
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(Palette.surfaceInset),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth((comp.completenessPercent / 100f).coerceIn(0f, 1f))
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(barColor),
                        )
                    }
                    comp.findings.firstOrNull()?.let { top ->
                        Text(
                            briefFindingMessage(top),
                            style = NoopType.footnote,
                            color = Palette.textTertiary,
                        )
                    }
                }
            }

            if (canAskCoach && onAskCoach != null) {
                val bedtime = briefClockLabel(context, sp.recommendedBedtimeMinuteOfDay)
                val prompt = "Give me a specific workout and recovery plan around today's " +
                    "$lowText–$highText Effort target and $bedtime bedtime."
                CoachPrimaryButton(
                    label = uiString(R.string.brief_ask_coach),
                    enabled = true,
                    onClick = { onAskCoach(prompt) },
                )
            }
        }
    }
}

/** Compact Tonight's Sleep Plan card surfaced on [SleepScreen]. */
@Composable
fun SleepPlanCompactCard(plan: SleepPlannerEngine.Plan) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(Metrics.gap)) {
        SectionHeader(
            title = uiString(R.string.sleep_tonights_plan),
            overline = uiString(R.string.brief_sleep_plan),
        )
        NoopCard(padding = 16.dp, tint = Palette.restColor) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                BriefMetricCell(
                    title = uiString(R.string.brief_bedtime),
                    value = briefClockLabel(context, plan.recommendedBedtimeMinuteOfDay),
                    valueColor = Palette.restColor,
                    modifier = Modifier.weight(1f),
                )
                BriefMetricCell(
                    title = uiString(R.string.brief_wind_down),
                    value = briefClockLabel(context, plan.windDownStartMinuteOfDay),
                    modifier = Modifier.weight(1f),
                )
                BriefMetricCell(
                    title = uiString(R.string.brief_target_sleep),
                    value = briefDurationLabel(plan.targetAsleepMinutes),
                    modifier = Modifier.weight(1f),
                )
                BriefMetricCell(
                    title = uiString(R.string.brief_time_in_bed),
                    value = briefDurationLabel(plan.targetTimeInBedMinutes),
                    valueColor = Palette.textSecondary,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** Compact Daily Effort Target banner surfaced on [WorkoutsScreen]. */
@Composable
fun EffortTargetBannerCard(
    target: EffortTargetEngine.Target,
    effortScale: EffortScale,
) {
    val lowText = UnitFormatter.effortDisplay(target.targetLow, effortScale)
    val highText = UnitFormatter.effortDisplay(target.targetHigh, effortScale)
    val rangeText = "$lowText–$highText"
    val remHighText = UnitFormatter.effortDisplay(target.remainingHigh, effortScale)
    NoopCard(padding = 14.dp, tint = Palette.effortColor) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Overline(uiString(R.string.workouts_daily_effort_target))
                    Text(
                        rangeText,
                        style = NoopType.title2,
                        color = Palette.textPrimary,
                    )
                }
                StatePill(
                    title = briefZoneLabel(target.zone),
                    tone = briefZoneTone(target.zone),
                    showsDot = true,
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    briefStatusLabel(target.status),
                    style = NoopType.footnote,
                    color = briefStatusColor(target.status),
                )
                if (target.remainingHigh > 0.0) {
                    Text("·", style = NoopType.footnote, color = Palette.textTertiary)
                    Text(
                        uiString(R.string.brief_remaining),
                        style = NoopType.footnote,
                        color = Palette.textTertiary,
                    )
                    Text(
                        remHighText,
                        style = NoopType.captionNumber,
                        color = Palette.textSecondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun BriefMetricCell(
    title: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = Palette.textPrimary,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            title,
            style = NoopType.footnote,
            color = Palette.textTertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            value,
            style = NoopType.captionNumber,
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun briefClockLabel(context: android.content.Context, minuteOfDay: Int): String {
    val m = SleepPlannerEngine.wrapMinuteOfDay(minuteOfDay)
    val cal = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, m / 60)
        set(Calendar.MINUTE, m % 60)
        set(Calendar.SECOND, 0)
    }
    return android.text.format.DateFormat.getTimeFormat(context).format(cal.time)
}

private fun briefDurationLabel(minutes: Int): String {
    val clamped = maxOf(0, minutes)
    val h = clamped / 60
    val m = clamped % 60
    return if (m == 0) "${h}h" else "${h}h ${m}m"
}

@Composable
private fun briefZoneLabel(zone: EffortTargetEngine.Zone): String = when (zone) {
    EffortTargetEngine.Zone.CALIBRATING -> uiString(R.string.brief_zone_calibrating)
    EffortTargetEngine.Zone.RESTORATIVE -> uiString(R.string.brief_zone_restorative)
    EffortTargetEngine.Zone.MAINTAIN -> uiString(R.string.brief_zone_maintain)
    EffortTargetEngine.Zone.OPTIMAL_BUILD -> uiString(R.string.brief_zone_optimal_build)
    EffortTargetEngine.Zone.PEAK_PUSH -> uiString(R.string.brief_zone_peak_push)
}

private fun briefZoneTone(zone: EffortTargetEngine.Zone): StrandTone = when (zone) {
    EffortTargetEngine.Zone.CALIBRATING -> StrandTone.Neutral
    EffortTargetEngine.Zone.RESTORATIVE -> StrandTone.Warning
    EffortTargetEngine.Zone.MAINTAIN -> StrandTone.Accent
    EffortTargetEngine.Zone.OPTIMAL_BUILD -> StrandTone.Positive
    EffortTargetEngine.Zone.PEAK_PUSH -> StrandTone.Positive
}

@Composable
private fun briefStatusLabel(status: EffortTargetEngine.Status): String = when (status) {
    EffortTargetEngine.Status.UNDER_TARGET -> uiString(R.string.brief_status_under)
    EffortTargetEngine.Status.IN_ZONE -> uiString(R.string.brief_status_in_zone)
    EffortTargetEngine.Status.OVER_TARGET -> uiString(R.string.brief_status_over)
}

private fun briefStatusColor(status: EffortTargetEngine.Status): Color = when (status) {
    EffortTargetEngine.Status.UNDER_TARGET -> Palette.textSecondary
    EffortTargetEngine.Status.IN_ZONE -> Palette.statusPositive
    EffortTargetEngine.Status.OVER_TARGET -> Palette.statusWarning
}

@Composable
private fun briefLimiterLabel(factor: EffortTargetEngine.LimitingFactor): String = when (factor) {
    EffortTargetEngine.LimitingFactor.ILLNESS_HEADS_UP -> uiString(R.string.brief_limiter_illness)
    EffortTargetEngine.LimitingFactor.LOW_CHARGE -> uiString(R.string.brief_limiter_low_charge)
    EffortTargetEngine.LimitingFactor.ACWR_SPIKE -> uiString(R.string.brief_limiter_acwr)
    EffortTargetEngine.LimitingFactor.MONOTONY_HIGH -> uiString(R.string.brief_limiter_monotony)
    EffortTargetEngine.LimitingFactor.HIGH_FATIGUE -> uiString(R.string.brief_limiter_fatigue)
    EffortTargetEngine.LimitingFactor.SLEEP_DEBT_HIGH -> uiString(R.string.brief_limiter_sleep_debt)
}

@Composable
private fun briefFindingMessage(finding: DataCompletenessAdvisor.Finding): String {
    val cur = finding.currentCount ?: 0
    val target = finding.targetCount ?: 4
    return when (finding.kind) {
        DataCompletenessAdvisor.FindingKind.WHOOP5_CALIBRATION_BUFFER ->
            uiString(R.string.brief_finding_whoop5_cal, cur, target)
        DataCompletenessAdvisor.FindingKind.BASELINE_BUILDING ->
            uiString(R.string.brief_finding_baseline_building, cur, target)
        DataCompletenessAdvisor.FindingKind.HR_ONLY_SLEEP_NO_HRV_RHR ->
            uiString(R.string.brief_finding_hr_only_sleep)
        DataCompletenessAdvisor.FindingKind.SPARSE_MOTION_SLEEP_STAGING ->
            uiString(R.string.brief_finding_sparse_motion)
        DataCompletenessAdvisor.FindingKind.RR_OVERCOUNT_HRV_UNVERIFIED ->
            uiString(R.string.brief_finding_rr_overcount)
        DataCompletenessAdvisor.FindingKind.SPARSE_LIVE_HR_EFFORT ->
            uiString(R.string.brief_finding_sparse_effort)
        DataCompletenessAdvisor.FindingKind.SPO2_IMPORT_ONLY ->
            uiString(R.string.brief_finding_spo2_import)
    }
}
