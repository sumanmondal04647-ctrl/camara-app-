package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.config.CameraLabConfig
import com.example.domain.model.CaptureAspectRatio
import com.example.domain.model.GridGeometryHelper
import com.example.domain.model.GridStyle
import com.example.domain.model.HorizonLevelHelper
import com.example.grid.ProGridController
import com.example.ui.theme.InterFontFamily
import com.example.ui.theme.LucumBlue
import com.example.ui.theme.LucumLiquidGlassSheen
import com.example.ui.theme.LucumPrimaryText
import com.example.ui.theme.LucumPrivacyGreen
import kotlin.math.cos
import kotlin.math.sin

/**
 * Styling constants for ultra-clean pro viewfinder composition grids, aspect frame guides,
 * and the minimalist virtual horizon indicator.
 */
object GridOverlayDefaults {
    val LineWidth = 0.75.dp
    val ShadowWidth = 1.75.dp
    val CrossArmLength = 30.dp
    val CrossCenterGap = 4.dp
    val CenterMarkHalfLength = 12.dp
    val CenterMarkCenterGap = 3.dp
    val HorizonHalfSpan = 64.dp
    val HorizonCenterGap = 14.dp
    val HorizonTickLength = 12.dp
    val HorizonTickOffset = 78.dp
    const val LINE_ALPHA = 0.42f
    const val SHADOW_ALPHA = 0.15f
    const val MATTE_ALPHA = 0.32f
    const val TRANSITION_MS = 220

    val SubPillLabelStyle = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 11.5.sp,
        lineHeight = 14.sp,
        textAlign = TextAlign.Center,
        platformStyle = PlatformTextStyle(includeFontPadding = false)
    )
}

/**
 * Ultra-thin, aspect-ratio-aware composition grid overlay with smooth crossfade transitions,
 * subtle non-destructive framing matte for cropped photo ratios, and full touch-passthrough.
 */
