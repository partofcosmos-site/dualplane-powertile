package com.dualplane.powertile.ui

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@Immutable
class PowerRingSnapshot(
    val watts: FloatArray,
    val volts: FloatArray,
    val currentMa: FloatArray,
    val tempsC: FloatArray,
    val count: Int,
    val version: Long
)

@Composable
fun PowerOscilloscope(
    snapshot: PowerRingSnapshot,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    val view = LocalView.current
    var scrubIndex by remember { mutableIntStateOf(-1) }

    val activeIdx = if (scrubIndex in 0 until snapshot.count) scrubIndex else (snapshot.count - 1)
    val probeWatts = if (activeIdx >= 0) snapshot.watts[activeIdx] else 0f
    val probeVolts = if (activeIdx >= 0) snapshot.volts[activeIdx] else 0f
    val probeMa = if (activeIdx >= 0) snapshot.currentMa[activeIdx] else 0f
    val probeTemp = if (activeIdx >= 0) snapshot.tempsC[activeIdx] else 0f

    var minW = 0f
    var maxW = 0f
    for (i in 0 until snapshot.count) {
        val w = snapshot.watts[i]
        if (w < minW) minW = w
        if (w > maxW) maxW = w
    }
    val (yMin, yMax) = when {
        maxW <= 1.5f && minW >= -1.5f -> -2f to 2f
        maxW <= 2.5f && minW < -1.5f -> min(-10f, minW - 2f) to 2f
        maxW > 28f -> min(-2f, minW) to 50f
        maxW > 16f -> min(-2f, minW) to 30f
        else -> min(-5f, minW - 1f) to max(18f, maxW + 2f)
    }

    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(ObsidianTokens.Panel)
            .border(1.dp, ObsidianTokens.Hairline, shape)
            .padding(top = 12.dp, bottom = 10.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (scrubIndex >= 0) "Probe  T-${snapshot.count - 1 - activeIdx}s" else "Live Power Trace",
                style = ObsidianTokens.UiSection,
                color = if (scrubIndex >= 0) accentColor else ObsidianTokens.TextSecondary
            )
            Text(
                text = if (scrubIndex >= 0) {
                    "%+.2fW \u00B7 %.2fV \u00B7 %+.0fmA \u00B7 %.1f\u00B0C".format(probeWatts, probeVolts, probeMa, probeTemp)
                } else {
                    "Touch to inspect"
                },
                style = if (scrubIndex >= 0) ObsidianTokens.MonoCaption else ObsidianTokens.UiSub,
                color = if (scrubIndex >= 0) ObsidianTokens.TextPrimary else ObsidianTokens.TextMuted
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(176.dp)
                .padding(top = 6.dp)
                .pointerInput(snapshot.count) {
                    detectTapGestures(
                        onPress = { offset ->
                            if (snapshot.count > 1 && size.width > 0) {
                                val frac = (offset.x / size.width).coerceIn(0f, 1f)
                                val idx = (frac * (snapshot.count - 1)).roundToInt()
                                scrubIndex = idx
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            }
                            tryAwaitRelease()
                            scrubIndex = -1
                        }
                    )
                }
                .pointerInput(snapshot.count) {
                    detectHorizontalDragGestures(
                        onDragEnd = { scrubIndex = -1 },
                        onDragCancel = { scrubIndex = -1 },
                        onHorizontalDrag = { change, _ ->
                            if (snapshot.count > 1 && size.width > 0) {
                                val frac = (change.position.x / size.width).coerceIn(0f, 1f)
                                val idx = (frac * (snapshot.count - 1)).roundToInt()
                                if (idx != scrubIndex) {
                                    scrubIndex = idx
                                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                }
                            }
                        }
                    )
                }
                .drawWithCache {
                    val linePath = Path()
                    val fillPath = Path()
                    val lineStroke = Stroke(
                        width = 2.4.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                    val dashEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                    val gridColor = ObsidianTokens.Hairline
                    val zeroColor = ObsidianTokens.TextMuted.copy(alpha = 0.7f)
                    val fillBrush = Brush.verticalGradient(
                        colors = listOf(accentColor.copy(alpha = 0.28f), Color.Transparent),
                        startY = 0f,
                        endY = size.height
                    )

                    onDrawBehind {
                        val w = size.width
                        val h = size.height
                        val padV = 14.dp.toPx()
                        val plotH = (h - padV * 2f).coerceAtLeast(1f)
                        val span = (yMax - yMin).coerceAtLeast(0.5f)

                        fun yFor(watts: Float): Float {
                            val norm = ((watts - yMin) / span).coerceIn(0f, 1f)
                            return padV + plotH * (1f - norm)
                        }

                        drawLine(gridColor, Offset(0f, padV), Offset(w, padV), strokeWidth = 1f)
                        drawLine(gridColor, Offset(0f, h - padV), Offset(w, h - padV), strokeWidth = 1f)

                        if (0f in yMin..yMax) {
                            val y0 = yFor(0f)
                            drawLine(
                                color = zeroColor,
                                start = Offset(0f, y0),
                                end = Offset(w, y0),
                                strokeWidth = 1.dp.toPx(),
                                pathEffect = dashEffect
                            )
                        }

                        val n = snapshot.count
                        if (n >= 2) {
                            linePath.rewind()
                            fillPath.rewind()
                            val stepX = w / (n - 1).toFloat()
                            val yBase = yFor(0f.coerceIn(yMin, yMax))

                            val firstY = yFor(snapshot.watts[0])
                            linePath.moveTo(0f, firstY)
                            fillPath.moveTo(0f, yBase)
                            fillPath.lineTo(0f, firstY)

                            for (i in 1 until n) {
                                val x = i * stepX
                                val y = yFor(snapshot.watts[i])
                                linePath.lineTo(x, y)
                                fillPath.lineTo(x, y)
                            }
                            fillPath.lineTo(w, yBase)
                            fillPath.close()

                            drawPath(path = fillPath, brush = fillBrush)
                            drawPath(path = linePath, color = accentColor, style = lineStroke)

                            val markerIdx = if (scrubIndex in 0 until n) scrubIndex else n - 1
                            val mx = markerIdx * stepX
                            val my = yFor(snapshot.watts[markerIdx])

                            if (scrubIndex in 0 until n) {
                                drawLine(
                                    color = accentColor.copy(alpha = 0.75f),
                                    start = Offset(mx, 0f),
                                    end = Offset(mx, h),
                                    strokeWidth = 1.2.dp.toPx()
                                )
                            }
                            drawCircle(color = accentColor.copy(alpha = 0.25f), radius = 9.dp.toPx(), center = Offset(mx, my))
                            drawCircle(color = accentColor, radius = 4.2.dp.toPx(), center = Offset(mx, my))
                            drawCircle(color = ObsidianTokens.Chassis, radius = 1.8.dp.toPx(), center = Offset(mx, my))
                        }
                    }
                }
        ) {
            // Subtle Y-axis scale anchors inside the canvas
            Text(
                text = "%+.0fW".format(yMax),
                style = ObsidianTokens.MonoCaption,
                color = ObsidianTokens.TextMuted,
                modifier = Modifier.align(Alignment.TopEnd).padding(end = 12.dp, top = 2.dp)
            )
            Text(
                text = "%.0fW".format(yMin),
                style = ObsidianTokens.MonoCaption,
                color = ObsidianTokens.TextMuted,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 2.dp)
            )
        }
    }
}
