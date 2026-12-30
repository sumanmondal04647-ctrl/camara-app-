package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import com.example.domain.model.FocusFeedbackState
import com.example.domain.model.FocusReticleUiState
import com.example.ui.theme.InterFontFamily
import com.example.ui.theme.LucumBlue
import com.example.ui.theme.LucumPrimaryText
import com.example.ui.theme.LucumWarningAmber
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure placement & EV math helpers for the viewfinder Liquid Glass focus ring and smart EV slider.
 */
object FocusOverlayPlacement {
    val RingDiameter = 64.dp
    val RingStrokeWidth = 1.25.dp
    val SliderVisualHeight = 110.dp
    val SliderTouchWidth = 44.dp
    val SliderTouchHeight = 132.dp
    val RingToSliderSpacing = 12.dp
    val EdgeMargin = 16.dp
    val TopSafeInset = 104.dp
    val BottomSafeInset = 190.dp

    /**
     * Returns true when placing the EV slider to the right of the focus ring would clip
     * past the right viewport margin, flipping it cleanly to the left side instead.
     */
    fun shouldPlaceEvOnLeft(
        tapXPx: Float,
        viewWidthPx: Float,
        ringDiameterPx: Float,
        spacingPx: Float,
        sliderTouchWidthPx: Float,
        edgeMarginPx: Float
    ): Boolean {
        val rightEdgeNeeded = tapXPx + (ringDiameterPx * 0.5f) + spacingPx + sliderTouchWidthPx + edgeMarginPx
        return rightEdgeNeeded > viewWidthPx
    }

    /**
     * Maps an integer EV index to normalized vertical progress [0f..1f] where 1f is brightest (top).
     */
    fun computeNormalizedProgress(evIndex: Int, minIndex: Int, maxIndex: Int): Float {
        if (maxIndex <= minIndex) return 0.5f
        return ((evIndex - minIndex).toFloat() / (maxIndex - minIndex).toFloat()).coerceIn(0f, 1f)
    }

    /**
     * Maps normalized vertical progress [0f..1f] (1f = brightest/top) back to an integer EV index.
     */
    fun computeEvIndexFromProgress(progress: Float, minIndex: Int, maxIndex: Int): Int {
        if (maxIndex <= minIndex) return minIndex
        val clamped = progress.coerceIn(0f, 1f)
        return (minIndex + clamped * (maxIndex - minIndex)).roundToInt().coerceIn(minIndex, maxIndex)
    }

    /**
     * Formats an EV index and step (e.g. 1/3 EV) as a compact readout like "+0.7", "-1.0", or "0.0".
     */
    fun formatEvReadout(evIndex: Int, evStep: Float): String {
        val safeStep = if (evStep.isFinite() && evStep > 0f) evStep else 1f / 3f
        val evValue = evIndex * safeStep
        val normalized = if (abs(evValue) < 0.04f) 0f else evValue
        return when {
            normalized > 0f -> String.format(Locale.US, "+%.1f", normalized)
            normalized < 0f -> String.format(Locale.US, "%.1f", normalized)
            else -> "0.0"
        }
    }

    /**
     * Clamps a centered overlay element vertically/horizontally inside safe viewport bounds.
     */
    fun clampCenterPosition(
        rawCenterPx: Float,
        halfExtentPx: Float,
        containerExtentPx: Float,
        minInsetPx: Float,
        maxInsetPx: Float
    ): Float {
        val minCenter = minInsetPx + halfExtentPx
        val maxCenter = (containerExtentPx - maxInsetPx - halfExtentPx).coerceAtLeast(minCenter)
        return rawCenterPx.coerceIn(minCenter, maxCenter)
    }
}

/**
 * Pure deterministic AE/AF Lock state transitions for viewfinder focus & exposure locking.
 */
object AeAfLockController {
    val LockAmberAccent: Color = Color(0xFFFFC857)

    fun lock(
        nx: Float,
        ny: Float,
        timestampMs: Long
    ): FocusReticleUiState = FocusReticleUiState(
        visible = true,
        normalizedX = nx.coerceIn(0f, 1f),
        normalizedY = ny.coerceIn(0f, 1f),
        state = FocusFeedbackState.LOCKED,
        timestampMs = timestampMs,
        isAeAfLocked = true
    )

    fun unlockOnTap(
        nx: Float,
        ny: Float,
        timestampMs: Long
    ): FocusReticleUiState = FocusReticleUiState(
        visible = true,
        normalizedX = nx.coerceIn(0f, 1f),
        normalizedY = ny.coerceIn(0f, 1f),
        state = FocusFeedbackState.FOCUSING,
        timestampMs = timestampMs,
        isAeAfLocked = false
    )

