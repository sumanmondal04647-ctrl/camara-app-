package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.camera.ZoomPresetHelper
import com.example.domain.model.CameraLensInfo
import com.example.domain.model.CameraMode
import com.example.domain.model.FocalLengthPreset
import com.example.domain.model.LensType
import com.example.ui.theme.LucumBlue
import com.example.ui.theme.LucumPrimaryText
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Shared visual tokens for the collapsible right-side Lens/Zoom toggle and chip pills.
 */
object LensControlDefaults {
    val ToggleVisualSize = 42.dp
    val ToggleTouchSize = 48.dp
    val ExpandedPillHeight = 42.dp
    val ChipHeight = 34.dp
    val ChipMinWidth = 40.dp
    val ChipHorizontalPadding = 11.dp
    val ChipTextSize = 11.5.sp
    val ChipLineHeight = 14.sp
    val ChipFontWeight = FontWeight.Medium
    val InactiveChipTint = Color.White.copy(alpha = 0.08f)
    val DisabledChipAlpha = 0.45f
}

/**
 * Minimalist right-side Liquid Glass camera lens / aperture ring toggle button paired with
 * a smoothly expanding horizontal Liquid Glass pill containing Macro, physical lenses,
 * active zoom ratio dial toggle, and focal-length presets.
 */
