package com.example.ui

import android.graphics.SurfaceTexture
import android.view.TextureView
import androidx.camera.core.MeteringPointFactory
import androidx.camera.core.Preview
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.FlashAuto
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.aperture.ApertureControlMode
import com.example.camera.CameraGlRenderer
import com.example.camera.LuminanceHistogramData
import com.example.camera.PreviewColorEffectHelper
import com.example.data.SettingsRepository
import com.example.grid.ProGridController
import com.example.video.VideoPlaybackGuard
import com.example.config.CameraLabConfig
import com.example.domain.model.CameraLensInfo
import com.example.domain.model.CameraMode
import com.example.domain.model.CaptureAspectRatio
import com.example.domain.model.FocalLengthPreset
import com.example.domain.model.FocusFeedbackState
import com.example.domain.model.GridOverlayOption
import com.example.domain.model.GridStyle
import com.example.domain.model.ImageEnhancementSettings
import com.example.domain.model.LutTargetScope
import com.example.domain.model.ManualCameraSettings
import com.example.domain.model.PhotoColorMode
import com.example.domain.model.PhotoFilterPreset
import com.example.domain.model.TimerOption
import com.example.domain.model.VideoColorProfile
import com.example.domain.model.VideoFilterPreset
import com.example.domain.model.VideoQualityProfile
import com.example.ui.components.AeAfLockBadgePill
import com.example.ui.components.CollapsibleLensZoomControl
import com.example.ui.components.ColorFilterLutSheet
import com.example.ui.components.CompositionGridOverlay
import com.example.ui.components.FocusExposureOverlay
import com.example.ui.components.GridHorizonSubPill
import com.example.ui.components.LiquidGlassContainer
import com.example.ui.components.LiquidGlassDefaults
import com.example.ui.components.LiquidGlassShutterButton
import com.example.ui.components.LiveHistogramView
import com.example.ui.components.ProControlsPanel
import com.example.ui.components.SettingsBottomSheet
import com.example.ui.components.VirtualHorizonOverlay
import com.example.ui.components.formatExposureShort
import com.example.ui.components.liquidGlass
import com.example.ui.components.liquidGlassActive
import kotlinx.coroutines.flow.StateFlow
import com.example.ui.theme.LucumBackground
import com.example.ui.theme.LucumBlue
import com.example.ui.theme.LucumGlassBorder
import com.example.ui.theme.LucumGlassDarkPill
import com.example.ui.theme.LucumGlassPill
import com.example.ui.theme.LucumGlassSurface
import com.example.ui.theme.LucumGlassTint
import com.example.ui.theme.LucumLiquidGlassSheen
import com.example.ui.theme.LucumPrimaryText
import com.example.ui.theme.LucumPrivacyGreen
import com.example.ui.theme.LucumSecondaryBackground
import com.example.ui.theme.LucumSecondaryText
import com.example.ui.theme.LucumWarningAmber
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun CameraScreen(
    uiState: CameraUiState,
    liveHistogramFlow: StateFlow<LuminanceHistogramData>,
    usesCameraXPipeline: Boolean,
    glRenderer: CameraGlRenderer,
    onCameraXPreviewReady: (LifecycleOwner, Preview.SurfaceProvider) -> Unit,
    onCameraXPreviewCleared: () -> Unit,
    onSurfaceAvailable: (SurfaceTexture, Int, Int) -> Unit,
    onSurfaceSizeChanged: (Int, Int) -> Unit,
    onSurfaceDestroyed: () -> Unit,
    onRequestCameraPermission: () -> Unit,
    onRequestAudioPermission: () -> Unit,
    onSelectMode: (CameraMode) -> Unit,
    onSelectLens: (CameraLensInfo) -> Unit,
    onApplyFocalPreset: (FocalLengthPreset) -> Unit,
    onApplyVideoZoomStep: (com.example.camera.ZoomPresetHelper.VideoZoomPreset) -> Unit,
    onZoomChange: (Float) -> Unit,
    onTapFocus: (Float, Float, MeteringPointFactory?, Float, Float) -> Unit,
    onLongPressFocus: (Float, Float, MeteringPointFactory?, Float, Float) -> Unit,
    onUnlockAeAfLock: () -> Unit,
    onEvIndexChange: (Int) -> Unit,
    onEvDragActiveChanged: (Boolean) -> Unit,
    onShutterClick: () -> Unit,
    onCancelTimer: () -> Unit,
    onTogglePauseVideo: () -> Unit,
    onSwitchFrontBack: () -> Unit,
    onCycleFlash: () -> Unit,
    onCycleTimer: () -> Unit,
    onSelectGrid: (GridOverlayOption) -> Unit,
    onToggleTelemetry: () -> Unit,
    onOpenGallery: () -> Unit,
    onOpenSettings: () -> Unit,
    onUpdateManual: ((ManualCameraSettings) -> ManualCameraSettings) -> Unit,
    onResetManual: () -> Unit,
    onSelectPhotoColorMode: (PhotoColorMode, Float) -> Unit,
    onSelectPhotoFilter: (PhotoFilterPreset, Float) -> Unit,
    onSelectVideoProfile: (VideoColorProfile, Float) -> Unit,
    onSelectVideoFilter: (VideoFilterPreset, Float) -> Unit,
    onSelectVideoLut: (String?, Float) -> Unit,
    onRequestImportCube: (LutTargetScope) -> Unit,
    onUpdateEnhancement: ((ImageEnhancementSettings) -> ImageEnhancementSettings) -> Unit,
    onUpdateCaptureAspectRatio: (CaptureAspectRatio) -> Unit,
    onUpdateVideoQuality: (VideoQualityProfile, Int) -> Unit,
    onUpdateHapticFeedback: (Boolean) -> Unit,
    onUpdateRawDng: (Boolean) -> Unit,
    onUpdateMirrorFront: (Boolean) -> Unit,
    onSelectGridStyle: (GridStyle) -> Unit,
    onSelectProGridStyle: (CameraLabConfig.GridStyle) -> Unit,
    onToggleQuickGrid: () -> Unit,
    onToggleHorizon: () -> Unit,
    onToggleCenterMark: () -> Unit,
    onSelectManualAperture: (Float) -> Unit,
    onSetApertureAuto: () -> Unit,
    onDismissBanner: () -> Unit
) {
    var showStudioSheet by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var showProOverlayInNonPro by remember { mutableStateOf(false) }
    var isLensMenuExpanded by remember { mutableStateOf(false) }
    var showZoomSlider by remember { mutableStateOf(false) }
    var isQuickControlsExpanded by remember { mutableStateOf(false) }
    var isGridSubPillExpanded by remember { mutableStateOf(false) }
    var isApertureMenuExpanded by remember { mutableStateOf(false) }
    var showGridMenu by remember { mutableStateOf(false) }
    var shutterFlashAlpha by remember { mutableFloatStateOf(0f) }
    var lastSliderHapticMs by remember { mutableStateOf(0L) }
    val haptics = LocalHapticFeedback.current
    val triggerSliderHaptic: () -> Unit = {
        if (uiState.prefs.hapticFeedbackEnabled) {
            val now = android.os.SystemClock.uptimeMillis()
            if (now - lastSliderHapticMs >= 65L) {
                lastSliderHapticMs = now
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            }
        }
    }
    val triggerPresetHaptic: () -> Unit = {
        if (uiState.prefs.hapticFeedbackEnabled) {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    LaunchedEffect(uiState.shutterBlinkToken) {
        if (uiState.shutterBlinkToken > 0L) {
            shutterFlashAlpha = 0.55f
            kotlinx.coroutines.delay(90)
            shutterFlashAlpha = 0f
        }
    }

    LaunchedEffect(uiState.currentMode) {
        if (uiState.currentMode != CameraMode.PORTRAIT) {
            isApertureMenuExpanded = false
        }
    }

    LaunchedEffect(uiState.statusBanner) {
        if (uiState.statusBanner != null) {
            kotlinx.coroutines.delay(2600)
            onDismissBanner()
        }
    }

    val animatedFlashAlpha by animateFloatAsState(targetValue = shutterFlashAlpha, label = "shutterFlash")

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(LucumBackground)
    ) {
        // 1. FULL-BLEED EDGE-TO-EDGE LIVE VIEWFINDER
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            val viewW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
            val viewH = constraints.maxHeight.toFloat().coerceAtLeast(1f)

            if (uiState.hasCameraPermission) {
                val lifecycleOwner = LocalLifecycleOwner.current
                var previewViewRef by remember { mutableStateOf<PreviewView?>(null) }

                if (usesCameraXPipeline) {
                    DisposableEffect(lifecycleOwner) {
                        onDispose {
                            previewViewRef = null
                            onCameraXPreviewCleared()
                        }
                    }
                    LaunchedEffect(
                        uiState.liveColorParams,
                        uiState.portraitBlurState,
                        uiState.prefs.enhancement.portraitBlurStrength,
                        previewViewRef
                    ) {
                        previewViewRef?.let { pv ->
                            PreviewColorEffectHelper.applyToPreviewView(
                                previewView = pv,
                                params = uiState.liveColorParams,
                                portraitState = uiState.portraitBlurState,
                                portraitBlurStrength = uiState.prefs.enhancement.portraitBlurStrength
                            )
                        }
                    }
                    AndroidView(
                        factory = { ctx ->
                            PreviewView(ctx).apply {
                                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                                scaleType = PreviewView.ScaleType.FILL_CENTER
                            }.also { pv ->
                                previewViewRef = pv
                                pv.post {
                                    if (previewViewRef === pv &&
                                        lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                                    ) {
                                        onCameraXPreviewReady(lifecycleOwner, pv.surfaceProvider)
                                    }
                                }
                            }
                        },
                        update = { pv ->
                            PreviewColorEffectHelper.applyToPreviewView(
                                previewView = pv,
                                params = uiState.liveColorParams,
                                portraitState = uiState.portraitBlurState,
                                portraitBlurStrength = uiState.prefs.enhancement.portraitBlurStrength
                            )
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(uiState.activeLens?.idKey, previewViewRef) {
                                detectTapGestures(
                                    onTap = { offset ->
                                        if (isQuickControlsExpanded || isGridSubPillExpanded || isLensMenuExpanded || isApertureMenuExpanded) {
                                            isQuickControlsExpanded = false
                                            isGridSubPillExpanded = false
                                            isApertureMenuExpanded = false
                                            showGridMenu = false
                                            isLensMenuExpanded = false
                                            showZoomSlider = false
                                        } else {
                                            onTapFocus(
                                                (offset.x / viewW).coerceIn(0f, 1f),
                                                (offset.y / viewH).coerceIn(0f, 1f),
                                                previewViewRef?.meteringPointFactory,
                                                offset.x,
                                                offset.y
                                            )
                                        }
                                    },
                                    onLongPress = { offset ->
                                        if (isQuickControlsExpanded || isGridSubPillExpanded || isLensMenuExpanded || isApertureMenuExpanded) {
                                            isQuickControlsExpanded = false
                                            isGridSubPillExpanded = false
                                            isApertureMenuExpanded = false
                                            showGridMenu = false
                                            isLensMenuExpanded = false
                                            showZoomSlider = false
                                        } else {
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            onLongPressFocus(
                                                (offset.x / viewW).coerceIn(0f, 1f),
                                                (offset.y / viewH).coerceIn(0f, 1f),
                                                previewViewRef?.meteringPointFactory,
                                                offset.x,
                                                offset.y
                                            )
                                        }
                                    }
                                )
                            }
                            .pointerInput(uiState.activeLens?.idKey) {
                                detectTransformGestures { _, _, zoomChange, _ ->
                                    if (abs(zoomChange - 1f) > 0.01f) {
                                        onZoomChange(uiState.activeZoomRatio * zoomChange)
                                    }
                                }
                            }
                            .testTag("camera_viewfinder")
                    )
                } else {
                    AndroidView(
                        factory = { ctx ->
                            TextureView(ctx).apply {
                                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, w: Int, h: Int) {
                                        onSurfaceAvailable(surface, w, h)
                                    }
                                    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, w: Int, h: Int) {
                                        onSurfaceSizeChanged(w, h)
                                    }
                                    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                                        onSurfaceDestroyed()
                                        return true
                                    }
                                    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(uiState.activeLens?.idKey) {
                                detectTapGestures(
                                    onTap = { offset ->
                                        if (isQuickControlsExpanded || isGridSubPillExpanded || isLensMenuExpanded || isApertureMenuExpanded) {
                                            isQuickControlsExpanded = false
                                            isGridSubPillExpanded = false
                                            isApertureMenuExpanded = false
                                            showGridMenu = false
                                            isLensMenuExpanded = false
                                            showZoomSlider = false
                                        } else {
                                            onTapFocus(
                                                (offset.x / viewW).coerceIn(0f, 1f),
                                                (offset.y / viewH).coerceIn(0f, 1f),
                                                null,
                                                offset.x,
                                                offset.y
                                            )
                                        }
                                    },
                                    onLongPress = { offset ->
                                        if (isQuickControlsExpanded || isGridSubPillExpanded || isLensMenuExpanded || isApertureMenuExpanded) {
                                            isQuickControlsExpanded = false
                                            isGridSubPillExpanded = false
                                            isApertureMenuExpanded = false
                                            showGridMenu = false
                                            isLensMenuExpanded = false
                                            showZoomSlider = false
                                        } else {
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            onLongPressFocus(
                                                (offset.x / viewW).coerceIn(0f, 1f),
                                                (offset.y / viewH).coerceIn(0f, 1f),
                                                null,
                                                offset.x,
                                                offset.y
                                            )
                                        }
                                    }
                                )
                            }
                            .pointerInput(uiState.activeLens?.idKey) {
                                detectTransformGestures { _, _, zoomChange, _ ->
                                    if (abs(zoomChange - 1f) > 0.01f) {
                                        onZoomChange(uiState.activeZoomRatio * zoomChange)
                                    }
                                }
                            }
                            .testTag("camera_viewfinder")
                    )
                }

                // Composition Grid Overlay (Pro Grid, Golden Spirals, Center Mark, Horizon; touch-passthrough)
                CompositionGridOverlay(
                    gridOverlayState = uiState.gridOverlayState,
                    aspectRatio = uiState.prefs.captureAspectRatio,
                    isVideoMode = uiState.currentMode.isVideoMode,
                    rollDegrees = uiState.levelRollDegrees,
                    modifier = Modifier.fillMaxSize()
                )

                // Spirit level in Pro & Panorama modes (hidden when Virtual Horizon is already active)
                if (!uiState.gridOverlayState.horizonEnabled &&
                    (uiState.currentMode == CameraMode.PRO || uiState.currentMode == CameraMode.PANORAMA)
                ) {
                    SpiritLevelOverlay(
                        rollDegrees = uiState.levelRollDegrees,
                        modifier = Modifier.align(Alignment.Center)
                    )
                }

                // Minimalist Circular Liquid Glass Focus Ring & Smart Vertical EV Slider
                val evRange = uiState.activeLens?.exposureCompRange
                val evStep = uiState.activeLens?.exposureCompStep?.toFloat() ?: (1f / 3f)
                val showEvSlider = uiState.activeLens?.let { lens ->
                    val usingManualSensor = lens.supportsManualSensor &&
                        (!uiState.manualSettings.isIsoAuto || !uiState.manualSettings.isShutterAuto)
                    !usingManualSensor && evRange != null && evRange.lower < evRange.upper
                } ?: false
                FocusExposureOverlay(
                    focusReticle = uiState.focusReticle,
                    viewWidthPx = viewW,
                    viewHeightPx = viewH,
                    evIndex = uiState.manualSettings.exposureCompIndex,
                    evMinIndex = evRange?.lower,
                    evMaxIndex = evRange?.upper,
                    evStep = evStep,
                    showEvSlider = showEvSlider,
                    onEvIndexChange = { idx ->
                        triggerSliderHaptic()
                        onEvIndexChange(idx)
                    },
                    onEvDragActiveChanged = onEvDragActiveChanged
                )

                // Timer Countdown Overlay
                if (uiState.timerRemainingSeconds > 0) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(LucumBackground.copy(alpha = 0.45f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "${uiState.timerRemainingSeconds}",
                                style = MaterialTheme.typography.displaySmall.copy(
                                    fontSize = MaterialTheme.typography.displaySmall.fontSize * 2.2f
                                ),
                                color = LucumPrimaryText
                            )
                            Spacer(Modifier.height(14.dp))
                            Button(
                                onClick = onCancelTimer,
                                shape = RoundedCornerShape(50),
                                colors = ButtonDefaults.buttonColors(containerColor = LucumGlassDarkPill),
                                modifier = Modifier
                                    .border(1.dp, LucumGlassBorder, RoundedCornerShape(50))
                                    .testTag("cancel_timer_button")
                            ) {
                                Text("Cancel Timer", color = LucumPrimaryText)
                            }
                        }
                    }
                }

                // Night / Astro / Stitch capture overlay
                if (uiState.captureProgressMessage != null) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .clip(RoundedCornerShape(50))
                            .background(LucumGlassDarkPill)
                            .border(1.dp, LucumGlassBorder, RoundedCornerShape(50))
                            .padding(horizontal = 20.dp, vertical = 14.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = LucumBlue,
                                strokeWidth = 2.5.dp
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                uiState.captureProgressMessage,
                                style = MaterialTheme.typography.bodyMedium,
                                color = LucumPrimaryText
                            )
                        }
                    }
                }

                // Shutter blink feedback
                if (animatedFlashAlpha > 0.01f) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = animatedFlashAlpha))
                    )
                }
            } else {
                // Camera Permission Card (iOS 27 Liquid Glass)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        modifier = Modifier
                            .widthIn(max = 420.dp)
                            .clip(RoundedCornerShape(28.dp))
                            .background(LucumGlassDarkPill)
                            .border(1.dp, LucumGlassBorder, RoundedCornerShape(28.dp))
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            "Camera Access Required",
                            style = MaterialTheme.typography.headlineSmall,
                            color = LucumPrimaryText
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "Lucum needs camera access to render the live optical viewfinder, detect supported physical lenses, and capture real photos and video.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = LucumSecondaryText
                        )
                        Spacer(Modifier.height(22.dp))
                        Button(
                            onClick = onRequestCameraPermission,
                            shape = RoundedCornerShape(50),
                            colors = ButtonDefaults.buttonColors(containerColor = LucumBlue),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("grant_camera_permission_button")
                        ) {
                            Text("Enable Camera", color = LucumPrimaryText)
                        }
                    }
                }
            }
        }

        // 2. FLOATING TOP LIQUID GLASS BAR & LIVE HUD
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .windowInsetsPadding(
                    WindowInsets.statusBars
                        .union(WindowInsets.displayCutout)
                        .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                )
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            TopCameraControlBar(
                uiState = uiState,
                liveHistogramFlow = liveHistogramFlow,
                isQuickControlsExpanded = isQuickControlsExpanded,
                onToggleQuickControls = {
                    val next = !isQuickControlsExpanded
                    isQuickControlsExpanded = next
                    if (!next) {
                        isGridSubPillExpanded = false
                        showGridMenu = false
                    }
                },
                onOpenSettings = {
                    showStudioSheet = false
                    showProOverlayInNonPro = false
                    isLensMenuExpanded = false
                    showZoomSlider = false
                    isQuickControlsExpanded = false
                    isGridSubPillExpanded = false
                    isApertureMenuExpanded = false
                    showGridMenu = false
                    showSettingsSheet = true
                }
            )

            // Secondary HUD band: expanded quick-controls pill and telemetry strip swap cleanly to prevent overlap
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 620.dp),
                contentAlignment = Alignment.TopCenter
            ) {
                androidx.compose.animation.AnimatedVisibility(
                    visible = isQuickControlsExpanded,
                    enter = fadeIn(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) +
                        slideInVertically(
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioLowBouncy,
                                stiffness = Spring.StiffnessMediumLow
                            )
                        ) { -it / 2 },
                    exit = fadeOut(animationSpec = spring(stiffness = Spring.StiffnessMedium)) +
                        slideOutVertically(animationSpec = spring(stiffness = Spring.StiffnessMedium)) { -it / 2 },
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(top = 8.dp)
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        horizontalAlignment = Alignment.Start
                    ) {
                        QuickControlsDropdownPill(
                            uiState = uiState,
                            isGridSubPillExpanded = isGridSubPillExpanded,
                            onGridSingleTap = {
                                triggerPresetHaptic()
                                onToggleQuickGrid()
                            },
                            onOpenGridSubMenu = {
                                triggerPresetHaptic()
                                isGridSubPillExpanded = !isGridSubPillExpanded
                            },
                            onCycleFlash = onCycleFlash,
                            onCycleTimer = onCycleTimer,
                            onToggleTelemetry = onToggleTelemetry
                        )
                        androidx.compose.animation.AnimatedVisibility(
                            visible = isGridSubPillExpanded,
                            enter = fadeIn(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) +
                                slideInVertically(
                                    animationSpec = spring(
                                        dampingRatio = Spring.DampingRatioLowBouncy,
                                        stiffness = Spring.StiffnessMediumLow
                                    )
                                ) { -it / 3 },
                            exit = fadeOut(animationSpec = spring(stiffness = Spring.StiffnessMedium)) +
                                slideOutVertically(animationSpec = spring(stiffness = Spring.StiffnessMedium)) { -it / 3 }
                        ) {
                            ProGridSubMenuPill(
                                gridOverlayState = uiState.gridOverlayState,
                                onSelectGridStyle = { style ->
                                    triggerPresetHaptic()
                                    onSelectProGridStyle(style)
                                },
                                onToggleHorizon = {
                                    triggerPresetHaptic()
                                    onToggleHorizon()
                                },
                                onToggleCenterMark = {
                                    triggerPresetHaptic()
                                    onToggleCenterMark()
                                }
                            )
                        }
                    }
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = uiState.hasCameraPermission &&
                        uiState.prefs.showLiveHistogramStrip &&
                        !isQuickControlsExpanded,
                    enter = fadeIn(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) +
                        slideInVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) { -it / 3 },
                    exit = fadeOut(animationSpec = spring(stiffness = Spring.StiffnessMedium)) +
                        slideOutVertically(animationSpec = spring(stiffness = Spring.StiffnessMedium)) { -it / 3 },
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 8.dp)
                ) {
                    LiveTelemetryStrip(uiState = uiState)
                }
            }

            AnimatedVisibility(
                visible = uiState.hasCameraPermission && uiState.focusReticle.isAeAfLocked,
                enter = fadeIn(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) +
                    scaleIn(
                        initialScale = 0.90f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessMediumLow
                        )
                    ),
                exit = fadeOut(animationSpec = spring(stiffness = Spring.StiffnessMedium)) +
                    scaleOut(
                        targetScale = 0.92f,
                        animationSpec = spring(stiffness = Spring.StiffnessMedium)
                    ),
                modifier = Modifier.padding(top = 6.dp)
            ) {
                AeAfLockBadgePill(onClick = onUnlockAeAfLock)
            }

            if (uiState.isRecordingVideo) {
                Spacer(Modifier.height(8.dp))
                RecordingHudPill(
                    elapsedSeconds = uiState.recordingElapsedSeconds,
                    isPaused = uiState.isRecordingPaused,
                    isSlowMotion = uiState.currentMode == CameraMode.SLOW_MOTION,
                    onTogglePause = onTogglePauseVideo
                )
            }
        }

        // 3. FLOATING BOTTOM LIQUID GLASS CONTROL DOCK
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .windowInsetsPadding(
                    WindowInsets.navigationBars
                        .union(WindowInsets.displayCutout)
                        .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
                )
                .padding(bottom = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Status / Error Toast Pill
            val bannerText = uiState.errorMessage ?: uiState.statusBanner
            if (bannerText != null) {
                Box(
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .clip(RoundedCornerShape(50))
                        .background(LucumGlassDarkPill)
                        .border(
                            1.dp,
                            if (uiState.errorMessage != null) LucumWarningAmber else LucumGlassBorder,
                            RoundedCornerShape(50)
                        )
                        .clickable { onDismissBanner() }
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                        .testTag("camera_status_banner")
                ) {
                    Text(
                        text = bannerText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (uiState.errorMessage != null) LucumWarningAmber else LucumPrimaryText
                    )
                }
            }

            // Audio permission tip in Video mode
            if (uiState.hasCameraPermission && uiState.currentMode == CameraMode.VIDEO && !uiState.hasAudioPermission && !uiState.isRecordingVideo) {
                Row(
                    modifier = Modifier
                        .padding(bottom = 8.dp)
                        .clip(RoundedCornerShape(50))
                        .background(LucumGlassDarkPill)
                        .border(1.dp, LucumWarningAmber.copy(alpha = 0.65f), RoundedCornerShape(50))
                        .clickable { onRequestAudioPermission() }
                        .padding(horizontal = 16.dp, vertical = 9.dp)
                        .testTag("grant_mic_banner"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Mic disabled · Tap to enable audio",
                        style = MaterialTheme.typography.bodyMedium,
                        color = LucumWarningAmber
                    )
                }
            }

            // Panorama progress capsule
            if (uiState.isPanoramaCapturing) {
                Column(
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(LucumGlassDarkPill)
                        .border(1.dp, LucumGlassBorder, RoundedCornerShape(22.dp))
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        "Pan right slowly · Frame ${uiState.panoramaFrameCount}/5",
                        style = MaterialTheme.typography.labelLarge,
                        color = LucumPrimaryText
                    )
                    Spacer(Modifier.height(8.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.75f)
                            .height(6.dp)
                            .clip(RoundedCornerShape(50))
                            .background(LucumGlassPill)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(uiState.panoramaPanProgress.coerceIn(0.05f, 1f))
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(50))
                                .background(LucumBlue)
                        )
                    }
                }
            }

            // Floating Studio Sheet OR Pro Controls Panel
            AnimatedVisibility(
                visible = showStudioSheet,
                enter = slideInVertically { it / 3 } + fadeIn(),
                exit = slideOutVertically { it / 3 } + fadeOut()
            ) {
                ColorFilterLutSheet(
                    mode = uiState.currentMode,
                    lens = uiState.activeLens,
                    prefs = uiState.prefs,
                    allLuts = uiState.allLuts,
                    onSelectPhotoColorMode = onSelectPhotoColorMode,
                    onSelectPhotoFilter = onSelectPhotoFilter,
                    onSelectVideoProfile = onSelectVideoProfile,
                    onSelectVideoFilter = onSelectVideoFilter,
                    onSelectVideoLut = onSelectVideoLut,
                    onRequestImportCube = onRequestImportCube,
                    onUpdateEnhancement = { transform ->
                        triggerSliderHaptic()
                        onUpdateEnhancement(transform)
                    },
                    onClose = { showStudioSheet = false },
                    modifier = Modifier
                        .widthIn(max = 560.dp)
                        .padding(bottom = 10.dp)
                )
            }

            AnimatedVisibility(
                visible = !showStudioSheet && (uiState.currentMode == CameraMode.PRO || showProOverlayInNonPro),
                enter = slideInVertically { it / 3 } + fadeIn(),
                exit = slideOutVertically { it / 3 } + fadeOut()
            ) {
                ProControlsPanel(
                    lens = uiState.activeLens,
                    manual = uiState.manualSettings,
                    liveIso = uiState.liveIso,
                    liveExposureNs = uiState.liveExposureNs,
                    onUpdate = { transform ->
                        triggerSliderHaptic()
                        onUpdateManual(transform)
                    },
                    onReset = onResetManual,
                    apertureState = uiState.apertureState,
                    onSelectManualAperture = { stop ->
                        triggerPresetHaptic()
                        onSelectManualAperture(stop)
                    },
                    onSetApertureAuto = {
                        triggerPresetHaptic()
                        onSetApertureAuto()
                    },
                    modifier = Modifier
                        .widthIn(max = 560.dp)
                        .padding(bottom = 10.dp)
                )
            }

            // Portrait-only compact horizontal aperture selector pill (above the lens/aperture row)
            AnimatedVisibility(
                visible = uiState.currentMode == CameraMode.PORTRAIT && isApertureMenuExpanded,
                enter = fadeIn(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) +
                    slideInVertically(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) { it / 2 },
                exit = fadeOut(animationSpec = spring(stiffness = Spring.StiffnessMedium)) +
                    slideOutVertically(animationSpec = spring(stiffness = Spring.StiffnessMedium)) { it / 2 }
            ) {
                PortraitApertureSelectorPill(
                    apertureMode = uiState.apertureState.mode,
                    selectedFStop = uiState.apertureState.selectedFStop,
                    onSelectAuto = {
                        triggerPresetHaptic()
                        onSetApertureAuto()
                    },
                    onSelectFStop = { stop ->
                        triggerPresetHaptic()
                        onSelectManualAperture(stop)
                    },
                    modifier = Modifier
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 8.dp)
                        .widthIn(max = 560.dp)
                )
            }

            // Bottom floating control row: Portrait left script-f aperture button + right Lens/Zoom control
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 620.dp)
            ) {
                // Collapsible Right-Side Liquid Glass Lens / Macro / Zoom Control
                CollapsibleLensZoomControl(
                    currentMode = uiState.currentMode,
                    activeLens = uiState.activeLens,
                    availableBackLenses = uiState.availableBackLenses,
                    focalLengthPresets = uiState.focalLengthPresets,
                    videoZoomPresets = uiState.videoZoomPresets,
                    activeZoomRatio = uiState.activeZoomRatio,
                    isFrontCameraSelected = uiState.isFrontCameraSelected,
                    isRecordingVideo = uiState.isRecordingVideo,
                    isExpanded = isLensMenuExpanded,
                    showZoomSlider = showZoomSlider,
                    onToggleExpanded = {
                        val next = !isLensMenuExpanded
                        isLensMenuExpanded = next
                        if (next) isApertureMenuExpanded = false
                        if (!next) showZoomSlider = false
                    },
                    onToggleZoomSlider = { showZoomSlider = !showZoomSlider },
                    onSelectLens = { lens ->
                        triggerPresetHaptic()
                        onSelectLens(lens)
                    },
                    onApplyFocalPreset = { preset ->
                        triggerPresetHaptic()
                        onApplyFocalPreset(preset)
                    },
                    onApplyVideoZoomStep = { step ->
                        triggerPresetHaptic()
                        onApplyVideoZoomStep(step)
                    },
                    onZoomChange = { zoom ->
                        triggerSliderHaptic()
                        onZoomChange(zoom)
                    }
                )

                if (uiState.currentMode == CameraMode.PORTRAIT) {
                    PortraitApertureButton(
                        apertureMode = uiState.apertureState.mode,
                        displayLabel = uiState.apertureState.displayLabel,
                        isExpanded = isApertureMenuExpanded,
                        onClick = {
                            triggerPresetHaptic()
                            val next = !isApertureMenuExpanded
                            isApertureMenuExpanded = next
                            if (next) {
                                isLensMenuExpanded = false
                                showZoomSlider = false
                            }
                        },
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(start = 12.dp)
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            // Floating Liquid Glass Mode Capsule
            LiquidGlassContainer(
                shape = LiquidGlassDefaults.PillShape,
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .widthIn(max = 520.dp)
            ) {
                Row(
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    uiState.availableModes.forEach { mode ->
                        val selected = uiState.currentMode == mode
                        Box(
                            modifier = Modifier
                                .then(
                                    if (selected) Modifier.liquidGlassActive(shape = LiquidGlassDefaults.PillShape)
                                    else Modifier.clip(LiquidGlassDefaults.PillShape)
                                )
                                .clickable(enabled = !uiState.isRecordingVideo) { onSelectMode(mode) }
                                .padding(horizontal = 14.dp, vertical = 8.dp)
                                .testTag("mode_tab_${mode.name.lowercase()}")
                        ) {
                            Text(
                                text = mode.displayName,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (selected) LucumPrimaryText else LucumPrimaryText.copy(alpha = 0.78f)
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // Bottom iOS 27 Action Dock
            BottomShutterDock(
                uiState = uiState,
                showStudioSheet = showStudioSheet,
                showProToggle = uiState.currentMode != CameraMode.PRO,
                showProActive = showProOverlayInNonPro,
                onToggleStudio = {
                    showStudioSheet = !showStudioSheet
                    if (showStudioSheet) showProOverlayInNonPro = false
                },
                onToggleProQuick = {
                    showProOverlayInNonPro = !showProOverlayInNonPro
                    if (showProOverlayInNonPro) showStudioSheet = false
                },
                onOpenGallery = onOpenGallery,
                onShutterClick = {
                    if (uiState.prefs.hapticFeedbackEnabled) {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    }
                    onShutterClick()
                },
                onSwitchCamera = onSwitchFrontBack
            )
        }

        // 4. iOS-Style Liquid Glass Settings Bottom Sheet
        SettingsBottomSheet(
            visible = showSettingsSheet,
            prefs = uiState.prefs,
            activeLens = uiState.activeLens,
            onSelectAspectRatio = onUpdateCaptureAspectRatio,
            onSelectVideoQuality = onUpdateVideoQuality,
            onToggleHapticFeedback = onUpdateHapticFeedback,
            onToggleRawDng = onUpdateRawDng,
            onToggleMirrorFront = onUpdateMirrorFront,
            onDismiss = { showSettingsSheet = false }
        )
    }
}

@Composable
private fun TopCameraControlBar(
    uiState: CameraUiState,
    liveHistogramFlow: StateFlow<LuminanceHistogramData>,
    isQuickControlsExpanded: Boolean,
    onToggleQuickControls: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val chevronRotation by animateFloatAsState(
        targetValue = if (isQuickControlsExpanded) 180f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "quickControlsChevronRotation"
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 620.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Left Compact Circular Liquid Glass Quick-Controls Toggle (42.dp visual inside 48.dp touch target)
        Box(
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .size(48.dp)
                .clip(CircleShape)
                .semantics {
                    contentDescription = if (isQuickControlsExpanded) {
                        "Collapse quick controls"
                    } else {
                        "Expand quick controls"
                    }
                }
                .clickable(onClick = onToggleQuickControls)
                .testTag("quick_controls_toggle_button"),
            contentAlignment = Alignment.Center
        ) {
            LiquidGlassContainer(
                modifier = Modifier.size(42.dp),
                shape = CircleShape,
                contentAlignment = Alignment.Center
            ) {
                ThinChevronIcon(
                    modifier = Modifier
                        .size(16.dp)
                        .graphicsLayer { rotationZ = chevronRotation },
                    color = LucumPrimaryText
                )
            }
        }

        // Compact Live White-Curve Luminance Histogram strictly in Photo Pro Mode
        AnimatedVisibility(
            visible = uiState.hasCameraPermission && uiState.currentMode == CameraMode.PRO,
            enter = fadeIn(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)),
            exit = fadeOut(animationSpec = spring(stiffness = Spring.StiffnessMedium))
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(modifier = Modifier.width(8.dp))
                LiveHistogramView(
                    histogramFlow = liveHistogramFlow,
                    modifier = Modifier.testTag("pro_mode_histogram")
                )
            }
        }

        Spacer(modifier = Modifier.weight(1f))

        // Right Floating Liquid Glass Status & Settings Capsule
        LiquidGlassContainer(
            shape = LiquidGlassDefaults.PillShape
        ) {
            Row(
                modifier = Modifier.padding(
                    start = if (uiState.currentMode.isVideoMode || uiState.isCameraStreaming) 8.dp else 2.dp,
                    end = 2.dp,
                    top = 2.dp,
                    bottom = 2.dp
                ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (uiState.currentMode.isVideoMode) {
                    Box(
                        modifier = Modifier
                            .padding(end = 6.dp)
                            .liquidGlassActive(shape = LiquidGlassDefaults.PillShape)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                            .testTag("video_mode_indicator")
                    ) {
                        Icon(
                            Icons.Default.Videocam,
                            contentDescription = "Video Mode Active",
                            tint = LucumPrimaryText,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }

                if (uiState.isCameraStreaming) {
                    Box(
                        modifier = Modifier
                            .padding(end = 4.dp)
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(LucumPrivacyGreen)
                            .testTag("privacy_indicator_dot")
                    )
                }

                IconButton(
                    onClick = onOpenSettings,
                    modifier = Modifier.size(44.dp).testTag("settings_button")
                ) {
                    Icon(Icons.Default.Settings, contentDescription = "Open Settings", tint = LucumPrimaryText)
                }
            }
        }
    }
}

@Composable
private fun ThinChevronIcon(
    modifier: Modifier = Modifier,
    color: Color = LucumPrimaryText
) {
    Canvas(modifier = modifier) {
        val strokePx = 1.65.dp.toPx()
        val path = Path().apply {
            moveTo(size.width * 0.16f, size.height * 0.34f)
            lineTo(size.width * 0.50f, size.height * 0.68f)
            lineTo(size.width * 0.84f, size.height * 0.34f)
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(
                width = strokePx,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round
            )
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun QuickControlsDropdownPill(
    uiState: CameraUiState,
    isGridSubPillExpanded: Boolean,
    onGridSingleTap: () -> Unit,
    onOpenGridSubMenu: () -> Unit,
    onCycleFlash: () -> Unit,
    onCycleTimer: () -> Unit,
    onToggleTelemetry: () -> Unit
) {
    val hasFlash = uiState.activeLens?.hasFlash == true
    val flashLoopState = uiState.flashLoopState
    val isSmoothBlink = flashLoopState == CameraLabConfig.FlashLoopState.SMOOTH_BLINK
    val blinkAlpha = if (isSmoothBlink) {
        val infiniteTransition = rememberInfiniteTransition(label = "flashSmoothBlink")
        infiniteTransition.animateFloat(
            initialValue = 0.35f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(
                    durationMillis = (CameraLabConfig.Flash.SMOOTH_BLINK_CYCLE_MS / 2L).toInt(),
                    easing = FastOutSlowInEasing
                ),
                repeatMode = RepeatMode.Reverse
            ),
            label = "flashBlinkAlpha"
        ).value
    } else {
        1.0f
    }
    LiquidGlassContainer(
        shape = RoundedCornerShape(50),
        modifier = Modifier.testTag("quick_controls_dropdown_pill")
    ) {
        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onCycleFlash,
                enabled = hasFlash,
                modifier = Modifier.testTag("flash_button")
            ) {
                val icon = when (flashLoopState) {
                    CameraLabConfig.FlashLoopState.OFF -> Icons.Default.FlashOff
                    CameraLabConfig.FlashLoopState.ON -> Icons.Default.FlashOn
                    CameraLabConfig.FlashLoopState.AUTO_DETECT -> Icons.Default.FlashAuto
                    CameraLabConfig.FlashLoopState.SMOOTH_BLINK -> Icons.Default.FlashOn
                }
                val tint = when {
                    !hasFlash -> LucumSecondaryText.copy(alpha = 0.32f)
                    flashLoopState == CameraLabConfig.FlashLoopState.OFF -> LucumPrimaryText
                    else -> LucumBlue
                }
                val flashDescription = when (flashLoopState) {
                    CameraLabConfig.FlashLoopState.OFF -> "Flash Off"
                    CameraLabConfig.FlashLoopState.ON -> "Flash On"
                    CameraLabConfig.FlashLoopState.AUTO_DETECT ->
                        if (uiState.autoFlashRequired) "Flash Auto Detect Low Light" else "Flash Auto Detect"
                    CameraLabConfig.FlashLoopState.SMOOTH_BLINK -> "Flash Smooth Blink"
                }
                Box(
                    modifier = Modifier.size(22.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        icon,
                        contentDescription = flashDescription,
                        tint = tint,
                        modifier = Modifier
                            .size(22.dp)
                            .graphicsLayer { alpha = blinkAlpha }
                    )
                    if (hasFlash && isSmoothBlink) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size(5.dp)
                                .graphicsLayer { alpha = blinkAlpha }
                                .clip(CircleShape)
                                .background(LucumBlue)
                        )
                    }
                }
            }

            IconButton(
                onClick = onCycleTimer,
                modifier = Modifier
                    .widthIn(min = 48.dp)
                    .testTag("timer_button")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Icon(
                        Icons.Default.Timer,
                        contentDescription = "Timer ${uiState.prefs.timerOption.label}",
                        tint = if (uiState.prefs.timerOption == TimerOption.OFF) LucumPrimaryText else LucumBlue,
                        modifier = Modifier.size(21.dp)
                    )
                    if (uiState.prefs.timerOption != TimerOption.OFF) {
                        Text(
                            uiState.prefs.timerOption.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = LucumBlue
                        )
                    }
                }
            }

            val isGridOrGuideActive = uiState.gridOverlayState.activeStyle != CameraLabConfig.GridStyle.OFF ||
                uiState.gridOverlayState.horizonEnabled ||
                uiState.gridOverlayState.centerMarkEnabled
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .size(48.dp)
                    .clip(CircleShape)
                    .semantics {
                        role = Role.Button
                        contentDescription = if (isGridSubPillExpanded) {
                            "Toggle grid, long press to close grid menu"
                        } else {
                            "Toggle grid, long press for grid options"
                        }
                    }
                    .combinedClickable(
                        onClick = onGridSingleTap,
                        onLongClick = onOpenGridSubMenu
                    )
                    .testTag("grid_button"),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Default.GridOn,
                    contentDescription = null,
                    tint = if (isGridOrGuideActive) {
                        LucumBlue
                    } else {
                        LucumPrimaryText.copy(alpha = 0.85f)
                    },
                    modifier = Modifier.size(22.dp)
                )
            }

            IconButton(
                onClick = onToggleTelemetry,
                modifier = Modifier.testTag("telemetry_hud_button")
            ) {
                Icon(
                    Icons.Default.Speed,
                    contentDescription = "Toggle Live Exposure Telemetry",
                    tint = if (uiState.prefs.showLiveHistogramStrip) LucumBlue else LucumPrimaryText.copy(alpha = 0.85f),
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

@Composable
private fun ProGridSubMenuPill(
    gridOverlayState: CameraLabConfig.GridOverlayState,
    onSelectGridStyle: (CameraLabConfig.GridStyle) -> Unit,
    onToggleHorizon: () -> Unit,
    onToggleCenterMark: () -> Unit,
    modifier: Modifier = Modifier
) {
    val styleOptions = listOf(
        Triple(CameraLabConfig.GridStyle.GRID_3X3, "3x3", "subpill_grid_3x3"),
        Triple(CameraLabConfig.GridStyle.GRID_4X4, "4x4", "subpill_grid_4x4"),
        Triple(CameraLabConfig.GridStyle.GOLDEN_RATIO_1, "Golden 1", "subpill_grid_golden_1"),
        Triple(CameraLabConfig.GridStyle.GOLDEN_RATIO_2, "Golden 2", "subpill_grid_golden_2")
    )
    val chipTextStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold)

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
            styleOptions.forEach { (style, label, tag) ->
                val isSelected = gridOverlayState.activeStyle == style
                val itemColor = if (isSelected) LucumPrimaryText else LucumPrimaryText.copy(alpha = 0.84f)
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
                            contentDescription = "Grid $label"
                        }
                        .clickable { onSelectGridStyle(style) }
                        .padding(horizontal = 10.dp)
                        .testTag(tag),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        if (style == CameraLabConfig.GridStyle.GOLDEN_RATIO_1 ||
                            style == CameraLabConfig.GridStyle.GOLDEN_RATIO_2
                        ) {
                            MiniGoldenGridIcon(
                                style = style,
                                color = if (isSelected) LucumPrimaryText else LucumBlue.copy(alpha = 0.85f),
                                modifier = Modifier.size(13.dp)
                            )
                        }
                        Text(
                            text = label,
                            style = chipTextStyle,
                            color = itemColor,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }

            Spacer(Modifier.width(1.dp))
            Box(
                modifier = Modifier
                    .width(0.8.dp)
                    .height(16.dp)
                    .background(LucumLiquidGlassSheen.copy(alpha = 0.24f))
            )
            Spacer(Modifier.width(1.dp))

            // Unified Horizon toggle
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .height(30.dp)
                    .then(
                        if (gridOverlayState.horizonEnabled) {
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
                        selected = gridOverlayState.horizonEnabled
                        contentDescription = if (gridOverlayState.horizonEnabled) {
                            "Disable horizon"
                        } else {
                            "Enable horizon"
                        }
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
                    MiniHorizonGuideIcon(
                        color = if (gridOverlayState.horizonEnabled) {
                            LucumPrimaryText
                        } else {
                            LucumPrimaryText.copy(alpha = 0.82f)
                        },
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = "Horizon",
                        style = chipTextStyle,
                        color = if (gridOverlayState.horizonEnabled) {
                            LucumPrimaryText
                        } else {
                            LucumPrimaryText.copy(alpha = 0.84f)
                        },
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            // Center Mark toggle
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .height(30.dp)
                    .then(
                        if (gridOverlayState.centerMarkEnabled) {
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
                        selected = gridOverlayState.centerMarkEnabled
                        contentDescription = if (gridOverlayState.centerMarkEnabled) {
                            "Disable center mark"
                        } else {
                            "Enable center mark"
                        }
                    }
                    .clickable(onClick = onToggleCenterMark)
                    .padding(horizontal = 10.dp)
                    .testTag("subpill_center_mark_toggle"),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    MiniCenterMarkIcon(
                        color = if (gridOverlayState.centerMarkEnabled) {
                            LucumPrimaryText
                        } else {
                            LucumPrimaryText.copy(alpha = 0.82f)
                        },
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = "Center Mark",
                        style = chipTextStyle,
                        color = if (gridOverlayState.centerMarkEnabled) {
                            LucumPrimaryText
                        } else {
                            LucumPrimaryText.copy(alpha = 0.84f)
                        },
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

@Composable
private fun MiniGoldenGridIcon(
    style: CameraLabConfig.GridStyle,
    color: Color,
    modifier: Modifier = Modifier
) {
    val lines = remember(style) { ProGridController.computeGridLines(style) }
    Canvas(modifier = modifier) {
        val stroke = 1.dp.toPx()
        drawRect(
            color = color.copy(alpha = 0.55f),
            style = Stroke(width = 0.8.dp.toPx())
        )
        lines.forEach { line ->
            drawLine(
                color = color,
                start = Offset(line.x1 * size.width, line.y1 * size.height),
                end = Offset(line.x2 * size.width, line.y2 * size.height),
                strokeWidth = stroke,
                cap = StrokeCap.Round
            )
        }
    }
}

@Composable
private fun MiniHorizonGuideIcon(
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

@Composable
private fun MiniCenterMarkIcon(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val cx = size.width * 0.5f
        val cy = size.height * 0.5f
        val stroke = 1.2.dp.toPx()
        drawLine(color, Offset(cx - 4.dp.toPx(), cy), Offset(cx + 4.dp.toPx(), cy), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(color, Offset(cx, cy - 4.dp.toPx()), Offset(cx, cy + 4.dp.toPx()), strokeWidth = stroke, cap = StrokeCap.Round)
    }
}

@Composable
private fun LiveTelemetryStrip(uiState: CameraUiState, modifier: Modifier = Modifier) {
    val lens = uiState.activeLens
    val isoText = if (uiState.manualSettings.isIsoAuto) "ISO ${uiState.liveIso ?: "--"}" else "ISO ${uiState.manualSettings.isoValue}M"
    val expText = if (uiState.manualSettings.isShutterAuto) formatExposureShort(uiState.liveExposureNs) else formatExposureShort(uiState.manualSettings.exposureTimeNs)
    val apText = lens?.primaryApertureLabel ?: "--"
    val profileLabel = if (uiState.currentMode.isVideoMode) {
        uiState.prefs.videoProfile.displayName
    } else {
        uiState.prefs.photoColorMode.displayName
    }

    LiquidGlassContainer(
        shape = LiquidGlassDefaults.PillShape,
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(isoText, style = MaterialTheme.typography.labelSmall, color = LucumPrimaryText)
            Text(expText, style = MaterialTheme.typography.labelSmall, color = LucumPrimaryText)
            Text(apText, style = MaterialTheme.typography.labelSmall, color = LucumPrimaryText.copy(alpha = 0.80f))
            Text(profileLabel, style = MaterialTheme.typography.labelSmall, color = LucumBlue)
            if (uiState.previewFps > 0) {
                Text("${uiState.previewFps}fps", style = MaterialTheme.typography.labelSmall, color = LucumPrimaryText.copy(alpha = 0.78f))
            }
        }
    }
}

@Composable
private fun RecordingHudPill(
    elapsedSeconds: Long,
    isPaused: Boolean,
    isSlowMotion: Boolean,
    onTogglePause: () -> Unit,
    modifier: Modifier = Modifier
) {
    val safeElapsedMs = if (elapsedSeconds > 0L && elapsedSeconds <= Long.MAX_VALUE / 1000L) {
        elapsedSeconds * 1000L
    } else {
        0L
    }
    val formatted = VideoPlaybackGuard.formatTimeMs(safeElapsedMs)

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(LucumGlassDarkPill)
            .border(1.dp, LucumBlue, RoundedCornerShape(50))
            .padding(horizontal = 14.dp, vertical = 6.dp)
            .testTag("recording_timer_pill"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(if (isPaused) LucumWarningAmber else LucumBlue)
        )
        Text(
            text = if (isPaused) "PAUSED · $formatted" else formatted,
            style = MaterialTheme.typography.labelMedium,
            color = LucumPrimaryText
        )
        if (!isSlowMotion) {
            IconButton(
                onClick = onTogglePause,
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(LucumGlassPill)
                    .testTag("pause_resume_video_button")
            ) {
                Icon(
                    imageVector = if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                    contentDescription = if (isPaused) "Resume Recording" else "Pause Recording",
                    tint = LucumPrimaryText
                )
            }
        }
    }
}

@Composable
private fun BottomShutterDock(
    uiState: CameraUiState,
    showStudioSheet: Boolean,
    showProToggle: Boolean,
    showProActive: Boolean,
    onToggleStudio: () -> Unit,
    onToggleProQuick: () -> Unit,
    onOpenGallery: () -> Unit,
    onShutterClick: () -> Unit,
    onSwitchCamera: () -> Unit
) {
    val latestMedia = uiState.galleryItems.firstOrNull()
    val context = LocalContext.current
    val isVideoMode = uiState.currentMode.isVideoMode

    Row(
        modifier = Modifier
            .widthIn(max = 520.dp)
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        // Circular Liquid Glass Gallery Thumbnail
        Box(
            modifier = Modifier
                .size(54.dp)
                .liquidGlass(shape = CircleShape, borderWidth = 1.25.dp)
                .clickable(enabled = !uiState.isRecordingVideo) { onOpenGallery() }
                .testTag("gallery_shortcut_button"),
            contentAlignment = Alignment.Center
        ) {
            if (latestMedia != null) {
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(latestMedia.uri)
                        .size(160)
                        .crossfade(true)
                        .build(),
                    contentDescription = "Open Gallery",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(Icons.Default.PhotoLibrary, contentDescription = "Open Gallery", tint = LucumPrimaryText)
            }
        }

        // Studio (Color / Filters / 3D LUTs) Liquid Glass Orb
        IconButton(
            onClick = onToggleStudio,
            modifier = Modifier
                .size(48.dp)
                .then(
                    if (showStudioSheet) Modifier.liquidGlassActive(shape = CircleShape)
                    else Modifier.liquidGlass(shape = CircleShape)
                )
                .testTag("studio_sheet_button")
        ) {
            Icon(Icons.Default.AutoAwesome, contentDescription = "Color Modes, Filters & Video LUT", tint = LucumPrimaryText)
        }

        // Premium iOS-Style Pure Liquid Glass Crystal Shutter Button
        LiquidGlassShutterButton(
            isVideoMode = isVideoMode,
            isRecordingVideo = uiState.isRecordingVideo,
            isPanoramaCapturing = uiState.isPanoramaCapturing,
            isCapturing = uiState.isCapturing,
            modeKey = uiState.currentMode,
            onClick = onShutterClick
        )

        // Quick Pro Controls Liquid Glass Orb
        if (showProToggle) {
            IconButton(
                onClick = onToggleProQuick,
                modifier = Modifier
                    .size(48.dp)
                    .then(
                        if (showProActive) Modifier.liquidGlassActive(shape = CircleShape)
                        else Modifier.liquidGlass(shape = CircleShape)
                    )
                    .testTag("quick_pro_button")
            ) {
                Icon(Icons.Default.Tune, contentDescription = "Toggle Manual Pro Controls", tint = LucumPrimaryText)
            }
        } else {
            Spacer(Modifier.size(48.dp))
        }

        // Circular Front / Rear Camera Switch Liquid Glass Orb
        IconButton(
            onClick = onSwitchCamera,
            enabled = !uiState.isRecordingVideo && !uiState.isCapturing,
            modifier = Modifier
                .size(54.dp)
                .liquidGlass(shape = CircleShape)
                .testTag("switch_camera_button")
        ) {
            Icon(Icons.Default.Cameraswitch, contentDescription = "Switch Front or Rear Camera", tint = LucumPrimaryText)
        }
    }
}

@Composable
private fun SpiritLevelOverlay(
    rollDegrees: Float,
    modifier: Modifier = Modifier
) {
    val isLevel = abs(rollDegrees) < 1.5f
    Canvas(modifier = modifier.size(width = 140.dp, height = 28.dp)) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val color = if (isLevel) LucumPrivacyGreen else Color.White.copy(alpha = 0.7f)
        val rad = Math.toRadians(rollDegrees.toDouble().coerceIn(-30.0, 30.0))
        val half = 48f
        val dx = (kotlin.math.cos(rad) * half).toFloat()
        val dy = (kotlin.math.sin(rad) * half).toFloat()
        drawLine(color, Offset(cx - dx, cy - dy), Offset(cx + dx, cy + dy), strokeWidth = 3f)
        drawCircle(color, radius = 4f, center = Offset(cx, cy))
    }
}

@Composable
private fun PortraitApertureButton(
    apertureMode: ApertureControlMode,
    displayLabel: String,
    isExpanded: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isHighlighted = isExpanded || apertureMode == ApertureControlMode.MANUAL
    val valueText = if (apertureMode == ApertureControlMode.AUTO) {
        "A"
    } else {
        displayLabel.removePrefix("f/")
    }
    val contentColor = if (isHighlighted) LucumPrimaryText else LucumPrimaryText.copy(alpha = 0.88f)

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .height(48.dp)
            .semantics {
                role = Role.Button
                selected = isExpanded
                contentDescription = if (apertureMode == ApertureControlMode.AUTO) {
                    "Aperture Auto"
                } else {
                    "Aperture $displayLabel"
                }
            }
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .testTag("portrait_aperture_button"),
        contentAlignment = Alignment.Center
    ) {
        LiquidGlassContainer(
            shape = RoundedCornerShape(50),
            modifier = Modifier
                .height(42.dp)
                .then(
                    if (isHighlighted) {
                        Modifier.liquidGlassActive(
                            shape = RoundedCornerShape(50),
                            accentColor = LucumBlue,
                            borderWidth = 0.9.dp
                        )
                    } else {
                        Modifier
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = "\u0192",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = if (isHighlighted) LucumBlue else contentColor,
                    maxLines = 1,
                    softWrap = false
                )
                Text(
                    text = valueText,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = contentColor,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
private fun PortraitApertureSelectorPill(
    apertureMode: ApertureControlMode,
    selectedFStop: Float,
    onSelectAuto: () -> Unit,
    onSelectFStop: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val chipTextStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold)
    val isAutoSelected = apertureMode == ApertureControlMode.AUTO

    LiquidGlassContainer(
        shape = RoundedCornerShape(50),
        modifier = modifier
            .height(38.dp)
            .testTag("portrait_aperture_selector_pill")
    ) {
        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 4.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .height(30.dp)
                    .widthIn(min = 42.dp)
                    .then(
                        if (isAutoSelected) {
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
                        selected = isAutoSelected
                        contentDescription = "Aperture Auto"
                    }
                    .clickable(onClick = onSelectAuto)
                    .padding(horizontal = 10.dp)
                    .testTag("aperture_chip_auto"),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Auto",
                    style = chipTextStyle,
                    color = if (isAutoSelected) LucumPrimaryText else LucumPrimaryText.copy(alpha = 0.84f),
                    maxLines = 1,
                    softWrap = false
                )
            }

            Spacer(Modifier.width(1.dp))
            Box(
                modifier = Modifier
                    .width(0.8.dp)
                    .height(16.dp)
                    .background(LucumLiquidGlassSheen.copy(alpha = 0.24f))
            )
            Spacer(Modifier.width(1.dp))

            CameraLabConfig.Aperture.STANDARD_F_STOPS.forEach { stop ->
                val rawValue = CameraLabConfig.Aperture.formatLabel(stop).removePrefix("f/")
                val chipLabel = "\u0192/$rawValue"
                val isSelected = apertureMode == ApertureControlMode.MANUAL &&
                    abs(selectedFStop - stop) < 0.05f
                val tagSuffix = rawValue.replace('.', '_')
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .height(30.dp)
                        .widthIn(min = 42.dp)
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
                            contentDescription = "Aperture f/$rawValue"
                        }
                        .clickable { onSelectFStop(stop) }
                        .padding(horizontal = 10.dp)
                        .testTag("aperture_chip_$tagSuffix"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = chipLabel,
                        style = chipTextStyle,
                        color = if (isSelected) LucumPrimaryText else LucumPrimaryText.copy(alpha = 0.84f),
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

