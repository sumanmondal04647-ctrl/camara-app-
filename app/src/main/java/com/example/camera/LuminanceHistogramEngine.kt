package com.example.camera

import android.os.SystemClock
import androidx.camera.core.ImageAnalysis
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min

/**
 * Immutable snapshot of normalized luminance histogram bins for safe Compose rendering.
 */
data class LuminanceHistogramData(
    val bins: FloatArray = FloatArray(LuminanceHistogramEngine.BIN_COUNT),
    val version: Long = 0L
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LuminanceHistogramData) return false
        return version == other.version && bins.contentEquals(other.bins)
    }

    override fun hashCode(): Int {
        var result = bins.contentHashCode()
        result = 31 * result + version.hashCode()
        return result
    }
}

/**
 * Zero-lag luminance histogram engine tuned for Photo Pro Mode (~10-12 FPS):
 * - Samples heavily strided Y-plane (CameraX) or tiny offscreen RGBA buffer (Camera2/RAW GL)
 * - Reuses pre-allocated IntArray / FloatArray buffers (no Bitmap allocations, minimal GC churn)
 * - Applies 3-tap bin smoothing and smooth frame-to-frame interpolation
 */
class LuminanceHistogramEngine(
    private val binCount: Int = BIN_COUNT,
    private val minIntervalMs: Long = TARGET_INTERVAL_MS
) {

    companion object {
        const val BIN_COUNT = 64
        const val TARGET_INTERVAL_MS = 85L // ~11.8 FPS
        const val DEFAULT_INTERPOLATION_ALPHA = 0.34f
        private const val TARGET_SAMPLE_GRID_X = 48
        private const val TARGET_SAMPLE_GRID_Y = 36

        /**
         * Heavily strided sampling directly on the camera Y (luma) plane.
         * Never allocates Bitmaps or intermediate byte arrays.
         */
        fun computeHistogramFromYPlane(
            yBuffer: ByteBuffer,
            width: Int,
            height: Int,
            rowStride: Int,
            pixelStride: Int,
            outBins: IntArray
        ) {
            outBins.fill(0)
            if (width <= 0 || height <= 0 || rowStride <= 0 || pixelStride <= 0 || outBins.isEmpty()) {
                return
            }
            val limit = yBuffer.limit()
            if (limit <= 0) return

            val stepX = max(1, width / TARGET_SAMPLE_GRID_X)
            val stepY = max(1, height / TARGET_SAMPLE_GRID_Y)
            val binCount = outBins.size
            val lastBin = binCount - 1

            var y = 0
            while (y < height) {
                val rowOffset = y * rowStride
                if (rowOffset >= limit) break
                var x = 0
                while (x < width) {
                    val idx = rowOffset + x * pixelStride
                    if (idx >= limit) break
                    val luma = yBuffer.get(idx).toInt() and 0xFF
                    val bin = min(lastBin, (luma * binCount) shr 8)
                    outBins[bin]++
                    x += stepX
                }
                y += stepY
            }
        }

        /**
         * Samples a compact RGBA buffer (from a tiny offscreen GL FBO when Camera2/RAW is active).
         */
        fun computeHistogramFromRgba(
            rgbaBuffer: ByteBuffer,
            width: Int,
            height: Int,
            outBins: IntArray,
            sampleStep: Int = 1
        ) {
            outBins.fill(0)
            if (width <= 0 || height <= 0 || outBins.isEmpty()) return
            val step = max(1, sampleStep)
            val limit = rgbaBuffer.limit()
            val rowBytes = width * 4
            val binCount = outBins.size
            val lastBin = binCount - 1

            var y = 0
            while (y < height) {
                val rowOffset = y * rowBytes
                if (rowOffset >= limit) break
                var x = 0
                while (x < width) {
                    val idx = rowOffset + x * 4
                    if (idx + 2 >= limit) break
                    val r = rgbaBuffer.get(idx).toInt() and 0xFF
                    val g = rgbaBuffer.get(idx + 1).toInt() and 0xFF
                    val b = rgbaBuffer.get(idx + 2).toInt() and 0xFF
                    // Fast integer BT.709 luminance approximation
                    val luma = ((54 * r + 183 * g + 19 * b) shr 8).coerceIn(0, 255)
                    val bin = min(lastBin, (luma * binCount) shr 8)
                    outBins[bin]++
                    x += step
                }
                y += step
            }
        }

        /**
         * Normalizes raw bin counts to [0, 1] and applies clean 3-tap smoothing [0.25, 0.50, 0.25].
         */
        fun normalizeAndSmooth3Tap(
            rawCounts: IntArray,
            outNormalized: FloatArray,
            outSmoothed: FloatArray
        ) {
            val size = rawCounts.size
            if (size == 0 || outNormalized.size < size || outSmoothed.size < size) return

            var maxCount = 0
            for (i in 0 until size) {
                val c = rawCounts[i]
                if (c > maxCount) maxCount = c
            }
            if (maxCount <= 0) {
                for (i in 0 until size) {
                    outNormalized[i] = 0f
                    outSmoothed[i] = 0f
                }
                return
            }

            val invMax = 1f / maxCount.toFloat()
            for (i in 0 until size) {
                outNormalized[i] = rawCounts[i] * invMax
            }

            var smoothMax = 0f
            for (i in 0 until size) {
                val left = if (i > 0) outNormalized[i - 1] else outNormalized[0]
                val center = outNormalized[i]
                val right = if (i < size - 1) outNormalized[i + 1] else outNormalized[size - 1]
                val v = 0.25f * left + 0.50f * center + 0.25f * right
                outSmoothed[i] = v
                if (v > smoothMax) smoothMax = v
            }

            if (smoothMax > 0.001f) {
                val invSmoothMax = 1f / smoothMax
                for (i in 0 until size) {
                    outSmoothed[i] = (outSmoothed[i] * invSmoothMax).coerceIn(0f, 1f)
                }
            }
        }

        /**
         * Smooth frame-to-frame exponential interpolation to eliminate visual jitter.
         */
        fun interpolateFrame(
            prev: FloatArray,
            target: FloatArray,
            alpha: Float = DEFAULT_INTERPOLATION_ALPHA,
            out: FloatArray
        ) {
            val a = alpha.coerceIn(0f, 1f)
            val count = minOf(prev.size, target.size, out.size)
            for (i in 0 until count) {
                val p = prev[i]
                val t = target[i]
                out[i] = (p + (t - p) * a).coerceIn(0f, 1f)
            }
        }
    }

    private val lock = Any()
    private val rawCounts = IntArray(binCount)
    private val normalized = FloatArray(binCount)
    private val smoothed = FloatArray(binCount)
    private val interpolated = FloatArray(binCount)
    private var hasPreviousFrame = false
    private var emissionVersion = 0L

    @Volatile
    private var enabled = false
    @Volatile
    private var lastSampleElapsedMs = 0L

    fun setEnabled(active: Boolean) {
        enabled = active
        if (!active) {
            reset()
        }
    }

    fun isEnabled(): Boolean = enabled

    fun reset() {
        synchronized(lock) {
            rawCounts.fill(0)
            normalized.fill(0f)
            smoothed.fill(0f)
            interpolated.fill(0f)
            hasPreviousFrame = false
            lastSampleElapsedMs = 0L
        }
    }

    /**
     * Processes a camera Y-plane buffer if enabled and outside the throttle window.
     */
    fun processYPlane(
        yBuffer: ByteBuffer,
        width: Int,
        height: Int,
        rowStride: Int,
        pixelStride: Int,
        nowMs: Long = SystemClock.elapsedRealtime()
    ): LuminanceHistogramData? {
        if (!enabled) return null
        if (nowMs - lastSampleElapsedMs < minIntervalMs) return null
        lastSampleElapsedMs = nowMs

        return synchronized(lock) {
            if (!enabled) return null
            computeHistogramFromYPlane(yBuffer, width, height, rowStride, pixelStride, rawCounts)
            buildNextSnapshotLocked()
        }
    }

    /**
     * Processes a compact RGBA buffer from the GL offscreen histogram FBO.
     */
    fun processRgbaBuffer(
        rgbaBuffer: ByteBuffer,
        width: Int,
        height: Int,
        nowMs: Long = SystemClock.elapsedRealtime()
    ): LuminanceHistogramData? {
        if (!enabled) return null
        if (nowMs - lastSampleElapsedMs < minIntervalMs) return null
        lastSampleElapsedMs = nowMs

        return synchronized(lock) {
            if (!enabled) return null
            computeHistogramFromRgba(rgbaBuffer, width, height, rawCounts, sampleStep = 1)
            buildNextSnapshotLocked()
        }
    }

    private fun buildNextSnapshotLocked(): LuminanceHistogramData {
        normalizeAndSmooth3Tap(rawCounts, normalized, smoothed)
        if (!hasPreviousFrame) {
            smoothed.copyInto(interpolated)
            hasPreviousFrame = true
        } else {
            interpolateFrame(interpolated, smoothed, DEFAULT_INTERPOLATION_ALPHA, interpolated)
        }
        emissionVersion++
        return LuminanceHistogramData(
            bins = interpolated.copyOf(),
            version = emissionVersion
        )
    }

    /**
     * Creates a lightweight CameraX ImageAnalysis analyzer reusing pre-allocated buffers.
     */
    fun createImageAnalysisAnalyzer(
        onHistogramUpdated: (LuminanceHistogramData) -> Unit
    ): ImageAnalysis.Analyzer = ImageAnalysis.Analyzer { image ->
        try {
            if (!enabled) return@Analyzer
            val plane = image.planes.firstOrNull() ?: return@Analyzer
            val snapshot = processYPlane(
                yBuffer = plane.buffer,
                width = image.width,
                height = image.height,
                rowStride = plane.rowStride,
                pixelStride = plane.pixelStride
            )
            if (snapshot != null) {
                onHistogramUpdated(snapshot)
            }
        } catch (_: Exception) {
            // Safely drop malformed vendor frames without disrupting live preview
        } finally {
            image.close()
        }
    }
}