@Composable
fun CollapsibleLensZoomControl(
    currentMode: CameraMode,
    activeLens: CameraLensInfo?,
    availableBackLenses: List<CameraLensInfo>,
    focalLengthPresets: List<FocalLengthPreset>,
    videoZoomPresets: List<ZoomPresetHelper.VideoZoomPreset>,
    activeZoomRatio: Float,
    isFrontCameraSelected: Boolean,
    isRecordingVideo: Boolean,
    isExpanded: Boolean,
    showZoomSlider: Boolean,
    onToggleExpanded: () -> Unit,
    onToggleZoomSlider: () -> Unit,
    onSelectLens: (CameraLensInfo) -> Unit,
    onApplyFocalPreset: (FocalLengthPreset) -> Unit,
    onApplyVideoZoomStep: (ZoomPresetHelper.VideoZoomPreset) -> Unit,
    onZoomChange: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val iconRotation by animateFloatAsState(
        targetValue = if (isExpanded) 60f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "apertureIconRotation"
    )
    val iconScale by animateFloatAsState(
        targetValue = if (isExpanded) 1.07f else 1.0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "apertureIconScale"
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .widthIn(max = 620.dp)
            .padding(horizontal = 12.dp),
        horizontalAlignment = Alignment.End
    ) {
        // Optional precision zoom slider directly above the expanded pill
        AnimatedVisibility(
            visible = isExpanded && showZoomSlider && activeLens != null && activeLens.maxZoom > activeLens.minZoom,
            enter = fadeIn(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) +
                slideInVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) { it / 2 },
            exit = fadeOut(animationSpec = spring(stiffness = Spring.StiffnessMedium)) +
                slideOutVertically(animationSpec = spring(stiffness = Spring.StiffnessMedium)) { it / 2 }
        ) {
            if (activeLens != null) {
                LiquidGlassContainer(
                    shape = LiquidGlassDefaults.PillShape,
                    modifier = Modifier
                        .padding(bottom = 8.dp)
                        .widthIn(max = 360.dp)
                        .fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier.width(44.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            LensChipLabel(
                                text = String.format(Locale.US, "%.1fx", activeZoomRatio),
                                color = LucumBlue
                            )
                        }
                        Slider(
                            value = activeZoomRatio.coerceIn(activeLens.minZoom, activeLens.maxZoom),
                            onValueChange = onZoomChange,
                            valueRange = activeLens.minZoom..activeLens.maxZoom.coerceAtMost(10f),
                            colors = SliderDefaults.colors(
                                thumbColor = LucumBlue,
                                activeTrackColor = LucumBlue
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("zoom_slider")
                        )
                    }
                }
            }
        }

        // Right-aligned row: expandable Macro/Zoom glass pill slides cleanly out to the left of the circular toggle
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End
        ) {
            AnimatedVisibility(
                visible = isExpanded,
                enter = fadeIn(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) +
                    expandHorizontally(
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioLowBouncy,
                            stiffness = Spring.StiffnessMediumLow
                        ),
                        expandFrom = Alignment.End
                    ),
                exit = fadeOut(animationSpec = spring(stiffness = Spring.StiffnessMedium)) +
                    shrinkHorizontally(
                        animationSpec = spring(stiffness = Spring.StiffnessMedium),
                        shrinkTowards = Alignment.End
                    ),
                modifier = Modifier
                    .weight(1f, fill = false)
                    .padding(end = 8.dp)
            ) {
                LiquidGlassContainer(
                    shape = LiquidGlassDefaults.PillShape,
                    modifier = Modifier
                        .height(LensControlDefaults.ExpandedPillHeight)
                        .testTag("lens_zoom_expanded_pill")
                ) {
                    Row(
                        modifier = Modifier
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val macroLens = if (!isFrontCameraSelected) {
                            availableBackLenses.firstOrNull { it.lensType == LensType.MACRO }
                        } else null
                        val isMacroActive = activeLens?.lensType == LensType.MACRO

                        // Macro option (when supported by hardware rear macro lens)
                        if (macroLens != null) {
                            LensOptionChip(
                                label = "Macro",
                                selected = isMacroActive,
                                enabled = !isRecordingVideo,
                                onClick = { onSelectLens(macroLens) },
                                testTag = "lens_pill_${macroLens.idKey}"
                            )
                        }

                        if (isFrontCameraSelected) {
                            // Front camera: keep zoom dial toggle clean without back-only focal/macro chips
                            LensOptionChip(
                                label = String.format(Locale.US, "%.1fx", activeZoomRatio),
                                selected = showZoomSlider,
                                enabled = true,
                                onClick = onToggleZoomSlider,
                                testTag = "zoom_toggle_pill"
                            )
                        } else if (currentMode.isVideoMode) {
                            // Video modes (Video, Pro Video, Slow-Motion): strictly 1x..10x integer steps
                            val steps = videoZoomPresets.ifEmpty {
                                val minZ = activeLens?.minZoom ?: 1.0f
                                val maxZ = activeLens?.maxZoom ?: 10.0f
                                ZoomPresetHelper.buildVideoZoomPresets(minZ, maxZ)
                            }
                            val activeMultiplier = ZoomPresetHelper.findActiveVideoZoomMultiplier(
                                steps = steps,
                                activeZoomRatio = activeZoomRatio,
                                isMacroActive = isMacroActive
                            )
                            steps.forEach { step ->
                                LensOptionChip(
                                    label = step.label,
                                    selected = activeMultiplier == step.multiplier,
                                    enabled = step.isWithinHardwareMax,
                                    onClick = { onApplyVideoZoomStep(step) },
                                    testTag = "video_zoom_${step.multiplier}x"
                                )
                            }
                        } else {
                            // Photo modes (Photo, Pro Photo, Portrait, Night, etc.): strictly 24mm..85mm
                            val activeTargetMm = ZoomPresetHelper.findActivePhotoPresetTargetMm(
                                presets = focalLengthPresets,
                                activeZoomRatio = activeZoomRatio,
                                activeLensCameraId = activeLens?.cameraId,
                                isMacroActive = isMacroActive
                            )
                            focalLengthPresets.forEach { preset ->
                                LensOptionChip(
                                    label = preset.label,
                                    selected = activeTargetMm == preset.targetMm,
                                    enabled = !isRecordingVideo,
                                    onClick = { onApplyFocalPreset(preset) },
                                    testTag = "focal_preset_${preset.targetMm}mm"
                                )
                            }
                        }
                    }
                }
            }

            // Right-side compact circular Liquid Glass lens/aperture toggle (42.dp visual inside 48.dp touch target)
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .size(LensControlDefaults.ToggleTouchSize)
                    .clip(CircleShape)
                    .semantics {
                        contentDescription = if (isExpanded) {
                            "Collapse lens and zoom controls"
                        } else {
                            "Expand lens and zoom controls"
                        }
                    }
                    .clickable(onClick = onToggleExpanded)
                    .testTag("lens_zoom_toggle_button"),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(LensControlDefaults.ToggleVisualSize)
                        .then(
                            if (isExpanded) {
                                Modifier.liquidGlassActive(shape = CircleShape)
                            } else {
                                Modifier.liquidGlass(shape = CircleShape)
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    ApertureLensRingIcon(
                        color = LucumPrimaryText,
                        modifier = Modifier
                            .size(20.dp)
                            .graphicsLayer {
                                rotationZ = iconRotation
                                scaleX = iconScale
                                scaleY = iconScale
                            }
                    )
                }
            }
        }
    }
}