    fun unlockOnPillClick(current: FocusReticleUiState): FocusReticleUiState = current.copy(
        visible = false,
        state = FocusFeedbackState.IDLE,
        isAeAfLocked = false
    )

    fun unlockOnModeSwitch(current: FocusReticleUiState): FocusReticleUiState = current.copy(
        visible = false,
        state = FocusFeedbackState.IDLE,
        isAeAfLocked = false
    )

    fun unlockOnLensFlip(current: FocusReticleUiState): FocusReticleUiState = current.copy(
        visible = false,
        state = FocusFeedbackState.IDLE,
        isAeAfLocked = false
    )
}

/**
 * Minimalist circular Liquid Glass tap-to-focus ring paired with a smart edge-aware vertical EV slider.
 */
@Composable
fun FocusExposureOverlay(
    focusReticle: FocusReticleUiState,
    viewWidthPx: Float,
    viewHeightPx: Float,
    evIndex: Int,
    evMinIndex: Int?,
    evMaxIndex: Int?,
    evStep: Float,
    showEvSlider: Boolean,
    onEvIndexChange: (Int) -> Unit,
    onEvDragActiveChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val hasValidEvRange = showEvSlider && evMinIndex != null && evMaxIndex != null && evMaxIndex > evMinIndex
    val minEv = evMinIndex ?: 0
    val maxEv = evMaxIndex ?: 0

    // Retain last tapped reticle coordinates while fading out gracefully
    var lastReticle by remember { mutableStateOf(focusReticle) }
    if (focusReticle.visible) {
        lastReticle = focusReticle
    }

    var isDraggingEv by remember { mutableStateOf(false) }
    var dragProgress by remember {
        mutableFloatStateOf(FocusOverlayPlacement.computeNormalizedProgress(evIndex, minEv, maxEv))
    }
    var lastDispatchedEv by remember { mutableIntStateOf(evIndex) }

    // Keep thumb synchronized with external EV resets (e.g., mode switch / lens flip / Pro panel)
    LaunchedEffect(evIndex, minEv, maxEv, isDraggingEv, lastReticle.timestampMs) {
        if (!isDraggingEv) {
            dragProgress = FocusOverlayPlacement.computeNormalizedProgress(evIndex, minEv, maxEv)
            lastDispatchedEv = evIndex
        }
    }

    // Smooth iOS-style spring scale-in (1.25f -> 1.0f), or quick double-pulse spring on AE/AF Lock
    val ringScale = remember { Animatable(1f) }
    LaunchedEffect(lastReticle.timestampMs, focusReticle.visible, focusReticle.isAeAfLocked) {
        if (focusReticle.visible) {
            if (focusReticle.isAeAfLocked) {
                ringScale.snapTo(1.20f)
                ringScale.animateTo(
                    targetValue = 0.94f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessHigh
                    )
                )
                ringScale.animateTo(
                    targetValue = 1.08f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessHigh
                    )
                )
                ringScale.animateTo(
                    targetValue = 1.0f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMedium
                    )
                )
            } else {
                ringScale.snapTo(1.25f)
                ringScale.animateTo(
                    targetValue = 1.0f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioMediumBouncy,
                        stiffness = Spring.StiffnessMedium
                    )
                )
            }
        }
    }

    // Gentle unobtrusive dim after ~3.2s of inactivity while AE/AF locked (never hides completely)
    var isLockedDimmed by remember { mutableStateOf(false) }
    LaunchedEffect(focusReticle.isAeAfLocked, isDraggingEv, lastReticle.timestampMs) {
        if (focusReticle.isAeAfLocked && !isDraggingEv) {
            isLockedDimmed = false
            delay(3200L)
            isLockedDimmed = true
        } else {
            isLockedDimmed = false
        }
    }

    val targetAlpha = when {
        !focusReticle.visible -> 0f
        focusReticle.isAeAfLocked && isLockedDimmed && !isDraggingEv -> 0.58f
        else -> 1f
    }
    val overlayAlpha by animateFloatAsState(
        targetValue = targetAlpha,
        animationSpec = tween(durationMillis = if (focusReticle.visible) 260 else 380),
        label = "focusOverlayAlpha"
    )

    if (overlayAlpha <= 0.01f && !focusReticle.visible) return

    val ringDiameterPx = with(density) { FocusOverlayPlacement.RingDiameter.toPx() }
    val ringHalfPx = ringDiameterPx * 0.5f
    val sliderTrackHeightPx = with(density) { FocusOverlayPlacement.SliderVisualHeight.toPx() }
    val sliderTouchWidthPx = with(density) { FocusOverlayPlacement.SliderTouchWidth.toPx() }
    val sliderTouchHeightPx = with(density) { FocusOverlayPlacement.SliderTouchHeight.toPx() }
    val sliderHalfHeightPx = sliderTouchHeightPx * 0.5f
    val spacingPx = with(density) { FocusOverlayPlacement.RingToSliderSpacing.toPx() }
    val edgeMarginPx = with(density) { FocusOverlayPlacement.EdgeMargin.toPx() }
    val topInsetPx = with(density) { FocusOverlayPlacement.TopSafeInset.toPx() }
    val bottomInsetPx = with(density) { FocusOverlayPlacement.BottomSafeInset.toPx() }

    val centerX = FocusOverlayPlacement.clampCenterPosition(
        rawCenterPx = lastReticle.normalizedX * viewWidthPx,
        halfExtentPx = ringHalfPx,
        containerExtentPx = viewWidthPx,
        minInsetPx = edgeMarginPx,
        maxInsetPx = edgeMarginPx
    )
    val centerY = FocusOverlayPlacement.clampCenterPosition(
        rawCenterPx = lastReticle.normalizedY * viewHeightPx,
        halfExtentPx = if (hasValidEvRange) sliderHalfHeightPx else ringHalfPx,
        containerExtentPx = viewHeightPx,
        minInsetPx = topInsetPx,
        maxInsetPx = bottomInsetPx
    )

    val placeEvOnLeft = FocusOverlayPlacement.shouldPlaceEvOnLeft(
        tapXPx = centerX,
        viewWidthPx = viewWidthPx,
        ringDiameterPx = ringDiameterPx,
        spacingPx = spacingPx,
        sliderTouchWidthPx = sliderTouchWidthPx,
        edgeMarginPx = edgeMarginPx
    )

    val accentTint = when {
        lastReticle.isAeAfLocked -> AeAfLockController.LockAmberAccent
        lastReticle.state == FocusFeedbackState.FAILED -> LucumWarningAmber
        lastReticle.state == FocusFeedbackState.MANUAL -> LucumBlue
        else -> LucumPrimaryText
    }

    val ringTopLeftX = (centerX - ringHalfPx).roundToInt()
    val ringTopLeftY = (centerY - ringHalfPx).roundToInt()

    Box(
        modifier = modifier
            .graphicsLayer { alpha = overlayAlpha }
    ) {
        // 1. Minimalist Circular Liquid Glass Focus Ring (64.dp diameter)
        LiquidGlassFocusRing(
            accentColor = accentTint,
            isLocked = lastReticle.isAeAfLocked,
            modifier = Modifier
                .offset { IntOffset(ringTopLeftX, ringTopLeftY) }
                .size(FocusOverlayPlacement.RingDiameter)
                .graphicsLayer {
                    scaleX = ringScale.value
                    scaleY = ringScale.value
                }
                .testTag("focus_reticle_ring")
        )

        // Tiny minimalist lock icon neatly centered just below the locked ring
        if (lastReticle.isAeAfLocked) {
            val lockSize = 13.dp
            val lockSizePx = with(density) { lockSize.toPx() }
            val lockTopOffsetPx = with(density) { 5.dp.toPx() }
            MinimalLockIcon(
                color = AeAfLockController.LockAmberAccent,
                modifier = Modifier
                    .offset {
                        IntOffset(
                            x = (centerX - lockSizePx * 0.5f).roundToInt(),
                            y = (centerY + ringHalfPx + lockTopOffsetPx).roundToInt()
                        )
                    }
                    .size(lockSize)
                    .testTag("focus_ring_lock_icon")
            )
        }

        // 2. Smart Vertical EV Slider beside the focus ring (auto-flips left near right edge)
        if (hasValidEvRange) {
            val sliderLeftX = if (placeEvOnLeft) {
                (centerX - ringHalfPx - spacingPx - sliderTouchWidthPx).roundToInt()
            } else {
                (centerX + ringHalfPx + spacingPx).roundToInt()
            }
            val sliderTopY = (centerY - sliderHalfHeightPx).roundToInt()

            val currentDisplayEv = if (isDraggingEv) {
                FocusOverlayPlacement.computeEvIndexFromProgress(dragProgress, minEv, maxEv)
            } else {
                evIndex.coerceIn(minEv, maxEv)
            }

            Box(
                modifier = Modifier
                    .offset { IntOffset(sliderLeftX, sliderTopY) }
                    .size(
                        width = FocusOverlayPlacement.SliderTouchWidth,
                        height = FocusOverlayPlacement.SliderTouchHeight
                    )
                    .pointerInput(minEv, maxEv) {
                        detectVerticalDragGestures(
                            onDragStart = {
                                isDraggingEv = true
                                dragProgress = FocusOverlayPlacement.computeNormalizedProgress(evIndex, minEv, maxEv)
                                lastDispatchedEv = evIndex
                                onEvDragActiveChanged(true)
                            },
                            onDragEnd = {
                                isDraggingEv = false
                                onEvDragActiveChanged(false)
                            },
                            onDragCancel = {
                                isDraggingEv = false
                                onEvDragActiveChanged(false)
                            },
                            onVerticalDrag = { change, dragAmount ->
                                change.consume()
                                val deltaProgress = -dragAmount / sliderTrackHeightPx.coerceAtLeast(1f)
                                val nextProgress = (dragProgress + deltaProgress).coerceIn(0f, 1f)
                                dragProgress = nextProgress
                                val nextEv = FocusOverlayPlacement.computeEvIndexFromProgress(
                                    progress = nextProgress,
                                    minIndex = minEv,
                                    maxIndex = maxEv
                                )
                                if (nextEv != lastDispatchedEv) {
                                    lastDispatchedEv = nextEv
                                    onEvIndexChange(nextEv)
                                }
                            }
                        )
                    }
                    .testTag("viewfinder_ev_slider"),
                contentAlignment = Alignment.Center
            ) {
                VerticalEvSunTrack(
                    progress = dragProgress,
                    isDragging = isDraggingEv,
                    modifier = Modifier.size(
                        width = 24.dp,
                        height = FocusOverlayPlacement.SliderVisualHeight
                    )
                )
            }

            // Subtle compact EV readout shown strictly while dragging
            AnimatedVisibility(
                visible = isDraggingEv && focusReticle.visible,
                enter = fadeIn(tween(110)),
                exit = fadeOut(tween(180)),
                modifier = Modifier.offset {
                    IntOffset(
                        x = sliderLeftX - with(density) { 4.dp.roundToPx() },
                        y = sliderTopY - with(density) { 26.dp.roundToPx() }
                    )
                }
            ) {
                LiquidGlassContainer(
                    shape = LiquidGlassDefaults.PillShape,
                    modifier = Modifier
                        .padding(horizontal = 2.dp)
                        .testTag("viewfinder_ev_readout")
                ) {
                    Text(
                        text = FocusOverlayPlacement.formatEvReadout(currentDisplayEv, evStep),
                        color = LucumPrimaryText,
                        maxLines = 1,
                        softWrap = false,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        style = TextStyle(
                            fontFamily = InterFontFamily,
                            fontWeight = FontWeight.Medium,
                            fontSize = 11.5.sp,
                            lineHeight = 14.sp,
                            fontFeatureSettings = "tnum",
                            textAlign = TextAlign.Center,
                            platformStyle = PlatformTextStyle(includeFontPadding = false)
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun LiquidGlassFocusRing(
    accentColor: Color,
    isLocked: Boolean = false,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val strokePx = if (isLocked) {
            (FocusOverlayPlacement.RingStrokeWidth + 0.35.dp).toPx()
        } else {
            FocusOverlayPlacement.RingStrokeWidth.toPx()
        }
        val radius = ((minOf(size.width, size.height) - strokePx) * 0.5f).coerceAtLeast(1f)
        val center = Offset(size.width * 0.5f, size.height * 0.5f)

        // Subtle inner frosted glass sheen (~9% top fading to ~2% bottom)
        val innerSheen = Brush.verticalGradient(
            colors = if (isLocked) {
                listOf(
                    accentColor.copy(alpha = 0.11f),
                    Color.White.copy(alpha = 0.025f)
                )
            } else {
                listOf(
                    Color.White.copy(alpha = 0.095f),
                    Color.White.copy(alpha = 0.02f)
                )
            },
            startY = 0f,
            endY = size.height.coerceAtLeast(1f)
        )
        drawCircle(
            brush = innerSheen,
            radius = radius,
            center = center
        )

        // Crisp 1.25.dp diagonal specular white/amber gradient stroke
        val rimBrush = Brush.linearGradient(
            colorStops = arrayOf(
                0.00f to if (isLocked) Color.White.copy(alpha = 0.96f) else accentColor.copy(alpha = 0.92f),
                0.28f to accentColor.copy(alpha = if (isLocked) 0.72f else 0.42f),
                0.52f to accentColor.copy(alpha = if (isLocked) 0.46f else 0.28f),
                0.76f to accentColor.copy(alpha = if (isLocked) 0.76f else 0.48f),
                1.00f to accentColor.copy(alpha = if (isLocked) 0.98f else 0.88f)
            ),
            start = Offset.Zero,
            end = Offset(size.width.coerceAtLeast(1f), size.height.coerceAtLeast(1f))
        )
        drawCircle(
            brush = rimBrush,
            radius = radius,
            center = center,
            style = Stroke(width = strokePx)
        )

        // Tiny centered precision reticle dot
        drawCircle(
            color = accentColor.copy(alpha = 0.94f),
            radius = 1.75.dp.toPx(),
            center = center
        )
    }
}

/**
 * Compact top-centered Liquid Glass `AE/AF LOCK` badge pill. Tapping it cancels the lock immediately.
 */
@Composable
fun AeAfLockBadgePill(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(LiquidGlassDefaults.PillShape)
            .semantics { contentDescription = "AE/AF Lock active. Tap to unlock." }
            .clickable(onClick = onClick)
            .testTag("ae_af_lock_pill"),
        contentAlignment = Alignment.Center
    ) {
        LiquidGlassContainer(
            shape = LiquidGlassDefaults.PillShape
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                MinimalLockIcon(
                    color = AeAfLockController.LockAmberAccent,
                    modifier = Modifier.size(11.dp)
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = "AE/AF LOCK",
                    color = AeAfLockController.LockAmberAccent,
                    maxLines = 1,
                    softWrap = false,
                    textAlign = TextAlign.Center,
                    style = TextStyle(
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 10.5.sp,
                        lineHeight = 13.sp,
                        letterSpacing = 0.6.sp,
                        textAlign = TextAlign.Center,
                        platformStyle = PlatformTextStyle(includeFontPadding = false)
                    )
                )
            }
        }
    }
}

@Composable
private fun MinimalLockIcon(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val strokePx = (w * 0.12f).coerceAtLeast(1.1.dp.toPx())

        // Shackle arc
        drawArc(
            color = color,
            startAngle = 180f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(w * 0.25f, h * 0.10f),
            size = Size(w * 0.50f, h * 0.44f),
            style = Stroke(width = strokePx, cap = StrokeCap.Round)
        )
        // Lock body
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.16f, h * 0.42f),
            size = Size(w * 0.68f, h * 0.48f),
            cornerRadius = CornerRadius(w * 0.14f, w * 0.14f)
        )
    }
}

