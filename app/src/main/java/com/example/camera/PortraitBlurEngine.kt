package com.example.camera

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.android.gms.common.Feature
import com.google.android.gms.common.api.OptionalModuleApi
import com.google.android.gms.common.moduleinstall.InstallStatusListener
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.android.gms.common.moduleinstall.ModuleInstallStatusUpdate
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.Segmenter
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenter
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import java.nio.FloatBuffer
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Summary metrics extracted from ML Kit's foreground confidence mask.
 */
data class PortraitMaskMetrics(
    val foregroundCoverage: Float,
    val centroidX: Float,
    val centroidY: Float,
    val meanSubjectConfidence: Float
) {
    val hasValidSubject: Boolean
        get() = foregroundCoverage in 0.03f..0.92f && meanSubjectConfidence >= 0.60f
}

/**
 * Live state exposed to the Portrait viewfinder compositor and capture gate.
 */
data class PortraitBlurLiveState(
    val isPortraitMode: Boolean = false,
    val isFocusLocked: Boolean = false,
    val isSubjectDetected: Boolean = false,
    val isDetectionStable: Boolean = false,
    val isBlurActive: Boolean = false,
    val maskBitmap: Bitmap? = null,
    val maskVersion: Long = 0L
)

/**
 * Strict deterministic safety gate deciding whether Portrait background blur may activate.
 * Enforces: Portrait Mode only, AF locked, valid subject coverage, and consecutive frame stability.
 */
class PortraitBlurSafetyGate {
    private var portraitMode: Boolean = false
    private var focusLocked: Boolean = false
    private var consecutiveStableFrames: Int = 0
    private var previousMetrics: PortraitMaskMetrics? = null
    private var latestMaskBitmap: Bitmap? = null
    private var latestHasMask: Boolean = false
    private var maskVersion: Long = 0L

    fun setPortraitMode(enabled: Boolean): PortraitBlurLiveState {
        portraitMode = enabled
        if (!enabled) {
            consecutiveStableFrames = 0
            previousMetrics = null
            latestMaskBitmap = null
            latestHasMask = false
        }
        return currentState()
    }

    fun onFocusLockChanged(locked: Boolean): PortraitBlurLiveState {
        focusLocked = locked
        return currentState()
    }

    fun onSegmentationFrame(
        metrics: PortraitMaskMetrics?,
        maskBitmap: Bitmap? = null,
        hasMaskData: Boolean = maskBitmap != null
    ): PortraitBlurLiveState {
        if (!portraitMode) {
            return currentState()
        }
        if (metrics == null || !metrics.hasValidSubject || !hasMaskData) {
            consecutiveStableFrames = 0
            previousMetrics = null
            latestMaskBitmap = null
            latestHasMask = false
            return currentState()
        }

        val prev = previousMetrics
        val isConsistent = if (prev == null) {
            true
        } else {
            val coverageDelta = abs(metrics.foregroundCoverage - prev.foregroundCoverage)
            val centroidDelta = hypot(
                metrics.centroidX - prev.centroidX,
                metrics.centroidY - prev.centroidY
            )
            coverageDelta <= 0.16f && centroidDelta <= 0.15f
        }

        consecutiveStableFrames = if (isConsistent) {
            (consecutiveStableFrames + 1).coerceAtMost(12)
        } else {
            1
        }
        previousMetrics = metrics
        latestMaskBitmap = maskBitmap
        latestHasMask = true
        maskVersion += 1L
        return currentState()
    }

    fun resetDetection(): PortraitBlurLiveState {
        consecutiveStableFrames = 0
        previousMetrics = null
        latestMaskBitmap = null
        latestHasMask = false
        return currentState()
    }

    fun currentState(): PortraitBlurLiveState {
        val detected = previousMetrics?.hasValidSubject == true && latestHasMask
        val stable = detected && consecutiveStableFrames >= 2
        val active = portraitMode && focusLocked && stable
        return PortraitBlurLiveState(
            isPortraitMode = portraitMode,
            isFocusLocked = focusLocked,
            isSubjectDetected = detected,
            isDetectionStable = stable,
            isBlurActive = active,
            maskBitmap = if (active) latestMaskBitmap else null,
            maskVersion = maskVersion
        )
    }
}