@Composable
private fun LensOptionChip(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    val chipScale by animateFloatAsState(
        targetValue = if (selected) 1.03f else 1.0f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "lensChipScale"
    )
    val contentColor = when {
        !enabled -> LucumPrimaryText.copy(alpha = LensControlDefaults.DisabledChipAlpha)
        selected -> LucumPrimaryText
        else -> LucumPrimaryText.copy(alpha = 0.88f)
    }

    Box(
        modifier = Modifier
            .scale(chipScale)
            .height(LensControlDefaults.ChipHeight)
            .widthIn(min = LensControlDefaults.ChipMinWidth)
            .then(
                if (selected) {
                    Modifier.liquidGlassActive(shape = LiquidGlassDefaults.PillShape)
                } else {
                    Modifier
                        .clip(LiquidGlassDefaults.PillShape)
                        .background(LensControlDefaults.InactiveChipTint)
                }
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = LensControlDefaults.ChipHorizontalPadding)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        LensChipLabel(
            text = label,
            color = contentColor
        )
    }
}

@Composable
private fun LensChipLabel(
    text: String,
    color: Color
) {
    Text(
        text = text,
        color = color,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Clip,
        textAlign = TextAlign.Center,
        style = TextStyle(
            fontSize = LensControlDefaults.ChipTextSize,
            lineHeight = LensControlDefaults.ChipLineHeight,
            fontWeight = LensControlDefaults.ChipFontWeight,
            textAlign = TextAlign.Center,
            platformStyle = PlatformTextStyle(includeFontPadding = false)
        )
    )
}

/**
 * Minimalist custom camera lens / aperture ring vector icon drawn in crisp white
 * (no star or sparkle shapes).
 */
@Composable
private fun ApertureLensRingIcon(
    modifier: Modifier = Modifier,
    color: Color = LucumPrimaryText
) {
    Canvas(modifier = modifier) {
        val cx = size.width * 0.5f
        val cy = size.height * 0.5f
        val outerRadius = (minOf(size.width, size.height) * 0.44f).coerceAtLeast(1f)
        val innerRadius = outerRadius * 0.40f
        val outerStroke = 1.55.dp.toPx()
        val bladeStroke = 1.2.dp.toPx()

        // Outer lens barrel ring
        drawCircle(
            color = color,
            radius = outerRadius,
            center = Offset(cx, cy),
            style = Stroke(width = outerStroke)
        )

        // Inner iris ring
        drawCircle(
            color = color,
            radius = innerRadius,
            center = Offset(cx, cy),
            style = Stroke(width = bladeStroke)
        )

        // 6 subtle tangential aperture blades from the iris ring to the outer lens ring
        val bladeCount = 6
        val tangentOffsetRad = PI / 4.2
        for (i in 0 until bladeCount) {
            val baseAngle = (2.0 * PI * i) / bladeCount
            val startX = cx + (cos(baseAngle) * innerRadius).toFloat()
            val startY = cy + (sin(baseAngle) * innerRadius).toFloat()
            val endAngle = baseAngle + tangentOffsetRad
            val endX = cx + (cos(endAngle) * outerRadius).toFloat()
            val endY = cy + (sin(endAngle) * outerRadius).toFloat()
            drawLine(
                color = color.copy(alpha = 0.92f),
                start = Offset(startX, startY),
                end = Offset(endX, endY),
                strokeWidth = bladeStroke,
                cap = StrokeCap.Round
            )
        }
    }
}