@Composable
fun CompositionGridOverlay(
    gridOverlayState: CameraLabConfig.GridOverlayState,
    aspectRatio: CaptureAspectRatio,
    isVideoMode: Boolean,
    rollDegrees: Float = 0f,
    modifier: Modifier = Modifier
) {
    val showFrameMatte = !isVideoMode && aspectRatio != CaptureAspectRatio.FULL
    val hasActiveGrid = gridOverlayState.activeStyle != CameraLabConfig.GridStyle.OFF
    val hasAnyOverlay = hasActiveGrid ||
        gridOverlayState.horizonEnabled ||
        gridOverlayState.centerMarkEnabled
    if (!showFrameMatte && !hasAnyOverlay) {
        return
    }

    Box(modifier = modifier.fillMaxSize()) {
        // Subtle framing guide matte strictly for explicit cropped aspect ratios (never shown in Full mode)
        if (showFrameMatte) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val frame = GridGeometryHelper.computeActiveFrameRect(
                    viewWidth = size.width,
                    viewHeight = size.height,
                    aspectRatio = aspectRatio,
                    isVideoMode = false
                )
                if (frame.width <= 0f || frame.height <= 0f) return@Canvas
                val matteColor = Color.Black.copy(alpha = GridOverlayDefaults.MATTE_ALPHA)
                if (frame.top > 0.5f) {
                    drawRect(matteColor, Offset.Zero, Size(size.width, frame.top))
                    drawRect(matteColor, Offset(0f, frame.bottom), Size(size.width, size.height - frame.bottom))
                }
                if (frame.left > 0.5f) {
                    drawRect(matteColor, Offset(0f, frame.top), Size(frame.left, frame.height))
                    drawRect(matteColor, Offset(frame.right, frame.top), Size(size.width - frame.right, frame.height))
                }
                // Crisp subtle frame outline so exact crop boundary is unmistakable
                drawRect(
                    color = Color.White.copy(alpha = 0.24f),
                    topLeft = Offset(frame.left, frame.top),
                    size = Size(frame.width, frame.height),
                    style = Stroke(width = GridOverlayDefaults.LineWidth.toPx())
                )
            }
        }

        if (hasActiveGrid) {
            Crossfade(
                targetState = gridOverlayState.activeStyle,
                animationSpec = tween(durationMillis = GridOverlayDefaults.TRANSITION_MS),
                modifier = Modifier.fillMaxSize(),
                label = "gridStyleCrossfade"
            ) { activeStyle ->
                if (activeStyle == CameraLabConfig.GridStyle.OFF) {
                    return@Crossfade
                }

                val lines = remember(activeStyle) { ProGridController.computeGridLines(activeStyle) }
                val arcs = remember(activeStyle) {
                    if (activeStyle == CameraLabConfig.GridStyle.GOLDEN_RATIO_1 ||
                        activeStyle == CameraLabConfig.GridStyle.GOLDEN_RATIO_2
                    ) {
                        ProGridController.computeGoldenSpiralArcs(activeStyle)
                    } else {
                        emptyList()
                    }
                }

                Canvas(modifier = Modifier.fillMaxSize()) {
                    if (size.width <= 0f || size.height <= 0f) return@Canvas

                    val lineStrokePx = GridOverlayDefaults.LineWidth.toPx()
                    val shadowStrokePx = GridOverlayDefaults.ShadowWidth.toPx()
                    val lineColor = Color.White.copy(alpha = GridOverlayDefaults.LINE_ALPHA)
                    val shadowColor = Color.Black.copy(alpha = GridOverlayDefaults.SHADOW_ALPHA)
                    val lineStroke = Stroke(width = lineStrokePx)
                    val shadowStroke = Stroke(width = shadowStrokePx)

                    clipRect {
                        lines.forEach { line ->
                            drawLine(
                                color = shadowColor,
                                start = Offset(line.x1 * size.width, line.y1 * size.height),
                                end = Offset(line.x2 * size.width, line.y2 * size.height),
                                strokeWidth = shadowStrokePx
                            )
                        }
                        lines.forEach { line ->
                            drawLine(
                                color = lineColor,
                                start = Offset(line.x1 * size.width, line.y1 * size.height),
                                end = Offset(line.x2 * size.width, line.y2 * size.height),
                                strokeWidth = lineStrokePx
                            )
                        }

                        if (arcs.isNotEmpty()) {
                            arcs.forEach { arc ->
                                drawArc(
                                    color = shadowColor,
                                    startAngle = arc.startAngleDeg,
                                    sweepAngle = arc.sweepAngleDeg,
                                    useCenter = false,
                                    topLeft = Offset(arc.rectLeft * size.width, arc.rectTop * size.height),
                                    size = Size(arc.rectWidth * size.width, arc.rectHeight * size.height),
                                    style = shadowStroke
                                )
                            }
                            arcs.forEach { arc ->
                                drawArc(
                                    color = lineColor,
                                    startAngle = arc.startAngleDeg,
                                    sweepAngle = arc.sweepAngleDeg,
                                    useCenter = false,
                                    topLeft = Offset(arc.rectLeft * size.width, arc.rectTop * size.height),
                                    size = Size(arc.rectWidth * size.width, arc.rectHeight * size.height),
                                    style = lineStroke
                                )
                            }
                        }
                    }
                }
            }
        }

        if (gridOverlayState.centerMarkEnabled) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                if (size.width <= 0f || size.height <= 0f) return@Canvas

                val cx = size.width / 2f
                val cy = size.height / 2f
                val halfLenPx = GridOverlayDefaults.CenterMarkHalfLength.toPx()
                val halfGapPx = GridOverlayDefaults.CenterMarkCenterGap.toPx() * 0.5f
                val lineStrokePx = GridOverlayDefaults.LineWidth.toPx()
                val shadowStrokePx = GridOverlayDefaults.ShadowWidth.toPx()
                val lineColor = Color.White.copy(alpha = GridOverlayDefaults.LINE_ALPHA)
                val shadowColor = Color.Black.copy(alpha = GridOverlayDefaults.SHADOW_ALPHA)

                clipRect {
                    drawLine(shadowColor, Offset(cx - halfLenPx, cy), Offset(cx - halfGapPx, cy), strokeWidth = shadowStrokePx, cap = StrokeCap.Round)
                    drawLine(shadowColor, Offset(cx + halfGapPx, cy), Offset(cx + halfLenPx, cy), strokeWidth = shadowStrokePx, cap = StrokeCap.Round)
                    drawLine(shadowColor, Offset(cx, cy - halfLenPx), Offset(cx, cy - halfGapPx), strokeWidth = shadowStrokePx, cap = StrokeCap.Round)
                    drawLine(shadowColor, Offset(cx, cy + halfGapPx), Offset(cx, cy + halfLenPx), strokeWidth = shadowStrokePx, cap = StrokeCap.Round)

                    drawLine(lineColor, Offset(cx - halfLenPx, cy), Offset(cx - halfGapPx, cy), strokeWidth = lineStrokePx, cap = StrokeCap.Round)
                    drawLine(lineColor, Offset(cx + halfGapPx, cy), Offset(cx + halfLenPx, cy), strokeWidth = lineStrokePx, cap = StrokeCap.Round)
                    drawLine(lineColor, Offset(cx, cy - halfLenPx), Offset(cx, cy - halfGapPx), strokeWidth = lineStrokePx, cap = StrokeCap.Round)
                    drawLine(lineColor, Offset(cx, cy + halfGapPx), Offset(cx, cy + halfLenPx), strokeWidth = lineStrokePx, cap = StrokeCap.Round)
                }
            }
        }

        if (gridOverlayState.horizonEnabled) {
            VirtualHorizonOverlay(
                visible = true,
                rollDegrees = rollDegrees,
                aspectRatio = aspectRatio,
                isVideoMode = isVideoMode,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

/**
 * Minimalist Virtual Horizon indicator centered inside the active capture frame bounds.
 * Highlights in crisp green when level within +/-1 deg of 0 deg, with subtle reference ticks and
 * a dark micro-shadow so it remains effortlessly readable over bright skies and dark shadows.
 */
@Composable
fun VirtualHorizonOverlay(
    visible: Boolean,
    rollDegrees: Float,
    aspectRatio: CaptureAspectRatio,
    isVideoMode: Boolean,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = tween(durationMillis = GridOverlayDefaults.TRANSITION_MS)),
        exit = fadeOut(animationSpec = tween(durationMillis = GridOverlayDefaults.TRANSITION_MS)),
        modifier = modifier
    ) {
        val isLevel = HorizonLevelHelper.isLevel(rollDegrees)
        val activeColor by animateColorAsState(
            targetValue = if (isLevel) LucumPrivacyGreen else Color.White.copy(alpha = 0.72f),
            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
            label = "horizonActiveColor"
        )

        Canvas(modifier = Modifier.fillMaxSize()) {
            val frame = GridGeometryHelper.computeActiveFrameRect(
                viewWidth = size.width,
                viewHeight = size.height,
                aspectRatio = aspectRatio,
                isVideoMode = isVideoMode
            )
            if (frame.width <= 0f || frame.height <= 0f) return@Canvas
            clipRect {

            val cx = frame.centerX
            val cy = frame.centerY
            val linePx = 1.15.dp.toPx()
            val shadowPx = 2.4.dp.toPx()
            val shadowColor = Color.Black.copy(alpha = 0.18f)
            val tickColor = if (isLevel) LucumPrivacyGreen.copy(alpha = 0.85f) else Color.White.copy(alpha = 0.34f)

            // Fixed horizontal reference ticks on left and right
            val tickOffsetPx = GridOverlayDefaults.HorizonTickOffset.toPx()
            val tickLenPx = GridOverlayDefaults.HorizonTickLength.toPx()
            drawLine(
                shadowColor,
                Offset(cx - tickOffsetPx - tickLenPx, cy),
                Offset(cx - tickOffsetPx, cy),
                strokeWidth = shadowPx,
                cap = StrokeCap.Round
            )
            drawLine(
                tickColor,
                Offset(cx - tickOffsetPx - tickLenPx, cy),
                Offset(cx - tickOffsetPx, cy),
                strokeWidth = linePx,
                cap = StrokeCap.Round
            )
            drawLine(
                shadowColor,
                Offset(cx + tickOffsetPx, cy),
                Offset(cx + tickOffsetPx + tickLenPx, cy),
                strokeWidth = shadowPx,
                cap = StrokeCap.Round
            )
            drawLine(
                tickColor,
                Offset(cx + tickOffsetPx, cy),
                Offset(cx + tickOffsetPx + tickLenPx, cy),
                strokeWidth = linePx,
                cap = StrokeCap.Round
            )

            // Rotating horizon line split cleanly around a tiny center dot
            val clampedRoll = HorizonLevelHelper.normalizeRollDegrees(rollDegrees).coerceIn(-45f, 45f)
            val rad = Math.toRadians((-clampedRoll).toDouble())
            val cosR = cos(rad).toFloat()
            val sinR = sin(rad).toFloat()
            val innerR = GridOverlayDefaults.HorizonCenterGap.toPx() * 0.5f
            val outerR = GridOverlayDefaults.HorizonHalfSpan.toPx()

            val leftOuter = Offset(cx - cosR * outerR, cy - sinR * outerR)
            val leftInner = Offset(cx - cosR * innerR, cy - sinR * innerR)
            val rightInner = Offset(cx + cosR * innerR, cy + sinR * innerR)
            val rightOuter = Offset(cx + cosR * outerR, cy + sinR * outerR)

            drawLine(shadowColor, leftOuter, leftInner, strokeWidth = shadowPx, cap = StrokeCap.Round)
            drawLine(activeColor, leftOuter, leftInner, strokeWidth = linePx, cap = StrokeCap.Round)
            drawLine(shadowColor, rightInner, rightOuter, strokeWidth = shadowPx, cap = StrokeCap.Round)
            drawLine(activeColor, rightInner, rightOuter, strokeWidth = linePx, cap = StrokeCap.Round)

            // Subtle precision center dot
            drawCircle(shadowColor, radius = 2.6.dp.toPx(), center = Offset(cx, cy))
            drawCircle(activeColor, radius = 1.6.dp.toPx(), center = Offset(cx, cy))
            }
        }
    }
}