/**
 * On-device ML Kit segmentation engine & edge-preserving optical bokeh compositor
 * used strictly in Portrait Mode when focus is locked and a subject is stably detected.
 *
 * Uses Play Services Subject Segmentation once its optional module is confirmed available via
 * ModuleInstall (avoiding MobileVisionBase preload errors while downloading or on emulators),
 * and automatically uses bundled on-device Selfie/Person Segmentation whenever the optional module
 * is not yet installed.
 */
class PortraitBlurEngine(private val context: Context) {

    companion object {
        private const val TAG = "LucumPortraitBlur"
        private const val MIN_ANALYZE_INTERVAL_MS = 180L
        private const val LIVE_MASK_MAX_DIM = 144
        private const val CAPTURE_SEGMENT_MAX_DIM = 512

        /**
         * Extracts normalized subject metrics and a downsampled, gently feathered confidence grid
         * from ML Kit's foreground FloatBuffer. Pure math — unit-testable on JVM.
         */
        fun buildMaskGridAndMetrics(
            confidenceBuffer: FloatBuffer,
            srcWidth: Int,
            srcHeight: Int,
            targetWidth: Int,
            targetHeight: Int,
            mirrorHorizontal: Boolean
        ): Pair<FloatArray, PortraitMaskMetrics> {
            val out = FloatArray(targetWidth * targetHeight)
            var fgCount = 0
            var confSum = 0f
            var xSum = 0f
            var ySum = 0f

            for (ty in 0 until targetHeight) {
                val sy = ((ty + 0.5f) / targetHeight * srcHeight).toInt().coerceIn(0, srcHeight - 1)
                for (tx in 0 until targetWidth) {
                    val sampleTx = if (mirrorHorizontal) (targetWidth - 1 - tx) else tx
                    val sx = ((sampleTx + 0.5f) / targetWidth * srcWidth).toInt().coerceIn(0, srcWidth - 1)
                    val idx = sy * srcWidth + sx
                    val conf = if (idx < confidenceBuffer.limit()) {
                        confidenceBuffer.get(idx).coerceIn(0f, 1f)
                    } else 0f
                    out[ty * targetWidth + tx] = conf
                    if (conf >= 0.55f) {
                        fgCount++
                        confSum += conf
                        xSum += (tx + 0.5f) / targetWidth
                        ySum += (ty + 0.5f) / targetHeight
                    }
                }
            }

            val feathered = featherMaskGrid(out, targetWidth, targetHeight)
            val total = (targetWidth * targetHeight).coerceAtLeast(1)
            val coverage = fgCount.toFloat() / total.toFloat()
            val meanConf = if (fgCount > 0) confSum / fgCount else 0f
            val cx = if (fgCount > 0) xSum / fgCount else 0.5f
            val cy = if (fgCount > 0) ySum / fgCount else 0.5f

            return feathered to PortraitMaskMetrics(
                foregroundCoverage = coverage,
                centroidX = cx,
                centroidY = cy,
                meanSubjectConfidence = meanConf
            )
        }

        /**
         * Two-pass separable 3-tap box feather on normalized mask floats to prevent jagged cutouts or halos.
         */
        fun featherMaskGrid(src: FloatArray, width: Int, height: Int): FloatArray {
            if (width < 3 || height < 3) return src
            val tmp = FloatArray(src.size)
            val dst = FloatArray(src.size)

            for (y in 0 until height) {
                val rowOff = y * width
                for (x in 0 until width) {
                    val l = src[rowOff + (x - 1).coerceAtLeast(0)]
                    val c = src[rowOff + x]
                    val r = src[rowOff + (x + 1).coerceAtMost(width - 1)]
                    tmp[rowOff + x] = (l + c * 2f + r) * 0.25f
                }
            }
            for (y in 0 until height) {
                val yPrev = (y - 1).coerceAtLeast(0) * width
                val yCurr = y * width
                val yNext = (y + 1).coerceAtMost(height - 1) * width
                for (x in 0 until width) {
                    dst[yCurr + x] = (tmp[yPrev + x] + tmp[yCurr + x] * 2f + tmp[yNext + x]) * 0.25f
                }
            }
            return dst
        }

        fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
            val t = ((x - edge0) / (edge1 - edge0).coerceAtLeast(1e-4f)).coerceIn(0f, 1f)
            return t * t * (3f - 2f * t)
        }

