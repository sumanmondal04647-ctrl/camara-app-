package com.example.ui

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.graphics.SurfaceTexture
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.util.Log
import android.util.Size
import androidx.camera.core.MeteringPointFactory
import androidx.camera.core.Preview
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.viewModelScope
import com.example.aperture.ApertureControlMode
import com.example.aperture.ApertureController
import com.example.aperture.ApertureUiState
import com.example.bokeh.DepthMapEngine
import com.example.bokeh.SubjectMaskEngine
import com.example.boost.ColorGradeConfig
import com.example.boost.CubeLut3D as BoostCubeLut3D
import com.example.boost.NaturalColorProfile
import com.example.camera.Camera2Controller
import com.example.camera.CameraGlRenderer
import com.example.camera.CameraManager
import com.example.camera.ColorMath
import com.example.camera.ColorPipelineParams
import com.example.camera.DeviceCapabilityDetector
import com.example.camera.FilterCatalog
import com.example.camera.LuminanceHistogramData
import com.example.camera.LuminanceHistogramEngine
import com.example.camera.PhotoOutputFormat
import com.example.camera.PhotoProcessingPipeline
import com.example.camera.PortraitBlurEngine
import com.example.camera.PortraitBlurLiveState
import com.example.camera.PreviewColorEffectHelper
import com.example.camera.RawAndJpegCapture
import com.example.camera.VideoRecorderEngine
import com.example.camera.ZoomPresetHelper
import com.example.data.LucumPreferences
import com.example.data.LutImportResult
import com.example.data.LutRepository
import com.example.data.MediaGalleryRepository
import com.example.data.SettingsRepository
import com.example.config.CameraLabConfig
import com.example.flash.FlashLoopController
import com.example.grid.ProGridController
import com.example.session.CameraSessionGuard
import com.example.video.VideoPlaybackGuard
import com.example.whitebalance.WhiteBalanceController
import com.example.domain.model.CameraLensInfo
import com.example.domain.model.CameraMode
import com.example.domain.model.CameraResolutionOption
import com.example.domain.model.CaptureAspectRatio
import com.example.domain.model.DeviceProfile
import com.example.domain.model.FlashMode
import com.example.domain.model.FocalLengthPreset
import com.example.domain.model.FocusFeedbackState
import com.example.domain.model.FocusReticleUiState
import com.example.domain.model.GalleryMediaItem
import com.example.domain.model.GridGeometryHelper
import com.example.domain.model.GridOverlayOption
import com.example.domain.model.GridStyle
import com.example.domain.model.HorizonLevelHelper
import com.example.domain.model.ImageEnhancementSettings
import com.example.domain.model.LutCategory
import com.example.domain.model.LutMetadata
import com.example.domain.model.LutTargetScope
import com.example.domain.model.ManualCameraSettings
import com.example.domain.model.MediaExifDetails
import com.example.domain.model.PerformanceTier
import com.example.domain.model.PhotoColorMode
import com.example.domain.model.PhotoFilterPreset
import com.example.domain.model.PreviewQualityPreference
import com.example.domain.model.StabilizationOption
import com.example.domain.model.TimerOption
import com.example.domain.model.VideoColorProfile
import com.example.domain.model.VideoFilterPreset
import com.example.domain.model.VideoQualityHelper
import com.example.domain.model.VideoQualityProfile
import com.example.domain.model.WhiteBalancePreset
import com.example.ui.components.AeAfLockController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.atan2

enum class AppRoute {
    CAMERA,
    GALLERY,
    MEDIA_VIEWER,
    SETTINGS
}

data class CameraUiState(
    val route: AppRoute = AppRoute.CAMERA,
    val deviceProfile: DeviceProfile? = null,
    val availableModes: List<CameraMode> = listOf(CameraMode.PHOTO, CameraMode.VIDEO),
    val currentMode: CameraMode = CameraMode.PHOTO,
    val isFrontCameraSelected: Boolean = false,
    val activeLens: CameraLensInfo? = null,
    val availableBackLenses: List<CameraLensInfo> = emptyList(),
    val focalLengthPresets: List<FocalLengthPreset> = emptyList(),
    val videoZoomPresets: List<ZoomPresetHelper.VideoZoomPreset> = emptyList(),
    val activeZoomRatio: Float = 1.0f,
    val isCameraStreaming: Boolean = false,
    val hasCameraPermission: Boolean = false,
    val hasAudioPermission: Boolean = false,
    val hasLocationPermission: Boolean = false,
    val flashLoopState: CameraLabConfig.FlashLoopState = CameraLabConfig.FlashLoopState.OFF,
    val autoFlashRequired: Boolean = false,
    val isTorchOn: Boolean = false,
    val manualSettings: ManualCameraSettings = ManualCameraSettings(),
    val focusReticle: FocusReticleUiState = FocusReticleUiState(),
    val liveIso: Int? = null,
    val liveExposureNs: Long? = null,
    val levelRollDegrees: Float = 0f,
    val previewFps: Long = 0L,
    val isCapturing: Boolean = false,
    val captureProgressMessage: String? = null,
    val shutterBlinkToken: Long = 0L,
    val timerRemainingSeconds: Int = 0,
    val isRecordingVideo: Boolean = false,
    val isRecordingPaused: Boolean = false,
    val recordingElapsedSeconds: Long = 0L,
    val panoramaFrameCount: Int = 0,
    val isPanoramaCapturing: Boolean = false,
    val panoramaPanProgress: Float = 0f,
    val gridOverlayState: CameraLabConfig.GridOverlayState = CameraLabConfig.GridOverlayState(),
    val apertureState: ApertureUiState = ApertureUiState(
        mode = ApertureControlMode.AUTO,
        selectedFStop = ApertureController.DEFAULT_PORTRAIT_FSTOP,
        effectiveFStop = ApertureController.DEFAULT_PORTRAIT_FSTOP,
        displayLabel = CameraLabConfig.Aperture.formatLabel(ApertureController.DEFAULT_PORTRAIT_FSTOP),
        isOpticalBokehActive = true
    ),
    val prefs: LucumPreferences = LucumPreferences(),
    val liveColorParams: ColorPipelineParams = ColorPipelineParams(),
    val portraitBlurState: PortraitBlurLiveState = PortraitBlurLiveState(),
    val allLuts: List<LutMetadata> = emptyList(),
    val galleryItems: List<GalleryMediaItem> = emptyList(),
    val selectedMediaItem: GalleryMediaItem? = null,
    val selectedMediaExif: MediaExifDetails? = null,
    val statusBanner: String? = null,
    val errorMessage: String? = null
)

class CameraViewModel(application: Application) : AndroidViewModel(application), SensorEventListener {

    private val settingsRepo = SettingsRepository(application)
    private val lutRepo = LutRepository(application)
    private val galleryRepo = MediaGalleryRepository(application)

    val glRenderer = CameraGlRenderer()
    private val whiteBalanceController = WhiteBalanceController("LucumWB")
    private val flashLoopController = FlashLoopController()
    private val proGridController = ProGridController()
    private val apertureController = ApertureController()
    private val cameraManager = CameraManager(application, whiteBalanceController, flashLoopController)
    private val camera2 = Camera2Controller(application, whiteBalanceController, flashLoopController)
    private val videoRecorder = VideoRecorderEngine(application)
    private val portraitBlurEngine = PortraitBlurEngine(application)
    private val subjectMaskEngine = SubjectMaskEngine(application)
    private val depthMapEngine = DepthMapEngine(application)
    private val histogramEngine = LuminanceHistogramEngine()
    private val sensorManager = application.getSystemService(Context.SENSOR_SERVICE) as SensorManager

    private val _uiState = MutableStateFlow(CameraUiState())
    val uiState: StateFlow<CameraUiState> = _uiState.asStateFlow()

    private val _liveHistogram = MutableStateFlow(LuminanceHistogramData())
    val liveHistogram: StateFlow<LuminanceHistogramData> = _liveHistogram.asStateFlow()

    private var viewfinderOutputSurfaceTexture: SurfaceTexture? = null
    private var viewfinderWidth: Int = 0
    private var viewfinderHeight: Int = 0
    private var previewSurfaceTexture: SurfaceTexture? = null
    private var cameraXLifecycleOwner: LifecycleOwner? = null
    private var cameraXSurfaceProvider: Preview.SurfaceProvider? = null
    private var timerJob: Job? = null
    private var recordingTimerJob: Job? = null
    private var recordingAccumulatedNanos: Long = 0L
    private var recordingSegmentStartNanos: Long = 0L
    private var focusClearJob: Job? = null
    private var colorPipelineJob: Job? = null
    private var photoCaptureJob: Job? = null
    private var panoramaCaptureJob: Job? = null
    private var videoStopJob: Job? = null
    private var isPaused = false

    private val panoramaFrames = mutableListOf<ByteArray>()
    private var panoStartYawRad = 0f
    private var currentYawRad = 0f
    private var lastCapturedYawRad = 0f

    private var isEvDragging = false
    private val isPhotoCaptureInFlight = AtomicBoolean(false)
    @Volatile
    private var isInitialDataLoaded = false

    companion object {
        private const val FOCUS_OVERLAY_TIMEOUT_MS = 2800L
    }

    init {
        setupCallbacks()
        loadInitialData()
    }

    private fun scheduleFocusOverlayFade() {
        focusClearJob?.cancel()
        if (isEvDragging || _uiState.value.focusReticle.isAeAfLocked) return
        focusClearJob = viewModelScope.launch {
            delay(FOCUS_OVERLAY_TIMEOUT_MS)
            if (!isEvDragging) {
                _uiState.update { state ->
                    if (state.focusReticle.isAeAfLocked) state
                    else state.copy(focusReticle = state.focusReticle.copy(visible = false))
                }
            }
        }
    }

    private fun handleFocusFeedback(state: FocusFeedbackState) {
        if (_uiState.value.focusReticle.isAeAfLocked) {
            portraitBlurEngine.onFocusLockChanged(true)
            return
        }
        when (state) {
            FocusFeedbackState.LOCKED -> portraitBlurEngine.onFocusLockChanged(true)
            FocusFeedbackState.FOCUSING, FocusFeedbackState.FAILED -> portraitBlurEngine.onFocusLockChanged(false)
            else -> {}
        }
        _uiState.update {
            it.copy(
                focusReticle = it.focusReticle.copy(state = state)
            )
        }
        if (state == FocusFeedbackState.LOCKED || state == FocusFeedbackState.FAILED) {
            scheduleFocusOverlayFade()
        }
    }

