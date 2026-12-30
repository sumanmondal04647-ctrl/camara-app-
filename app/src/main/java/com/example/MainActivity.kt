package com.example

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.domain.model.GalleryMediaItem
import com.example.domain.model.LutCategory
import com.example.domain.model.LutTargetScope
import com.example.ui.AppRoute
import com.example.ui.CameraScreen
import com.example.ui.CameraViewModel
import com.example.ui.GalleryScreen
import com.example.ui.MediaViewerScreen
import com.example.ui.SettingsScreen
import com.example.ui.theme.LucumTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        )
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        setContent {
            LucumTheme {
                val vm: CameraViewModel = viewModel()
                val uiState by vm.uiState.collectAsStateWithLifecycle()
                val context = LocalContext.current
                val lifecycleOwner = LocalLifecycleOwner.current

                var pendingLutImportScope by remember { mutableStateOf(LutTargetScope.VIDEO) }

                fun checkPermissions() {
                    val cam = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                    val mic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                    val loc = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                    vm.updatePermissions(cam, mic, loc)
                }

                val camMicLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestMultiplePermissions()
                ) {
                    checkPermissions()
                }

                val locationLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) { granted ->
                    checkPermissions()
                    vm.updateLocationTagging(granted)
                }

                val cubeDocumentLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument()
                ) { uri ->
                    if (uri != null) {
                        vm.importCubeLut(uri, pendingLutImportScope, LutCategory.CREATIVE)
                    }
                }

                LaunchedEffect(Unit) {
                    checkPermissions()
                    val camMissing = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED
                    if (camMissing) {
                        withFrameNanos { }
                        val stillMissing = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED
                        if (stillMissing && lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                            camMicLauncher.launch(
                                arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
                            )
                        }
                    }
                }

                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event ->
                        when (event) {
                            Lifecycle.Event.ON_RESUME -> {
                                checkPermissions()
                                vm.onLifecycleResume()
                            }
                            Lifecycle.Event.ON_PAUSE -> vm.onLifecyclePause()
                            Lifecycle.Event.ON_STOP -> vm.onLifecycleStop()
                            else -> {}
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose {
                        lifecycleOwner.lifecycle.removeObserver(observer)
                    }
                }

                when (uiState.route) {
                    AppRoute.CAMERA -> {
                        CameraScreen(
                            uiState = uiState,
                            liveHistogramFlow = vm.liveHistogram,
                            usesCameraXPipeline = vm.usesCameraXPipeline(uiState),
                            glRenderer = vm.glRenderer,
                            onCameraXPreviewReady = vm::onCameraXPreviewReady,
                            onCameraXPreviewCleared = vm::onCameraXPreviewCleared,
                            onSurfaceAvailable = vm::onViewfinderSurfaceAvailable,
                            onSurfaceSizeChanged = vm::onViewfinderSurfaceSizeChanged,
                            onSurfaceDestroyed = vm::onViewfinderSurfaceDestroyed,
                            onRequestCameraPermission = {
                                camMicLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
                            },
                            onRequestAudioPermission = {
                                camMicLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
                            },
                            onSelectMode = vm::selectMode,
                            onSelectLens = vm::selectLens,
                            onApplyFocalPreset = vm::applyFocalLengthPreset,
                            onApplyVideoZoomStep = vm::applyVideoZoomStep,
                            onZoomChange = vm::setZoomRatio,
                            onTapFocus = vm::onViewfinderTap,
                            onLongPressFocus = vm::onViewfinderLongPress,
                            onUnlockAeAfLock = vm::onUnlockAeAfLock,
                            onEvIndexChange = vm::onViewfinderEvChange,
                            onEvDragActiveChanged = vm::onViewfinderEvDragActiveChanged,
                            onShutterClick = vm::onShutterPressed,
                            onCancelTimer = vm::cancelTimer,
                            onTogglePauseVideo = vm::togglePauseResumeRecording,
                            onSwitchFrontBack = vm::toggleFrontBackCamera,
                            onCycleFlash = vm::cycleFlashState,
                            onCycleTimer = vm::cycleTimer,
                            onSelectGrid = vm::setGridOverlay,
                            onToggleTelemetry = vm::toggleLiveTelemetry,
                            onOpenGallery = { vm.navigateTo(AppRoute.GALLERY) },
                            onOpenSettings = { vm.navigateTo(AppRoute.SETTINGS) },
                            onUpdateManual = vm::updateManualSettings,
                            onResetManual = vm::resetManualSettings,
                            onSelectPhotoColorMode = vm::setPhotoColorMode,
                            onSelectPhotoFilter = vm::setPhotoFilter,
                            onSelectVideoProfile = vm::setVideoProfile,
                            onSelectVideoFilter = vm::setVideoFilter,
                            onSelectVideoLut = vm::setVideoLut,
                            onRequestImportCube = { scope ->
                                pendingLutImportScope = scope
                                cubeDocumentLauncher.launch(arrayOf("*/*"))
                            },
                            onUpdateEnhancement = vm::updateEnhancement,
                            onUpdateCaptureAspectRatio = vm::updateCaptureAspectRatio,
                            onUpdateVideoQuality = vm::updateVideoQuality,
                            onUpdateHapticFeedback = vm::updateHapticFeedback,
                            onUpdateRawDng = vm::updateRawDngEnabled,
                            onUpdateMirrorFront = vm::updateMirrorFrontSelfie,
                            onSelectGridStyle = vm::setGridStyle,
                            onSelectProGridStyle = vm::selectGridStyle,
                            onToggleQuickGrid = vm::onGridSingleTap,
                            onToggleHorizon = vm::toggleHorizon,
                            onToggleCenterMark = vm::toggleCenterMark,
                            onSelectManualAperture = vm::selectManualAperture,
                            onSetApertureAuto = vm::setApertureAuto,
                            onDismissBanner = vm::clearBanner
                        )
                    }

                    AppRoute.GALLERY -> {
                        GalleryScreen(
                            items = uiState.galleryItems,
                            onBack = { vm.navigateTo(AppRoute.CAMERA) },
                            onRefresh = vm::refreshGallery,
                            onOpenItem = vm::openMediaViewer,
                            onOpenExternalUri = { uri, isVideo ->
                                vm.openMediaViewer(
                                    GalleryMediaItem(
                                        id = System.currentTimeMillis(),
                                        uri = uri,
                                        displayName = "Device Media",
                                        mimeType = if (isVideo) "video/mp4" else "image/jpeg",
                                        isVideo = isVideo,
                                        dateAddedSeconds = System.currentTimeMillis() / 1000L,
                                        sizeBytes = 0L,
                                        width = 0,
                                        height = 0
                                    )
                                )
                            }
                        )
                    }

                    AppRoute.MEDIA_VIEWER -> {
                        val item = uiState.selectedMediaItem
                        if (item != null) {
                            MediaViewerScreen(
                                item = item,
                                exifDetails = uiState.selectedMediaExif,
                                onBack = { vm.navigateTo(AppRoute.GALLERY) },
                                onDelete = vm::deleteMediaItem
                            )
                        } else {
                            vm.navigateTo(AppRoute.GALLERY)
                        }
                    }

                    AppRoute.SETTINGS -> {
                        SettingsScreen(
                            uiState = uiState,
                            onBack = { vm.navigateTo(AppRoute.CAMERA) },
                            onUpdatePhotoResolution = vm::updatePhotoResolution,
                            onUpdatePhotoFormat = vm::updatePhotoOutputFormat,
                            onUpdateCaptureAspectRatio = vm::updateCaptureAspectRatio,
                            onUpdateRawDng = vm::updateRawDngEnabled,
                            onUpdateMirrorFront = vm::updateMirrorFrontSelfie,
                            onToggleLocationTagging = { enabled ->
                                if (enabled && !uiState.hasLocationPermission) {
                                    locationLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                                } else {
                                    vm.updateLocationTagging(enabled)
                                }
                            },
                            onUpdateVideoQuality = vm::updateVideoQuality,
                            onUpdateStabilization = vm::updateStabilization,
                            onUpdateRememberFlags = vm::updateRememberFlags,
                            onToggleTelemetry = vm::toggleLiveTelemetry,
                            onRequestImportCube = { scope ->
                                pendingLutImportScope = scope
                                cubeDocumentLauncher.launch(arrayOf("*/*"))
                            },
                            onDeleteCustomLut = vm::deleteCustomLut,
                            onUpdatePerformance = vm::updatePerformanceSettings,
                            onRequestPermissions = {
                                camMicLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
                            }
                        )
                    }
                }
            }
        }
    }
}