        /**
         * Composites a subtle blurred backdrop onto the sharp subject bitmap using a feathered confidence mask.
         * Pixels inside the subject (confidence >= 0.80) remain sharp and detailed; background pixels
         * receive smooth optical blur without halos.
         */
        fun compositeSegmentedBokeh(
            sharpSource: Bitmap,
            maskGrid: FloatArray,
            maskW: Int,
            maskH: Int,
            subtleStrength: Float
        ): Bitmap {
            val w = sharpSource.width
            val h = sharpSource.height
            val strength = subtleStrength.coerceIn(0f, 1f)
            if (strength <= 0.05f || w < 16 || h < 16) return sharpSource

            val scale = if (max(w, h) >= 2400) 8 else 6
            val smallW = (w / scale).coerceAtLeast(32)
            val smallH = (h / scale).coerceAtLeast(32)
            val smallBg = Bitmap.createScaledBitmap(sharpSource, smallW, smallH, true)

            val blurRadius = (2f + strength * 2.8f).roundToInt().coerceIn(2, 5)
            fastOpticalBoxBlurInPlace(smallBg, blurRadius)
            val blurredFull = Bitmap.createScaledBitmap(smallBg, w, h, true)
            smallBg.recycle()

            val result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val sharpRow = IntArray(w)
            val blurRow = IntArray(w)
            val outRow = IntArray(w)

            for (y in 0 until h) {
                sharpSource.getPixels(sharpRow, 0, w, 0, y, w, 1)
                blurredFull.getPixels(blurRow, 0, w, 0, y, w, 1)

                val fy = (y.toFloat() / max(1, h - 1)) * (maskH - 1)
                val y0 = fy.toInt().coerceIn(0, maskH - 1)
                val y1 = (y0 + 1).coerceAtMost(maskH - 1)
                val wy = fy - y0

                for (x in 0 until w) {
                    val fx = (x.toFloat() / max(1, w - 1)) * (maskW - 1)
                    val x0 = fx.toInt().coerceIn(0, maskW - 1)
                    val x1 = (x0 + 1).coerceAtMost(maskW - 1)
                    val wx = fx - x0

                    val m00 = maskGrid[y0 * maskW + x0]
                    val m10 = maskGrid[y0 * maskW + x1]
                    val m01 = maskGrid[y1 * maskW + x0]
                    val m11 = maskGrid[y1 * maskW + x1]
                    val rawMask = (m00 * (1f - wx) + m10 * wx) * (1f - wy) +
                        (m01 * (1f - wx) + m11 * wx) * wy

                    val subjectWeight = smoothstep(0.34f, 0.80f, rawMask)
                    val blurAmount = (1f - subjectWeight) * (0.45f + strength * 0.45f)

                    if (blurAmount <= 0.01f) {
                        outRow[x] = sharpRow[x]
                    } else {
                        val sp = sharpRow[x]
                        val bp = blurRow[x]
                        val sr = (sp shr 16) and 0xFF
                        val sg = (sp shr 8) and 0xFF
                        val sb = sp and 0xFF
                        val br = (bp shr 16) and 0xFF
                        val bg = (bp shr 8) and 0xFF
                        val bb = bp and 0xFF

                        val r = (sr + (br - sr) * blurAmount).roundToInt().coerceIn(0, 255)
                        val g = (sg + (bg - sg) * blurAmount).roundToInt().coerceIn(0, 255)
                        val b = (sb + (bb - sb) * blurAmount).roundToInt().coerceIn(0, 255)
                        outRow[x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    }
                }
                result.setPixels(outRow, 0, w, 0, y, w, 1)
            }

            blurredFull.recycle()
            if (result !== sharpSource) {
                sharpSource.recycle()
            }
            return result
        }

        private fun fastOpticalBoxBlurInPlace(bmp: Bitmap, radius: Int) {
            val w = bmp.width
            val h = bmp.height
            val pix = IntArray(w * h)
            bmp.getPixels(pix, 0, w, 0, 0, w, h)
            val tmp = IntArray(w * h)
            val div = radius * 2 + 1
            for (pass in 0..1) {
                for (y in 0 until h) {
                    var rSum = 0; var gSum = 0; var bSum = 0
                    for (dx in -radius..radius) {
                        val p = pix[y * w + dx.coerceIn(0, w - 1)]
                        rSum += (p shr 16) and 0xFF
                        gSum += (p shr 8) and 0xFF
                        bSum += p and 0xFF
                    }
                    for (x in 0 until w) {
                        tmp[y * w + x] = (0xFF shl 24) or ((rSum / div) shl 16) or ((gSum / div) shl 8) or (bSum / div)
                        val prev = pix[y * w + (x - radius).coerceIn(0, w - 1)]
                        val next = pix[y * w + (x + radius + 1).coerceIn(0, w - 1)]
                        rSum += ((next shr 16) and 0xFF) - ((prev shr 16) and 0xFF)
                        gSum += ((next shr 8) and 0xFF) - ((prev shr 8) and 0xFF)
                        bSum += (next and 0xFF) - (prev and 0xFF)
                    }
                }
                for (x in 0 until w) {
                    var rSum = 0; var gSum = 0; var bSum = 0
                    for (dy in -radius..radius) {
                        val p = tmp[dy.coerceIn(0, h - 1) * w + x]
                        rSum += (p shr 16) and 0xFF
                        gSum += (p shr 8) and 0xFF
                        bSum += p and 0xFF
                    }
                    for (y in 0 until h) {
                        pix[y * w + x] = (0xFF shl 24) or ((rSum / div) shl 16) or ((gSum / div) shl 8) or (bSum / div)
                        val prev = tmp[(y - radius).coerceIn(0, h - 1) * w + x]
                        val next = tmp[(y + radius + 1).coerceIn(0, h - 1) * w + x]
                        rSum += ((next shr 16) and 0xFF) - ((prev shr 16) and 0xFF)
                        gSum += ((next shr 8) and 0xFF) - ((prev shr 8) and 0xFF)
                        bSum += (next and 0xFF) - (prev and 0xFF)
                    }
                }
            }
            bmp.setPixels(pix, 0, w, 0, 0, w, h)
        }
    }