    private fun setupCallbacks() {
        portraitBlurEngine.onStateChanged = { pbState ->
            _uiState.update { it.copy(portraitBlurState = pbState) }
        }
        cameraManager.onCameraActiveChanged = { active ->
            if (usesCameraXPipeline()) {
                _uiState.update { it.copy(isCameraStreaming = active) }
            }
        }
        cameraManager.onFocusFeedback = ::handleFocusFeedback
        cameraManager.onFocusLockChanged = { locked ->
            portraitBlurEngine.onFocusLockChanged(locked)
        }
        cameraManager.onExtensionModeChanged = { extMode ->
            val state = _uiState.value
            val useSoftwarePortraitBlur = state.currentMode == CameraMode.PORTRAIT &&
                extMode != androidx.camera.extensions.ExtensionMode.BOKEH
            portraitBlurEngine.setPortraitModeActive(
                active = useSoftwarePortraitBlur,
                frontCamera = state.activeLens?.isFrontFacing == true
            )
        }
        cameraManager.onLiveTelemetry = { iso, exp ->
            if (usesCameraXPipeline()) {
                _uiState.update { it.copy(liveIso = iso, liveExposureNs = exp) }
            }
        }
        cameraManager.onAutoFlashRequiredChanged = { autoRequired ->
            if (usesCameraXPipeline()) {
                _uiState.update { it.copy(autoFlashRequired = autoRequired) }
            }
        }
        cameraManager.onCameraError = { msg ->
            if (CameraSessionGuard.isRecoverableSessionMessage(msg)) {
                _uiState.update { if (isPhotoCaptureInFlight.get()) it else it.copy(isCapturing = false) }
                if (_uiState.value.hasCameraPermission && _uiState.value.route == AppRoute.CAMERA && usesCameraXPipeline()) {
                    bindOrReopenCamera()
                }
            } else {
                _uiState.update { it.copy(errorMessage = msg, isCapturing = false) }
            }
        }

        camera2.onCameraActiveChanged = { active ->
            if (!usesCameraXPipeline()) {
                _uiState.update { it.copy(isCameraStreaming = active) }
            }
        }
        camera2.onFocusFeedback = ::handleFocusFeedback
        camera2.onLiveTelemetry = { iso, exp ->
            if (!usesCameraXPipeline()) {
                _uiState.update { it.copy(liveIso = iso, liveExposureNs = exp) }
            }
        }
        camera2.onAutoFlashRequiredChanged = { autoRequired ->
            if (!usesCameraXPipeline()) {
                _uiState.update { it.copy(autoFlashRequired = autoRequired) }
            }
        }
        camera2.onCameraError = { msg ->
            if (CameraSessionGuard.isRecoverableSessionMessage(msg)) {
                _uiState.update { if (isPhotoCaptureInFlight.get()) it else it.copy(isCapturing = false) }
                if (_uiState.value.hasCameraPermission && _uiState.value.route == AppRoute.CAMERA && !usesCameraXPipeline()) {
                    bindOrReopenCamera()
                }
            } else {
                _uiState.update { it.copy(errorMessage = msg, isCapturing = false) }
            }
        }
        glRenderer.onPreviewFrameStats = { fps ->
            _uiState.update { it.copy(previewFps = fps) }
        }
        glRenderer.onHistogramRgbaReady = { buffer, w, h ->
            histogramEngine.processRgbaBuffer(buffer, w, h)?.let { snapshot ->
                _liveHistogram.value = snapshot
            }
        }
    }

    private fun syncHistogramSamplingState(resetValues: Boolean = false) {
        val state = _uiState.value
        val shouldSample = state.hasCameraPermission &&
            state.route == AppRoute.CAMERA &&
            state.currentMode == CameraMode.PRO
        histogramEngine.setEnabled(shouldSample)
        glRenderer.setHistogramSamplingEnabled(shouldSample && !usesCameraXPipeline(state))
        if (!shouldSample || resetValues) {
            histogramEngine.reset()
            _liveHistogram.value = LuminanceHistogramData()
        }
    }

    private fun loadInitialData() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val appContext = getApplication<android.app.Application>()
                PhotoProcessingPipeline.cleanupStaleTempFiles(appContext.cacheDir)
                val profile = DeviceCapabilityDetector.detectDeviceProfile(appContext)
                isInitialDataLoaded = true
                val luts = lutRepo.loadAllLuts()
                val media = galleryRepo.loadLucumMedia()

                val backLenses = profile.detectedLenses.filter { !it.isFrontFacing }
                val saved = settingsRepo.preferencesFlow.first()
                val defaultLens = profile.detectedLenses.firstOrNull {
                    saved.rememberLastCamera && it.idKey == saved.lastCameraIdKey
                } ?: backLenses.firstOrNull { it.lensType == com.example.domain.model.LensType.WIDE }
                    ?: backLenses.firstOrNull()
                    ?: profile.detectedLenses.firstOrNull()

                val modes = buildAvailableModes(defaultLens)
                val presets = if (defaultLens != null) {
                    ZoomPresetHelper.buildPhotoFocalPresets(backLenses, defaultLens)
                } else emptyList()
                val videoPresets = if (defaultLens != null) {
                    ZoomPresetHelper.buildVideoZoomPresets(defaultLens.minZoom, defaultLens.maxZoom)
                } else emptyList()

                _uiState.update {
                    it.copy(
                        deviceProfile = profile,
                        availableBackLenses = backLenses,
                        activeLens = defaultLens,
                        isFrontCameraSelected = defaultLens?.isFrontFacing == true,
                        availableModes = modes,
                        focalLengthPresets = presets,
                        videoZoomPresets = videoPresets,
                        allLuts = luts,
                        galleryItems = media
                    )
                }
                refreshColorPipeline()
                withContext(Dispatchers.Main) {
                    if (_uiState.value.hasCameraPermission && _uiState.value.route == AppRoute.CAMERA) {
                        bindOrReopenCamera()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("LucumViewModel", "Initial data load failed", e)
            }
        }

