package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.FlipCameraAndroid
import androidx.compose.material.icons.outlined.RawOn
import androidx.compose.material.icons.outlined.Vibration
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.LucumPreferences
import com.example.domain.model.CameraLensInfo
import com.example.domain.model.CaptureAspectRatio
import com.example.domain.model.VideoQualityHelper
import com.example.domain.model.VideoQualityProfile
import com.example.domain.model.VideoResolutionOption
import com.example.ui.theme.InterFontFamily
import com.example.ui.theme.LucumBlue
import com.example.ui.theme.LucumLiquidGlassBase
import com.example.ui.theme.LucumLiquidGlassSheen
import com.example.ui.theme.LucumPrimaryText
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Shared styling tokens for the iOS-inspired Liquid Glass Settings bottom sheet.
 * Uses cached lightweight gradients via [LiquidGlassContainer] with zero real-time blur overhead.
 */
object SettingsSheetDefaults {
    val TopCornerRadius = 28.dp
    val SheetShape = RoundedCornerShape(
        topStart = TopCornerRadius,
        topEnd = TopCornerRadius,
        bottomStart = 0.dp,
        bottomEnd = 0.dp
    )
    val InnerCardShape = RoundedCornerShape(18.dp)
    val SegmentedContainerShape = RoundedCornerShape(16.dp)
    val SegmentedPillShape = RoundedCornerShape(12.dp)
    val HandleWidth = 36.dp
    val HandleHeight = 4.dp
    val CloseVisualSize = 36.dp
    val DismissDragThreshold = 96.dp
    const val DISMISS_VELOCITY_PX = 750f

    val InnerGlassFill: Color = LucumLiquidGlassBase.copy(alpha = 0.16f)
    val InnerGlassBorder: Color = LucumLiquidGlassSheen.copy(alpha = 0.22f)
    val DividerColor: Color = LucumLiquidGlassSheen.copy(alpha = 0.10f)
    val SheetTintAlpha = 0.42f
    val ScrimColor: Color = Color.Black.copy(alpha = 0.42f)

    val TitleStyle = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 22.sp,
        letterSpacing = (-0.2).sp,
        platformStyle = PlatformTextStyle(includeFontPadding = false)
    )
    val SectionHeaderStyle = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.5.sp,
        platformStyle = PlatformTextStyle(includeFontPadding = false)
    )
    val RowTitleStyle = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 14.5.sp,
        lineHeight = 19.sp,
        platformStyle = PlatformTextStyle(includeFontPadding = false)
    )
    val RowSubtitleStyle = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        platformStyle = PlatformTextStyle(includeFontPadding = false)
    )
    val PillLabelStyle = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 16.sp,
        textAlign = TextAlign.Center,
        fontFeatureSettings = "tnum",
        platformStyle = PlatformTextStyle(includeFontPadding = false)
    )
}

