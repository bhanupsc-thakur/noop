package com.noop.ui

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import com.noop.R
import com.noop.analytics.TrainingLoadEngine
import com.noop.data.DailyMetric
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Training Load card (CTL / ATL / TSB) — the first UI surface for [TrainingLoadEngine], twin of the
 * Apple `TrainingLoadCard`. Overlays chronic load (CTL, 42-day fitness proxy) and acute load (ATL,
 * 7-day fatigue proxy) on ONE shared y-scale, so the vertical gap between the lines reads as the TSB /
 * "form" (CTL − ATL), surfaced as the headline number + a footer stat.
 *
 * Descriptive only: CTL/ATL/TSB never feed the Charge/Readiness score, and the load is NOOP's daily
 * Effort/strain — not TRIMP. Long-horizon by nature, so it models the full history (not the range
 * window) and shows an honest "needs N more days" state until 14+ contiguous days exist.
 */
@Composable
fun TrainingLoadCard(days: List<DailyMetric>, modifier: Modifier = Modifier) {
    // Model straight from the training-load engine — NOT the paired evaluateWithTrainingLoad, which
    // would also run the full Readiness synthesis this card never uses. DailyMetric.strain is the load.
    val loads = days.map { TrainingLoadEngine.DailyLoad(it.day, it.strain) }
    val result = TrainingLoadEngine.evaluate(loads)
    val latest = result.points.lastOrNull()

    val subtitle = when (result.state) {
        TrainingLoadEngine.State.ESTABLISHED -> stringResource(R.string.trends_tl_established)
        TrainingLoadEngine.State.BUILDING ->
            stringResource(R.string.trends_tl_building, result.contiguousDays, TrainingLoadEngine.standard.establishedDays)
        TrainingLoadEngine.State.UNAVAILABLE -> stringResource(R.string.trends_tl_unavailable)
    }

    NoopCard(modifier = modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space12)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Overline(text = stringResource(R.string.trends_training_load))
                    Text(subtitle, style = NoopType.footnote, color = Palette.textTertiary)
                }
                if (latest != null) {
                    Text(signed(latest.balance), style = NoopType.bodyNumber, color = Palette.textPrimary)
                }
            }

            if (!result.isAvailable) {
                Text(
                    stringResource(
                        R.string.trends_tl_needs,
                        TrainingLoadEngine.standard.minimumDays,
                        result.contiguousDays,
                    ),
                    style = NoopType.body,
                    color = Palette.textTertiary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(vertical = Metrics.space12),
                )
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(Metrics.space12)) {
                    LegendDot(Palette.gold, stringResource(R.string.trends_tl_legend_ctl))
                    LegendDot(Palette.metricAmber, stringResource(R.string.trends_tl_legend_atl))
                }
                TwoLineChart(result.points, Modifier.fillMaxWidth().height(Metrics.chartHeight))
                Row(Modifier.fillMaxWidth()) {
                    // CTL/ATL are universal training-science acronyms (like HRV/SpO2) — same in every language.
                    Stat("CTL", latest?.let { fmt(it.chronicLoad) } ?: "—")
                    Stat("ATL", latest?.let { fmt(it.acuteLoad) } ?: "—")
                    Stat(stringResource(R.string.trends_tl_form), latest?.let { signed(it.balance) } ?: "—")
                    Stat(stringResource(R.string.trends_days), "${result.contiguousDays}")
                }
            }
        }
    }
}