@Composable
private fun VerticalEvSunTrack(
    progress: Float,
    isDragging: Boolean,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val cx = size.width * 0.5f
        val thumbRadius = 9.5.dp.toPx()
        val usableTop = thumbRadius
        val usableBottom = (size.height - thumbRadius).coerceAtLeast(usableTop + 1f)
        val thumbY = usableBottom - (progress.coerceIn(0f, 1f) * (usableBottom - usableTop))
        val gap = 11.dp.toPx()
        val lineStroke = 1.2.dp.toPx()

        // Slim vertical line split cleanly above and below the sun icon thumb
        val lineAlpha = if (isDragging) 0.72f else 0.48f
        val upperEnd = thumbY - gap
        if (upperEnd > 0f) {
            drawLine(
                color = Color.White.copy(alpha = lineAlpha),
                start = Offset(cx, 0f),
                end = Offset(cx, upperEnd),
                strokeWidth = lineStroke,
                cap = StrokeCap.Round
            )
        }
        val lowerStart = thumbY + gap
        if (lowerStart < size.height) {
            drawLine(
                color = Color.White.copy(alpha = lineAlpha),
                start = Offset(cx, lowerStart),
                end = Offset(cx, size.height),
                strokeWidth = lineStroke,
                cap = StrokeCap.Round
            )
        }

        // Crisp white sun icon thumb (inner filled circle + 8 rounded minimalist rays)
        val coreRadius = if (isDragging) 4.4.dp.toPx() else 3.9.dp.toPx()
        val rayInner = coreRadius + 2.2.dp.toPx()
        val rayOuter = coreRadius + 4.3.dp.toPx()
        val rayStroke = 1.35.dp.toPx()

        drawCircle(
            color = Color.White,
            radius = coreRadius,
            center = Offset(cx, thumbY)
        )
        for (i in 0 until 8) {
            val angle = (2.0 * PI * i) / 8.0
            val sx = cx + (cos(angle) * rayInner).toFloat()
            val sy = thumbY + (sin(angle) * rayInner).toFloat()
            val ex = cx + (cos(angle) * rayOuter).toFloat()
            val ey = thumbY + (sin(angle) * rayOuter).toFloat()
            drawLine(
                color = Color.White,
                start = Offset(sx, sy),
                end = Offset(ex, ey),
                strokeWidth = rayStroke,
                cap = StrokeCap.Round
            )
        }
    }
}
