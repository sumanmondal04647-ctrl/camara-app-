package com.example.camera

import android.content.Context
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.util.Size
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.MeteringPointFactory
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.extensions.ExtensionMode
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.example.config.CameraLabConfig
import com.example.domain.model.CameraLensInfo
import com.example.domain.model.CameraMode
import com.example.domain.model.FlashMode
import com.example.domain.model.FocusFeedbackState
import com.example.domain.model.ImageEnhancementSettings
import com.example.domain.model.ManualCameraSettings
import com.example.domain.model.StabilizationOption
import com.example.domain.model.WhiteBalancePreset
import com.example.flash.FlashLoopController
import com.example.session.CameraSessionGuard
import com.example.whitebalance.WhiteBalanceController
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Base CameraX manager responsible for camera initialization, preview binding,
 * ImageCapture setup, Camera2Interop manual controls, and lifecycle-aware resource cleanup.
 */
@OptIn(ExperimentalCamera2Interop::class)
class CameraManager(
    private val context: Context,
    val whiteBalanceController: WhiteBalanceController = WhiteBalanceController("LucumWB"),
    val flashLoopController: FlashLoopController = FlashLoopController()
) : DefaultLifecycleObserver {

    companion object {
        private const val TAG = "LucumCameraManager"

        fun resolveWhiteBalanceShift(manual: ManualCameraSettings): Float {
            return if (manual.whiteBalancePreset == WhiteBalancePreset.MANUAL_KELVIN) {
                WhiteBalanceController.kelvinToWarmCoolShift(manual.kelvin)
            } else {
                WhiteBalanceController.presetNameToWarmCoolShift(manual.whiteBalancePreset.name)
            }
        }
    }

    data class CapturedJpeg(
        val bytes: ByteArray,
        val rotationDegrees: Int,
        val isFrontFacing: Boolean
    )

    private val cameraExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val analysisExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val sessionGuard = CameraSessionGuard("LucumSessionGuard")
    val hardwareCapabilityManager = HardwareCapabilityManager(context)
    private var cameraProvider: ProcessCameraProvider? = null
    private var activeCamera: Camera? = null
    private var previewUseCase: Preview? = null
    private var imageCaptureUseCase: ImageCapture? = null
    private var imageAnalysisUseCase: ImageAnalysis? = null
    private var observedLifecycleOwner: LifecycleOwner? = null
    @Volatile
    private var lastReportedAfLocked: Boolean? = null
    @Volatile
    private var currentLens: CameraLensInfo? = null
    @Volatile
    private var currentManual: ManualCameraSettings = ManualCameraSettings()
    @Volatile
    private var currentIsVideoMode: Boolean = false
    @Volatile
    private var activeExtensionMode: Int = ExtensionMode.NONE
    @Volatile
    private var bindGeneration: Long = 0L
    @Volatile
    private var lastLumaSampleMs: Long = 0L
    @Volatile
    private var isFlashTargetAttached: Boolean = false

    private val flashOutputTarget = FlashLoopController.FlashOutputTarget(
        onTorchToggle = { enabled ->
            val cam = activeCamera
            if (cam != null && cam.cameraInfo.hasFlashUnit()) {
                runCatching {
                    cam.cameraControl.enableTorch(enabled)
                }.onFailure { err ->
                    Log.w(TAG, "CameraX enableTorch($enabled) skipped: ${err.message}")
                }
            }
        },
        onTorchStrengthLevel = { _ ->
            // CameraX CameraControl has no per-session torch strength API; returning false
            // avoids CAMERA_IN_USE from system CameraManager and uses smooth pulse fallback.
            false
        }
    )

    var onCameraActiveChanged: ((Boolean) -> Unit)? = null
    var onLiveTelemetry: ((iso: Int?, exposureNs: Long?) -> Unit)? = null
    var onFocusFeedback: ((FocusFeedbackState) -> Unit)? = null
    var onFocusLockChanged: ((Boolean) -> Unit)? = null
    var onExtensionModeChanged: ((Int) -> Unit)? = null
    var onAutoFlashRequiredChanged: ((Boolean) -> Unit)? = null
    var onCameraError: ((String) -> Unit)? = null

    fun activeExtensionMode(): Int = activeExtensionMode

    fun isHardwareExtensionActive(): Boolean = activeExtensionMode != ExtensionMode.NONE

    fun isHardwareBokehExtensionActive(): Boolean = activeExtensionMode == ExtensionMode.BOKEH

    fun resolveDesiredExtensionMode(
        cameraMode: CameraMode,
        isFrontFacing: Boolean,
        useHdrWhenSupported: Boolean
    ): Int = hardwareCapabilityManager.resolveDesiredMode(
        cameraMode = cameraMode,
        isFrontFacing = isFrontFacing,
        useHdrWhenSupported = useHdrWhenSupported
    )

    fun initialize(
        lifecycleOwner: LifecycleOwner,
        surfaceProvider: Preview.SurfaceProvider,
        lens: CameraLensInfo?,
        jpegTargetSize: Size?,
        flashMode: FlashMode,
        cameraMode: CameraMode = CameraMode.PHOTO,
        useHdrWhenSupported: Boolean = true,
        enablePortraitAnalysis: Boolean = false,
        portraitAnalyzer: ImageAnalysis.Analyzer? = null,
        enableHistogramAnalysis: Boolean = false,
        histogramAnalyzer: ImageAnalysis.Analyzer? = null,
        initialManual: ManualCameraSettings = ManualCameraSettings(),
        initialEnhancement: ImageEnhancementSettings = ImageEnhancementSettings(),
        initialStabilization: StabilizationOption = StabilizationOption.OFF,
        initialIsVideoMode: Boolean = false,
        initialIsPortraitOrPhoto: Boolean = true,
        onInitialized: () -> Unit = {}
    ) {
        attachLifecycleObserver(lifecycleOwner)
        currentLens = lens
        currentManual = initialManual
        currentIsVideoMode = initialIsVideoMode
        val thisGen = ++bindGeneration

        val providerFuture = ProcessCameraProvider.getInstance(context)
        providerFuture.addListener(
            {
                if (thisGen != bindGeneration) return@addListener
                try {
                    val provider = providerFuture.get()
                    cameraProvider = provider
                    val wasHwCapsReady = hardwareCapabilityManager.isInitialized()
                    var scheduledHwCapsCheck = false

                    val performBind: () -> Camera? = {
                        if (thisGen != bindGeneration) {
                            null
                        } else {
                            bindCameraUseCases(
                                lifecycleOwner = lifecycleOwner,
                                provider = provider,
                                surfaceProvider = surfaceProvider,
                                lens = lens,
                                jpegTargetSize = jpegTargetSize,
                                flashMode = flashMode,
                                cameraMode = cameraMode,
                                useHdrWhenSupported = useHdrWhenSupported,
                                enablePortraitAnalysis = enablePortraitAnalysis,
                                portraitAnalyzer = portraitAnalyzer,
                                enableHistogramAnalysis = enableHistogramAnalysis,
                                histogramAnalyzer = histogramAnalyzer,
                                initialManual = initialManual,
                                initialEnhancement = initialEnhancement,
                                initialStabilization = initialStabilization,
                                initialIsVideoMode = initialIsVideoMode,
                                initialIsPortraitOrPhoto = initialIsPortraitOrPhoto
                            )
                        }
                    }

                    val handleUnrecoverable: (Throwable) -> Unit = { err ->
                        if (thisGen == bindGeneration) {
                            Log.e(TAG, "CameraX bind failed after session retries", err)
                            activeExtensionMode = ExtensionMode.NONE
                            onExtensionModeChanged?.invoke(ExtensionMode.NONE)
                            onCameraActiveChanged?.invoke(false)
                            onCameraError?.invoke("Unable to initialize camera: ${err.message ?: "Unknown error"}")
                        }
                    }

                    sessionGuard.requestSafeBind(
                        lifecycleOwner = lifecycleOwner,
                        cameraProvider = provider,
                        previewView = null,
                        debounceMs = CameraLabConfig.SessionGuard.REBIND_DEBOUNCE_MS,
                        bindAction = performBind,
                        onBindSuccess = { bound ->
                            if (bound == null || thisGen != bindGeneration) return@requestSafeBind
                            onInitialized()

                            if (!wasHwCapsReady && !scheduledHwCapsCheck) {
                                scheduledHwCapsCheck = true
                                hardwareCapabilityManager.ensureDetectedAsync(provider) {
                                    if (thisGen != bindGeneration || activeCamera == null) return@ensureDetectedAsync
                                    val desiredAfterDetect = hardwareCapabilityManager.resolveDesiredMode(
                                        cameraMode = cameraMode,
                                        isFrontFacing = lens?.isFrontFacing == true,
                                        useHdrWhenSupported = useHdrWhenSupported
                                    )
                                    if (desiredAfterDetect != activeExtensionMode) {
                                        sessionGuard.requestSafeBind(
                                            lifecycleOwner = lifecycleOwner,
                                            cameraProvider = provider,
                                            previewView = null,
                                            debounceMs = CameraLabConfig.SessionGuard.REBIND_DEBOUNCE_MS,
                                            bindAction = performBind,
                                            onBindSuccess = { upgraded ->
                                                if (upgraded != null && thisGen == bindGeneration) {
                                                    onInitialized()
                                                }
                                            },
                                            onUnrecoverableError = { err ->
                                                Log.w(TAG, "Extension upgrade rebind skipped; keeping standard pipeline", err)
                                            }
                                        )
                                    }
                                }
                            }
                        },
                        onUnrecoverableError = handleUnrecoverable
                    )
                } catch (e: Exception) {
                    if (CameraSessionGuard.isSurfaceAbandonedError(e) ||
                        CameraSessionGuard.isTransientSessionError(e)
                    ) {
                        Log.w(TAG, "Transient CameraX initialization error suppressed", e)
                        return@addListener
                    }
                    Log.e(TAG, "CameraX initialization failed", e)
                    activeExtensionMode = ExtensionMode.NONE
                    onExtensionModeChanged?.invoke(ExtensionMode.NONE)
                    onCameraActiveChanged?.invoke(false)
                    onCameraError?.invoke("Unable to initialize camera: ${e.message ?: "Unknown error"}")
                }
            },
            ContextCompat.getMainExecutor(context)
        )
    }

    private fun attachLifecycleObserver(lifecycleOwner: LifecycleOwner) {
        if (observedLifecycleOwner !== lifecycleOwner) {
            observedLifecycleOwner?.lifecycle?.removeObserver(this)
            observedLifecycleOwner = lifecycleOwner
            lifecycleOwner.lifecycle.addObserver(this)
        }
    }

    private fun bindCameraUseCases(
        lifecycleOwner: LifecycleOwner,
        provider: ProcessCameraProvider,
        surfaceProvider: Preview.SurfaceProvider,
        lens: CameraLensInfo?,
        jpegTargetSize: Size?,
        flashMode: FlashMode,
        cameraMode: CameraMode,
        useHdrWhenSupported: Boolean,
        enablePortraitAnalysis: Boolean,
        portraitAnalyzer: ImageAnalysis.Analyzer?,
        enableHistogramAnalysis: Boolean,
        histogramAnalyzer: ImageAnalysis.Analyzer?,
        initialManual: ManualCameraSettings,
        initialEnhancement: ImageEnhancementSettings,
        initialStabilization: StabilizationOption,
        initialIsVideoMode: Boolean,
        initialIsPortraitOrPhoto: Boolean
    ): Camera? {
        lastReportedAfLocked = null
        onFocusLockChanged?.invoke(false)
        whiteBalanceController.resetBaseline()

        val fallbackSelector = buildCameraSelector(lens)
        val baseFacingSelector = if (lens?.isFrontFacing == true) {
            CameraSelector.DEFAULT_FRONT_CAMERA
        } else {
            CameraSelector.DEFAULT_BACK_CAMERA
        }
        val (resolvedSelector, resolvedExtMode) = if (initialIsVideoMode) {
            fallbackSelector to ExtensionMode.NONE
        } else {
            hardwareCapabilityManager.resolveCameraSelector(
                baseFacingSelector = baseFacingSelector,
                fallbackSelector = fallbackSelector,
                isFrontFacing = lens?.isFrontFacing == true,
                cameraMode = cameraMode,
                useHdrWhenSupported = useHdrWhenSupported
            )
        }

        val previewBuilder = Preview.Builder()
        val previewInterop = Camera2Interop.Extender(previewBuilder)
        previewInterop.setSessionCaptureCallback(
            object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(
                    session: CameraCaptureSession,
                    request: CaptureRequest,
                    result: TotalCaptureResult
                ) {
                    val iso = result.get(CaptureResult.SENSOR_SENSITIVITY)
                    val exp = result.get(CaptureResult.SENSOR_EXPOSURE_TIME)
                    onLiveTelemetry?.invoke(iso, exp)
                    whiteBalanceController.onCaptureResult(result)

                    val aeState = result.get(CaptureResult.CONTROL_AE_STATE)
                    val prevAuto = flashLoopController.isAutoFlashRequired()
                    val nextAuto = flashLoopController.updateFromAeState(aeState)
                    if (nextAuto != prevAuto) {
                        onAutoFlashRequiredChanged?.invoke(nextAuto)
                    }

                    val afState = result.get(CaptureResult.CONTROL_AF_STATE)
                    val isLocked = afState == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED ||
                        afState == CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED
                    if (lastReportedAfLocked != isLocked) {
                        lastReportedAfLocked = isLocked
                        onFocusLockChanged?.invoke(isLocked)
                    }
                }
            }
        )
        // Apply preserved Pro-mode Camera2 parameters right on the Preview builder so frame 1 never resets to auto
        if (lens != null) {
            applyInteropOptionsToExtender(
                extender = previewInterop,
                lens = lens,
                manual = initialManual,
                enhancement = initialEnhancement,
                stabilization = initialStabilization,
                isVideoMode = initialIsVideoMode,
                isPortraitOrPhoto = initialIsPortraitOrPhoto
            )
        }

        val preview = previewBuilder.build().also {
            it.surfaceProvider = surfaceProvider
        }

        val captureBuilder = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setFlashMode(mapStillFlashDecision(flashLoopController.resolveStillCaptureDecision()))

        if (jpegTargetSize != null) {
            captureBuilder.setResolutionSelector(
                ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            jpegTargetSize,
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                        )
                    )
                    .build()
            )
        }

        val imageCapture = captureBuilder.build()

        // Reuse a single ImageAnalysis slot (Portrait segmentation OR Pro Mode histogram).
        // Omit ImageAnalysis when any non-NONE hardware extension is active to guarantee
        // supported surface combinations and avoid double-blurring Portrait captures.
        fun buildOptionalAnalysis(): ImageAnalysis? = when {
            enablePortraitAnalysis && portraitAnalyzer != null -> {
                ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setResolutionSelector(
                        ResolutionSelector.Builder()
                            .setResolutionStrategy(
                                ResolutionStrategy(
                                    Size(480, 640),
                                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER
                                )
                            )
                            .build()
                    )
                    .build()
                    .apply {
                        setAnalyzer(analysisExecutor, wrapAnalyzerWithLumaSampling(portraitAnalyzer))
                    }
            }
            enableHistogramAnalysis && histogramAnalyzer != null -> {
                ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setResolutionSelector(
                        ResolutionSelector.Builder()
                            .setResolutionStrategy(
                                ResolutionStrategy(
                                    Size(320, 240),
                                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER
                                )
                            )
                            .build()
                    )
                    .build()
                    .apply {
                        setAnalyzer(analysisExecutor, wrapAnalyzerWithLumaSampling(histogramAnalyzer))
                    }
            }
            else -> null
        }

        val useExtension = resolvedExtMode != ExtensionMode.NONE
        val initialAnalysis: ImageAnalysis? = if (useExtension) null else buildOptionalAnalysis()

        previewUseCase = preview
        imageCaptureUseCase = imageCapture
        imageAnalysisUseCase = initialAnalysis

        var finalExtMode = resolvedExtMode
        activeCamera = try {
            if (initialAnalysis != null) {
                provider.bindToLifecycle(
                    lifecycleOwner,
                    resolvedSelector,
                    preview,
                    imageCapture,
                    initialAnalysis
                )
            } else {
                provider.bindToLifecycle(
                    lifecycleOwner,
                    resolvedSelector,
                    preview,
                    imageCapture
                )
            }
        } catch (extErr: Exception) {
            if (!useExtension && initialAnalysis != null) {
                // Safe fallback for older/LIMITED devices whose surface table rejects Preview+Capture+Analysis
                Log.w(TAG, "ImageAnalysis bind unsupported on this device/session; continuing without extra analysis stream", extErr)
                runCatching { initialAnalysis.clearAnalyzer() }
                runCatching { provider.unbindAll() }
                imageAnalysisUseCase = null
                provider.bindToLifecycle(
                    lifecycleOwner,
                    fallbackSelector,
                    preview,
                    imageCapture
                )
            } else if (!useExtension) {
                throw extErr
            } else {
                // Safe seamless fallback to standard CameraSelector + PortraitBlurEngine if OEM extension bind fails
                Log.w(TAG, "Extension mode $resolvedExtMode bind failed; falling back to standard CameraSelector", extErr)
                provider.unbindAll()
                finalExtMode = ExtensionMode.NONE
                val fallbackAnalysis = buildOptionalAnalysis()
                imageAnalysisUseCase = fallbackAnalysis
                try {
                    if (fallbackAnalysis != null) {
                        provider.bindToLifecycle(
                            lifecycleOwner,
                            fallbackSelector,
                            preview,
                            imageCapture,
                            fallbackAnalysis
                        )
                    } else {
                        provider.bindToLifecycle(
                            lifecycleOwner,
                            fallbackSelector,
                            preview,
                            imageCapture
                        )
                    }
                } catch (fallbackErr: Exception) {
                    if (fallbackAnalysis == null) throw fallbackErr
                    Log.w(TAG, "Fallback ImageAnalysis bind failed; continuing with Preview+ImageCapture only", fallbackErr)
                    runCatching { fallbackAnalysis.clearAnalyzer() }
                    runCatching { provider.unbindAll() }
                    imageAnalysisUseCase = null
                    provider.bindToLifecycle(
                        lifecycleOwner,
                        fallbackSelector,
                        preview,
                        imageCapture
                    )
                }
            }
        }

        activeExtensionMode = finalExtMode
        updateFlashHardwareCapabilities(activeCamera)
        isFlashTargetAttached = true
        flashLoopController.setOutputTarget(flashOutputTarget)
        imageCaptureUseCase?.flashMode = mapStillFlashDecision(flashLoopController.resolveStillCaptureDecision())
        whiteBalanceController.updateHardwareSupport(activeCamera)
        val initialWbShift = resolveWhiteBalanceShift(initialManual)
        whiteBalanceController.applyToCameraX(null, initialWbShift)
        activeCamera?.let { cam ->
            runCatching {
                Camera2CameraControl.from(cam.cameraControl)
                    .addCaptureRequestOptions(
                        whiteBalanceController.buildCaptureRequestOptions(initialWbShift)
                    )
            }.onFailure { err ->
                Log.w(TAG, "Initial WB Camera2CameraControl merge skipped: ${err.message}")
            }
        }
        onExtensionModeChanged?.invoke(finalExtMode)
        onCameraActiveChanged?.invoke(true)
        return activeCamera
    }

    private fun buildCameraSelector(lens: CameraLensInfo?): CameraSelector {
        val builder = CameraSelector.Builder()
        if (lens == null) {
            return CameraSelector.DEFAULT_BACK_CAMERA
        }

        val facing = if (lens.isFrontFacing) {
            CameraSelector.LENS_FACING_FRONT
        } else {
            CameraSelector.LENS_FACING_BACK
        }
        builder.requireLensFacing(facing)
        builder.addCameraFilter { cameraInfos ->
            val matched = cameraInfos.filter { info ->
                try {
                    Camera2CameraInfo.from(info).cameraId == lens.cameraId
                } catch (_: Exception) {
                    false
                }
            }
            matched.ifEmpty { cameraInfos }
        }
        return builder.build()
    }

    fun setZoomRatio(zoomRatio: Float) {
        val camera = activeCamera ?: return
        val state = camera.cameraInfo.zoomState.value
        val minZ = state?.minZoomRatio ?: 1.0f
        val maxZ = state?.maxZoomRatio ?: 1.0f
        camera.cameraControl.setZoomRatio(zoomRatio.coerceIn(minZ, maxZ))
    }

    fun setTorchEnabled(enabled: Boolean) {
        val camera = activeCamera ?: return
        if (camera.cameraInfo.hasFlashUnit()) {
            runCatching {
                camera.cameraControl.enableTorch(enabled)
            }.onFailure { err ->
                Log.w(TAG, "CameraX enableTorch($enabled) skipped: ${err.message}")
            }
        }
    }

    fun setFlashMode(flashMode: FlashMode) {
        imageCaptureUseCase?.flashMode = mapFlashMode(flashMode)
    }

    fun applyStillCaptureFlashDecision(decision: FlashLoopController.StillCaptureFlashDecision) {
        imageCaptureUseCase?.flashMode = mapStillFlashDecision(decision)
    }

    private fun updateFlashHardwareCapabilities(camera: Camera?) {
        val hasFlash = camera?.cameraInfo?.hasFlashUnit() == true
        val maxStrength = if (hasFlash && camera != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching {
                val cameraId = Camera2CameraInfo.from(camera.cameraInfo).cameraId
                val sysManager = context.getSystemService(Context.CAMERA_SERVICE) as android.hardware.camera2.CameraManager
                sysManager.getCameraCharacteristics(cameraId)
                    .get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL) ?: 1
            }.getOrDefault(1)
        } else {
            1
        }
        flashLoopController.updateHardwareCapabilities(
            hasFlashUnit = hasFlash,
            maxTorchStrengthLevel = maxStrength
        )
    }

    private fun wrapAnalyzerWithLumaSampling(
        delegate: ImageAnalysis.Analyzer
    ): ImageAnalysis.Analyzer = ImageAnalysis.Analyzer { image ->
        try {
            val nowMs = SystemClock.elapsedRealtime()
            if (nowMs - lastLumaSampleMs >= 250L && image.planes.isNotEmpty()) {
                lastLumaSampleMs = nowMs
                val avgLuma = FlashLoopController.computeAverageLumaFromYPlane(image.planes[0].buffer)
                val prevAuto = flashLoopController.isAutoFlashRequired()
                val nextAuto = flashLoopController.updateAmbientLuma(avgLuma)
                if (nextAuto != prevAuto) {
                    onAutoFlashRequiredChanged?.invoke(nextAuto)
                }
            }
        } catch (_: Exception) {
            // Safely ignore vendor plane anomalies so portrait/histogram analysis continues unaffected
        }
        delegate.analyze(image)
    }

    fun triggerTapToFocus(
        meteringPointFactory: MeteringPointFactory,
        xPx: Float,
        yPx: Float
    ) {
        val camera = activeCamera ?: return
        val lens = currentLens
        if (!currentManual.isFocusAuto && lens?.supportsManualFocus == true) {
            onFocusFeedback?.invoke(FocusFeedbackState.MANUAL)
            return
        }
        lastReportedAfLocked = false
        onFocusLockChanged?.invoke(false)
        onFocusFeedback?.invoke(FocusFeedbackState.FOCUSING)
        val point = meteringPointFactory.createPoint(xPx, yPx)
        val action = FocusMeteringAction.Builder(
            point,
            FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
        )
            .setAutoCancelDuration(3, TimeUnit.SECONDS)
            .build()

        val future = camera.cameraControl.startFocusAndMetering(action)
        future.addListener(
            {
                try {
                    val result = future.get()
                    lastReportedAfLocked = result.isFocusSuccessful
                    onFocusLockChanged?.invoke(result.isFocusSuccessful)
                    onFocusFeedback?.invoke(
                        if (result.isFocusSuccessful) FocusFeedbackState.LOCKED else FocusFeedbackState.FAILED
                    )
                } catch (_: Exception) {
                    lastReportedAfLocked = false
                    onFocusLockChanged?.invoke(false)
                    onFocusFeedback?.invoke(FocusFeedbackState.FAILED)
                }
            },
            ContextCompat.getMainExecutor(context)
        )
    }

    /**
     * Locks both Auto-Focus (AF) and Auto-Exposure (AE) indefinitely at the pressed point
     * using FocusMeteringAction.Builder.disableAutoCancel() until explicitly unlocked.
     */
    fun triggerAeAfLock(
        meteringPointFactory: MeteringPointFactory,
        xPx: Float,
        yPx: Float
    ) {
        val camera = activeCamera ?: return
        val point = meteringPointFactory.createPoint(xPx, yPx)
        val action = FocusMeteringAction.Builder(
            point,
            FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
        )
            .disableAutoCancel()
            .build()

        val future = camera.cameraControl.startFocusAndMetering(action)
        future.addListener(
            {
                try {
                    val result = future.get()
                    lastReportedAfLocked = result.isFocusSuccessful
                    onFocusLockChanged?.invoke(result.isFocusSuccessful)
                } catch (_: Exception) {
                    lastReportedAfLocked = false
                    onFocusLockChanged?.invoke(false)
                }
            },
            ContextCompat.getMainExecutor(context)
        )
    }

    /**
     * Immediately cancels any active AE/AF lock and returns CameraX to continuous AF/AE.
     */
    fun cancelFocusAndMetering() {
        lastReportedAfLocked = false
        onFocusLockChanged?.invoke(false)
        runCatching {
            activeCamera?.cameraControl?.cancelFocusAndMetering()
        }.onFailure { e ->
            Log.w(TAG, "Failed to cancel focus and metering lock", e)
        }
    }

    fun setExposureCompensationIndex(index: Int) {
        val camera = activeCamera ?: return
        val state = camera.cameraInfo.exposureState
        val range = if (state.isExposureCompensationSupported) {
            state.exposureCompensationRange
        } else {
            currentLens?.exposureCompRange
        } ?: return
        if (range.lower >= range.upper) return
        val clamped = range.clamp(index)
        currentManual = currentManual.copy(exposureCompIndex = clamped)
        runCatching {
            camera.cameraControl.setExposureCompensationIndex(clamped)
        }.onFailure { e ->
            Log.w(TAG, "Failed to update exposure compensation index", e)
        }
    }

    fun applyCamera2Controls(
        lens: CameraLensInfo?,
        manual: ManualCameraSettings,
        enhancement: ImageEnhancementSettings,
        stabilization: StabilizationOption,
        isPortraitOrPhoto: Boolean,
        isVideoMode: Boolean = currentIsVideoMode
    ) {
        currentLens = lens
        currentManual = manual
        currentIsVideoMode = isVideoMode

        val camera = activeCamera ?: return
        if (lens == null) return

        val usingManualSensor = lens.supportsManualSensor && (!manual.isIsoAuto || !manual.isShutterAuto)
        if (!usingManualSensor) {
            lens.exposureCompRange?.let { range ->
                camera.cameraControl.setExposureCompensationIndex(
                    range.clamp(manual.exposureCompIndex)
                )
            }
        }

        try {
            val c2Control = Camera2CameraControl.from(camera.cameraControl)
            val optionsBuilder = CaptureRequestOptions.Builder()
            populateCaptureRequestOptions(
                lens = lens,
                manual = manual,
                enhancement = enhancement,
                stabilization = stabilization,
                isVideoMode = isVideoMode,
                isPortraitOrPhoto = isPortraitOrPhoto,
                setOption = { key, value -> optionsBuilder.setCaptureRequestOption(key, value) }
            )
            c2Control.setCaptureRequestOptions(optionsBuilder.build())
            val wbShift = resolveWhiteBalanceShift(manual)
            whiteBalanceController.applyToCameraX(null, wbShift)
            c2Control.addCaptureRequestOptions(
                whiteBalanceController.buildCaptureRequestOptions(wbShift)
            )
        } catch (e: Exception) {
            Log.w(TAG, "Camera2Interop options skipped on this hardware", e)
        }
    }

    private fun applyInteropOptionsToExtender(
        extender: Camera2Interop.Extender<Preview>,
        lens: CameraLensInfo,
        manual: ManualCameraSettings,
        enhancement: ImageEnhancementSettings,
        stabilization: StabilizationOption,
        isVideoMode: Boolean,
        isPortraitOrPhoto: Boolean
    ) {
        try {
            populateCaptureRequestOptions(
                lens = lens,
                manual = manual,
                enhancement = enhancement,
                stabilization = stabilization,
                isVideoMode = isVideoMode,
                isPortraitOrPhoto = isPortraitOrPhoto,
                setOption = { key, value -> extender.setCaptureRequestOption(key, value) }
            )
        } catch (e: Exception) {
            Log.w(TAG, "Initial Camera2Interop Preview options skipped", e)
        }
    }

    private fun populateCaptureRequestOptions(
        lens: CameraLensInfo,
        manual: ManualCameraSettings,
        enhancement: ImageEnhancementSettings,
        stabilization: StabilizationOption,
        isVideoMode: Boolean,
        isPortraitOrPhoto: Boolean,
        setOption: (CaptureRequest.Key<Any>, Any) -> Unit
    ) {
        @Suppress("UNCHECKED_CAST")
        fun <T : Any> put(key: CaptureRequest.Key<T>, value: T) {
            setOption(key as CaptureRequest.Key<Any>, value)
        }

        val usingManualSensor = lens.supportsManualSensor && (!manual.isIsoAuto || !manual.isShutterAuto)
        if (usingManualSensor) {
            put(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
            put(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
            val iso = lens.isoRange?.clamp(manual.isoValue) ?: manual.isoValue
            val expNs = lens.exposureTimeRangeNs?.clamp(manual.exposureTimeNs) ?: manual.exposureTimeNs
            put(CaptureRequest.SENSOR_SENSITIVITY, iso)
            put(CaptureRequest.SENSOR_EXPOSURE_TIME, expNs)
        } else {
            if (lens.supportsHdrScene && enhancement.useHdrWhenSupported && isPortraitOrPhoto && !isVideoMode) {
                put(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_USE_SCENE_MODE)
                put(CaptureRequest.CONTROL_SCENE_MODE, CameraMetadata.CONTROL_SCENE_MODE_HDR)
            } else {
                put(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
            }
            put(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON)
            lens.exposureCompRange?.let { range ->
                put(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, range.clamp(manual.exposureCompIndex))
            }
            if (lens.supportsAeLock) {
                put(CaptureRequest.CONTROL_AE_LOCK, manual.aeLock)
            }
        }

        // Focus (always write explicit AF mode so switching back from manual focus restores AF)
        if (!manual.isFocusAuto && lens.supportsManualFocus) {
            put(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
            put(
                CaptureRequest.LENS_FOCUS_DISTANCE,
                manual.focusDistanceDiopters.coerceIn(0f, lens.minFocusDistanceDiopters)
            )
        } else {
            val autoAfMode = if (isVideoMode) {
                CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO
            } else {
                CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE
            }
            put(CaptureRequest.CONTROL_AF_MODE, autoAfMode)
        }

        // White balance is managed exclusively by WhiteBalanceController after bindToLifecycle
        // so live AWB baseline gains and COLOR_CORRECTION_TRANSFORM are preserved cleanly.

        // Stabilization (explicitly set OFF flags so modes switch cleanly)
        when (stabilization) {
            StabilizationOption.OIS -> {
                if (lens.supportsOis) put(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON)
                if (lens.supportsEis) put(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
            }
            StabilizationOption.EIS -> {
                if (lens.supportsEis) put(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON)
                if (lens.supportsOis) put(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_OFF)
            }
            StabilizationOption.HYBRID -> {
                if (lens.supportsOis) put(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON)
                if (lens.supportsEis) put(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON)
            }
            StabilizationOption.OFF -> {
                if (lens.supportsOis) put(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_OFF)
                if (lens.supportsEis) put(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
            }
        }
    }

    fun isFrontCameraActive(): Boolean =
        activeCamera?.cameraInfo?.lensFacing == CameraSelector.LENS_FACING_FRONT ||
            (currentLens?.isFrontFacing == true)

    suspend fun captureJpeg(): CapturedJpeg? {
        val capture = imageCaptureUseCase ?: return null
        val deferred = CompletableDeferred<CapturedJpeg?>()
        val frontActive = isFrontCameraActive()

        capture.takePicture(
            cameraExecutor,
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    try {
                        val buffer = image.planes[0].buffer
                        val bytes = ByteArray(buffer.remaining())
                        buffer.get(bytes)
                        deferred.complete(
                            CapturedJpeg(
                                bytes = bytes,
                                rotationDegrees = image.imageInfo.rotationDegrees,
                                isFrontFacing = frontActive
                            )
                        )
                    } catch (e: Exception) {
                        Log.e(TAG, "Error reading ImageProxy bytes", e)
                        deferred.complete(null)
                    } finally {
                        image.close()
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    Log.e(TAG, "ImageCapture failed: ${exception.message}", exception)
                    deferred.complete(null)
                }
            }
        )

        return withTimeoutOrNull(8000L) { deferred.await() }
    }

    suspend fun captureJpegBytes(): ByteArray? = captureJpeg()?.bytes

    fun hasActiveCamera(): Boolean = activeCamera != null

    fun unbind() {
        // Cancel any in-flight ProcessCameraProvider listener or guarded retry so stale binds never fire
        bindGeneration++
        sessionGuard.release()
        if (isFlashTargetAttached) {
            isFlashTargetAttached = false
            flashLoopController.pauseSmoothBlinkIfActive()
            flashLoopController.setOutputTarget(null)
        }
        imageAnalysisUseCase?.clearAnalyzer()
        val provider = cameraProvider
        if (provider != null) {
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
                try {
                    provider.unbindAll()
                } catch (e: Exception) {
                    Log.w(TAG, "Error unbinding CameraX use cases", e)
                }
            } else {
                ContextCompat.getMainExecutor(context).execute {
                    try {
                        provider.unbindAll()
                    } catch (e: Exception) {
                        Log.w(TAG, "Error unbinding CameraX use cases on main", e)
                    }
                }
            }
        }
        activeCamera = null
        previewUseCase = null
        imageCaptureUseCase = null
        imageAnalysisUseCase = null
        lastReportedAfLocked = null
        activeExtensionMode = ExtensionMode.NONE
        onExtensionModeChanged?.invoke(ExtensionMode.NONE)
        onFocusLockChanged?.invoke(false)
        onCameraActiveChanged?.invoke(false)
    }

    fun release() {
        unbind()
        observedLifecycleOwner?.lifecycle?.removeObserver(this)
        observedLifecycleOwner = null
        onCameraActiveChanged = null
        onLiveTelemetry = null
        onFocusFeedback = null
        onFocusLockChanged = null
        onExtensionModeChanged = null
        onAutoFlashRequiredChanged = null
        onCameraError = null
        if (!cameraExecutor.isShutdown) {
            cameraExecutor.shutdown()
        }
        if (!analysisExecutor.isShutdown) {
            analysisExecutor.shutdown()
        }
    }

    override fun onDestroy(owner: LifecycleOwner) {
        release()
    }

    private fun mapStillFlashDecision(decision: FlashLoopController.StillCaptureFlashDecision): Int = when (decision) {
        FlashLoopController.StillCaptureFlashDecision.OFF -> ImageCapture.FLASH_MODE_OFF
        FlashLoopController.StillCaptureFlashDecision.ON -> ImageCapture.FLASH_MODE_ON
        FlashLoopController.StillCaptureFlashDecision.AUTO -> ImageCapture.FLASH_MODE_AUTO
    }

    private fun mapFlashMode(mode: FlashMode): Int = when (mode) {
        FlashMode.OFF -> ImageCapture.FLASH_MODE_OFF
        FlashMode.AUTO -> ImageCapture.FLASH_MODE_AUTO
        FlashMode.ON -> ImageCapture.FLASH_MODE_ON
    }
}
