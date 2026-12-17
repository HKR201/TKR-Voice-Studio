package com.tkr.voicestudio.core.ui.waveform

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tkr.voicestudio.core.engine.waveform.WaveformPeakData
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

enum class WaveformOverlayKind {
    CUT,
    LOCK
}

@Immutable
data class WaveformOverlayRegion(
    val id: String,
    val startSec: Double,
    val endSec: Double,
    val kind: WaveformOverlayKind
)

@Immutable
data class WaveformSelectionRange(
    val startSec: Double,
    val endSec: Double
)

@Immutable
data class WaveformPalette(
    val surfaceColor: Color = Color(0xFF1B202B),
    val barActiveColor: Color = Color(0xFFB6C4FF),
    val barDimmedColor: Color = Color(0x669BA4BE),
    val playheadRed: Color = Color(0xFFFCA5A5),
    val cutFillColor: Color = Color(0x47C93B3B),
    val cutBorderColor: Color = Color(0xFFC93B3B),
    val lockFillColor: Color = Color(0x401F8A5B),
    val lockBorderColor: Color = Color(0xFF1F8A5B),
    val selectionFillColor: Color = Color(0x333F51B5),
    val selectionHandleColor: Color = Color(0xFF3F51B5),
    val rulerTextColor: Color = Color(0xFF9BA4BE),
    val centerLineColor: Color = Color(0x229BA4BE)
)

private enum class ActiveDragTarget {
    NONE,
    SCRUB,
    SELECTION_START,
    SELECTION_END,
    PINCH_ZOOM
}

/**
 * Zero-dependency Interactive Waveform Canvas:
 * - Fires onInteractionStart immediately on touch-down (so playback pauses instantly)
 * - Auto visual peak normalization (up to 16x) + perceptual curve
 * - When onSelectionChange != null, renders draggable In/Out handles;
 *   when onSelectionChange == null, renders selectionRange as a read-only visual highlight
 */