@Composable
fun SettingsBottomSheet(
    visible: Boolean,
    prefs: LucumPreferences,
    activeLens: CameraLensInfo?,
    onSelectAspectRatio: (CaptureAspectRatio) -> Unit,
    onSelectVideoQuality: (VideoQualityProfile, Int) -> Unit,
    onToggleHapticFeedback: (Boolean) -> Unit,
    onToggleRawDng: (Boolean) -> Unit,
    onToggleMirrorFront: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val dismissThresholdPx = with(density) { SettingsSheetDefaults.DismissDragThreshold.toPx() }
    val dragOffsetY = remember { Animatable(0f) }

    LaunchedEffect(visible) {
        if (visible) {
            dragOffsetY.snapTo(0f)
        }
    }

    BackHandler(enabled = visible) {
        onDismiss()
    }

    Box(modifier = modifier.fillMaxSize()) {
        // Dimmed tap-outside scrim
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)),
            exit = fadeOut(animationSpec = spring(stiffness = Spring.StiffnessMedium)),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(SettingsSheetDefaults.ScrimColor)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss
                    )
                    .semantics { contentDescription = "Dismiss settings" }
                    .testTag("settings_sheet_scrim")
            )
        }

        // Sliding Liquid Glass bottom sheet
        AnimatedVisibility(
            visible = visible,
            enter = slideInVertically(
                initialOffsetY = { it },
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioLowBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            ) + fadeIn(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)),
            exit = slideOutVertically(
                targetOffsetY = { it },
                animationSpec = spring(stiffness = Spring.StiffnessMedium)
            ) + fadeOut(animationSpec = spring(stiffness = Spring.StiffnessMedium)),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            BoxWithConstraints(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.BottomCenter
            ) {
                val maxSheetHeight = maxHeight * 0.84f

                val dragState = rememberDraggableState { delta ->
                    scope.launch {
                        val next = (dragOffsetY.value + delta).coerceAtLeast(0f)
                        dragOffsetY.snapTo(next)
                    }
                }

                LiquidGlassContainer(
                    shape = SettingsSheetDefaults.SheetShape,
                    contentAlignment = Alignment.TopCenter,
                    darkTintAlpha = SettingsSheetDefaults.SheetTintAlpha,
                    sheenTopAlpha = 0.14f,
                    sheenBottomAlpha = 0.03f,
                    borderWidth = LiquidGlassDefaults.BorderWidth,
                    includeReadabilityScrim = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 580.dp)
                        .heightIn(max = maxSheetHeight)
                        .offset { IntOffset(0, dragOffsetY.value.roundToInt()) }
                        // Absorb taps inside the sheet so they never bubble through to the scrim.
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {}
                        )
                        .draggable(
                            orientation = Orientation.Vertical,
                            state = dragState,
                            onDragStopped = { velocity ->
                                if (dragOffsetY.value > dismissThresholdPx ||
                                    velocity > SettingsSheetDefaults.DISMISS_VELOCITY_PX
                                ) {
                                    onDismiss()
                                } else {
                                    scope.launch {
                                        dragOffsetY.animateTo(
                                            targetValue = 0f,
                                            animationSpec = spring(
                                                dampingRatio = Spring.DampingRatioMediumBouncy,
                                                stiffness = Spring.StiffnessMediumLow
                                            )
                                        )
                                    }
                                }
                            }
                        )
                        .testTag("settings_bottom_sheet")
                ) {
                    SettingsSheetContent(
                        prefs = prefs,
                        activeLens = activeLens,
                        onSelectAspectRatio = onSelectAspectRatio,
                        onSelectVideoQuality = onSelectVideoQuality,
                        onToggleHapticFeedback = onToggleHapticFeedback,
                        onToggleRawDng = onToggleRawDng,
                        onToggleMirrorFront = onToggleMirrorFront,
                        onDismiss = onDismiss
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsSheetContent(
    prefs: LucumPreferences,
    activeLens: CameraLensInfo?,
    onSelectAspectRatio: (CaptureAspectRatio) -> Unit,
    onSelectVideoQuality: (VideoQualityProfile, Int) -> Unit,
    onToggleHapticFeedback: (Boolean) -> Unit,
    onToggleRawDng: (Boolean) -> Unit,
    onToggleMirrorFront: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val haptics = LocalHapticFeedback.current
    val fireSelectionHaptic: () -> Unit = {
        if (prefs.hapticFeedbackEnabled) {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    val supportedQualities = activeLens?.supportedVideoQualities.orEmpty()
    val safeSelection = VideoQualityHelper.resolveSafeVideoSelection(
        supportedQualities = supportedQualities,
        desiredWidth = prefs.selectedVideoWidth,
        desiredHeight = prefs.selectedVideoHeight,
        desiredFps = prefs.selectedVideoFps
    )
    val unavailableVideoHint = VideoQualityHelper.buildUnavailableHint(
        supportedQualities = supportedQualities,
        activeResolution = safeSelection.resolution
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(top = 10.dp, bottom = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Minimalist centered drag handle pill
        Box(
            modifier = Modifier
                .width(SettingsSheetDefaults.HandleWidth)
                .height(SettingsSheetDefaults.HandleHeight)
                .clip(CircleShape)
                .background(LucumLiquidGlassSheen.copy(alpha = 0.34f))
                .testTag("settings_drag_handle")
        )

        Spacer(Modifier.height(10.dp))

        // Header row: Settings title + circular glass close button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Settings",
                style = SettingsSheetDefaults.TitleStyle,
                color = LucumPrimaryText.copy(alpha = 0.96f),
                maxLines = 1,
                softWrap = false
            )
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onDismiss)
                    .semantics {
                        contentDescription = "Close settings"
                        role = Role.Button
                    }
                    .testTag("settings_close_button"),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(SettingsSheetDefaults.CloseVisualSize)
                        .clip(CircleShape)
                        .background(SettingsSheetDefaults.InnerGlassFill)
                        .border(0.9.dp, SettingsSheetDefaults.InnerGlassBorder, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = null,
                        tint = LucumPrimaryText.copy(alpha = 0.90f),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        Spacer(Modifier.height(6.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 1. PHOTO QUALITY (Aspect Ratio: 4:3, 16:9, 1:1)
            SettingsSection(title = "PHOTO QUALITY") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Aspect Ratio",
                        style = SettingsSheetDefaults.RowTitleStyle,
                        color = LucumPrimaryText.copy(alpha = 0.94f),
                        maxLines = 1,
                        softWrap = false
                    )

                    ScrollableSegmentedGlassRow(
                        items = CaptureAspectRatio.entries,
                        labelOf = { it.label },
                        isSelected = { prefs.captureAspectRatio == it },
                        testTagOf = { "settings_aspect_${it.name.lowercase()}" },
                        onSelect = { ratio ->
                            fireSelectionHaptic()
                            onSelectAspectRatio(ratio)
                        }
                    )
                }
            }

            // 2. VIDEO QUALITY (Hardware-Safe: 1080p / 4K + 24 / 30 / 60 fps)
            SettingsSection(title = "VIDEO QUALITY") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Resolution",
                            style = SettingsSheetDefaults.RowTitleStyle,
                            color = LucumPrimaryText.copy(alpha = 0.94f),
                            maxLines = 1,
                            softWrap = false
                        )
                        SegmentedGlassRow(
                            items = VideoResolutionOption.entries,
                            labelOf = { it.label },
                            isSelected = { safeSelection.resolution == it },
                            isEnabled = {
                                VideoQualityHelper.isResolutionSupported(supportedQualities, it)
                            },
                            testTagOf = { "settings_video_res_${it.label.lowercase()}" },
                            onSelect = { resOption ->
                                val targetProfile = VideoQualityHelper.findProfileForResolution(
                                    supportedQualities,
                                    resOption
                                ) ?: return@SegmentedGlassRow
                                val safeFps = VideoQualityHelper.clampFps(
                                    desiredFps = prefs.selectedVideoFps,
                                    supportedFps = targetProfile.supportedFps.filter {
                                        it in VideoQualityHelper.fpsOptions
                                    }.ifEmpty { targetProfile.supportedFps }
                                )
                                fireSelectionHaptic()
                                onSelectVideoQuality(targetProfile, safeFps)
                            }
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Frame Rate (FPS)",
                            style = SettingsSheetDefaults.RowTitleStyle,
                            color = LucumPrimaryText.copy(alpha = 0.94f),
                            maxLines = 1,
                            softWrap = false
                        )
                        SegmentedGlassRow(
                            items = VideoQualityHelper.fpsOptions,
                            labelOf = { "$it" },
                            isSelected = { safeSelection.fps == it },
                            isEnabled = { fps ->
                                VideoQualityHelper.isFpsSupported(
                                    supportedQualities = supportedQualities,
                                    option = safeSelection.resolution,
                                    fps = fps
                                )
                            },
                            testTagOf = { "settings_video_fps_$it" },
                            onSelect = { fps ->
                                val targetProfile = safeSelection.profile
                                    ?: VideoQualityHelper.findProfileForResolution(
                                        supportedQualities,
                                        safeSelection.resolution
                                    )
                                    ?: return@SegmentedGlassRow
                                fireSelectionHaptic()
                                onSelectVideoQuality(targetProfile, fps)
                            }
                        )
                    }

                    if (unavailableVideoHint != null) {
                        Text(
                            text = unavailableVideoHint,
                            style = SettingsSheetDefaults.RowSubtitleStyle,
                            color = LucumPrimaryText.copy(alpha = 0.62f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // 3. CAMERA PREFERENCES & TACTILE FEEL
            val rawSupported = activeLens?.supportsRawDng == true
            SettingsSection(title = "CAMERA PREFERENCES") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    SettingsToggleRow(
                        icon = Icons.Outlined.Vibration,
                        title = "Haptic Feedback",
                        subtitle = "Subtle vibration on shutter, presets & sliders",
                        checked = prefs.hapticFeedbackEnabled,
                        enabled = true,
                        testTag = "settings_toggle_haptics",
                        onCheckedChange = { enabled ->
                            if (enabled) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            onToggleHapticFeedback(enabled)
                        }
                    )
                    HorizontalDivider(
                        color = SettingsSheetDefaults.DividerColor,
                        thickness = 0.75.dp,
                        modifier = Modifier.padding(horizontal = 14.dp)
                    )
                    SettingsToggleRow(
                        icon = Icons.Outlined.RawOn,
                        title = "RAW / DNG Capture",
                        subtitle = if (rawSupported) {
                            "Save uncompressed DNG alongside JPEG"
                        } else {
                            "Not supported on active lens"
                        },
                        checked = prefs.rawDngEnabled && rawSupported,
                        enabled = rawSupported,
                        testTag = "settings_toggle_raw",
                        onCheckedChange = { enabled ->
                            fireSelectionHaptic()
                            onToggleRawDng(enabled)
                        }
                    )
                    HorizontalDivider(
                        color = SettingsSheetDefaults.DividerColor,
                        thickness = 0.75.dp,
                        modifier = Modifier.padding(horizontal = 14.dp)
                    )
                    SettingsToggleRow(
                        icon = Icons.Outlined.FlipCameraAndroid,
                        title = "Mirror Front Camera",
                        subtitle = "Flip selfies horizontally when saving",
                        checked = prefs.mirrorFrontSelfie,
                        enabled = true,
                        testTag = "settings_toggle_mirror_front",
                        onCheckedChange = { enabled ->
                            fireSelectionHaptic()
                            onToggleMirrorFront(enabled)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsSection(
    title: String,
    content: @Composable () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = title,
            style = SettingsSheetDefaults.SectionHeaderStyle,
            color = LucumPrimaryText.copy(alpha = 0.64f),
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(SettingsSheetDefaults.InnerCardShape)
                .background(SettingsSheetDefaults.InnerGlassFill)
                .border(0.9.dp, SettingsSheetDefaults.InnerGlassBorder, SettingsSheetDefaults.InnerCardShape)
        ) {
            content()
        }
    }
}

@Composable
private fun <T> SegmentedGlassRow(
    items: List<T>,
    labelOf: (T) -> String,
    isSelected: (T) -> Boolean,
    isEnabled: (T) -> Boolean,
    testTagOf: (T) -> String,
    labelStyle: TextStyle = SettingsSheetDefaults.PillLabelStyle,
    onSelect: (T) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(SettingsSheetDefaults.SegmentedContainerShape)
            .background(LucumLiquidGlassBase.copy(alpha = 0.22f))
            .border(0.8.dp, SettingsSheetDefaults.InnerGlassBorder, SettingsSheetDefaults.SegmentedContainerShape)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        items.forEach { item ->
            val selected = isSelected(item)
            val enabled = isEnabled(item)
            val bgColor by animateColorAsState(
                targetValue = if (selected) LucumBlue.copy(alpha = 0.88f) else Color.Transparent,
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                label = "segmentBg"
            )
            val borderColor by animateColorAsState(
                targetValue = if (selected) LucumLiquidGlassSheen.copy(alpha = 0.38f) else Color.Transparent,
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                label = "segmentBorder"
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .minimumInteractiveComponentSize()
                    .height(38.dp)
                    .clip(SettingsSheetDefaults.SegmentedPillShape)
                    .background(bgColor)
                    .border(0.8.dp, borderColor, SettingsSheetDefaults.SegmentedPillShape)
                    .alpha(if (enabled) 1f else 0.36f)
                    .semantics {
                        this.selected = selected
                        role = Role.RadioButton
                    }
                    .clickable(enabled = enabled) { onSelect(item) }
                    .testTag(testTagOf(item)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = labelOf(item),
                    style = labelStyle,
                    color = if (selected) {
                        LucumPrimaryText
                    } else {
                        LucumPrimaryText.copy(alpha = if (enabled) 0.84f else 0.60f)
                    },
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip
                )
            }
        }
    }
}

@Composable
private fun <T> ScrollableSegmentedGlassRow(
    items: List<T>,
    labelOf: (T) -> String,
    isSelected: (T) -> Boolean,
    testTagOf: (T) -> String,
    onSelect: (T) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(SettingsSheetDefaults.SegmentedContainerShape)
            .background(LucumLiquidGlassBase.copy(alpha = 0.22f))
            .border(0.8.dp, SettingsSheetDefaults.InnerGlassBorder, SettingsSheetDefaults.SegmentedContainerShape)
            .horizontalScroll(rememberScrollState())
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        items.forEach { item ->
            val selected = isSelected(item)
            val bgColor by animateColorAsState(
                targetValue = if (selected) LucumBlue.copy(alpha = 0.88f) else Color.Transparent,
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                label = "scrollSegmentBg"
            )
            val borderColor by animateColorAsState(
                targetValue = if (selected) LucumLiquidGlassSheen.copy(alpha = 0.38f) else Color.Transparent,
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                label = "scrollSegmentBorder"
            )

            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .widthIn(min = 52.dp)
                    .height(38.dp)
                    .clip(SettingsSheetDefaults.SegmentedPillShape)
                    .background(bgColor)
                    .border(0.8.dp, borderColor, SettingsSheetDefaults.SegmentedPillShape)
                    .semantics {
                        this.selected = selected
                        role = Role.RadioButton
                    }
                    .clickable { onSelect(item) }
                    .padding(horizontal = 12.dp)
                    .testTag(testTagOf(item)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = labelOf(item),
                    style = SettingsSheetDefaults.PillLabelStyle,
                    color = if (selected) LucumPrimaryText else LucumPrimaryText.copy(alpha = 0.84f),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip
                )
            }
        }
    }
}

@Composable
private fun SettingsToggleRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .alpha(if (enabled) 1f else 0.48f)
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .semantics {
                role = Role.Switch
                toggleableState = if (checked) ToggleableState.On else ToggleableState.Off
            }
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (checked && enabled) LucumBlue else LucumPrimaryText.copy(alpha = 0.82f),
            modifier = Modifier.size(20.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = SettingsSheetDefaults.RowTitleStyle,
                color = LucumPrimaryText.copy(alpha = 0.94f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = SettingsSheetDefaults.RowSubtitleStyle,
                color = LucumPrimaryText.copy(alpha = 0.62f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        LiquidGlassSwitch(
            checked = checked,
            enabled = enabled
        )
    }
}

/**
 * Sleek iOS-style Liquid Glass toggle switch with smooth spring thumb translation
 * and crisp specular rim. Visual indicator sits inside the row's 48.dp+ touch target.
 */
@Composable
private fun LiquidGlassSwitch(
    checked: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier
) {
    val trackWidth = 50.dp
    val trackHeight = 29.dp
    val thumbSize = 23.dp
    val padding = 3.dp

    val thumbOffsetX by animateDpAsState(
        targetValue = if (checked) trackWidth - thumbSize - padding else padding,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "glassSwitchThumb"
    )
    val trackColor by animateColorAsState(
        targetValue = when {
            checked && enabled -> LucumBlue.copy(alpha = 0.88f)
            else -> LucumLiquidGlassSheen.copy(alpha = 0.16f)
        },
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "glassSwitchTrack"
    )
    val borderColor by animateColorAsState(
        targetValue = if (checked && enabled) {
            LucumLiquidGlassSheen.copy(alpha = 0.42f)
        } else {
            LucumLiquidGlassSheen.copy(alpha = 0.24f)
        },
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "glassSwitchBorder"
    )

    Box(
        modifier = modifier
            .size(width = trackWidth, height = trackHeight)
            .clip(CircleShape)
            .background(trackColor)
            .border(0.9.dp, borderColor, CircleShape)
    ) {
        Box(
            modifier = Modifier
                .offset(x = thumbOffsetX, y = padding)
                .size(thumbSize)
                .clip(CircleShape)
                .background(LucumPrimaryText.copy(alpha = if (enabled) 0.96f else 0.72f))
                .border(0.6.dp, Color.White.copy(alpha = 0.65f), CircleShape)
        )
    }
}
