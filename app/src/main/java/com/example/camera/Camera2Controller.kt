package com.example.camera

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraConstrainedHighSpeedCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.provider.MediaStore
import android.util.Log
import android.util.Range
import android.util.Rational
import android.util.Size
import android.view.Surface
import com.example.domain.model.CameraLensInfo
import com.example.domain.model.CameraMode
import com.example.domain.model.FlashMode
import com.example.domain.model.FocusFeedbackState
import com.example.domain.model.ImageEnhancementSettings
import com.example.domain.model.ManualCameraSettings
import com.example.domain.model.StabilizationOption
import com.example.domain.model.VideoQualityProfile
import com.example.domain.model.WhiteBalancePreset
import com.example.flash.FlashLoopController
import com.example.whitebalance.WhiteBalanceController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

data class RawAndJpegCapture(
    val jpegFrames: List<ByteArray>,
    val rawImage: Image?,
    val characteristics: CameraCharacteristics?,
    val captureResult: TotalCaptureResult?
)

class Camera2Controller(
    private val context: Context,
    val whiteBalanceController: WhiteBalanceController = WhiteBalanceController("LucumCamera2WB"),
    val flashLoopController: FlashLoopController = FlashLoopController()
) {

    companion object {
        private const val TAG = "LucumCamera2"
    }

    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val openCloseLock = Semaphore(1)

    private var bgThread: HandlerThread? = null
    private var bgHandler: Handler? = null

    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var activeLens: CameraLensInfo? = null
    private var activeCharacteristics: CameraCharacteristics? = null

    private var previewSurface: Surface? = null
    private var jpegImageReader: ImageReader? = null
    private var rawImageReader: ImageReader? = null

    private val threadLock = Any()
    @Volatile
    private var openGeneration: Long = 0L
    @Volatile
    private var currentPreviewSize = Size(1280, 720)
    @Volatile
    private var currentMode = CameraMode.PHOTO
    @Volatile
    private var currentZoom = 1.0f
    @Volatile
    private var currentFlash = FlashMode.OFF
    @Volatile
    private var isTorchOn = false
    @Volatile
    private var currentManual = ManualCameraSettings()
    @Volatile
    private var currentEnhancement = ImageEnhancementSettings()
    @Volatile
    private var currentStabilization = StabilizationOption.OFF

    private class PendingRawSlot {
        private val deferred = CompletableDeferred<Image?>()
        private val settled = AtomicBoolean(false)

        fun deliver(image: Image) {
            if (!settled.compareAndSet(false, true) || !deferred.complete(image)) {
                runCatching { image.close() }
            }
        }

        fun fail() {
            if (settled.compareAndSet(false, true)) {
                deferred.complete(null)
            }
        }

        suspend fun awaitResult(timeoutMs: Long): Image? {
            val result = withTimeoutOrNull(timeoutMs) { deferred.await() }
            if (result != null) return result
            return if (settled.compareAndSet(false, true)) {
                deferred.complete(null)
                null
            } else {
                // Listener won the race right as timeout fired; return the delivered image so caller can save or close it
                withTimeoutOrNull(100L) { deferred.await() }
            }
        }
    }

    // Active callbacks for capture & tap-to-focus
    private var pendingJpegDeferred: CompletableDeferred<ByteArray?>? = null
    private var pendingRawSlot: PendingRawSlot? = null
    private var pendingResultDeferred: CompletableDeferred<TotalCaptureResult?>? = null
    private var focusTriggerWaiting = false

    // High-speed slow-motion MediaRecorder
    private var highSpeedRecorder: MediaRecorder? = null
    private var highSpeedOutputUri: Uri? = null
    private var highSpeedTempFile: File? = null

    @Volatile
    private var isFlashTargetAttached: Boolean = false

    private val flashOutputTarget = FlashLoopController.FlashOutputTarget(
        onTorchToggle = { enabled ->
            if (isTorchOn != enabled && captureSession != null && cameraDevice != null) {
                isTorchOn = enabled
                bgHandler?.post {
                    if (currentMode != CameraMode.SLOW_MOTION) {
                        updateRepeatingPreview()
                    }
                }
            } else {
                isTorchOn = enabled
            }
        },
        onTorchStrengthLevel = { _ ->
            // Return false to avoid CAMERA_IN_USE from system CameraManager while Camera2 session is open.
            false
        }
    )

    var onCameraActiveChanged: ((Boolean) -> Unit)? = null
    var onFocusFeedback: ((FocusFeedbackState) -> Unit)? = null
    var onLiveTelemetry: ((iso: Int?, exposureNs: Long?) -> Unit)? = null
    var onAutoFlashRequiredChanged: ((Boolean) -> Unit)? = null
    var onCameraError: ((String) -> Unit)? = null

    private fun ensureBackgroundThread(): Handler = synchronized(threadLock) {
        if (bgThread == null || bgThread?.isAlive == false) {
            bgThread = HandlerThread("LucumCameraBg").apply { start() }
            bgHandler = Handler(bgThread!!.looper)
        }
        bgHandler!!
    }

    @SuppressLint("MissingPermission")
    fun openCamera(
        lens: CameraLensInfo,
        previewSurfaceTexture: SurfaceTexture,
        jpegSize: Size,
        enableRawDng: Boolean,
        mode: CameraMode,
        previewMaxWidth: Int,
        highSpeedProfile: VideoQualityProfile? = null,
        highSpeedFps: Int = 120,
        initialZoom: Float = currentZoom,
        initialFlash: FlashMode = currentFlash,
        initialTorch: Boolean = isTorchOn,
        initialManual: ManualCameraSettings = currentManual,
        initialEnhancement: ImageEnhancementSettings = currentEnhancement,
        initialStabilization: StabilizationOption = currentStabilization,
        onOpened: (previewSize: Size) -> Unit
    ) {
        // Store initial controls immediately so the very first repeating frame honors Pro settings
        currentMode = mode
        currentZoom = initialZoom
        currentFlash = initialFlash
        isTorchOn = initialTorch
        currentManual = initialManual
        currentEnhancement = initialEnhancement
        currentStabilization = initialStabilization

        val thisGen = ++openGeneration
        val handler = ensureBackgroundThread()
        handler.post {
            if (thisGen != openGeneration) return@post
            var lockAcquired = false
            var transferredToCallback = false
            try {
                if (!openCloseLock.tryAcquire(2500, TimeUnit.MILLISECONDS)) {
                    if (thisGen == openGeneration) {
                        onCameraError?.invoke("Camera hardware is busy; please retry.")
                    }
                    return@post
                }
                lockAcquired = true

                if (thisGen != openGeneration) return@post

                closeCameraInternal()

                if (thisGen != openGeneration) return@post

                val chars = cameraManager.getCameraCharacteristics(lens.cameraId)
                activeCharacteristics = chars
                activeLens = lens
                currentMode = mode
                whiteBalanceController.resetBaseline()
                whiteBalanceController.updateHardwareSupport(chars)
                flashLoopController.updateHardwareCapabilities(chars)

                val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                val targetAspect = if (mode.isVideoMode) 16.0 / 9.0 else {
                    jpegSize.width.toDouble() / jpegSize.height.toDouble().coerceAtLeast(1.0)
                }
                val previewSize = if (highSpeedProfile != null && mode == CameraMode.SLOW_MOTION) {
                    Size(highSpeedProfile.width, highSpeedProfile.height)
                } else if (map != null) {
                    DeviceCapabilityDetector.choosePreviewSize(map, targetAspect, previewMaxWidth)
                } else {
                    Size(1280, 720)
                }
                currentPreviewSize = previewSize
                previewSurfaceTexture.setDefaultBufferSize(previewSize.width, previewSize.height)
                previewSurface = Surface(previewSurfaceTexture)

                val rawSupported = isRawSupported(chars)
                if (enableRawDng && !rawSupported) {
                    Log.i(TAG, "Lens ${lens.cameraId} does not support RAW_SENSOR capture; falling back to JPEG")
                }
                setupImageReaders(lens, jpegSize, enableRawDng && rawSupported && !mode.isVideoMode, handler)

                if (thisGen != openGeneration) {
                    closeCameraInternal()
                    return@post
                }

                transferredToCallback = true
                cameraManager.openCamera(
                    lens.cameraId,
                    object : CameraDevice.StateCallback() {
                        override fun onOpened(camera: CameraDevice) {
                            if (thisGen != openGeneration) {
                                runCatching { camera.close() }
                                openCloseLock.release()
                                return
                            }
                            cameraDevice = camera
                            openCloseLock.release()
                            onCameraActiveChanged?.invoke(true)
                            onOpened(previewSize)
                            if (mode == CameraMode.SLOW_MOTION && highSpeedProfile != null) {
                                createHighSpeedSession(highSpeedProfile, highSpeedFps)
                            } else {
                                createNormalSession(lens, allowRawFallback = rawImageReader != null)
                            }
                        }

                        override fun onDisconnected(camera: CameraDevice) {
                            runCatching { camera.close() }
                            if (thisGen == openGeneration) {
                                cameraDevice = null
                                onCameraActiveChanged?.invoke(false)
                            }
                            openCloseLock.release()
                        }

                        override fun onError(camera: CameraDevice, error: Int) {
                            runCatching { camera.close() }
                            if (thisGen == openGeneration) {
                                cameraDevice = null
                                onCameraActiveChanged?.invoke(false)
                                val msg = when (error) {
                                    ERROR_CAMERA_IN_USE -> "Camera is currently in use by another app."
                                    ERROR_MAX_CAMERAS_IN_USE -> "Maximum active cameras reached on this device."
                                    ERROR_CAMERA_DISABLED -> "Camera is disabled by device policy."
                                    else -> "Camera hardware error ($error). Tap retry or switch lens."
                                }
                                onCameraError?.invoke(msg)
                            }
                            openCloseLock.release()
                        }
                    },
                    handler
                )
            } catch (e: SecurityException) {
                transferredToCallback = false
                if (thisGen == openGeneration) {
                    onCameraError?.invoke("Camera permission is required.")
                }
            } catch (e: Exception) {
                transferredToCallback = false
                Log.e(TAG, "Error opening camera ${lens.cameraId}", e)
                if (thisGen == openGeneration) {
                    onCameraError?.invoke("Unable to initialize camera: ${e.message ?: "Unknown error"}")
                }
            } finally {
                if (lockAcquired && !transferredToCallback) {
                    openCloseLock.release()
                }
            }
        }
    }

    fun isRawSupported(chars: CameraCharacteristics?): Boolean {
        if (chars == null) return false
        val caps = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val rawSizesCount = map?.getOutputSizes(ImageFormat.RAW_SENSOR)?.size ?: 0
        return DeviceCapabilityDetector.isRawCaptureSupported(caps, map?.outputFormats, rawSizesCount)
    }

    private fun setupImageReaders(
        lens: CameraLensInfo,
        jpegSize: Size,
        useRaw: Boolean,
        handler: Handler
    ) {
        jpegImageReader?.close()
        rawImageReader?.close()
        rawImageReader = null

        jpegImageReader = ImageReader.newInstance(jpegSize.width, jpegSize.height, ImageFormat.JPEG, 2).apply {
            setOnImageAvailableListener({ reader ->
                val img = try { reader.acquireNextImage() } catch (_: Exception) { null }
                if (img != null) {
                    img.use { jpeg ->
                        val buf = jpeg.planes[0].buffer
                        val bytes = ByteArray(buf.remaining())
                        buf.get(bytes)
                        pendingJpegDeferred?.complete(bytes)
                    }
                }
            }, handler)
        }

        if (useRaw) {
            try {
                val chars = activeCharacteristics
                val map = chars?.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                val rawSize = map?.getOutputSizes(ImageFormat.RAW_SENSOR)?.maxByOrNull { it.width * it.height }
                if (rawSize != null && isRawSupported(chars)) {
                    rawImageReader = ImageReader.newInstance(rawSize.width, rawSize.height, ImageFormat.RAW_SENSOR, 2).apply {
                        setOnImageAvailableListener({ reader ->
                            val img = try { reader.acquireNextImage() } catch (_: Exception) { null }
                            if (img != null) {
                                val slot = pendingRawSlot
                                if (slot != null) {
                                    slot.deliver(img)
                                } else {
                                    runCatching { img.close() }
                                }
                            }
                        }, handler)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "RAW ImageReader creation failed on lens ${lens.cameraId}; falling back to JPEG only", e)
                runCatching { rawImageReader?.close() }
                rawImageReader = null
            }
        }
    }

    private fun createNormalSession(lens: CameraLensInfo, allowRawFallback: Boolean = false) {
        val device = cameraDevice ?: return
        val handler = bgHandler ?: return
        val pSurface = previewSurface ?: return
        val hadRawSurface = rawImageReader != null
        val targets = buildList {
            add(pSurface)
            jpegImageReader?.surface?.let { add(it) }
            rawImageReader?.surface?.let { add(it) }
        }

        val stateCallback = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(session: CameraCaptureSession) {
                if (cameraDevice == null) {
                    session.close()
                    return
                }
                captureSession = session
                isFlashTargetAttached = true
                flashLoopController.setOutputTarget(flashOutputTarget)
                updateRepeatingPreview()
            }

            override fun onConfigureFailed(session: CameraCaptureSession) {
                if (allowRawFallback && hadRawSurface) {
                    Log.w(TAG, "Session configuration with RAW_SENSOR failed; falling back to JPEG+Preview")
                    runCatching { session.close() }
                    runCatching { rawImageReader?.close() }
                    rawImageReader = null
                    createNormalSession(lens, allowRawFallback = false)
                } else {
                    onCameraError?.invoke("Failed to configure camera session for ${lens.displayLabel}.")
                }
            }
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val configs = targets.map { surface ->
                    OutputConfiguration(surface).apply {
                        if (lens.physicalCameraId != null) {
                            setPhysicalCameraId(lens.physicalCameraId)
                        }
                    }
                }
                val sessionConfig = SessionConfiguration(
                    SessionConfiguration.SESSION_REGULAR,
                    configs,
                    { runnable -> handler.post(runnable) },
                    stateCallback
                )
                device.createCaptureSession(sessionConfig)
            } else {
                @Suppress("DEPRECATION")
                device.createCaptureSession(targets, stateCallback, handler)
            }
        } catch (e: Exception) {
            if (allowRawFallback && hadRawSurface) {
                Log.w(TAG, "createNormalSession with RAW_SENSOR threw; retrying JPEG+Preview only", e)
                runCatching { rawImageReader?.close() }
                rawImageReader = null
                createNormalSession(lens, allowRawFallback = false)
            } else {
                Log.e(TAG, "createNormalSession failed", e)
                onCameraError?.invoke("Camera session setup failed: ${e.message}")
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun createHighSpeedSession(profile: VideoQualityProfile, fps: Int) {
        val device = cameraDevice ?: return
        val handler = bgHandler ?: return
        val pSurface = previewSurface ?: return

        try {
            val recorder = setupHighSpeedMediaRecorder(profile.width, profile.height, fps)
            highSpeedRecorder = recorder
            val recSurface = recorder.surface
            val targets = listOf(pSurface, recSurface)

            val callback = object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    captureSession = session
                    val hsSession = session as? CameraConstrainedHighSpeedCaptureSession ?: return
                    try {
                        val builder = device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                            addTarget(pSurface)
                            addTarget(recSurface)
                            set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(fps, fps))
                        }
                        val burst = hsSession.createHighSpeedRequestList(builder.build())
                        hsSession.setRepeatingBurst(burst, null, handler)
                    } catch (e: Exception) {
                        Log.e(TAG, "High-speed burst preview failed", e)
                    }
                }

                override fun onConfigureFailed(session: CameraCaptureSession) {
                    onCameraError?.invoke("High-speed slow motion (${fps}fps) could not be configured on this sensor.")
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val configs = targets.map { OutputConfiguration(it) }
                val cfg = SessionConfiguration(
                    SessionConfiguration.SESSION_HIGH_SPEED,
                    configs,
                    { r -> handler.post(r) },
                    callback
                )
                device.createCaptureSession(cfg)
            } else {
                @Suppress("DEPRECATION")
                device.createConstrainedHighSpeedCaptureSession(targets, callback, handler)
            }
        } catch (e: Exception) {
            Log.e(TAG, "High-speed setup error", e)
            onCameraError?.invoke("Slow motion initialization failed: ${e.message}")
        }
    }

    fun startHighSpeedRecording(): Boolean {
        return try {
            highSpeedRecorder?.start()
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start high-speed recording", e)
            discardHighSpeedOutput()
            false
        }
    }

    fun stopHighSpeedRecording(): Uri? {
        var stopFailed = false
        try {
            highSpeedRecorder?.stop()
        } catch (e: Exception) {
            stopFailed = true
            Log.w(TAG, "Error stopping high-speed recorder; discarding incomplete clip", e)
        }
        try {
            highSpeedRecorder?.release()
        } catch (_: Exception) {}
        highSpeedRecorder = null

        if (stopFailed) {
            discardHighSpeedOutput()
            return null
        }

        val uri = highSpeedOutputUri
        highSpeedOutputUri = null
        val tmp = highSpeedTempFile
        highSpeedTempFile = null
        if (uri != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val cv = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
            runCatching { context.contentResolver.update(uri, cv, null, null) }
            return uri
        }
        return tmp?.let { Uri.fromFile(it) }
    }

    private fun discardHighSpeedOutput() {
        highSpeedOutputUri?.let { orphanUri ->
            runCatching { context.contentResolver.delete(orphanUri, null, null) }
        }
        highSpeedOutputUri = null
        highSpeedTempFile?.let { partialFile ->
            if (partialFile.exists()) runCatching { partialFile.delete() }
        }
        highSpeedTempFile = null
    }

    private fun setupHighSpeedMediaRecorder(width: Int, height: Int, fps: Int, forceAvc: Boolean = false): MediaRecorder {
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val name = "LUCUM_SLOWMO_${fps}FPS_$ts.mp4"
        val encoderChoice = if (forceAvc) {
            VideoEncodingOptimizer.fallbackAvcEncoder(width, height, fps)
        } else {
            VideoEncodingOptimizer.selectEncoder(width, height, fps)
        }
        val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
        return try {
            recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            recorder.setVideoEncoder(
                if (encoderChoice.isHevc) {
                    MediaRecorder.VideoEncoder.HEVC
                } else {
                    MediaRecorder.VideoEncoder.H264
                }
            )
            recorder.setVideoSize(width, height)
            recorder.setVideoFrameRate(fps)
            recorder.setVideoEncodingBitRate(encoderChoice.bitrate)
            val orientationHint = computeDisplayOrientationHint(activeLens)
            recorder.setOrientationHint(orientationHint)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, name)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_DCIM}/Lucum")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val uri = context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                highSpeedOutputUri = uri
                if (uri != null) {
                    val pfd = context.contentResolver.openFileDescriptor(uri, "rw")
                        ?: throw IllegalStateException("Unable to open slow-mo output descriptor")
                    pfd.use { descriptor ->
                        recorder.setOutputFile(descriptor.fileDescriptor)
                    }
                } else {
                    val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DCIM), "Lucum").apply { mkdirs() }
                    val file = File(dir, name)
                    highSpeedTempFile = file
                    recorder.setOutputFile(file.absolutePath)
                }
            } else {
                val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DCIM), "Lucum").apply { mkdirs() }
                val file = File(dir, name)
                highSpeedTempFile = file
                recorder.setOutputFile(file.absolutePath)
            }
            recorder.prepare()
            recorder
        } catch (e: Exception) {
            runCatching { recorder.release() }
            discardHighSpeedOutput()
            if (!forceAvc && encoderChoice.isHevc) {
                Log.w(TAG, "Slow-mo HEVC prepare failed; retrying with H.264", e)
                setupHighSpeedMediaRecorder(width, height, fps, forceAvc = true)
            } else {
                throw e
            }
        }
    }

    fun updateSettings(
        mode: CameraMode = currentMode,
        zoom: Float = currentZoom,
        flash: FlashMode = currentFlash,
        torch: Boolean = isTorchOn,
        manual: ManualCameraSettings = currentManual,
        enhancement: ImageEnhancementSettings = currentEnhancement,
        stabilization: StabilizationOption = currentStabilization
    ) {
        val changed = mode != currentMode ||
            zoom != currentZoom ||
            flash != currentFlash ||
            torch != isTorchOn ||
            manual != currentManual ||
            enhancement != currentEnhancement ||
            stabilization != currentStabilization
        currentMode = mode
        currentZoom = zoom
        currentFlash = flash
        isTorchOn = torch
        currentManual = manual
        currentEnhancement = enhancement
        currentStabilization = stabilization
        if (!changed) return
        bgHandler?.post {
            if (mode != CameraMode.SLOW_MOTION) {
                updateRepeatingPreview()
            }
        }
    }

    private fun updateRepeatingPreview() {
        val device = cameraDevice ?: return
        val session = captureSession ?: return
        val pSurface = previewSurface ?: return
        val lens = activeLens ?: return

        try {
            val template = if (currentMode.isVideoMode) {
                CameraDevice.TEMPLATE_RECORD
            } else {
                CameraDevice.TEMPLATE_PREVIEW
            }
            val builder = device.createCaptureRequest(template).apply {
                addTarget(pSurface)
                applyCommonControls(this, lens, isStillCapture = false)
            }
            session.setRepeatingRequest(builder.build(), repeatingCallback, bgHandler)
        } catch (e: Exception) {
            Log.w(TAG, "updateRepeatingPreview error", e)
        }
    }

    private val repeatingCallback = object : CameraCaptureSession.CaptureCallback() {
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

            if (focusTriggerWaiting) {
                val afState = result.get(CaptureResult.CONTROL_AF_STATE)
                when (afState) {
                    CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED,
                    CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED -> {
                        focusTriggerWaiting = false
                        onFocusFeedback?.invoke(FocusFeedbackState.LOCKED)
                    }
                    CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED,
                    CaptureResult.CONTROL_AF_STATE_PASSIVE_UNFOCUSED -> {
                        focusTriggerWaiting = false
                        onFocusFeedback?.invoke(FocusFeedbackState.FAILED)
                    }
                }
            }
        }
    }

    fun triggerTapToFocus(normalizedX: Float, normalizedY: Float) {
        val lens = activeLens ?: return
        val chars = activeCharacteristics ?: return
        val device = cameraDevice ?: return
        val session = captureSession ?: return
        val pSurface = previewSurface ?: return
        if (!currentManual.isFocusAuto && lens.supportsManualFocus) {
            onFocusFeedback?.invoke(FocusFeedbackState.MANUAL)
            return
        }

        bgHandler?.post {
            try {
                val activeRect = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return@post
                val meteringRect = mapTouchToSensorRect(
                    nx = normalizedX,
                    ny = normalizedY,
                    activeArray = activeRect,
                    sensorOrientation = lens.sensorOrientation,
                    isFront = lens.isFrontFacing
                )

                val template = if (currentMode.isVideoMode) {
                    CameraDevice.TEMPLATE_RECORD
                } else {
                    CameraDevice.TEMPLATE_PREVIEW
                }
                val builder = device.createCaptureRequest(template).apply {
                    addTarget(pSurface)
                    applyCommonControls(this, lens, isStillCapture = false)
                    val maxAfRegions = chars.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0
                    val maxAeRegions = chars.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0
                    if (maxAfRegions > 0) {
                        set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(meteringRect))
                    }
                    if (maxAeRegions > 0) {
                        set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(meteringRect))
                    }
                    set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
                    set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_START)
                }

                focusTriggerWaiting = true
                onFocusFeedback?.invoke(FocusFeedbackState.FOCUSING)
                session.capture(builder.build(), repeatingCallback, bgHandler)

                // Keep continuous repeating request with updated AE/AF regions
                val repeatBuilder = device.createCaptureRequest(template).apply {
                    addTarget(pSurface)
                    applyCommonControls(this, lens, isStillCapture = false)
                    val maxAfRegions = chars.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0
                    val maxAeRegions = chars.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0
                    if (maxAfRegions > 0) set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(meteringRect))
                    if (maxAeRegions > 0) set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(meteringRect))
                    set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
                    set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_IDLE)
                }
                session.setRepeatingRequest(repeatBuilder.build(), repeatingCallback, bgHandler)
            } catch (e: Exception) {
                Log.w(TAG, "Tap-to-focus failed", e)
                onFocusFeedback?.invoke(FocusFeedbackState.FAILED)
            }
        }
    }

    suspend fun capturePhoto(
        frameCount: Int = 1,
        captureRaw: Boolean = false,
        overrideExposureNs: Long? = null,
        overrideIso: Int? = null
    ): RawAndJpegCapture? {
        val device = cameraDevice ?: return null
        val session = captureSession ?: return null
        val lens = activeLens ?: return null
        val chars = activeCharacteristics ?: return null
        val jpegSurface = jpegImageReader?.surface ?: return null

        val jpegFrames = mutableListOf<ByteArray>()
        var capturedRaw: Image? = null
        var rawCaptureResult: TotalCaptureResult? = null
        val canCaptureRaw = captureRaw && rawImageReader != null && isRawSupported(chars)

        val totalFrames = frameCount.coerceIn(1, 4)
        try {
            for (i in 0 until totalFrames) {
                val jpegDef = CompletableDeferred<ByteArray?>()
                val resDef = CompletableDeferred<TotalCaptureResult?>()
                val rawSlot = if (i == 0 && canCaptureRaw) PendingRawSlot() else null

                pendingJpegDeferred = jpegDef
                pendingResultDeferred = resDef
                pendingRawSlot = rawSlot

                var rawImg: Image? = null
                var bytes: ByteArray? = null
                var result: TotalCaptureResult? = null
                try {
                    bgHandler?.post {
                        try {
                            val stillBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                                addTarget(jpegSurface)
                                if (rawSlot != null) {
                                    rawImageReader?.surface?.let { addTarget(it) }
                                }
                                applyCommonControls(this, lens, isStillCapture = true)

                                // Optional Night/Astro exposure & ISO clamping to genuine hardware ranges
                                if (overrideExposureNs != null && overrideIso != null && lens.supportsManualSensor) {
                                    val clampedIso = lens.isoRange?.clamp(overrideIso) ?: overrideIso
                                    val clampedExp = lens.exposureTimeRangeNs?.clamp(overrideExposureNs) ?: overrideExposureNs
                                    set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
                                    set(CaptureRequest.SENSOR_SENSITIVITY, clampedIso)
                                    set(CaptureRequest.SENSOR_EXPOSURE_TIME, clampedExp)
                                }

                                set(CaptureRequest.JPEG_QUALITY, PhotoProcessingPipeline.OPTIMAL_JPEG_QUALITY.toByte())
                                set(CaptureRequest.JPEG_ORIENTATION, computeJpegOrientation(chars, lens.isFrontFacing))
                            }

                            session.capture(
                                stillBuilder.build(),
                                object : CameraCaptureSession.CaptureCallback() {
                                    override fun onCaptureCompleted(
                                        session: CameraCaptureSession,
                                        request: CaptureRequest,
                                        result: TotalCaptureResult
                                    ) {
                                        whiteBalanceController.onCaptureResult(result)
                                        resDef.complete(result)
                                    }
                                },
                                bgHandler
                            )
                        } catch (e: Exception) {
                            Log.e(TAG, "Still capture failed", e)
                            jpegDef.complete(null)
                            resDef.complete(null)
                            rawSlot?.fail()
                        }
                    } ?: run {
                        jpegDef.complete(null)
                        resDef.complete(null)
                        rawSlot?.fail()
                    }

                    val timeoutMs = ((overrideExposureNs ?: 0L) / 1_000_000L + 5000L).coerceAtLeast(5000L)
                    bytes = withTimeoutOrNull(timeoutMs) { jpegDef.await() }
                    result = withTimeoutOrNull(timeoutMs.coerceAtLeast(1500L)) { resDef.await() }
                    rawImg = rawSlot?.awaitResult(timeoutMs.coerceAtLeast(3000L))
                } catch (ce: CancellationException) {
                    rawSlot?.fail()
                    runCatching { rawImg?.close() }
                    throw ce
                } finally {
                    if (pendingJpegDeferred === jpegDef) pendingJpegDeferred = null
                    if (pendingResultDeferred === resDef) pendingResultDeferred = null
                    if (pendingRawSlot === rawSlot) {
                        rawSlot?.fail()
                        pendingRawSlot = null
                    }
                }

                if (bytes != null) jpegFrames.add(bytes)
                // Strictly pair the RAW sensor frame with its own frame-0 TotalCaptureResult (never overwrite from later burst frames)
                if (rawSlot != null) {
                    if (rawImg != null && result != null) {
                        capturedRaw = rawImg
                        rawCaptureResult = result
                    } else {
                        runCatching { rawImg?.close() }
                    }
                } else if (rawImg != null) {
                    runCatching { rawImg.close() }
                }
            }
        } catch (ce: CancellationException) {
            runCatching { capturedRaw?.close() }
            capturedRaw = null
            throw ce
        }

        // Restore repeating preview
        bgHandler?.post { updateRepeatingPreview() }

        if (jpegFrames.isEmpty()) {
            runCatching { capturedRaw?.close() }
            return null
        }
        return RawAndJpegCapture(
            jpegFrames = jpegFrames,
            rawImage = capturedRaw,
            characteristics = if (capturedRaw != null) chars else null,
            captureResult = if (capturedRaw != null) rawCaptureResult else null
        )
    }

    private fun applyCommonControls(
        builder: CaptureRequest.Builder,
        lens: CameraLensInfo,
        isStillCapture: Boolean
    ) {
        // 1. Zoom
        val clampedZoom = currentZoom.coerceIn(lens.minZoom, lens.maxZoom)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && lens.usesZoomRatioApi) {
            builder.set(CaptureRequest.CONTROL_ZOOM_RATIO, clampedZoom)
        } else {
            val activeRect = activeCharacteristics?.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
            if (activeRect != null && clampedZoom > 1.0f) {
                val cropW = (activeRect.width() / clampedZoom).roundToInt().coerceAtLeast(1)
                val cropH = (activeRect.height() / clampedZoom).roundToInt().coerceAtLeast(1)
                val left = (activeRect.width() - cropW) / 2
                val top = (activeRect.height() - cropH) / 2
                builder.set(CaptureRequest.SCALER_CROP_REGION, Rect(left, top, left + cropW, top + cropH))
            }
        }

        // 2. Manual Sensor vs AE + Flash/Torch
        val usingManualSensor = lens.supportsManualSensor && (!currentManual.isIsoAuto || !currentManual.isShutterAuto)
        if (usingManualSensor) {
            builder.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
            builder.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
            val iso = lens.isoRange?.clamp(currentManual.isoValue) ?: currentManual.isoValue
            val expNs = lens.exposureTimeRangeNs?.clamp(currentManual.exposureTimeNs) ?: currentManual.exposureTimeNs
            builder.set(CaptureRequest.SENSOR_SENSITIVITY, iso)
            builder.set(CaptureRequest.SENSOR_EXPOSURE_TIME, expNs)
        } else {
            val stillDecision = flashLoopController.resolveStillCaptureDecision()
            if (lens.supportsHdrScene && currentEnhancement.useHdrWhenSupported &&
                (currentMode == CameraMode.PHOTO || currentMode == CameraMode.PORTRAIT) &&
                !isTorchOn && stillDecision == FlashLoopController.StillCaptureFlashDecision.OFF
            ) {
                builder.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_USE_SCENE_MODE)
                builder.set(CaptureRequest.CONTROL_SCENE_MODE, CameraMetadata.CONTROL_SCENE_MODE_HDR)
            } else {
                builder.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
            }

            val aeMode = when {
                !lens.hasFlash -> CameraMetadata.CONTROL_AE_MODE_ON
                isTorchOn -> CameraMetadata.CONTROL_AE_MODE_ON
                stillDecision == FlashLoopController.StillCaptureFlashDecision.ON && !currentMode.isVideoMode ->
                    CameraMetadata.CONTROL_AE_MODE_ON_ALWAYS_FLASH
                stillDecision == FlashLoopController.StillCaptureFlashDecision.AUTO && !currentMode.isVideoMode ->
                    CameraMetadata.CONTROL_AE_MODE_ON_AUTO_FLASH
                else -> CameraMetadata.CONTROL_AE_MODE_ON
            }
            builder.set(CaptureRequest.CONTROL_AE_MODE, aeMode)

            if (lens.hasFlash && isTorchOn) {
                builder.set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_TORCH)
            } else if (lens.hasFlash && isStillCapture && stillDecision == FlashLoopController.StillCaptureFlashDecision.ON) {
                builder.set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_SINGLE)
            } else {
                builder.set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_OFF)
            }

            // EV Compensation
            lens.exposureCompRange?.let { range ->
                val clampedEv = range.clamp(currentManual.exposureCompIndex)
                builder.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, clampedEv)
            }
            if (lens.supportsAeLock) {
                builder.set(CaptureRequest.CONTROL_AE_LOCK, currentManual.aeLock)
            }
        }

        // 3. Focus (Auto vs Manual Focus)
        if (!currentManual.isFocusAuto && lens.supportsManualFocus) {
            builder.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
            val dist = currentManual.focusDistanceDiopters.coerceIn(0f, lens.minFocusDistanceDiopters)
            builder.set(CaptureRequest.LENS_FOCUS_DISTANCE, dist)
        } else {
            val afMode = if (currentMode.isVideoMode) {
                CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO
            } else {
                CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE
            }
            builder.set(CaptureRequest.CONTROL_AF_MODE, afMode)
        }

        // 4. White Balance & Manual Kelvin (unified preview + still capture via WhiteBalanceController)
        val wbShift = com.example.camera.CameraManager.resolveWhiteBalanceShift(currentManual)
        whiteBalanceController.applyToCaptureRequestBuilder(builder, wbShift)

        // 5. Adjustable Aperture (only if hardware supports >1 physical aperture)
        if (lens.isApertureAdjustable && currentManual.selectedAperture != null) {
            builder.set(CaptureRequest.LENS_APERTURE, currentManual.selectedAperture)
        }

        // 6. Stabilization (OIS / EIS)
        when (currentStabilization) {
            StabilizationOption.OIS -> {
                if (lens.supportsOis) builder.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON)
                if (lens.supportsEis) builder.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
            }
            StabilizationOption.EIS -> {
                if (lens.supportsEis) builder.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON)
                if (lens.supportsOis) builder.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_OFF)
            }
            StabilizationOption.HYBRID -> {
                if (lens.supportsOis) builder.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON)
                if (lens.supportsEis) builder.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON)
            }
            StabilizationOption.OFF -> {
                if (lens.supportsOis) builder.set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_OFF)
                if (lens.supportsEis) builder.set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
            }
        }

        // 7. Hardware Noise Reduction & Edge Enhancement
        val nrMode = when {
            currentEnhancement.noiseReductionIntensity >= 0.65f -> CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY
            currentEnhancement.noiseReductionIntensity <= 0.1f -> CameraMetadata.NOISE_REDUCTION_MODE_OFF
            else -> CameraMetadata.NOISE_REDUCTION_MODE_FAST
        }
        builder.set(CaptureRequest.NOISE_REDUCTION_MODE, nrMode)

        val edgeMode = when {
            currentEnhancement.sharpness >= 0.65f -> CameraMetadata.EDGE_MODE_HIGH_QUALITY
            currentEnhancement.sharpness <= 0.1f -> CameraMetadata.EDGE_MODE_OFF
            else -> CameraMetadata.EDGE_MODE_FAST
        }
        builder.set(CaptureRequest.EDGE_MODE, edgeMode)
    }

    fun computeDisplayOrientationHint(lens: CameraLensInfo?): Int {
        if (lens == null) return 90
        val chars = activeCharacteristics ?: return 90
        return computeJpegOrientation(chars, lens.isFrontFacing)
    }

    private fun computeJpegOrientation(chars: CameraCharacteristics, isFront: Boolean): Int {
        val sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val deviceOrientation = PhotoProcessingPipeline.readDeviceRotationDegrees(context)
        return PhotoProcessingPipeline.computeSensorOrientationDegrees(
            sensorOrientation = sensorOrientation,
            deviceRotationDegrees = deviceOrientation,
            isFrontCamera = isFront
        )
    }

    private fun mapTouchToSensorRect(
        nx: Float,
        ny: Float,
        activeArray: Rect,
        sensorOrientation: Int,
        isFront: Boolean
    ): MeteringRectangle {
        val x = nx.coerceIn(0f, 1f)
        val y = ny.coerceIn(0f, 1f)
        val adjX = if (isFront) 1f - x else x

        val sensorNormX: Float
        val sensorNormY: Float
        when (sensorOrientation) {
            90 -> {
                sensorNormX = y
                sensorNormY = 1f - adjX
            }
            270 -> {
                sensorNormX = 1f - y
                sensorNormY = adjX
            }
            180 -> {
                sensorNormX = 1f - adjX
                sensorNormY = 1f - y
            }
            else -> {
                sensorNormX = adjX
                sensorNormY = y
            }
        }

        val cx = (activeArray.left + sensorNormX * activeArray.width()).roundToInt()
        val cy = (activeArray.top + sensorNormY * activeArray.height()).roundToInt()
        val halfBox = (minOf(activeArray.width(), activeArray.height()) * 0.08f).roundToInt().coerceAtLeast(48)

        val left = (cx - halfBox).coerceIn(activeArray.left, activeArray.right - halfBox * 2)
        val top = (cy - halfBox).coerceIn(activeArray.top, activeArray.bottom - halfBox * 2)
        return MeteringRectangle(
            left,
            top,
            halfBox * 2,
            halfBox * 2,
            MeteringRectangle.METERING_WEIGHT_MAX - 1
        )
    }

    private fun failPendingCaptures() {
        pendingJpegDeferred?.complete(null)
        pendingJpegDeferred = null
        pendingResultDeferred?.complete(null)
        pendingResultDeferred = null
        pendingRawSlot?.fail()
        pendingRawSlot = null
    }

    fun closeCamera() {
        openGeneration++
        isFlashTargetAttached = false
        isTorchOn = false
        failPendingCaptures()
        val handler: Handler?
        val thread: HandlerThread?
        synchronized(threadLock) {
            handler = bgHandler
            thread = bgThread
        }
        if (handler == null || thread == null || !thread.isAlive) {
            closeCameraInternal()
            return
        }
        val closeTask = Runnable {
            try {
                openCloseLock.acquire()
                closeCameraInternal()
            } catch (_: InterruptedException) {
            } finally {
                openCloseLock.release()
            }
        }
        if (Thread.currentThread() === thread) {
            closeTask.run()
        } else {
            handler.post(closeTask)
        }
    }

    private fun closeCameraInternal() {
        focusTriggerWaiting = false
        failPendingCaptures()
        try {
            captureSession?.close()
        } catch (_: Exception) {}
        captureSession = null

        try {
            cameraDevice?.close()
        } catch (_: Exception) {}
        cameraDevice = null

        try {
            highSpeedRecorder?.release()
        } catch (_: Exception) {}
        highSpeedRecorder = null

        try { jpegImageReader?.close() } catch (_: Exception) {}
        jpegImageReader = null
        try { rawImageReader?.close() } catch (_: Exception) {}
        rawImageReader = null
        try { previewSurface?.release() } catch (_: Exception) {}
        previewSurface = null

        onCameraActiveChanged?.invoke(false)
    }

    fun shutdown() {
        openGeneration++
        onCameraActiveChanged = null
        onFocusFeedback = null
        onLiveTelemetry = null
        onAutoFlashRequiredChanged = null
        onCameraError = null
        closeCamera()
        val threadToQuit: HandlerThread?
        synchronized(threadLock) {
            threadToQuit = bgThread
            bgThread = null
            bgHandler = null
        }
        threadToQuit?.quitSafely()
        if (threadToQuit != null && threadToQuit !== Thread.currentThread()) {
            runCatching { threadToQuit.join(500) }
        }
    }
}