        viewModelScope.launch {
            settingsRepo.preferencesFlow.collect { prefs ->
                val state = _uiState.value
                val syncedGrid = proGridController.restoreState(
                    activeStyle = prefs.proGridStyle,
                    lastActiveStyle = prefs.lastActiveProGridStyle,
                    horizonEnabled = prefs.horizonEnabled,
                    centerMarkEnabled = prefs.centerMarkEnabled
                )
                apertureController.restore(prefs.apertureMode, prefs.apertureFStop)
                val syncedAperture = apertureController.updateAutoEffectiveFStop(
                    isPortraitMode = state.currentMode == CameraMode.PORTRAIT
                )
                _uiState.update {
                    val restored = if (prefs.rememberLastCamera && !it.isCameraStreaming) {
                        it.deviceProfile?.detectedLenses?.firstOrNull { l -> l.idKey == prefs.lastCameraIdKey }
                    } else null
                    val updatedLens = restored ?: it.activeLens
                    val lensChanged = updatedLens?.idKey != it.activeLens?.idKey
                    val nextPhotoPresets = if (lensChanged && updatedLens != null) {
                        ZoomPresetHelper.buildPhotoFocalPresets(it.availableBackLenses, updatedLens)
                    } else it.focalLengthPresets
                    val nextVideoPresets = if (lensChanged && updatedLens != null) {
                        ZoomPresetHelper.buildVideoZoomPresets(updatedLens.minZoom, updatedLens.maxZoom)
                    } else it.videoZoomPresets
                    it.copy(
                        gridOverlayState = syncedGrid,
                        apertureState = syncedAperture,
                        prefs = prefs,
                        activeLens = updatedLens,
                        isFrontCameraSelected = updatedLens?.isFrontFacing ?: it.isFrontCameraSelected,
                        availableModes = buildAvailableModes(updatedLens),
                        focalLengthPresets = nextPhotoPresets,
                        videoZoomPresets = nextVideoPresets
                    )
                }
                syncActiveCameraControls()
                refreshColorPipeline()
            }
        }
    }

    private fun buildAvailableModes(lens: CameraLensInfo?): List<CameraMode> {
        if (lens == null) return listOf(CameraMode.PHOTO, CameraMode.VIDEO)
        return buildList {
            add(CameraMode.NIGHT)
            // Show Astro mode only when manual sensor supports >= 1s exposure time
            if (lens.supportsManualSensor && lens.maxExposureTimeMs >= 1000L && !lens.isFrontFacing) {
                add(CameraMode.ASTRO)
            }
            add(CameraMode.PORTRAIT)
            add(CameraMode.PHOTO)
            add(CameraMode.VIDEO)
            add(CameraMode.PRO)
            if (lens.supportedHighSpeedQualities.isNotEmpty() && !lens.isFrontFacing) {
                add(CameraMode.SLOW_MOTION)
            }
            if (!lens.isFrontFacing) {
                add(CameraMode.PANORAMA)
            }
        }
    }

    fun usesCameraXPipeline(state: CameraUiState = _uiState.value): Boolean {
        val rawActive = state.prefs.rawDngEnabled && (state.activeLens?.supportsRawDng == true)
        val manualAstro = state.currentMode == CameraMode.ASTRO &&
            state.activeLens?.supportsManualSensor == true
        return !state.currentMode.isVideoMode && !rawActive && !manualAstro
    }

    fun updatePermissions(camera: Boolean, audio: Boolean, location: Boolean) {
        val prevCam = _uiState.value.hasCameraPermission
        _uiState.update {
            it.copy(
                hasCameraPermission = camera,
                hasAudioPermission = audio,
                hasLocationPermission = location
            )
        }
        if (camera && !prevCam && _uiState.value.route == AppRoute.CAMERA) {
            bindOrReopenCamera()
        }
    }

    fun onCameraXPreviewReady(lifecycleOwner: LifecycleOwner, surfaceProvider: Preview.SurfaceProvider) {
        cameraXLifecycleOwner = lifecycleOwner
        cameraXSurfaceProvider = surfaceProvider
        if (_uiState.value.hasCameraPermission && _uiState.value.route == AppRoute.CAMERA && usesCameraXPipeline()) {
            bindOrReopenCamera()
        }
    }

    fun onCameraXPreviewCleared() {
        cameraXLifecycleOwner = null
        cameraXSurfaceProvider = null
        cameraManager.unbind()
    }

    fun onViewfinderSurfaceAvailable(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
        viewfinderOutputSurfaceTexture = surfaceTexture
        viewfinderWidth = width
        viewfinderHeight = height
        startGlRenderer(surfaceTexture, width, height)
    }

    private fun startGlRenderer(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
        val profile = _uiState.value.deviceProfile
        val maxPreview = resolvePreviewMaxWidth(profile, _uiState.value.prefs)
        glRenderer.start(
            outputSurfaceTexture = surfaceTexture,
            viewWidth = width,
            viewHeight = height,
            bufferWidth = maxPreview,
            bufferHeight = (maxPreview * 9) / 16
        ) { cameraSurfaceTex ->
            previewSurfaceTexture = cameraSurfaceTex
            if (_uiState.value.hasCameraPermission && _uiState.value.route == AppRoute.CAMERA && !usesCameraXPipeline()) {
                bindOrReopenCamera()
            }
        }
    }

    fun onViewfinderSurfaceSizeChanged(width: Int, height: Int) {
        viewfinderWidth = width
        viewfinderHeight = height
        glRenderer.updatePreviewSize(width, height)
    }

    fun onViewfinderSurfaceDestroyed() {
        viewfinderOutputSurfaceTexture = null
        viewfinderWidth = 0
        viewfinderHeight = 0
        previewSurfaceTexture = null
        camera2.closeCamera()
        glRenderer.stop()
    }

    fun onLifecycleResume() {
        isPaused = false
        registerSensors()
        if (isInitialDataLoaded) {
            refreshDeviceStatus()
        }
        if (_uiState.value.hasCameraPermission && _uiState.value.route == AppRoute.CAMERA) {
            syncHistogramSamplingState()
            if (usesCameraXPipeline()) {
                if (!cameraManager.hasActiveCamera()) {
                    bindOrReopenCamera()
                } else {
                    flashLoopController.resumeIfNeeded()
                    syncFlashUiState()
                }
            } else if (previewSurfaceTexture != null) {
                bindOrReopenCamera()
            } else {
                val outTex = viewfinderOutputSurfaceTexture
                if (outTex != null && viewfinderWidth > 0 && viewfinderHeight > 0) {
                    startGlRenderer(outTex, viewfinderWidth, viewfinderHeight)
                }
            }
        }
    }

    fun onLifecyclePause() {
        isPaused = true
        unregisterSensors()
        flashLoopController.pauseSmoothBlinkIfActive()
        syncFlashUiState()
        if (_uiState.value.isRecordingVideo) {
            stopVideoRecording()
        }
        timerJob?.cancel()
        focusClearJob?.cancel()
        histogramEngine.setEnabled(false)
        glRenderer.setHistogramSamplingEnabled(false)
        _liveHistogram.value = LuminanceHistogramData()
        _uiState.update { it.copy(timerRemainingSeconds = 0) }
        camera2.closeCamera()
    }

    fun onLifecycleStop() {
        unregisterSensors()
        flashLoopController.pauseSmoothBlinkIfActive()
        syncFlashUiState()
        if (_uiState.value.isRecordingVideo) {
            stopVideoRecording()
        }
        timerJob?.cancel()
        focusClearJob?.cancel()
        colorPipelineJob?.cancel()
        abortPanorama()
        histogramEngine.setEnabled(false)
        glRenderer.setHistogramSamplingEnabled(false)
        _liveHistogram.value = LuminanceHistogramData()
        _uiState.update {
            it.copy(
                timerRemainingSeconds = 0,
                isPanoramaCapturing = false
            )
        }
        previewSurfaceTexture = null
        cameraManager.unbind()
        camera2.closeCamera()
        glRenderer.stop()
        portraitBlurEngine.releaseClientResources()
        PreviewColorEffectHelper.clearCaches()
    }

    private fun registerSensors() {
        runCatching {
            sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
                sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
            }
            sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let {
                sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
            }
        }.onFailure { e ->
            Log.w("LucumViewModel", "Failed to register sensors", e)
        }
    }

    private fun unregisterSensors() {
        runCatching {
            sensorManager.unregisterListener(this)
        }.onFailure { e ->
            Log.w("LucumViewModel", "Failed to unregister sensors", e)
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) {
            val ax = event.values[0]
            val ay = event.values[1]
            val rawAngleDeg = Math.toDegrees(atan2(ax.toDouble(), ay.toDouble())).toFloat()
            val smoothed = HorizonLevelHelper.smoothRollDegrees(
                previousDegrees = _uiState.value.levelRollDegrees,
                targetDegrees = rawAngleDeg
            )
            _uiState.update { it.copy(levelRollDegrees = smoothed) }
        } else if (event.sensor.type == Sensor.TYPE_ROTATION_VECTOR) {
            val rotMat = FloatArray(9)
            val ori = FloatArray(3)
            SensorManager.getRotationMatrixFromVector(rotMat, event.values)
            SensorManager.getOrientation(rotMat, ori)
            currentYawRad = ori[0]

            if (_uiState.value.isPanoramaCapturing) {
                val delta = abs(angleDiffRad(currentYawRad, panoStartYawRad))
                val progress = (delta / 1.15f).coerceIn(0f, 1f)
                _uiState.update { it.copy(panoramaPanProgress = progress) }
                if (abs(angleDiffRad(currentYawRad, lastCapturedYawRad)) >= 0.24f && panoramaFrames.size < 5 && panoramaCaptureJob?.isActive != true) {
                    lastCapturedYawRad = currentYawRad
                    captureNextPanoramaFrame()
                }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun angleDiffRad(a: Float, b: Float): Float {
        var d = a - b
        while (d > Math.PI) d -= (2.0 * Math.PI).toFloat()
        while (d < -Math.PI) d += (2.0 * Math.PI).toFloat()
        return d
    }

    private fun resolvePreviewMaxWidth(profile: DeviceProfile?, prefs: LucumPreferences): Int {
        return when (prefs.previewQualityPreference) {
            PreviewQualityPreference.BATTERY_SAVER -> 1280
            PreviewQualityPreference.HIGH_DETAIL -> 1920
            PreviewQualityPreference.AUTOMATIC -> when (profile?.performanceTier) {
                PerformanceTier.LOW_MEMORY -> 1280
                PerformanceTier.BALANCED -> 1600
                PerformanceTier.HIGH, null -> 1920
            }
        }
    }

    private fun reopenActiveCamera() {
        bindOrReopenCamera()
    }

    private fun bindOrReopenCamera() {
        val state = _uiState.value
        if (!state.hasCameraPermission || state.route != AppRoute.CAMERA) return
        val lens = state.activeLens ?: return

        val isPortrait = state.currentMode == CameraMode.PORTRAIT
        val isProMode = state.currentMode == CameraMode.PRO
        portraitBlurEngine.setPortraitModeActive(isPortrait, lens.isFrontFacing)
        syncHistogramSamplingState()

        if (usesCameraXPipeline(state)) {
            val owner = cameraXLifecycleOwner ?: return
            val provider = cameraXSurfaceProvider ?: return
            previewSurfaceTexture = null
            camera2.closeCamera()
            glRenderer.stop()
            val jpegSize = pickSelectedJpegSize(lens, state.prefs)
            val histogramAnalyzer = if (isProMode) {
                histogramEngine.createImageAnalysisAnalyzer { snapshot ->
                    _liveHistogram.value = snapshot
                }
            } else null
            cameraManager.initialize(
                lifecycleOwner = owner,
                surfaceProvider = provider,
                lens = lens,
                jpegTargetSize = jpegSize,
                flashMode = state.prefs.flashMode,
                cameraMode = state.currentMode,
                useHdrWhenSupported = state.prefs.enhancement.useHdrWhenSupported,
                enablePortraitAnalysis = isPortrait,
                portraitAnalyzer = if (isPortrait) portraitBlurEngine.createLiveAnalyzer() else null,
                enableHistogramAnalysis = isProMode,
                histogramAnalyzer = histogramAnalyzer,
                initialManual = state.manualSettings,
                initialEnhancement = state.prefs.enhancement,
                initialStabilization = state.prefs.stabilizationOption,
                initialIsVideoMode = state.currentMode.isVideoMode,
                initialIsPortraitOrPhoto = state.currentMode == CameraMode.PHOTO || state.currentMode == CameraMode.PORTRAIT
            ) {
                syncFlashUiState()
                syncActiveCameraControls()
            }
        } else {
            cameraManager.unbind()
            val camTex = previewSurfaceTexture ?: return
            val prefs = state.prefs
            val jpegSize = pickSelectedJpegSize(lens, prefs)
            val previewMax = resolvePreviewMaxWidth(state.deviceProfile, prefs)
            val hsProfile = if (state.currentMode == CameraMode.SLOW_MOTION) {
                lens.supportedHighSpeedQualities.firstOrNull()
            } else null
            val hsFps = hsProfile?.supportedFps?.firstOrNull() ?: 120

            camera2.openCamera(
                lens = lens,
                previewSurfaceTexture = camTex,
                jpegSize = jpegSize,
                enableRawDng = prefs.rawDngEnabled && lens.supportsRawDng,
                mode = state.currentMode,
                previewMaxWidth = previewMax,
                highSpeedProfile = hsProfile,
                highSpeedFps = hsFps,
                initialZoom = state.activeZoomRatio,
                initialFlash = prefs.flashMode,
                initialTorch = flashLoopController.snapshot().isTorchCurrentlyLit,
                initialManual = state.manualSettings,
                initialEnhancement = prefs.enhancement,
                initialStabilization = prefs.stabilizationOption
            ) { pSize ->
                glRenderer.updateCameraBufferSize(
                    width = pSize.width,
                    height = pSize.height,
                    frontFacing = lens.isFrontFacing,
                    rotationDeg = lens.sensorOrientation
                )
                syncFlashUiState()
                syncActiveCameraControls()
            }
        }
    }

    private fun pickSelectedJpegSize(lens: CameraLensInfo, prefs: LucumPreferences): Size {
        val exact = lens.supportedJpegSizes.firstOrNull {
            it.width == prefs.selectedJpegWidth && it.height == prefs.selectedJpegHeight
        }
        return if (exact != null) {
            Size(exact.width, exact.height)
        } else {
            val best = lens.supportedJpegSizes.firstOrNull()
            if (best != null) Size(best.width, best.height) else Size(4000, 3000)
        }
    }

    fun selectMode(mode: CameraMode) {
        if (_uiState.value.isRecordingVideo || _uiState.value.isCapturing) return
        cancelTimer()
        val prevMode = _uiState.value.currentMode
        val prevUseCameraX = usesCameraXPipeline(_uiState.value)
        val wasLocked = _uiState.value.focusReticle.isAeAfLocked

        val nextAperture = apertureController.updateAutoEffectiveFStop(
            isPortraitMode = mode == CameraMode.PORTRAIT
        )
        _uiState.update { state ->
            val lens = state.activeLens
            val nextZoom = if (lens != null) {
                ZoomPresetHelper.resolveModeSwitchZoomRatio(
                    prevMode = prevMode,
                    nextMode = mode,
                    currentZoomRatio = state.activeZoomRatio,
                    minZoom = lens.minZoom,
                    maxZoom = lens.maxZoom
                )
            } else 1.0f
            val nextPhotoPresets = if (lens != null) {
                ZoomPresetHelper.buildPhotoFocalPresets(state.availableBackLenses, lens)
            } else emptyList()
            val nextVideoPresets = if (lens != null) {
                ZoomPresetHelper.buildVideoZoomPresets(lens.minZoom, lens.maxZoom)
            } else emptyList()
            state.copy(
                currentMode = mode,
                apertureState = nextAperture,
                activeZoomRatio = nextZoom,
                focalLengthPresets = nextPhotoPresets,
                videoZoomPresets = nextVideoPresets,
                manualSettings = if (mode != prevMode) {
                    state.manualSettings.copy(exposureCompIndex = 0, aeLock = false)
                } else {
                    state.manualSettings
                },
                focusReticle = if (mode != prevMode) {
                    AeAfLockController.unlockOnModeSwitch(state.focusReticle)
                } else {
                    state.focusReticle
                }
            )
        }
        if (mode != prevMode) {
            isEvDragging = false
            focusClearJob?.cancel()
            if (wasLocked) {
                cameraManager.cancelFocusAndMetering()
            }
        }
        val nextUseCameraX = usesCameraXPipeline(_uiState.value)
        val portraitBoundaryCrossed = (mode == CameraMode.PORTRAIT) != (prevMode == CameraMode.PORTRAIT)
        val proBoundaryCrossed = (mode == CameraMode.PRO) != (prevMode == CameraMode.PRO)
        portraitBlurEngine.setPortraitModeActive(
            active = mode == CameraMode.PORTRAIT,
            frontCamera = _uiState.value.activeLens?.isFrontFacing == true
        )
        syncHistogramSamplingState(resetValues = proBoundaryCrossed)

        val isFront = _uiState.value.activeLens?.isFrontFacing == true
        val useHdr = _uiState.value.prefs.enhancement.useHdrWhenSupported
        val prevExt = cameraManager.resolveDesiredExtensionMode(prevMode, isFront, useHdr)
        val nextExt = cameraManager.resolveDesiredExtensionMode(mode, isFront, useHdr)
        val extensionChanged = prevExt != nextExt

        val needsReopen = mode == CameraMode.SLOW_MOTION ||
            prevMode == CameraMode.SLOW_MOTION ||
            prevUseCameraX != nextUseCameraX ||
            (nextUseCameraX && (portraitBoundaryCrossed || proBoundaryCrossed || extensionChanged)) ||
            (!nextUseCameraX && mode.isVideoMode != prevMode.isVideoMode)

        focusClearJob?.cancel()
        abortPanorama()
        refreshColorPipeline()
        if (needsReopen) {
            if (prevUseCameraX && !nextUseCameraX) {
                cameraManager.unbind()
            } else if (!prevUseCameraX && nextUseCameraX) {
                previewSurfaceTexture = null
                camera2.closeCamera()
                glRenderer.stop()
            } else {
                bindOrReopenCamera()
            }
        } else {
            syncActiveCameraControls()
        }
    }

    fun selectLens(lens: CameraLensInfo) {
        if (_uiState.value.isRecordingVideo || _uiState.value.isCapturing) return
        cancelTimer()
        flashLoopController.pauseSmoothBlinkIfActive()
        val wasLocked = _uiState.value.focusReticle.isAeAfLocked
        val presets = ZoomPresetHelper.buildPhotoFocalPresets(_uiState.value.availableBackLenses, lens)
        val videoPresets = ZoomPresetHelper.buildVideoZoomPresets(lens.minZoom, lens.maxZoom)
        val modes = buildAvailableModes(lens)
        val nextMode = if (modes.contains(_uiState.value.currentMode)) _uiState.value.currentMode else CameraMode.PHOTO
        portraitBlurEngine.setPortraitModeActive(nextMode == CameraMode.PORTRAIT, lens.isFrontFacing)

        _uiState.update {
            it.copy(
                activeLens = lens,
                isFrontCameraSelected = lens.isFrontFacing,
                activeZoomRatio = 1.0f.coerceIn(lens.minZoom, lens.maxZoom),
                focalLengthPresets = presets,
                videoZoomPresets = videoPresets,
                availableModes = modes,
                currentMode = nextMode,
                isTorchOn = false,
                manualSettings = ManualCameraSettings(),
                focusReticle = AeAfLockController.unlockOnLensFlip(it.focusReticle)
            )
        }
        isEvDragging = false
        if (wasLocked) {
            cameraManager.cancelFocusAndMetering()
        }
        viewModelScope.launch {
            if (_uiState.value.prefs.rememberLastCamera) {
                settingsRepo.updateLastCameraId(lens.idKey)
            }
        }
        focusClearJob?.cancel()
        abortPanorama()
        syncHistogramSamplingState(resetValues = true)
        reopenActiveCamera()
    }

    fun toggleFrontBackCamera() {
        val profile = _uiState.value.deviceProfile ?: return
        val currentlyFront = _uiState.value.isFrontCameraSelected
        val target = if (currentlyFront) {
            profile.detectedLenses.firstOrNull { !it.isFrontFacing && it.lensType == com.example.domain.model.LensType.WIDE }
                ?: profile.detectedLenses.firstOrNull { !it.isFrontFacing }
        } else {
            profile.detectedLenses.firstOrNull { it.isFrontFacing }
        }
        if (target != null) {
            selectLens(target)
        } else {
            showBanner("No alternate camera detected on this device.")
        }
    }

    fun applyFocalLengthPreset(preset: FocalLengthPreset) {
        if (_uiState.value.isCapturing) return
        val all = _uiState.value.deviceProfile?.detectedLenses ?: return
        val targetLens = all.firstOrNull {
            it.cameraId == preset.preferredCameraId && it.physicalCameraId == preset.preferredPhysicalId
        } ?: _uiState.value.activeLens ?: return

        val clampedZoom = preset.requiredZoomRatio.coerceIn(targetLens.minZoom, targetLens.maxZoom)
        if (targetLens.idKey != _uiState.value.activeLens?.idKey) {
            if (_uiState.value.isRecordingVideo || _uiState.value.isPanoramaCapturing) return
            val nextVideoPresets = ZoomPresetHelper.buildVideoZoomPresets(targetLens.minZoom, targetLens.maxZoom)
            _uiState.update {
                it.copy(
                    activeLens = targetLens,
                    activeZoomRatio = clampedZoom,
                    videoZoomPresets = nextVideoPresets
                )
            }
            viewModelScope.launch {
                if (_uiState.value.prefs.rememberLastCamera) settingsRepo.updateLastCameraId(targetLens.idKey)
            }
            reopenActiveCamera()
        } else {
            setZoomRatio(clampedZoom)
        }
    }

    fun applyVideoZoomStep(step: ZoomPresetHelper.VideoZoomPreset) {
        val state = _uiState.value
        if (state.isCapturing) return
        val activeLens = state.activeLens ?: return
        if (activeLens.lensType == com.example.domain.model.LensType.MACRO && !state.isRecordingVideo) {
            val mainWide = state.availableBackLenses.firstOrNull {
                it.lensType == com.example.domain.model.LensType.WIDE
            } ?: state.availableBackLenses.firstOrNull {
                it.lensType != com.example.domain.model.LensType.MACRO
            } ?: activeLens
            val clamped = step.multiplier.toFloat().coerceIn(mainWide.minZoom, mainWide.maxZoom)
            _uiState.update {
                it.copy(
                    activeLens = mainWide,
                    activeZoomRatio = clamped,
                    focalLengthPresets = ZoomPresetHelper.buildPhotoFocalPresets(it.availableBackLenses, mainWide),
                    videoZoomPresets = ZoomPresetHelper.buildVideoZoomPresets(mainWide.minZoom, mainWide.maxZoom)
                )
            }
            reopenActiveCamera()
        } else {
            setZoomRatio(step.multiplier.toFloat().coerceIn(activeLens.minZoom, activeLens.maxZoom))
        }
    }

    fun setZoomRatio(zoom: Float) {
        val lens = _uiState.value.activeLens ?: return
        val clamped = zoom.coerceIn(lens.minZoom, lens.maxZoom)
        _uiState.update { it.copy(activeZoomRatio = clamped) }
        syncActiveCameraControls()
    }

    fun onViewfinderTap(
        nx: Float,
        ny: Float,
        meteringPointFactory: MeteringPointFactory? = null,
        px: Float = 0f,
        py: Float = 0f
    ) {
        val wasLocked = _uiState.value.focusReticle.isAeAfLocked
        val usingCameraX = usesCameraXPipeline()
        _uiState.update {
            it.copy(
                focusReticle = AeAfLockController.unlockOnTap(nx, ny, System.currentTimeMillis()),
                manualSettings = if (wasLocked && !usingCameraX) {
                    it.manualSettings.copy(aeLock = false)
                } else {
                    it.manualSettings
                }
            )
        }
        if (usingCameraX) {
            if (wasLocked) {
                cameraManager.cancelFocusAndMetering()
            }
            if (meteringPointFactory != null) {
                cameraManager.triggerTapToFocus(meteringPointFactory, px, py)
            }
        } else {
            if (wasLocked) {
                syncActiveCameraControls()
            }
            camera2.triggerTapToFocus(nx, ny)
        }
        scheduleFocusOverlayFade()
    }

    fun onViewfinderLongPress(
        nx: Float,
        ny: Float,
        meteringPointFactory: MeteringPointFactory? = null,
        px: Float = 0f,
        py: Float = 0f
    ) {
        focusClearJob?.cancel()
        isEvDragging = false
        val usingCameraX = usesCameraXPipeline()
        _uiState.update {
            it.copy(
                focusReticle = AeAfLockController.lock(nx, ny, System.currentTimeMillis()),
                manualSettings = if (!usingCameraX) {
                    it.manualSettings.copy(aeLock = true)
                } else {
                    it.manualSettings
                }
            )
        }
        portraitBlurEngine.onFocusLockChanged(true)
        if (usingCameraX) {
            if (meteringPointFactory != null) {
                cameraManager.triggerAeAfLock(meteringPointFactory, px, py)
            }
        } else {
            camera2.triggerTapToFocus(nx, ny)
            syncActiveCameraControls()
        }
    }

    fun onUnlockAeAfLock() {
        focusClearJob?.cancel()
        isEvDragging = false
        val usingCameraX = usesCameraXPipeline()
        _uiState.update {
            it.copy(
                focusReticle = AeAfLockController.unlockOnPillClick(it.focusReticle),
                manualSettings = if (!usingCameraX) {
                    it.manualSettings.copy(aeLock = false)
                } else {
                    it.manualSettings
                }
            )
        }
        portraitBlurEngine.onFocusLockChanged(false)
        if (usingCameraX) {
            cameraManager.cancelFocusAndMetering()
        } else {
            syncActiveCameraControls()
        }
    }

    fun onViewfinderEvChange(index: Int) {
        val lens = _uiState.value.activeLens ?: return
        val range = lens.exposureCompRange ?: return
        if (range.lower >= range.upper) return
        val clamped = range.clamp(index)
        _uiState.update {
            it.copy(
                manualSettings = it.manualSettings.copy(exposureCompIndex = clamped)
            )
        }
        if (usesCameraXPipeline()) {
            cameraManager.setExposureCompensationIndex(clamped)
        } else {
            syncActiveCameraControls()
        }
        if (!isEvDragging) {
            scheduleFocusOverlayFade()
        }
    }

    fun onViewfinderEvDragActiveChanged(dragging: Boolean) {
        isEvDragging = dragging
        if (dragging) {
            focusClearJob?.cancel()
        } else if (_uiState.value.focusReticle.visible && !_uiState.value.focusReticle.isAeAfLocked) {
            scheduleFocusOverlayFade()
        }
    }

    fun cycleFlashState() {
        val lens = _uiState.value.activeLens ?: return
        if (!lens.hasFlash) {
            showBanner("This camera lens does not have a hardware flash unit.")
            return
        }
        val snap = flashLoopController.cycleState()
        _uiState.update {
            it.copy(
                flashLoopState = snap.loopState,
                autoFlashRequired = snap.autoFlashRequired,
                isTorchOn = snap.isTorchCurrentlyLit
            )
        }
        if (usesCameraXPipeline()) {
            cameraManager.applyStillCaptureFlashDecision(snap.stillCaptureDecision)
        } else {
            syncActiveCameraControls()
        }
    }

    private fun syncFlashUiState() {
        val snap = flashLoopController.snapshot()
        _uiState.update {
            it.copy(
                flashLoopState = snap.loopState,
                autoFlashRequired = snap.autoFlashRequired,
                isTorchOn = snap.isTorchCurrentlyLit
            )
        }
    }

    fun cycleTimer() {
        val next = when (_uiState.value.prefs.timerOption) {
            TimerOption.OFF -> TimerOption.THREE
            TimerOption.THREE -> TimerOption.FIVE
            TimerOption.FIVE -> TimerOption.TEN
            TimerOption.TEN -> TimerOption.OFF
        }
        viewModelScope.launch { settingsRepo.updateTimerOption(next) }
    }

    fun setGridOverlay(option: GridOverlayOption) {
        val nextPro = SettingsRepository.mapLegacyGridToPro(option.name)
        val nextState = proGridController.selectGridStyle(nextPro)
        _uiState.update { it.copy(gridOverlayState = nextState) }
        viewModelScope.launch { settingsRepo.updateProGridState(nextState) }
    }

    fun setGridStyle(style: GridStyle) {
        val nextState = if (style == GridStyle.CENTER_CROSS) {
            proGridController.toggleCenterMark()
        } else {
            val nextPro = SettingsRepository.mapLegacyGridToPro(style.name)
            proGridController.selectGridStyle(nextPro)
        }
        _uiState.update { it.copy(gridOverlayState = nextState) }
        viewModelScope.launch { settingsRepo.updateProGridState(nextState) }
    }

    fun setProGridStyle(style: CameraLabConfig.GridStyle) {
        selectGridStyle(style)
    }

    fun selectGridStyle(style: CameraLabConfig.GridStyle) {
        val nextState = proGridController.selectGridStyle(style)
        _uiState.update { it.copy(gridOverlayState = nextState) }
        viewModelScope.launch { settingsRepo.updateProGridState(nextState) }
    }

    fun toggleQuickGrid() {
        onGridSingleTap()
    }

    fun onGridSingleTap() {
        val nextState = proGridController.onSingleTapToggle()
        _uiState.update { it.copy(gridOverlayState = nextState) }
        viewModelScope.launch { settingsRepo.updateProGridState(nextState) }
    }

    fun toggleHorizon() {
        val nextState = proGridController.toggleHorizon()
        _uiState.update { it.copy(gridOverlayState = nextState) }
        viewModelScope.launch { settingsRepo.updateProGridState(nextState) }
    }

    fun toggleCenterMark() {
        val nextState = proGridController.toggleCenterMark()
        _uiState.update { it.copy(gridOverlayState = nextState) }
        viewModelScope.launch { settingsRepo.updateProGridState(nextState) }
    }

    fun updateManualSettings(transform: (ManualCameraSettings) -> ManualCameraSettings) {
        _uiState.update { it.copy(manualSettings = transform(it.manualSettings)) }
        syncActiveCameraControls()
    }

    fun resetManualSettings() {
        _uiState.update { it.copy(manualSettings = ManualCameraSettings()) }
        syncActiveCameraControls()
    }

    fun setPhotoColorMode(mode: PhotoColorMode, intensity: Float = _uiState.value.prefs.photoColorIntensity) {
        viewModelScope.launch { settingsRepo.updatePhotoColorMode(mode, intensity) }
    }

    fun setPhotoFilter(preset: PhotoFilterPreset, intensity: Float) {
        viewModelScope.launch { settingsRepo.updatePhotoFilter(preset.id, intensity) }
    }

    fun setVideoProfile(profile: VideoColorProfile, intensity: Float = _uiState.value.prefs.videoProfileIntensity) {
        viewModelScope.launch { settingsRepo.updateVideoProfile(profile, intensity) }
    }

    fun setVideoFilter(preset: VideoFilterPreset, intensity: Float) {
        viewModelScope.launch { settingsRepo.updateVideoFilter(preset.id, intensity) }
    }

    fun setPhotoLut(lutId: String?, intensity: Float) {
        viewModelScope.launch { settingsRepo.updatePhotoLut(lutId, intensity) }
    }

    fun setVideoLut(lutId: String?, intensity: Float) {
        viewModelScope.launch { settingsRepo.updateVideoLut(lutId, intensity) }
    }

    fun importCubeLut(uri: Uri, scope: LutTargetScope, category: LutCategory) {
        val effectiveScope = LutTargetScope.VIDEO
        viewModelScope.launch {
            when (val res = lutRepo.importCubeLut(uri, effectiveScope, category)) {
                is LutImportResult.Success -> {
                    val luts = lutRepo.loadAllLuts()
                    _uiState.update { it.copy(allLuts = luts) }
                    settingsRepo.updateVideoLut(res.metadata.id, 1.0f)
                    showBanner("Imported Video LUT: ${res.metadata.name}")
                }
                is LutImportResult.Failure -> {
                    _uiState.update { it.copy(errorMessage = res.errorMessage) }
                }
            }
        }
    }

    fun deleteCustomLut(id: String) {
        viewModelScope.launch {
            lutRepo.deleteCustomLut(id)
            val prefs = _uiState.value.prefs
            if (prefs.photoLutId == id) settingsRepo.updatePhotoLut(null, 1.0f)
            if (prefs.videoLutId == id) settingsRepo.updateVideoLut(null, 1.0f)
            _uiState.update { it.copy(allLuts = lutRepo.loadAllLuts()) }
        }
    }

    fun updateEnhancement(transform: (ImageEnhancementSettings) -> ImageEnhancementSettings) {
        val updated = transform(_uiState.value.prefs.enhancement)
        viewModelScope.launch { settingsRepo.updateEnhancement(updated) }
    }

    private fun refreshColorPipeline() {
        colorPipelineJob?.cancel()
        colorPipelineJob = viewModelScope.launch(Dispatchers.Default) {
            val state = _uiState.value
            val prefs = state.prefs
            val isVid = state.currentMode.isVideoMode
            val lutId = if (isVid) prefs.videoLutId else prefs.photoLutId
            val lut = lutId?.let {
                try {
                    lutRepo.loadLutData(it)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("LucumViewModel", "Preview LUT load failed", e)
                    null
                }
            }
            if (!isActive) return@launch
            val params = if (isVid) {
                val filter = FilterCatalog.videoFilters.firstOrNull { it.id == prefs.videoFilterId }
                    ?: FilterCatalog.videoFilters.first()
                ColorMath.buildVideoParams(
                    profile = prefs.videoProfile,
                    filter = filter,
                    filterIntensity = prefs.videoFilterIntensity,
                    lut = lut,
                    lutIntensity = prefs.videoLutIntensity,
                    profileIntensity = prefs.videoProfileIntensity
                )
            } else {
                val filter = FilterCatalog.photoFilters.firstOrNull { it.id == prefs.photoFilterId }
                    ?: FilterCatalog.photoFilters.first()
                ColorMath.buildPhotoParams(
                    colorMode = prefs.photoColorMode,
                    filter = filter,
                    filterIntensity = prefs.photoFilterIntensity,
                    lut = lut,
                    lutIntensity = prefs.photoLutIntensity,
                    colorIntensity = prefs.photoColorIntensity
                )
            }
            if (!isActive) return@launch
            _uiState.update { it.copy(liveColorParams = params) }
            glRenderer.updateEnhancementSettings(prefs.enhancement)
            glRenderer.updateColorParams(params)
        }
    }

    private fun syncSoftwareWbFallback(manual: ManualCameraSettings) {
        val shift = CameraManager.resolveWhiteBalanceShift(manual)
        if (whiteBalanceController.shouldUseSoftwareFallback(shift)) {
            val (r, g, b) = whiteBalanceController.normalizedRgbScales(shift)
            glRenderer.updateSoftwareWbScale(r, g, b)
        } else {
            glRenderer.updateSoftwareWbScale(1.0f, 1.0f, 1.0f)
        }
    }

    private fun syncActiveCameraControls() {
        val state = _uiState.value
        glRenderer.updateEnhancementSettings(state.prefs.enhancement)
        if (usesCameraXPipeline(state)) {
            cameraManager.setZoomRatio(state.activeZoomRatio)
            cameraManager.applyStillCaptureFlashDecision(flashLoopController.resolveStillCaptureDecision())
            cameraManager.applyCamera2Controls(
                lens = state.activeLens,
                manual = state.manualSettings,
                enhancement = state.prefs.enhancement,
                stabilization = state.prefs.stabilizationOption,
                isPortraitOrPhoto = state.currentMode == CameraMode.PHOTO || state.currentMode == CameraMode.PORTRAIT,
                isVideoMode = state.currentMode.isVideoMode
            )
        } else {
            camera2.updateSettings(
                mode = state.currentMode,
                zoom = state.activeZoomRatio,
                flash = state.prefs.flashMode,
                torch = flashLoopController.snapshot().isTorchCurrentlyLit,
                manual = state.manualSettings,
                enhancement = state.prefs.enhancement,
                stabilization = state.prefs.stabilizationOption
            )
        }
        syncSoftwareWbFallback(state.manualSettings)
    }

    // --- Shutter & Capture Execution ---

    fun onShutterPressed() {
        val state = _uiState.value
        if (!state.hasCameraPermission || !state.isCameraStreaming) return

        // Prevent duplicate trigger during capture or active countdown
        if (state.isCapturing || isPhotoCaptureInFlight.get()) return
        if (state.timerRemainingSeconds > 0) {
            cancelTimer()
            return
        }

        when (state.currentMode) {
            CameraMode.VIDEO, CameraMode.SLOW_MOTION -> {
                if (state.isRecordingVideo) stopVideoRecording() else startVideoRecording()
            }
            CameraMode.PANORAMA -> {
                if (state.isPanoramaCapturing) finishPanoramaCapture() else startPanoramaCapture()
            }
            else -> {
                val timerSec = state.prefs.timerOption.seconds
                if (timerSec > 0) {
                    startTimerAndCapture(timerSec)
                } else {
                    executePhotoCapture()
                }
            }
        }
    }

    fun cancelTimer() {
        timerJob?.cancel()
        _uiState.update { it.copy(timerRemainingSeconds = 0) }
    }

    private fun startTimerAndCapture(seconds: Int) {
        timerJob?.cancel()
        timerJob = viewModelScope.launch {
            for (sec in seconds downTo 1) {
                _uiState.update { it.copy(timerRemainingSeconds = sec) }
                delay(1000)
            }
            _uiState.update { it.copy(timerRemainingSeconds = 0) }
            executePhotoCapture()
        }
    }

    private fun executePhotoCapture() {
        val state = _uiState.value
        if (state.route != AppRoute.CAMERA || !state.isCameraStreaming || state.currentMode.isVideoMode) return
        val lens = state.activeLens ?: return
        if (state.deviceProfile?.isLowStorage == true) {
            _uiState.update { it.copy(errorMessage = "Low device storage (<500 MB free). Free up space to capture.") }
            return
        }

        if (!isPhotoCaptureInFlight.compareAndSet(false, true)) return

        val shotPrefs = state.prefs
        val shotReticle = state.focusReticle
        val shotAperture = apertureController.currentState()
        val shotWbShift = CameraManager.resolveWhiteBalanceShift(state.manualSettings)

        val job = viewModelScope.launch {
            var pendingRaw: android.media.Image? = null
            try {
            val mode = state.currentMode
            val portraitBlurAllowedAtCapture = (mode == CameraMode.PORTRAIT) &&
                !cameraManager.isHardwareBokehExtensionActive() &&
                portraitBlurEngine.currentState().isBlurActive
            val frameCount = when {
                mode == CameraMode.NIGHT && state.deviceProfile?.performanceTier != PerformanceTier.LOW_MEMORY -> 3
                mode == CameraMode.ASTRO -> 2
                else -> 1
            }
            val msg = when (mode) {
                CameraMode.NIGHT -> "Capturing Night low-light frames..."
                CameraMode.ASTRO -> "Capturing Astro long-exposure sequence..."
                else -> null
            }

            _uiState.update {
                it.copy(
                    isCapturing = true,
                    captureProgressMessage = msg,
                    shutterBlinkToken = System.currentTimeMillis()
                )
            }

            // Determine honest hardware-bounded exposure for Night / Astro
            var overrideExpNs: Long? = null
            var overrideIso: Int? = null
            if (mode == CameraMode.NIGHT && lens.supportsManualSensor) {
                val maxHandHeldNs = 160_000_000L // ~1/6s handheld cap
                overrideExpNs = lens.exposureTimeRangeNs?.upper?.coerceAtMost(maxHandHeldNs)
                overrideIso = lens.isoRange?.upper?.coerceAtMost(1600)
            } else if (mode == CameraMode.ASTRO && lens.supportsManualSensor) {
                val maxAstroNs = 4_000_000_000L // 4s safe cap within sensor max
                overrideExpNs = lens.exposureTimeRangeNs?.upper?.coerceAtMost(maxAstroNs)
                overrideIso = lens.isoRange?.upper?.coerceAtMost(3200)
            }

            var capturedRotationDeg = 0
            var capturedIsFront = lens.isFrontFacing

            val stillDecision = flashLoopController.resolveStillCaptureDecision()
            val pausedBlinkForCapture =
                flashLoopController.currentState() == CameraLabConfig.FlashLoopState.SMOOTH_BLINK
            flashLoopController.pauseSmoothBlinkIfActive()
            if (usesCameraXPipeline(state)) {
                cameraManager.applyStillCaptureFlashDecision(stillDecision)
            }

            val capture: RawAndJpegCapture? = try {
                if (usesCameraXPipeline(state)) {
                    val frames = mutableListOf<ByteArray>()
                    repeat(frameCount) {
                        val shot = cameraManager.captureJpeg()
                        if (shot != null) {
                            frames.add(shot.bytes)
                            capturedRotationDeg = shot.rotationDegrees
                            capturedIsFront = shot.isFrontFacing
                        }
                    }
                    if (frames.isEmpty()) null
                    else RawAndJpegCapture(
                        jpegFrames = frames,
                        rawImage = null,
                        characteristics = null,
                        captureResult = null
                    )
                } else {
                    camera2.capturePhoto(
                        frameCount = frameCount,
                        captureRaw = shotPrefs.rawDngEnabled && lens.supportsRawDng && mode != CameraMode.PANORAMA,
                        overrideExposureNs = overrideExpNs,
                        overrideIso = overrideIso
                    ).also { pendingRaw = it?.rawImage }
                }
            } finally {
                if (pausedBlinkForCapture &&
                    _uiState.value.route == AppRoute.CAMERA &&
                    _uiState.value.hasCameraPermission
                ) {
                    flashLoopController.resumeIfNeeded()
                }
                syncFlashUiState()
            }

            if (capture == null) {
                _uiState.update {
                    it.copy(
                        isCapturing = false,
                        captureProgressMessage = null,
                        errorMessage = "Capture timed out or failed. Please try again."
                    )
                }
                return@launch
            }

            // Color, Filter, and Video LUT are real-time viewfinder preview only; captured photos remain clean
            val colorParams = ColorPipelineParams()
            val location = if (shotPrefs.locationTaggingEnabled && _uiState.value.hasLocationPermission) {
                readLastCoarseLocation()
            } else null

            val hardwareExtActive = usesCameraXPipeline(state) && cameraManager.isHardwareExtensionActive()
            val (savedUri, savedDngUri) = withContext(Dispatchers.IO) {
                val appContext = getApplication<android.app.Application>()
                val focusPointNorm: Pair<Float, Float>? = if (shotReticle.visible || shotReticle.isAeAfLocked) {
                    shotReticle.normalizedX.coerceIn(0f, 1f) to shotReticle.normalizedY.coerceIn(0f, 1f)
                } else {
                    null
                }
                val rawApplyBokeh = apertureController.shouldApplySoftwareBokeh(mode.displayName)
                val shouldApplyOpticalBokeh = if (mode == CameraMode.PORTRAIT) {
                    rawApplyBokeh && portraitBlurAllowedAtCapture
                } else {
                    rawApplyBokeh
                }
                val naturalColorConfig = resolveNaturalColorConfig(shotPrefs)
                val jpegUri = PhotoProcessingPipeline.saveProcessedPhoto(
                    context = appContext,
                    jpegFrames = capture.jpegFrames,
                    colorParams = colorParams,
                    enhancement = shotPrefs.enhancement,
                    aspectRatio = shotPrefs.captureAspectRatio,
                    outputFormat = shotPrefs.photoOutputFormat,
                    isPortraitMode = mode == CameraMode.PORTRAIT,
                    isFrontCamera = capturedIsFront,
                    mirrorFrontSelfie = shotPrefs.mirrorFrontSelfie,
                    location = location,
                    captureTagLabel = mode.displayName,
                    portraitBlurEngine = portraitBlurEngine,
                    portraitBlurAllowed = portraitBlurAllowedAtCapture,
                    fallbackRotationDegrees = capturedRotationDeg,
                    skipSoftwareEnhancement = hardwareExtActive,
                    whiteBalanceController = whiteBalanceController,
                    whiteBalanceShift = shotWbShift,
                    subjectMaskEngine = subjectMaskEngine,
                    depthMapEngine = depthMapEngine,
                    apertureFStop = shotAperture.effectiveFStop,
                    focusPointNorm = focusPointNorm,
                    applyOpticalBokeh = shouldApplyOpticalBokeh,
                    softwareZoomRatio = 1.0f,
                    captureZoomRatio = state.activeZoomRatio,
                    naturalColorConfig = naturalColorConfig
                )
                val dngUri = pendingRaw?.use { rawImg ->
                    pendingRaw = null
                    val chars = capture.characteristics
                    val res = capture.captureResult
                    if (chars != null && res != null) {
                        PhotoProcessingPipeline.saveRawDng(
                            context = appContext,
                            rawImage = rawImg,
                            characteristics = chars,
                            captureResult = res,
                            isFrontCamera = capturedIsFront,
                            mirrorFrontSelfie = shotPrefs.mirrorFrontSelfie,
                            deviceRotationDegrees = PhotoProcessingPipeline.readDeviceRotationDegrees(appContext),
                            location = location,
                            captureTagLabel = mode.displayName
                        )
                    } else null
                }
                jpegUri to dngUri
            }

            val refreshedMedia = galleryRepo.loadLucumMedia()
            _uiState.update {
                it.copy(
                    isCapturing = false,
                    captureProgressMessage = null,
                    galleryItems = refreshedMedia,
                    statusBanner = if (savedUri != null) {
                        if (savedDngUri != null) "Saved Photo + RAW DNG" else "Photo saved"
                    } else null,
                    errorMessage = if (savedUri == null) "Failed to save photo to MediaStore." else null
                )
            }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("LucumViewModel", "Capture failed", e)
                _uiState.update { it.copy(errorMessage = "Capture failed. Please try again.") }
            } catch (oom: OutOfMemoryError) {
                Log.e("LucumViewModel", "Capture ran out of memory", oom)
                _uiState.update { it.copy(errorMessage = "Not enough memory. Try a lower resolution.") }
            } finally {
                runCatching { pendingRaw?.close() }
                isPhotoCaptureInFlight.set(false)
                _uiState.update {
                    if (it.isCapturing) {
                        it.copy(isCapturing = false, captureProgressMessage = null)
                    } else {
                        it
                    }
                }
            }
        }
        photoCaptureJob = job
        job.invokeOnCompletion {
            isPhotoCaptureInFlight.set(false)
        }
    }

    private suspend fun resolveNaturalColorConfig(prefs: LucumPreferences): ColorGradeConfig? {
        val lutId = prefs.photoLutId
        if (!lutId.isNullOrBlank() && prefs.photoLutIntensity > 0.001f) {
            val loaded = try {
                lutRepo.loadLutData(lutId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("LucumViewModel", "Could not load photo LUT", e)
                null
            }
            if (loaded != null) {
                val boostLut = BoostCubeLut3D(size = loaded.size, rgbTable = loaded.data)
                if (boostLut.isValid()) {
                    return ColorGradeConfig(
                        profile = NaturalColorProfile.STANDARD,
                        intensity = prefs.photoLutIntensity.coerceIn(0f, 1f),
                        customLut = boostLut
                    )
                }
            }
        }
        val colorIntensity = prefs.photoColorIntensity.coerceIn(0f, 1f)
        if (colorIntensity <= 0.001f) return null
        val mappedProfile = when (prefs.photoColorMode) {
            PhotoColorMode.BLACK_AND_WHITE -> NaturalColorProfile.MONO_FILM
            PhotoColorMode.PORTRAIT -> NaturalColorProfile.TRUE_TONE
            else -> null
        } ?: return null
        return ColorGradeConfig(
            profile = mappedProfile,
            intensity = colorIntensity
        )
    }

    private fun startPanoramaCapture() {
        panoramaFrames.clear()
        panoStartYawRad = currentYawRad
        lastCapturedYawRad = currentYawRad
        _uiState.update {
            it.copy(
                isPanoramaCapturing = true,
                panoramaFrameCount = 0,
                panoramaPanProgress = 0f,
                statusBanner = "Pan smoothly right to capture panorama frames"
            )
        }
        captureNextPanoramaFrame()
    }

    private fun abortPanorama() {
        panoramaCaptureJob?.cancel()
        panoramaFrames.clear()
        _uiState.update {
            it.copy(isPanoramaCapturing = false, panoramaFrameCount = 0, panoramaPanProgress = 0f)
        }
    }

    private fun captureNextPanoramaFrame() {
        if (panoramaCaptureJob?.isActive == true) return
        panoramaCaptureJob = viewModelScope.launch {
            val first = try {
                if (usesCameraXPipeline()) cameraManager.captureJpegBytes()
                else camera2.capturePhoto(frameCount = 1, captureRaw = false)?.jpegFrames?.firstOrNull()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("LucumViewModel", "Panorama frame failed", e)
                null
            }
            if (first != null && _uiState.value.isPanoramaCapturing) {
                panoramaFrames.add(first)
                _uiState.update { it.copy(panoramaFrameCount = panoramaFrames.size) }
                if (panoramaFrames.size >= 5) {
                    finishPanoramaCapture()
                }
            }
        }
    }

    private fun finishPanoramaCapture() {
        val inFlightJob = panoramaCaptureJob
        _uiState.update {
            it.copy(
                isPanoramaCapturing = false,
                isCapturing = true,
                captureProgressMessage = "Stitching panorama frames..."
            )
        }
        viewModelScope.launch {
            var uri: Uri? = null
            try {
                inFlightJob?.join()
                val framesSnapshot = panoramaFrames.toList()
                panoramaFrames.clear()
                _uiState.update {
                    it.copy(captureProgressMessage = "Stitching ${framesSnapshot.size} panorama frames...")
                }
                val location = if (_uiState.value.prefs.locationTaggingEnabled && _uiState.value.hasLocationPermission) {
                    readLastCoarseLocation()
                } else null
                uri = withContext(Dispatchers.IO) {
                    PhotoProcessingPipeline.stitchPanorama(getApplication(), framesSnapshot, location)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("LucumViewModel", "Panorama failed", e)
            } catch (oom: OutOfMemoryError) {
                Log.e("LucumViewModel", "Panorama OOM", oom)
            } finally {
                val refreshed = runCatching { galleryRepo.loadLucumMedia() }.getOrDefault(_uiState.value.galleryItems)
                _uiState.update {
                    it.copy(
                        isCapturing = false,
                        captureProgressMessage = null,
                        panoramaFrameCount = 0,
                        panoramaPanProgress = 0f,
                        galleryItems = refreshed,
                        statusBanner = if (uri != null) "Panorama stitched & saved" else "Panorama could not be saved"
                    )
                }
            }
        }
    }

    private fun startVideoRecording() {
        if (videoStopJob?.isActive == true) return
        val state = _uiState.value
        val lens = state.activeLens ?: return
        if (state.deviceProfile?.isLowStorage == true) {
            _uiState.update { it.copy(errorMessage = "Insufficient storage (<500 MB) for video recording.") }
            return
        }

        if (state.currentMode == CameraMode.SLOW_MOTION) {
            val ok = camera2.startHighSpeedRecording()
            if (!ok) {
                _uiState.update { it.copy(errorMessage = "Could not start high-speed slow-motion recording.") }
                return
            }
            _uiState.update { it.copy(isRecordingVideo = true, isRecordingPaused = false, recordingElapsedSeconds = 0L) }
            startRecordingClock()
            return
        }

        val safeVideo = VideoQualityHelper.resolveSafeVideoSelection(
            supportedQualities = lens.supportedVideoQualities,
            desiredWidth = state.prefs.selectedVideoWidth,
            desiredHeight = state.prefs.selectedVideoHeight,
            desiredFps = state.prefs.selectedVideoFps
        )
        val w = safeVideo.profile?.width ?: safeVideo.resolution.width
        val h = safeVideo.profile?.height ?: safeVideo.resolution.height
        val fps = safeVideo.fps

        val orientationHint = camera2.computeDisplayOrientationHint(lens)
        val result = videoRecorder.startRecording(
            width = w,
            height = h,
            fps = fps,
            orientationHint = orientationHint,
            recordAudio = state.hasAudioPermission,
            renderer = glRenderer
        )
        if (result.isFailure) {
            _uiState.update {
                it.copy(errorMessage = "Video encoder failed: ${result.exceptionOrNull()?.message ?: "Unsupported resolution"}")
            }
            return
        }
        _uiState.update {
            it.copy(
                isRecordingVideo = true,
                isRecordingPaused = false,
                recordingElapsedSeconds = 0L
            )
        }
        startRecordingClock()
    }

    fun togglePauseResumeRecording() {
        val state = _uiState.value
        if (!state.isRecordingVideo || state.currentMode == CameraMode.SLOW_MOTION) return
        if (state.isRecordingPaused) {
            videoRecorder.resumeRecording(glRenderer)
            recordingSegmentStartNanos = System.nanoTime()
            _uiState.update { it.copy(isRecordingPaused = false) }
        } else {
            recordingAccumulatedNanos += (System.nanoTime() - recordingSegmentStartNanos).coerceAtLeast(0L)
            recordingSegmentStartNanos = 0L
            videoRecorder.pauseRecording(glRenderer)
            _uiState.update { it.copy(isRecordingPaused = true) }
        }
    }

    private fun stopVideoRecording() {
        recordingTimerJob?.cancel()
        recordingAccumulatedNanos = 0L
        recordingSegmentStartNanos = 0L
        val isSlowMo = _uiState.value.currentMode == CameraMode.SLOW_MOTION
        _uiState.update { it.copy(isRecordingVideo = false, isRecordingPaused = false, recordingElapsedSeconds = 0L) }

        videoStopJob = viewModelScope.launch {
            var reopened = false
            try {
                val savedUri = withContext(Dispatchers.IO) {
                    if (isSlowMo) camera2.stopHighSpeedRecording() else videoRecorder.stopRecording(glRenderer)
                }
                if (isSlowMo && !isPaused) {
                    reopened = true
                    reopenActiveCamera()
                }
                val refreshed = galleryRepo.loadLucumMedia()
                _uiState.update {
                    it.copy(
                        galleryItems = refreshed,
                        statusBanner = if (savedUri != null) "Video saved to DCIM/Lucum" else "Recording stopped"
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("LucumViewModel", "Failed to stop video recording", e)
                if (isSlowMo && !isPaused && !reopened) {
                    runCatching { reopenActiveCamera() }
                }
                _uiState.update { it.copy(errorMessage = "Could not save recording.") }
            }
        }
    }

    private fun startRecordingClock() {
        recordingTimerJob?.cancel()
        recordingAccumulatedNanos = 0L
        recordingSegmentStartNanos = System.nanoTime()
        recordingTimerJob = viewModelScope.launch {
            while (true) {
                delay(250L)
                if (!_uiState.value.isRecordingPaused) {
                    val activeSegmentNanos = (System.nanoTime() - recordingSegmentStartNanos).coerceAtLeast(0L)
                    val totalNanos = (recordingAccumulatedNanos + activeSegmentNanos).coerceAtLeast(0L)
                    val elapsedMs = VideoPlaybackGuard.recordingNanosToMs(totalNanos)
                    val elapsedSecs = elapsedMs / 1000L
                    if (elapsedSecs != _uiState.value.recordingElapsedSeconds) {
                        _uiState.update { it.copy(recordingElapsedSeconds = elapsedSecs) }
                    }
                }
            }
        }
    }

    // --- Navigation & Gallery & Settings ---

    fun navigateTo(route: AppRoute) {
        if (_uiState.value.isRecordingVideo) return
        if (route != AppRoute.CAMERA) {
            cancelTimer()
            flashLoopController.pauseSmoothBlinkIfActive()
            syncFlashUiState()
            focusClearJob?.cancel()
            abortPanorama()
            histogramEngine.setEnabled(false)
            glRenderer.setHistogramSamplingEnabled(false)
            _liveHistogram.value = LuminanceHistogramData()
            previewSurfaceTexture = null
            cameraManager.unbind()
            camera2.closeCamera()
            glRenderer.stop()
        }
        _uiState.update { it.copy(route = route) }
        if (route == AppRoute.CAMERA) {
            syncHistogramSamplingState()
        }
        if (route == AppRoute.GALLERY) {
            refreshGallery()
        } else if (route == AppRoute.SETTINGS) {
            refreshDeviceStatus()
        }
    }

    fun openMediaViewer(item: GalleryMediaItem) {
        _uiState.update { it.copy(selectedMediaItem = item, selectedMediaExif = null, route = AppRoute.MEDIA_VIEWER) }
        viewModelScope.launch {
            try {
                val exif = galleryRepo.readExifDetails(item)
                _uiState.update { if (it.selectedMediaItem?.uri == item.uri) it.copy(selectedMediaExif = exif) else it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("LucumViewModel", "Failed to read EXIF details", e)
            }
        }
    }

    fun refreshGallery() {
        viewModelScope.launch {
            try {
                val items = galleryRepo.loadLucumMedia()
                _uiState.update { it.copy(galleryItems = items) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("LucumViewModel", "Failed to refresh gallery", e)
            }
        }
    }

    fun deleteMediaItem(item: GalleryMediaItem) {
        viewModelScope.launch {
            try {
                val deleted = galleryRepo.deleteMediaItem(item)
                if (deleted) {
                    val items = galleryRepo.loadLucumMedia()
                    _uiState.update {
                        it.copy(
                            galleryItems = items,
                            selectedMediaItem = if (it.selectedMediaItem?.uri == item.uri) null else it.selectedMediaItem,
                            route = if (it.route == AppRoute.MEDIA_VIEWER) AppRoute.GALLERY else it.route,
                            statusBanner = "Item deleted"
                        )
                    }
                } else {
                    _uiState.update { it.copy(errorMessage = "Could not delete item.") }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("LucumViewModel", "Failed to delete media item", e)
                _uiState.update { it.copy(errorMessage = "Could not delete item.") }
            }
        }
    }

    fun refreshDeviceStatus() {
        viewModelScope.launch(Dispatchers.IO) {
            val profile = DeviceCapabilityDetector.detectDeviceProfile(getApplication())
            _uiState.update { it.copy(deviceProfile = profile) }
        }
    }

    fun updatePhotoResolution(option: CameraResolutionOption) {
        viewModelScope.launch {
            settingsRepo.updatePhotoResolution(option.width, option.height)
            reopenActiveCamera()
        }
    }

    fun updateVideoQuality(profile: VideoQualityProfile, fps: Int) {
        val supported = _uiState.value.activeLens?.supportedVideoQualities.orEmpty()
        val safe = if (supported.isNotEmpty()) {
            VideoQualityHelper.resolveSafeVideoSelection(
                supportedQualities = supported,
                desiredWidth = profile.width,
                desiredHeight = profile.height,
                desiredFps = fps
            )
        } else null
        val targetW = safe?.profile?.width ?: profile.width
        val targetH = safe?.profile?.height ?: profile.height
        val targetFps = safe?.fps ?: VideoQualityHelper.clampFps(fps, profile.supportedFps)
        viewModelScope.launch {
            settingsRepo.updateVideoQuality(targetW, targetH, targetFps)
        }
    }

    fun updateStabilization(option: StabilizationOption) {
        viewModelScope.launch { settingsRepo.updateStabilization(option) }
    }

    fun updateCaptureAspectRatio(ratio: CaptureAspectRatio) {
        viewModelScope.launch { settingsRepo.updateCaptureAspectRatio(ratio) }
    }

    fun updatePhotoOutputFormat(format: PhotoOutputFormat) {
        viewModelScope.launch { settingsRepo.updatePhotoOutputFormat(format) }
    }

    fun updateRawDngEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepo.updateRawDngEnabled(enabled)
            reopenActiveCamera()
        }
    }

    fun updateMirrorFrontSelfie(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.updateMirrorFrontSelfie(enabled) }
    }

    fun updateHapticFeedback(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.updateHapticFeedbackEnabled(enabled) }
    }

    fun updateLocationTagging(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.updateLocationTagging(enabled) }
    }

    fun updatePerformanceSettings(autoOpt: Boolean, previewPref: PreviewQualityPreference) {
        viewModelScope.launch {
            settingsRepo.updatePerformance(autoOpt, previewPref)
            reopenActiveCamera()
        }
    }

    fun toggleLiveTelemetry() {
        viewModelScope.launch {
            settingsRepo.updateTelemetryVisible(!_uiState.value.prefs.showLiveHistogramStrip)
        }
    }

    fun updateRememberFlags(camera: Boolean, color: Boolean, filter: Boolean) {
        viewModelScope.launch { settingsRepo.updateRememberFlags(camera, color, filter) }
    }

    fun clearBanner() {
        _uiState.update { it.copy(statusBanner = null, errorMessage = null) }
    }

    private fun showBanner(message: String) {
        _uiState.update { it.copy(statusBanner = message) }
    }

    @SuppressLint("MissingPermission")
    private fun readLastCoarseLocation(): Location? {
        return try {
            val lm = getApplication<Application>().getSystemService(Context.LOCATION_SERVICE) as LocationManager
            lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
                ?: lm.getLastKnownLocation(LocationManager.PASSIVE_PROVIDER)
        } catch (_: Exception) {
            null
        }
    }

    fun selectManualAperture(fStop: Float) {
        val next = apertureController.setManualFStop(fStop)
        _uiState.update { it.copy(apertureState = next) }
        viewModelScope.launch {
            settingsRepo.updateApertureSettings(next.mode, next.selectedFStop)
        }
    }

    fun setApertureAuto() {
        val nextAuto = apertureController.setAutoMode()
        val effective = apertureController.updateAutoEffectiveFStop(
            isPortraitMode = _uiState.value.currentMode == CameraMode.PORTRAIT
        )
        _uiState.update { it.copy(apertureState = effective) }
        viewModelScope.launch {
            settingsRepo.updateApertureSettings(nextAuto.mode, nextAuto.selectedFStop)
        }
    }

    override fun onCleared() {
        super.onCleared()
        timerJob?.cancel()
        recordingTimerJob?.cancel()
        focusClearJob?.cancel()
        colorPipelineJob?.cancel()
        photoCaptureJob?.cancel()
        abortPanorama()
        isPhotoCaptureInFlight.set(false)
        unregisterSensors()
        if (_uiState.value.isRecordingVideo) {
            runCatching {
                if (_uiState.value.currentMode == CameraMode.SLOW_MOTION) {
                    camera2.stopHighSpeedRecording()
                } else {
                    videoRecorder.stopRecording(glRenderer)
                }
            }.onFailure { e ->
                Log.w("LucumViewModel", "Error stopping recorder during onCleared", e)
            }
        }
        cameraXLifecycleOwner = null
        cameraXSurfaceProvider = null
        viewfinderOutputSurfaceTexture = null
        previewSurfaceTexture = null
        runCatching { histogramEngine.setEnabled(false) }
        runCatching { glRenderer.setHistogramSamplingEnabled(false) }
        glRenderer.onHistogramRgbaReady = null
        val releaseEngines = {
            runCatching { portraitBlurEngine.close() }
            runCatching { subjectMaskEngine.close() }
            runCatching { depthMapEngine.close() }
            Unit
        }
        val running = photoCaptureJob
        if (running != null && !running.isCompleted) {
            running.invokeOnCompletion { releaseEngines() }
        } else {
            releaseEngines()
        }
        runCatching { flashLoopController.release() }
        runCatching { cameraManager.release() }
        runCatching { camera2.shutdown() }
        runCatching { glRenderer.stop() }
        runCatching { PreviewColorEffectHelper.clearCaches() }
    }
}