@Composable
private fun TwoLineChart(points: List<TrainingLoadEngine.Point>, modifier: Modifier) {
    val ctl = Palette.gold
    val atl = Palette.metricAmber
    val view = LocalView.current
    // Shared y-scale over BOTH series with 8% top headroom (matches Apple TrainingLoadChart).
    val maxY = points.fold(1.0) { acc, p -> max(acc, max(p.chronicLoad, p.acuteLoad)) } * 1.08
    var selectedIndex by remember(points) { mutableIntStateOf(-1) }
    var chartSize by remember { mutableStateOf(IntSize.Zero) }
    val dash = remember { PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f) }

    LaunchedEffect(selectedIndex) {
        if (selectedIndex >= 0) {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
    }

    fun indexForX(x: Float, width: Float): Int {
        if (points.size <= 1 || width <= 0f) return 0
        val frac = (x / width).coerceIn(0f, 1f)
        return (frac * (points.size - 1)).roundToInt().coerceIn(0, points.lastIndex)
    }

    Box(
        modifier = modifier
            .clipToBounds()
            .onSizeChanged { chartSize = it }
            .pointerInput(points) {
                detectTapGestures(
                    onTap = { offset ->
                        if (points.size >= 2 && size.width > 0) {
                            val idx = indexForX(offset.x, size.width.toFloat())
                            selectedIndex = if (idx == selectedIndex) -1 else idx
                        }
                    },
                )
            }
            .pointerInput(points) {
                detectHorizontalDragGestures(
                    onDragStart = { start ->
                        if (points.size >= 2 && size.width > 0) {
                            selectedIndex = indexForX(start.x, size.width.toFloat())
                        }
                    },
                    onHorizontalDrag = { change, _ ->
                        if (points.size >= 2 && size.width > 0) {
                            selectedIndex = indexForX(change.position.x, size.width.toFloat())
                            change.consume()
                        }
                    },
                )
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val n = points.size
            if (n < 2 || size.width <= 0f || size.height <= 0f) return@Canvas
            val w = size.width
            val h = size.height
            val padV = 6f
            val usableH = (h - padV * 2).coerceAtLeast(1f)
            fun xAt(i: Int): Float = w * i / (n - 1)
            fun yAt(v: Double): Float = padV + (1f - (v / maxY).toFloat().coerceIn(0f, 1f)) * usableH

            // Faint horizontal Y-gridlines at 25%, 50%, 75%.
            for (frac in floatArrayOf(0.25f, 0.5f, 0.75f)) {
                val gy = padV + frac * usableH
                drawLine(
                    color = Palette.hairline.copy(alpha = 0.45f),
                    start = Offset(0f, gy),
                    end = Offset(w, gy),
                    strokeWidth = 1f,
                    pathEffect = dash,
                )
            }

            fun path(value: (TrainingLoadEngine.Point) -> Double): Path {
                val p = Path()
                points.forEachIndexed { i, pt ->
                    val x = xAt(i)
                    val y = yAt(value(pt))
                    if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
                }
                return p
            }
            val lineStroke = Stroke(width = 3f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawPath(path { it.chronicLoad }, color = ctl, style = lineStroke)
            drawPath(path { it.acuteLoad }, color = atl, style = lineStroke)

            if (selectedIndex in points.indices) {
                val pt = points[selectedIndex]
                val cx = xAt(selectedIndex)
                val yCtl = yAt(pt.chronicLoad)
                val yAtl = yAt(pt.acuteLoad)
                drawLine(
                    color = Palette.hairlineStrong,
                    start = Offset(cx, 0f),
                    end = Offset(cx, h),
                    strokeWidth = 1.5f,
                    pathEffect = dash,
                )
                drawCircle(color = Palette.surfaceBase, radius = 7.5f, center = Offset(cx, yCtl))
                drawCircle(color = ctl, radius = 5f, center = Offset(cx, yCtl))
                drawCircle(color = Palette.surfaceBase, radius = 7.5f, center = Offset(cx, yAtl))
                drawCircle(color = atl, radius = 5f, center = Offset(cx, yAtl))
            }
        }

        if (selectedIndex in points.indices && chartSize.width > 0 && chartSize.height > 0) {
            val pt = points[selectedIndex]
            val n = points.size
            val padV = 6f
            val usableH = (chartSize.height - padV * 2).coerceAtLeast(1f)
            val cx = chartSize.width.toFloat() * selectedIndex / (n - 1).coerceAtLeast(1)
            val yCtl = padV + (1f - (pt.chronicLoad / maxY).toFloat().coerceIn(0f, 1f)) * usableH
            val yAtl = padV + (1f - (pt.acuteLoad / maxY).toFloat().coerceIn(0f, 1f)) * usableH
            ChartTooltipOverlay(
                anchorX = cx,
                anchorY = minOf(yCtl, yAtl),
                value = stringResource(
                    R.string.trends_tl_tooltip_form,
                    fmt(pt.chronicLoad),
                    fmt(pt.acuteLoad),
                    signed(pt.balance),
                ),
                label = pt.day,
                accent = ctl,
            )
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Metrics.space4)) {
        Spacer(Modifier.size(8.dp).clip(CircleShape).background(color))
        Text(label, style = NoopType.footnote, color = Palette.textTertiary)
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.Stat(label: String, value: String) {
    Column(Modifier.weight(1f)) {
        Text(label, style = NoopType.footnote, color = Palette.textTertiary)
        Text(value, style = NoopType.captionNumber, color = Palette.textSecondary)
    }
}

private fun fmt(v: Double): String = String.format(java.util.Locale.US, "%.1f", v)
private fun signed(v: Double): String = String.format(java.util.Locale.US, "%+.1f", v)