    private val safetyGate = PortraitBlurSafetyGate()
    private val isProcessingFrame = AtomicBoolean(false)
    private val moduleCheckStarted = AtomicBoolean(false)
    @Volatile
    private var subjectModuleReady = false
    private var lastAnalyzedMs = 0L
    private var isFrontCamera = false

    private var subjectSegmenter: SubjectSegmenter? = null
    private var bundledLiveSegmenter: Segmenter? = null
    private var bundledCaptureSegmenter: Segmenter? = null

    private val subjectOptionalModuleApi = OptionalModuleApi {
        arrayOf(Feature("mlkit.segmentation.subject", 1L))
    }

    var onStateChanged: ((PortraitBlurLiveState) -> Unit)? = null

    fun setPortraitModeActive(active: Boolean, frontCamera: Boolean) {
        isFrontCamera = frontCamera
        val next = safetyGate.setPortraitMode(active)
        onStateChanged?.invoke(next)
        if (active) {
            ensureSubjectModuleCheckedAsync()
        }
    }

    fun onFocusLockChanged(locked: Boolean) {
        val next = safetyGate.onFocusLockChanged(locked)
        onStateChanged?.invoke(next)
    }

    fun currentState(): PortraitBlurLiveState = safetyGate.currentState()

    fun createLiveAnalyzer(): ImageAnalysis.Analyzer {
        return ImageAnalysis.Analyzer { imageProxy ->
            analyzeFrame(imageProxy)
        }
    }