@Composable
fun InteractiveWaveformCanvas(
    peakData: WaveformPeakData?,
    playheadSec: Double,
    dpPerSecond: Float,
    overlays: List<WaveformOverlayRegion>,
    selectedOverlayId: String? = null,
    selectionRange: WaveformSelectionRange? = null,
    palette: WaveformPalette = WaveformPalette(),
    height: Dp = 96.dp,
    minDpPerSecond: Float = 18f,
    maxDpPerSecond: Float = 240f,
    onInteractionStart: (() -> Unit)? = null,
    onPlayheadScrub: (Double) -> Unit,
    onZoomChange: (Float) -> Unit,
    onSelectionChange: ((WaveformSelectionRange) -> Unit)? = null,
    onOverlayTapped: ((WaveformOverlayRegion) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val textMeasurer = rememberTextMeasurer()

    val currentPlayhead by rememberUpdatedState(playheadSec)
    val currentDpPerSec by rememberUpdatedState(dpPerSecond)
    val currentSelection by rememberUpdatedState(selectionRange)
    val currentOverlays by rememberUpdatedState(overlays)
    val currentDuration by rememberUpdatedState(peakData?.durationSec ?: 0.0)
    val currentOnTouchStart by rememberUpdatedState(onInteractionStart)
    val currentOnScrub by rememberUpdatedState(onPlayheadScrub)
    val currentOnZoom by rememberUpdatedState(onZoomChange)
    val currentOnSelection by rememberUpdatedState(onSelectionChange)
    val currentOnOverlayTap by rememberUpdatedState(onOverlayTapped)

    var lastHapticBucket by remember { mutableFloatStateOf(-1f) }

    val visualGain = remember(peakData) {
        val sample = peakData?.coarsePeaks
        if (sample == null || sample.isEmpty()) {
            1f
        } else {
            var maxPeak = 0f
            for (v in sample) {
                if (v > maxPeak) maxPeak = v
            }
            if (maxPeak > 0.004f) {
                (0.95f / maxPeak).coerceIn(1.0f, 16.0f)
            } else {
                1.0f
            }
        }
    }

    val rulerTextStyle = remember(palette.rulerTextColor) {
        TextStyle(
            color = palette.rulerTextColor,
            fontSize = 9.sp,
            fontFamily = FontFamily.Monospace,
            fontFeatureSettings = "tnum"
        )
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(14.dp))
            .background(palette.surfaceColor),
        contentAlignment = Alignment.Center
    ) {
        if (peakData == null || peakData.durationSec <= 0.0) {
            Text(
                text = "Load or record audio to view waveform",
                color = palette.rulerTextColor,
                fontSize = 12.sp
            )
            return@Box
        }

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(peakData.durationSec) {
                    val handleHitRadiusPx = with(density) { 26.dp.toPx() }
                    val tapSlopPx = with(density) { 8.dp.toPx() }

                    awaitEachGesture {
                        val firstDown = awaitFirstDown(requireUnconsumed = false)
                        // Instantly pause playback on touch-down
                        currentOnTouchStart?.invoke()

                        val downPos = firstDown.position
                        val downTimeMs = System.currentTimeMillis()
                        val centerX = size.width / 2f
                        val pxPerSecInitial = with(density) { currentDpPerSec.dp.toPx() }

                        var target = ActiveDragTarget.NONE
                        var totalMoved = 0f

                        val sel = currentSelection
                        if (sel != null && currentOnSelection != null) {
                            val startX = centerX + ((sel.startSec - currentPlayhead) * pxPerSecInitial).toFloat()
                            val endX = centerX + ((sel.endSec - currentPlayhead) * pxPerSecInitial).toFloat()
                            val distStart = abs(downPos.x - startX)
                            val distEnd = abs(downPos.x - endX)
                            if (distStart <= handleHitRadiusPx && distStart <= distEnd) {
                                target = ActiveDragTarget.SELECTION_START
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            } else if (distEnd <= handleHitRadiusPx) {
                                target = ActiveDragTarget.SELECTION_END
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            }
                        }

                        var localPlayhead = currentPlayhead
                        var localZoom = currentDpPerSec
                        var localSelStart = sel?.startSec ?: 0.0
                        var localSelEnd = sel?.endSec ?: 0.0

                        while (true) {
                            val event = awaitPointerEvent()
                            val pressedCount = event.changes.count { it.pressed }
                            if (pressedCount == 0) break

                            if (pressedCount >= 2) {
                                target = ActiveDragTarget.PINCH_ZOOM
                                val zoomChange = event.calculateZoom()
                                val centroidSize = event.calculateCentroidSize(useCurrent = false)
                                if (centroidSize > 10f && abs(zoomChange - 1f) > 0.004f) {
                                    localZoom = (localZoom * zoomChange).coerceIn(minDpPerSecond, maxDpPerSecond)
                                    currentOnZoom(localZoom)
                                }
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                                continue
                            }

                            val pan = event.calculatePan()
                            totalMoved += abs(pan.x) + abs(pan.y)

                            if (target == ActiveDragTarget.NONE && totalMoved > tapSlopPx) {
                                target = ActiveDragTarget.SCRUB
                            }

                            val pxPerSec = with(density) { localZoom.dp.toPx() }.coerceAtLeast(1f)
                            val deltaSec = pan.x / pxPerSec

                            when (target) {
                                ActiveDragTarget.SCRUB -> {
                                    localPlayhead = (localPlayhead - deltaSec).coerceIn(0.0, currentDuration)
                                    currentOnScrub(localPlayhead)
                                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                                }
                                ActiveDragTarget.SELECTION_START -> {
                                    localSelStart = (localSelStart + deltaSec).coerceIn(0.0, max(0.0, localSelEnd - 0.1))
                                    currentOnSelection?.invoke(WaveformSelectionRange(localSelStart, localSelEnd))
                                    val bucket = floor(localSelStart * 4.0).toFloat()
                                    if (bucket != lastHapticBucket) {
                                        lastHapticBucket = bucket
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                                }
                                ActiveDragTarget.SELECTION_END -> {
                                    localSelEnd = (localSelEnd + deltaSec).coerceIn(min(currentDuration, localSelStart + 0.1), currentDuration)
                                    currentOnSelection?.invoke(WaveformSelectionRange(localSelStart, localSelEnd))
                                    val bucket = floor(localSelEnd * 4.0).toFloat()
                                    if (bucket != lastHapticBucket) {
                                        lastHapticBucket = bucket
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                                }
                                else -> Unit
                            }
                        }

                        val elapsedMs = System.currentTimeMillis() - downTimeMs
                        if (target == ActiveDragTarget.NONE && totalMoved <= tapSlopPx && elapsedMs < 320L) {
                            val tappedSec = (currentPlayhead + (downPos.x - centerX) / pxPerSecInitial)
                                .coerceIn(0.0, currentDuration)
                            val hitOverlay = currentOverlays.firstOrNull {
                                tappedSec >= it.startSec && tappedSec <= it.endSec
                            }
                            if (hitOverlay != null && currentOnOverlayTap != null) {
                                currentOnOverlayTap?.invoke(hitOverlay)
                            } else {
                                currentOnScrub(tappedSec)
                            }
                        }
                    }
                }
        ) {
            val canvasWidth = size.width
            val canvasHeight = size.height
            val centerX = canvasWidth / 2f
            val rulerHeight = 20.dp.toPx()
            val waveTop = rulerHeight + 6.dp.toPx()
            val waveBottom = canvasHeight - 6.dp.toPx()
            val waveHeight = max(16f, waveBottom - waveTop)
            val waveCenterY = waveTop + waveHeight / 2f
            val pxPerSec = dpPerSecond.dp.toPx().coerceAtLeast(1f)

            val visibleStartSec = playheadSec - (centerX / pxPerSec)
            val visibleEndSec = playheadSec + (centerX / pxPerSec)

            // 1. Horizontal center axis
            drawLine(
                color = palette.centerLineColor,
                start = Offset(0f, waveCenterY),
                end = Offset(canvasWidth, waveCenterY),
                strokeWidth = 1.dp.toPx()
            )

            // 2. Time Ruler Ticks & Labels
            val tickStepSec = when {
                dpPerSecond >= 140f -> 0.5
                dpPerSecond >= 75f -> 1.0
                dpPerSecond >= 38f -> 2.0
                dpPerSecond >= 22f -> 5.0
                else -> 10.0
            }
            val firstTick = floor(max(0.0, visibleStartSec) / tickStepSec) * tickStepSec
            var t = firstTick
            while (t <= min(peakData.durationSec, visibleEndSec)) {
                val x = centerX + ((t - playheadSec) * pxPerSec).toFloat()
                if (x in -20f..(canvasWidth + 20f)) {
                    drawLine(
                        color = palette.centerLineColor,
                        start = Offset(x, rulerHeight - 3.dp.toPx()),
                        end = Offset(x, rulerHeight + 1.dp.toPx()),
                        strokeWidth = 1.dp.toPx()
                    )
                    val label = formatRulerTime(t, tickStepSec < 1.0)
                    val layout = textMeasurer.measure(label, rulerTextStyle)
                    drawText(
                        textLayoutResult = layout,
                        topLeft = Offset(x - layout.size.width / 2f, 2.dp.toPx())
                    )
                }
                t += tickStepSec
            }

            // 3. Multi-Resolution LOD Studio Waveform Bars
            val (rate, peaks) = peakData.selectLevel(dpPerSecond)
            if (peaks.isNotEmpty()) {
                val startIdx = max(0, floor(visibleStartSec * rate).toInt())
                val endIdx = min(peaks.lastIndex, ceil(visibleEndSec * rate).toInt())
                val barSpacingPx = pxPerSec / rate.toFloat()
                val step = max(1, ceil(3.2.dp.toPx() / max(0.1f, barSpacingPx)).toInt())
                val barWidth = (barSpacingPx * step * 0.66f).coerceIn(2.dp.toPx(), 4.5.dp.toPx())
                val corner = CornerRadius(barWidth / 2f, barWidth / 2f)

                var idx = startIdx - (startIdx % step)
                if (idx < 0) idx = 0
                while (idx <= endIdx) {
                    var peakVal = 0f
                    val groupEnd = min(peaks.size, idx + step)
                    for (k in idx until groupEnd) {
                        if (peaks[k] > peakVal) peakVal = peaks[k]
                    }

                    val sec = idx.toDouble() / rate.toDouble()
                    val x = centerX + ((sec - playheadSec) * pxPerSec).toFloat()
                    if (x in -barWidth..(canvasWidth + barWidth)) {
                        val boosted = (peakVal * visualGain).coerceIn(0f, 1f)
                        val shaped = if (boosted <= 0.01f) 0.03f else boosted.toDouble().pow(0.68).toFloat()
                        val barHalfH = max(2.dp.toPx(), shaped * waveHeight * 0.47f)
                        val isPast = sec <= playheadSec
                        drawRoundRect(
                            color = if (isPast) palette.barActiveColor else palette.barDimmedColor,
                            topLeft = Offset(x - barWidth / 2f, waveCenterY - barHalfH),
                            size = Size(barWidth, barHalfH * 2f),
                            cornerRadius = corner
                        )
                    }
                    idx += step
                }
            }

            // 4. Cut (Red) & Lock (Green) Overlays
            for (region in overlays) {
                if (region.endSec < visibleStartSec || region.startSec > visibleEndSec) continue
                val leftX = (centerX + ((region.startSec - playheadSec) * pxPerSec).toFloat()).coerceIn(0f, canvasWidth)
                val rightX = (centerX + ((region.endSec - playheadSec) * pxPerSec).toFloat()).coerceIn(0f, canvasWidth)
                val width = rightX - leftX
                if (width < 1f) continue

                val isSelected = region.id == selectedOverlayId
                val fill = when (region.kind) {
                    WaveformOverlayKind.CUT -> palette.cutFillColor
                    WaveformOverlayKind.LOCK -> palette.lockFillColor
                }
                val border = when (region.kind) {
                    WaveformOverlayKind.CUT -> palette.cutBorderColor
                    WaveformOverlayKind.LOCK -> palette.lockBorderColor
                }

                drawRect(
                    color = if (isSelected) fill.copy(alpha = min(0.65f, fill.alpha + 0.2f)) else fill,
                    topLeft = Offset(leftX, waveTop),
                    size = Size(width, waveHeight)
                )
                drawRect(
                    color = border,
                    topLeft = Offset(leftX, waveTop),
                    size = Size(width, if (isSelected) 3.dp.toPx() else 2.dp.toPx())
                )
                if (isSelected) {
                    drawLine(
                        color = border,
                        start = Offset(leftX, waveTop),
                        end = Offset(leftX, waveBottom),
                        strokeWidth = 1.5.dp.toPx()
                    )
                    drawLine(
                        color = border,
                        start = Offset(rightX, waveTop),
                        end = Offset(rightX, waveBottom),
                        strokeWidth = 1.5.dp.toPx()
                    )
                }
            }

            // 5. Selection Highlight (Read-Only when onSelectionChange == null; Draggable Handles when editable)
            if (selectionRange != null && selectionRange.endSec > selectionRange.startSec) {
                val startX = centerX + ((selectionRange.startSec - playheadSec) * pxPerSec).toFloat()
                val endX = centerX + ((selectionRange.endSec - playheadSec) * pxPerSec).toFloat()
                val clampedLeft = startX.coerceIn(0f, canvasWidth)
                val clampedRight = endX.coerceIn(0f, canvasWidth)
                if (clampedRight > clampedLeft) {
                    drawRect(
                        color = palette.selectionFillColor,
                        topLeft = Offset(clampedLeft, waveTop),
                        size = Size(clampedRight - clampedLeft, waveHeight)
                    )
                    // Subtle top highlight bar
                    drawRect(
                        color = palette.selectionHandleColor,
                        topLeft = Offset(clampedLeft, waveTop),
                        size = Size(clampedRight - clampedLeft, 2.dp.toPx())
                    )
                }

                val isEditable = onSelectionChange != null
                if (isEditable) {
                    val handleW = 10.dp.toPx()
                    val handleH = 28.dp.toPx()
                    val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 4f), 0f)

                    if (startX in -handleW..(canvasWidth + handleW)) {
                        drawLine(
                            color = palette.selectionHandleColor,
                            start = Offset(startX, waveTop),
                            end = Offset(startX, waveBottom),
                            strokeWidth = 2.dp.toPx(),
                            pathEffect = dash
                        )
                        drawRoundRect(
                            color = palette.selectionHandleColor,
                            topLeft = Offset(startX - handleW / 2f, waveCenterY - handleH / 2f),
                            size = Size(handleW, handleH),
                            cornerRadius = CornerRadius(handleW / 2f, handleW / 2f)
                        )
                    }

                    if (endX in -handleW..(canvasWidth + handleW)) {
                        drawLine(
                            color = palette.selectionHandleColor,
                            start = Offset(endX, waveTop),
                            end = Offset(endX, waveBottom),
                            strokeWidth = 2.dp.toPx(),
                            pathEffect = dash
                        )
                        drawRoundRect(
                            color = palette.selectionHandleColor,
                            topLeft = Offset(endX - handleW / 2f, waveCenterY - handleH / 2f),
                            size = Size(handleW, handleH),
                            cornerRadius = CornerRadius(handleW / 2f, handleW / 2f)
                        )
                    }
                }
            }

            // 6. Fixed Centered Red Playhead
            drawLine(
                color = palette.playheadRed,
                start = Offset(centerX, waveTop - 2.dp.toPx()),
                end = Offset(centerX, canvasHeight),
                strokeWidth = 2.dp.toPx()
            )
            drawCircle(
                color = palette.playheadRed,
                radius = 4.dp.toPx(),
                center = Offset(centerX, waveTop - 2.dp.toPx())
            )
        }
    }
}

private fun formatRulerTime(sec: Double, showTenths: Boolean): String {
    val safe = max(0.0, sec)
    val mins = (safe / 60.0).toInt()
    val remSec = safe - (mins * 60)
    return if (showTenths) {
        String.format(Locale.US, "%02d:%04.1f", mins, remSec)
    } else {
        String.format(Locale.US, "%02d:%02d", mins, remSec.toInt())
    }
}