/**
 * Expandable lightweight Liquid Glass sub-pill shown below the top-left quick controls dropdown
 * when tapping the Grid icon. Provides instant access to all 5 pro grid styles + Horizon toggle.
 */
@Composable
fun GridHorizonSubPill(
    selectedGridStyle: GridStyle,
    horizonEnabled: Boolean,
    onSelectGridStyle: (GridStyle) -> Unit,
    onToggleHorizon: () -> Unit,
    modifier: Modifier = Modifier
) {
    LiquidGlassContainer(
        shape = RoundedCornerShape(50),
        modifier = modifier
            .height(38.dp)
            .testTag("grid_horizon_sub_pill")
    ) {
        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 4.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            GridStyle.entries.forEach { style ->
                val isSelected = selectedGridStyle == style
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .height(30.dp)
                        .widthIn(min = 38.dp)
                        .then(
                            if (isSelected) {
                                Modifier.liquidGlassActive(
                                    shape = RoundedCornerShape(50),
                                    accentColor = LucumBlue,
                                    borderWidth = 0.8.dp
                                )
                            } else {
                                Modifier.clip(RoundedCornerShape(50))
                            }
                        )
                        .semantics {
                            role = Role.RadioButton
                            selected = isSelected
                            contentDescription = "Grid ${style.label}"
                        }
                        .clickable { onSelectGridStyle(style) }
                        .padding(horizontal = 10.dp)
                        .testTag("subpill_grid_${style.name.lowercase()}"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = style.label,
                        style = GridOverlayDefaults.SubPillLabelStyle,
                        color = if (isSelected) LucumPrimaryText else LucumPrimaryText.copy(alpha = 0.84f),
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            // Hairline vertical divider separating Grid styles from Horizon toggle
            Spacer(Modifier.width(1.dp))
            Box(
                modifier = Modifier
                    .width(0.8.dp)
                    .height(16.dp)
                    .background(LucumLiquidGlassSheen.copy(alpha = 0.24f))
            )
            Spacer(Modifier.width(1.dp))

            // Minimalist Horizon toggle chip with subtle inline leveler icon
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .height(30.dp)
                    .then(
                        if (horizonEnabled) {
                            Modifier.liquidGlassActive(
                                shape = RoundedCornerShape(50),
                                accentColor = LucumBlue,
                                borderWidth = 0.8.dp
                            )
                        } else {
                            Modifier.clip(RoundedCornerShape(50))
                        }
                    )
                    .semantics {
                        role = Role.Switch
                        selected = horizonEnabled
                        contentDescription = if (horizonEnabled) "Disable virtual horizon" else "Enable virtual horizon"
                    }
                    .clickable(onClick = onToggleHorizon)
                    .padding(horizontal = 10.dp)
                    .testTag("subpill_horizon_toggle"),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    MiniHorizonIcon(
                        color = if (horizonEnabled) LucumPrimaryText else LucumPrimaryText.copy(alpha = 0.82f),
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = "Horizon",
                        style = GridOverlayDefaults.SubPillLabelStyle,
                        color = if (horizonEnabled) LucumPrimaryText else LucumPrimaryText.copy(alpha = 0.84f),
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

@Composable
private fun MiniHorizonIcon(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val cy = size.height * 0.5f
        val cx = size.width * 0.5f
        val stroke = 1.25.dp.toPx()
        drawLine(color, Offset(0f, cy), Offset(cx - 2.2.dp.toPx(), cy), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(color, Offset(cx + 2.2.dp.toPx(), cy), Offset(size.width, cy), strokeWidth = stroke, cap = StrokeCap.Round)
        drawCircle(color, radius = 1.4.dp.toPx(), center = Offset(cx, cy))
    }
}