    /**
     * Checks via Google Play Services ModuleInstall whether the unbundled Subject Segmentation module
     * is installed BEFORE ever instantiating SubjectSegmentation.getClient(...), preventing
     * MobileVisionBase from logging optional-module download wait errors.
     */
    private fun ensureSubjectModuleCheckedAsync() {
        if (!moduleCheckStarted.compareAndSet(false, true)) return
        try {
            val moduleInstall = ModuleInstall.getClient(context)
            moduleInstall.areModulesAvailable(subjectOptionalModuleApi)
                .addOnSuccessListener { response ->
                    if (response.areModulesAvailable()) {
                        subjectModuleReady = true
                    } else {
                        requestSubjectModuleInstall(moduleInstall)
                    }
                }
                .addOnFailureListener {
                    subjectModuleReady = false
                }
        } catch (_: Throwable) {
            subjectModuleReady = false
        }
    }

    private fun requestSubjectModuleInstall(moduleInstall: com.google.android.gms.common.moduleinstall.ModuleInstallClient) {
        try {
            val listener = object : InstallStatusListener {
                override fun onInstallStatusUpdated(update: ModuleInstallStatusUpdate) {
                    if (update.installState == ModuleInstallStatusUpdate.InstallState.STATE_COMPLETED) {
                        subjectModuleReady = true
                        try {
                            moduleInstall.unregisterListener(this)
                        } catch (_: Throwable) {
                        }
                    } else if (
                        update.installState == ModuleInstallStatusUpdate.InstallState.STATE_FAILED ||
                        update.installState == ModuleInstallStatusUpdate.InstallState.STATE_CANCELED
                    ) {
                        try {
                            moduleInstall.unregisterListener(this)
                        } catch (_: Throwable) {
                        }
                    }
                }
            }
            val req = ModuleInstallRequest.newBuilder()
                .addApi(subjectOptionalModuleApi)
                .setListener(listener)
                .build()
            moduleInstall.installModules(req)
                .addOnSuccessListener { res ->
                    if (res.areModulesAlreadyInstalled()) {
                        subjectModuleReady = true
                    }
                }
                .addOnFailureListener {
                    subjectModuleReady = false
                }
        } catch (_: Throwable) {
            subjectModuleReady = false
        }
    }

    @Synchronized
    private fun getOrCreateSubjectSegmenter(): SubjectSegmenter? {
        if (!subjectModuleReady) return null
        if (subjectSegmenter == null) {
            subjectSegmenter = try {
                val options = SubjectSegmenterOptions.Builder()
                    .enableForegroundConfidenceMask()
                    .build()
                SubjectSegmentation.getClient(options)
            } catch (t: Throwable) {
                Log.w(TAG, "SubjectSegmenter unavailable", t)
                null
            }
        }
        return subjectSegmenter
    }

    @Synchronized
    private fun getOrCreateBundledLiveSegmenter(): Segmenter? {
        if (bundledLiveSegmenter == null) {
            bundledLiveSegmenter = try {
                val options = SelfieSegmenterOptions.Builder()
                    .setDetectorMode(SelfieSegmenterOptions.STREAM_MODE)
                    .enableRawSizeMask()
                    .build()
                Segmentation.getClient(options)
            } catch (t: Throwable) {
                Log.w(TAG, "Bundled live segmenter unavailable", t)
                null
            }
        }
        return bundledLiveSegmenter
    }

    @Synchronized
    private fun getOrCreateBundledCaptureSegmenter(): Segmenter? {
        if (bundledCaptureSegmenter == null) {
            bundledCaptureSegmenter = try {
                val options = SelfieSegmenterOptions.Builder()
                    .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
                    .build()
                Segmentation.getClient(options)
            } catch (t: Throwable) {
                Log.w(TAG, "Bundled capture segmenter unavailable", t)
                null
            }
        }
        return bundledCaptureSegmenter
    }

    @OptIn(ExperimentalGetImage::class)
    private fun analyzeFrame(imageProxy: ImageProxy) {
        val gateState = safetyGate.currentState()
        if (!gateState.isPortraitMode) {
            imageProxy.close()
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (now - lastAnalyzedMs < MIN_ANALYZE_INTERVAL_MS || !isProcessingFrame.compareAndSet(false, true)) {
            imageProxy.close()
            return
        }
        val mediaImage = imageProxy.image
        if (mediaImage == null) {
            isProcessingFrame.set(false)
            imageProxy.close()
            return
        }

        ensureSubjectModuleCheckedAsync()
        val subjectSeg = getOrCreateSubjectSegmenter()
        val fallbackSeg = if (subjectSeg == null) getOrCreateBundledLiveSegmenter() else null
        if (subjectSeg == null && fallbackSeg == null) {
            isProcessingFrame.set(false)
            imageProxy.close()
            return
        }

        lastAnalyzedMs = now
        val rotationDeg = imageProxy.imageInfo.rotationDegrees
        val uprightW = if (rotationDeg == 90 || rotationDeg == 270) imageProxy.height else imageProxy.width
        val uprightH = if (rotationDeg == 90 || rotationDeg == 270) imageProxy.width else imageProxy.height

        try {
            val inputImage = InputImage.fromMediaImage(mediaImage, rotationDeg)
            val mirror = isFrontCamera

            if (subjectSeg != null) {
                subjectSeg.process(inputImage)
                    .addOnSuccessListener { result ->
                        publishLiveMaskBuffer(
                            confidenceBuffer = result.foregroundConfidenceMask,
                            srcWidth = uprightW,
                            srcHeight = uprightH,
                            targetMaxWidth = uprightW,
                            targetMaxHeight = uprightH,
                            mirror = mirror
                        )
                    }
                    .addOnFailureListener {
                        publishLiveMaskBuffer(null, 0, 0, 0, 0, mirror)
                    }
                    .addOnCompleteListener {
                        isProcessingFrame.set(false)
                        imageProxy.close()
                    }
            } else if (fallbackSeg != null) {
                fallbackSeg.process(inputImage)
                    .addOnSuccessListener { segMask ->
                        val fBuf = segMask.buffer.duplicate().apply { rewind() }.asFloatBuffer()
                        publishLiveMaskBuffer(
                            confidenceBuffer = fBuf,
                            srcWidth = segMask.width,
                            srcHeight = segMask.height,
                            targetMaxWidth = uprightW,
                            targetMaxHeight = uprightH,
                            mirror = mirror
                        )
                    }
                    .addOnFailureListener {
                        publishLiveMaskBuffer(null, 0, 0, 0, 0, mirror)
                    }
                    .addOnCompleteListener {
                        isProcessingFrame.set(false)
                        imageProxy.close()
                    }
            }
        } catch (_: Throwable) {
            isProcessingFrame.set(false)
            imageProxy.close()
        }
    }

    private fun publishLiveMaskBuffer(
        confidenceBuffer: FloatBuffer?,
        srcWidth: Int,
        srcHeight: Int,
        targetMaxWidth: Int,
        targetMaxHeight: Int,
        mirror: Boolean
    ) {
        if (confidenceBuffer == null || srcWidth <= 0 || srcHeight <= 0 || targetMaxWidth <= 0 || targetMaxHeight <= 0) {
            val next = safetyGate.onSegmentationFrame(null, null, hasMaskData = false)
            onStateChanged?.invoke(next)
            return
        }
        val scale = LIVE_MASK_MAX_DIM.toFloat() / max(targetMaxWidth, targetMaxHeight).toFloat()
        val maskW = (targetMaxWidth * scale).roundToInt().coerceIn(32, LIVE_MASK_MAX_DIM)
        val maskH = (targetMaxHeight * scale).roundToInt().coerceIn(32, LIVE_MASK_MAX_DIM)

        val (grid, metrics) = buildMaskGridAndMetrics(
            confidenceBuffer = confidenceBuffer,
            srcWidth = srcWidth,
            srcHeight = srcHeight,
            targetWidth = maskW,
            targetHeight = maskH,
            mirrorHorizontal = mirror
        )

        if (!metrics.hasValidSubject) {
            val next = safetyGate.onSegmentationFrame(metrics, null, hasMaskData = false)
            onStateChanged?.invoke(next)
            return
        }

        val bmp = packConfidenceGridToBitmap(grid, maskW, maskH)
        val next = safetyGate.onSegmentationFrame(metrics, bmp, hasMaskData = true)
        onStateChanged?.invoke(next)
    }

    private fun packConfidenceGridToBitmap(grid: FloatArray, width: Int, height: Int): Bitmap {
        val pixels = IntArray(width * height)
        for (i in grid.indices) {
            val a = (grid[i].coerceIn(0f, 1f) * 255f + 0.5f).toInt().coerceIn(0, 255)
            pixels[i] = (a shl 24) or (a shl 16) or (a shl 8) or a
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    /**
     * Applies subtle optical background blur to a saved Portrait photo ONLY if focus was locked
     * and ML Kit successfully segments a foreground subject. Returns sharpSource untouched otherwise.
     */
    fun processCapturedPortraitPhoto(
        sharpSource: Bitmap,
        focusLockedAtCapture: Boolean,
        blurStrength: Float
    ): Bitmap {
        if (!focusLockedAtCapture || blurStrength <= 0.05f) {
            return sharpSource
        }

        val subjectSeg = getOrCreateSubjectSegmenter()
        val fallbackSeg = if (subjectSeg == null) getOrCreateBundledCaptureSegmenter() else null
        if (subjectSeg == null && fallbackSeg == null) {
            return sharpSource
        }

        val w = sharpSource.width
        val h = sharpSource.height
        val scale = (CAPTURE_SEGMENT_MAX_DIM.toFloat() / max(w, h).toFloat()).coerceAtMost(1f)
        val segW = (w * scale).roundToInt().coerceAtLeast(64)
        val segH = (h * scale).roundToInt().coerceAtLeast(64)

        val analysisBmp = if (segW < w || segH < h) {
            Bitmap.createScaledBitmap(sharpSource, segW, segH, true)
        } else sharpSource

        return try {
            val input = InputImage.fromBitmap(analysisBmp, 0)
            val maskResult: Triple<FloatBuffer, Int, Int>? = if (subjectSeg != null) {
                val res = Tasks.await(subjectSeg.process(input), 2500L, TimeUnit.MILLISECONDS)
                res.foregroundConfidenceMask?.let { Triple(it, analysisBmp.width, analysisBmp.height) }
            } else if (fallbackSeg != null) {
                val mask = Tasks.await(fallbackSeg.process(input), 2500L, TimeUnit.MILLISECONDS)
                val buf = mask.buffer.duplicate().apply { rewind() }.asFloatBuffer()
                Triple(buf, mask.width, mask.height)
            } else null

            if (maskResult == null) return sharpSource
            val (maskBuf, srcMaskW, srcMaskH) = maskResult

            val (grid, metrics) = buildMaskGridAndMetrics(
                confidenceBuffer = maskBuf,
                srcWidth = srcMaskW,
                srcHeight = srcMaskH,
                targetWidth = analysisBmp.width,
                targetHeight = analysisBmp.height,
                mirrorHorizontal = false
            )
            if (!metrics.hasValidSubject) {
                return sharpSource
            }
            val subtleIntensity = blurStrength.coerceIn(0.10f, 0.70f) * 0.65f
            compositeSegmentedBokeh(
                sharpSource = sharpSource,
                maskGrid = grid,
                maskW = analysisBmp.width,
                maskH = analysisBmp.height,
                subtleStrength = subtleIntensity
            )
        } catch (t: Throwable) {
            Log.w(TAG, "Portrait segmentation unavailable at capture; preserving original photo", t)
            sharpSource
        } finally {
            if (analysisBmp !== sharpSource && !analysisBmp.isRecycled) {
                analysisBmp.recycle()
            }
        }
    }

    /**
     * Releases native ML Kit segmenter instances when backgrounded while allowing safe lazy
     * re-creation when the user returns to Portrait Mode.
     */
    @Synchronized
    fun releaseClientResources() {
        safetyGate.resetDetection()
        runCatching { subjectSegmenter?.close() }
        subjectSegmenter = null
        runCatching { bundledLiveSegmenter?.close() }
        bundledLiveSegmenter = null
        runCatching { bundledCaptureSegmenter?.close() }
        bundledCaptureSegmenter = null
    }

    fun close() {
        releaseClientResources()
        onStateChanged = null
    }
}
