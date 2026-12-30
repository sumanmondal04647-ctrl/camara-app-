package com.example.bokeh

import android.content.Context
import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.Color
import com.example.config.CameraLabConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.gpu.GpuDelegate
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class DepthSource {
    TFLITE_GPU,
    TFLITE_CPU,
    GEOMETRIC_FALLBACK
}

data class DepthMapResult(
    val width: Int,
    val height: Int,
    val depthMap: FloatArray,
    val focalDepth: Float,
    val source: DepthSource
)

/**
 * Estimates a normalized relative depth map (1f = near, 0f = far background) using
 * an optional TFLite depth model from assets (GPU delegate first, CPU fallback) or
 * a fast geometric fallback fusing subject mask, focus distance, vertical perspective,
 * and local sharpness.
 */
class DepthMapEngine(private val context: Context? = null) {

    @Volatile
    private var interpreter: Interpreter? = null

    @Volatile
    private var gpuDelegate: GpuDelegate? = null

    @Volatile
    private var activeTfliteSource: DepthSource? = null

    @Volatile
    private var modelLookupAttempted: Boolean = false

    @Volatile
    private var closed: Boolean = false

    suspend fun estimateDepth(
        bitmap: Bitmap,
        subjectMask: SubjectMaskResult? = null,
        focusPointNorm: Pair<Float, Float>? = null
    ): DepthMapResult = withContext(Dispatchers.Default) {
        if (bitmap.isRecycled || bitmap.width < MIN_BITMAP_EDGE || bitmap.height < MIN_BITMAP_EDGE) {
            return@withContext safeFallbackResult()
        }

        val (analysis, ownsBitmap) = prepareAnalysisBitmap(bitmap)
            ?: return@withContext safeFallbackResult()

        try {
            val w = analysis.width
            val h = analysis.height
            val fx = normalizeFocusCoord(focusPointNorm?.first)
            val fy = normalizeFocusCoord(focusPointNorm?.second)
            val alignedMask = subjectMask?.let { alignMaskBilinear(it, w, h) }

            val tflitePair = if (!closed) {
                runCatching { tryRunTfliteDepth(analysis, w, h) }.getOrNull()
            } else {
                null
            }

            val depthMap: FloatArray
            val source: DepthSource
            if (tflitePair != null) {
                depthMap = tflitePair.first
                source = tflitePair.second
            } else {
                depthMap = computeGeometricFallback(analysis, w, h, alignedMask, fx, fy)
                source = DepthSource.GEOMETRIC_FALLBACK
            }

            val focalDepth = if (alignedMask != null) {
                DepthBokehMath.estimateFocalDepthFromMask(alignedMask, depthMap)
            } else {
                sampleAtNorm(depthMap, w, h, fx, fy)
            }

            DepthMapResult(
                width = w,
                height = h,
                depthMap = depthMap,
                focalDepth = focalDepth.coerceIn(0f, 1f),
                source = source
            )
        } catch (_: Throwable) {
            safeFallbackResult()
        } finally {
            if (ownsBitmap && !analysis.isRecycled) {
                analysis.recycle()
            }
        }
    }

    fun close() {
        closed = true
        synchronized(this) {
            runCatching { interpreter?.close() }
            interpreter = null
            runCatching { gpuDelegate?.close() }
            gpuDelegate = null
            activeTfliteSource = null
        }
    }

    private fun tryRunTfliteDepth(
        analysis: Bitmap,
        targetW: Int,
        targetH: Int
    ): Pair<FloatArray, DepthSource>? {
        val interp = getOrInitInterpreter() ?: return null
        val source = activeTfliteSource ?: return null

        val inputTensor = interp.getInputTensor(0)
        val inShape = inputTensor.shape()
        if (inShape.size != 4) return null
        val inH = inShape[1]
        val inW = inShape[2]
        val inC = inShape[3]
        if (inH <= 0 || inW <= 0 || inC < 3) return null

        val resized = if (analysis.width == inW && analysis.height == inH) {
            analysis
        } else {
            Bitmap.createScaledBitmap(analysis, inW, inH, true)
        }
        val ownsResized = resized !== analysis
        try {
            val pixels = IntArray(inW * inH)
            resized.getPixels(pixels, 0, inW, 0, 0, inW, inH)
            val inputBuffer = fillInputBuffer(pixels, inW, inH, inC, inputTensor.dataType())

            val outputTensor = interp.getOutputTensor(0)
            val outShape = outputTensor.shape()
            val (outW, outH) = resolveOutputDimensions(outShape) ?: return null
            val outElements = outShape.fold(1) { acc, dim -> acc * max(1, dim) }
            val outBytesPerEl = if (outputTensor.dataType() == DataType.UINT8) 1 else 4
            val outputBuffer = ByteBuffer.allocateDirect(outElements * outBytesPerEl)
                .order(ByteOrder.nativeOrder())

            synchronized(this) {
                if (closed) return null
                interp.run(inputBuffer, outputBuffer)
            }

            outputBuffer.rewind()
            val rawDepth = FloatArray(outW * outH)
            if (outputTensor.dataType() == DataType.UINT8) {
                for (i in rawDepth.indices) {
                    rawDepth[i] = (outputBuffer.get().toInt() and 0xFF) / 255f
                }
            } else {
                val floatBuf = outputBuffer.asFloatBuffer()
                if (floatBuf.remaining() < rawDepth.size) return null
                for (i in rawDepth.indices) {
                    val v = floatBuf.get()
                    rawDepth[i] = if (v.isFinite()) v else 0f
                }
            }

            normalizeMinMaxInPlace(rawDepth)
            val alignedDepth = if (outW == targetW && outH == targetH) {
                rawDepth
            } else {
                resampleBilinear(rawDepth, outW, outH, targetW, targetH)
            }
            return alignedDepth to source
        } finally {
            if (ownsResized && !resized.isRecycled) {
                resized.recycle()
            }
        }
    }

    private fun getOrInitInterpreter(): Interpreter? {
        if (closed) return null
        interpreter?.let { return it }
        if (modelLookupAttempted) return null

        val appCtx = context?.applicationContext ?: return null
        synchronized(this) {
            if (closed) return null
            interpreter?.let { return it }
            if (modelLookupAttempted) return null
            modelLookupAttempted = true

            val assetPath = findDepthModelAsset(appCtx.assets) ?: return null
            val modelBuffer = loadModelBuffer(appCtx.assets, assetPath) ?: return null

            if (CameraLabConfig.Models.ENABLE_GPU_DELEGATE) {
                val gpuInterp = runCatching {
                    val delegate = GpuDelegate()
                    val opts = Interpreter.Options().addDelegate(delegate)
                    val instance = Interpreter(modelBuffer, opts)
                    gpuDelegate = delegate
                    activeTfliteSource = DepthSource.TFLITE_GPU
                    instance
                }.onFailure {
                    runCatching { gpuDelegate?.close() }
                    gpuDelegate = null
                    activeTfliteSource = null
                }.getOrNull()
                if (gpuInterp != null) {
                    interpreter = gpuInterp
                    return gpuInterp
                }
            }

            if (CameraLabConfig.Models.ENABLE_CPU_FALLBACK) {
                modelBuffer.rewind()
                val cpuInterp = runCatching {
                    val opts = Interpreter.Options()
                        .setNumThreads(CameraLabConfig.Models.CPU_NUM_THREADS)
                    val instance = Interpreter(modelBuffer, opts)
                    activeTfliteSource = DepthSource.TFLITE_CPU
                    instance
                }.getOrNull()
                if (cpuInterp != null) {
                    interpreter = cpuInterp
                    return cpuInterp
                }
            }
            return null
        }
    }

    private fun findDepthModelAsset(assets: AssetManager): String? {
        val preferred = CameraLabConfig.Models.DEPTH_MODEL_FILE
        val preferredDir = preferred.substringBeforeLast('/', "")
        val preferredName = preferred.substringAfterLast('/')
        if (preferredDir.isNotEmpty()) {
            val dirEntries = runCatching { assets.list(preferredDir) }.getOrNull().orEmpty()
            if (dirEntries.contains(preferredName)) return preferred
            dirEntries.firstOrNull { isDepthModelFileName(it) }?.let { return "$preferredDir/$it" }
        }
        val rootEntries = runCatching { assets.list("") }.getOrNull().orEmpty()
        rootEntries.firstOrNull { isDepthModelFileName(it) }?.let { return it }
        return null
    }

    private fun isDepthModelFileName(name: String): Boolean {
        val lower = name.lowercase(Locale.US)
        return lower.endsWith(".tflite") && (lower.contains("depth") || lower.contains("midas"))
    }

    private fun loadModelBuffer(assets: AssetManager, assetPath: String): ByteBuffer? {
        runCatching {
            assets.openFd(assetPath).use { fd ->
                FileInputStream(fd.fileDescriptor).channel.use { channel ->
                    return channel.map(
                        FileChannel.MapMode.READ_ONLY,
                        fd.startOffset,
                        fd.declaredLength
                    )
                }
            }
        }
        return runCatching {
            val bytes = assets.open(assetPath).use { it.readBytes() }
            ByteBuffer.allocateDirect(bytes.size)
                .order(ByteOrder.nativeOrder())
                .apply {
                    put(bytes)
                    rewind()
                }
        }.getOrNull()
    }

    private fun fillInputBuffer(
        pixels: IntArray,
        width: Int,
        height: Int,
        channels: Int,
        dataType: DataType
    ): ByteBuffer {
        val total = width * height * channels
        val bytesPerEl = if (dataType == DataType.UINT8) 1 else 4
        val buf = ByteBuffer.allocateDirect(total * bytesPerEl).order(ByteOrder.nativeOrder())
        if (dataType == DataType.UINT8) {
            for (c in pixels) {
                buf.put(Color.red(c).toByte())
                buf.put(Color.green(c).toByte())
                buf.put(Color.blue(c).toByte())
                for (extra in 3 until channels) buf.put(0.toByte())
            }
        } else {
            for (c in pixels) {
                buf.putFloat(Color.red(c) / 255f)
                buf.putFloat(Color.green(c) / 255f)
                buf.putFloat(Color.blue(c) / 255f)
                for (extra in 3 until channels) buf.putFloat(0f)
            }
        }
        buf.rewind()
        return buf
    }

    private fun resolveOutputDimensions(shape: IntArray): Pair<Int, Int>? {
        return when (shape.size) {
            4 -> {
                if (shape[1] == 1 && shape[2] > 1 && shape[3] > 1) {
                    shape[3] to shape[2]
                } else if (shape[1] > 1 && shape[2] > 1) {
                    shape[2] to shape[1]
                } else {
                    null
                }
            }
            3 -> if (shape[1] > 1 && shape[2] > 1) shape[2] to shape[1] else null
            2 -> if (shape[0] > 1 && shape[1] > 1) shape[1] to shape[0] else null
            else -> null
        }
    }

    private fun computeGeometricFallback(
        analysis: Bitmap,
        width: Int,
        height: Int,
        alignedMask: FloatArray?,
        fx: Float,
        fy: Float
    ): FloatArray {
        val count = width * height
        val pixels = IntArray(count)
        analysis.getPixels(pixels, 0, width, 0, 0, width, height)

        val luma = FloatArray(count)
        for (i in 0 until count) {
            val c = pixels[i]
            luma[i] = (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f
        }

        val sharpness = computeLocalSharpness(luma, width, height)
        val raw = FloatArray(count)
        val invW = 1f / max(1, width - 1).toFloat()
        val invH = 1f / max(1, height - 1).toFloat()
        val invTwoSigmaSq = 1f / (2f * FOCUS_SIGMA * FOCUS_SIGMA)

        for (y in 0 until height) {
            val ny = y * invH
            val verticalPrior = ny // lower in frame = nearer (1f), upper = farther (0f)
            val dy = ny - fy
            val dySq = dy * dy
            val rowOffset = y * width
            for (x in 0 until width) {
                val idx = rowOffset + x
                val dx = (x * invW) - fx
                val focusPrior = exp(-(dx * dx + dySq) * invTwoSigmaSq)
                val sharp = sharpness[idx]

                raw[idx] = if (alignedMask != null) {
                    val m = alignedMask[idx].coerceIn(0f, 1f)
                    MASK_PRIOR_WEIGHT * m +
                        FOCUS_WITH_MASK_WEIGHT * focusPrior +
                        VERTICAL_WITH_MASK_WEIGHT * verticalPrior +
                        SHARP_WITH_MASK_WEIGHT * sharp
                } else {
                    FOCUS_ONLY_WEIGHT * focusPrior +
                        VERTICAL_ONLY_WEIGHT * verticalPrior +
                        SHARP_ONLY_WEIGHT * sharp
                }
            }
        }

        val smoothed = smoothBox3x3(raw, width, height)
        normalizeMinMaxInPlace(smoothed)
        return smoothed
    }

    private fun computeLocalSharpness(luma: FloatArray, width: Int, height: Int): FloatArray {
        val out = FloatArray(luma.size)
        var maxGrad = 0f
        for (y in 0 until height) {
            val yUp = max(0, y - 1) * width
            val yDown = min(height - 1, y + 1) * width
            val row = y * width
            for (x in 0 until width) {
                val xLeft = max(0, x - 1)
                val xRight = min(width - 1, x + 1)
                val gx = abs(luma[row + xRight] - luma[row + xLeft])
                val gy = abs(luma[yDown + x] - luma[yUp + x])
                val g = gx + gy
                out[row + x] = g
                if (g > maxGrad) maxGrad = g
            }
        }
        if (maxGrad > 1e-5f) {
            val inv = 1f / maxGrad
            for (i in out.indices) {
                out[i] = (out[i] * inv).coerceIn(0f, 1f)
            }
        }
        return out
    }

    private fun smoothBox3x3(src: FloatArray, width: Int, height: Int): FloatArray {
        val out = FloatArray(src.size)
        for (y in 0 until height) {
            val y0 = max(0, y - 1)
            val y1 = min(height - 1, y + 1)
            val row = y * width
            for (x in 0 until width) {
                val x0 = max(0, x - 1)
                val x1 = min(width - 1, x + 1)
                var sum = 0f
                var count = 0
                for (ny in y0..y1) {
                    val nRow = ny * width
                    for (nx in x0..x1) {
                        sum += src[nRow + nx]
                        count++
                    }
                }
                out[row + x] = if (count > 0) sum / count else src[row + x]
            }
        }
        return out
    }

    private fun normalizeMinMaxInPlace(data: FloatArray) {
        if (data.isEmpty()) return
        var minVal = Float.POSITIVE_INFINITY
        var maxVal = Float.NEGATIVE_INFINITY
        for (v in data) {
            if (v.isFinite()) {
                if (v < minVal) minVal = v
                if (v > maxVal) maxVal = v
            }
        }
        if (!minVal.isFinite() || !maxVal.isFinite()) {
            data.fill(DEFAULT_FOCAL_DEPTH)
            return
        }
        val range = maxVal - minVal
        if (range < 1e-5f) {
            data.fill(DEFAULT_FOCAL_DEPTH)
            return
        }
        val inv = 1f / range
        for (i in data.indices) {
            val v = data[i]
            data[i] = if (v.isFinite()) ((v - minVal) * inv).coerceIn(0f, 1f) else 0f
        }
    }

    private fun alignMaskBilinear(
        mask: SubjectMaskResult,
        dstW: Int,
        dstH: Int
    ): FloatArray? {
        if (mask.width <= 0 || mask.height <= 0 || mask.alphaMask.size < mask.width * mask.height) {
            return null
        }
        return if (mask.width == dstW && mask.height == dstH) {
            mask.alphaMask
        } else {
            resampleBilinear(mask.alphaMask, mask.width, mask.height, dstW, dstH)
        }
    }

    private fun resampleBilinear(
        src: FloatArray,
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int
    ): FloatArray {
        val out = FloatArray(dstW * dstH)
        val xRatio = if (dstW > 1) (srcW - 1).toFloat() / (dstW - 1).toFloat() else 0f
        val yRatio = if (dstH > 1) (srcH - 1).toFloat() / (dstH - 1).toFloat() else 0f
        for (y in 0 until dstH) {
            val sy = (y * yRatio).coerceIn(0f, (srcH - 1).toFloat())
            val y0 = sy.toInt()
            val y1 = min(srcH - 1, y0 + 1)
            val fy = sy - y0
            val row0 = y0 * srcW
            val row1 = y1 * srcW
            val dstRow = y * dstW
            for (x in 0 until dstW) {
                val sx = (x * xRatio).coerceIn(0f, (srcW - 1).toFloat())
                val x0 = sx.toInt()
                val x1 = min(srcW - 1, x0 + 1)
                val fx = sx - x0

                val v00 = src[row0 + x0]
                val v10 = src[row0 + x1]
                val v01 = src[row1 + x0]
                val v11 = src[row1 + x1]

                val top = v00 + (v10 - v00) * fx
                val bot = v01 + (v11 - v01) * fx
                out[dstRow + x] = (top + (bot - top) * fy).coerceIn(0f, 1f)
            }
        }
        return out
    }

    private fun sampleAtNorm(data: FloatArray, width: Int, height: Int, nx: Float, ny: Float): Float {
        if (data.isEmpty() || width <= 0 || height <= 0) return DEFAULT_FOCAL_DEPTH
        val x = (nx * (width - 1)).roundToInt().coerceIn(0, width - 1)
        val y = (ny * (height - 1)).roundToInt().coerceIn(0, height - 1)
        val v = data[y * width + x]
        return if (v.isFinite()) v.coerceIn(0f, 1f) else DEFAULT_FOCAL_DEPTH
    }

    private fun normalizeFocusCoord(value: Float?): Float {
        if (value == null || !value.isFinite()) return 0.5f
        return value.coerceIn(0.05f, 0.95f)
    }

    private fun prepareAnalysisBitmap(source: Bitmap): Pair<Bitmap, Boolean>? {
        return runCatching {
            val srcW = source.width
            val srcH = source.height
            val longEdge = max(srcW, srcH)
            val scale = if (longEdge > MAX_ANALYSIS_EDGE) {
                MAX_ANALYSIS_EDGE.toFloat() / longEdge.toFloat()
            } else {
                1f
            }
            val targetW = max(MIN_BITMAP_EDGE, (srcW * scale).roundToInt())
            val targetH = max(MIN_BITMAP_EDGE, (srcH * scale).roundToInt())
            val needsResize = targetW != srcW || targetH != srcH
            val isSoftware = source.config != null && source.config != Bitmap.Config.HARDWARE

            when {
                needsResize && isSoftware -> {
                    val scaled = Bitmap.createScaledBitmap(source, targetW, targetH, true)
                    scaled to (scaled !== source)
                }
                isSoftware -> source to false
                else -> {
                    val swCopy = source.copy(Bitmap.Config.ARGB_8888, false) ?: return@runCatching null
                    if (needsResize) {
                        val scaled = Bitmap.createScaledBitmap(swCopy, targetW, targetH, true)
                        if (scaled !== swCopy) swCopy.recycle()
                        scaled to true
                    } else {
                        swCopy to true
                    }
                }
            }
        }.getOrNull()
    }

    private fun safeFallbackResult(): DepthMapResult {
        return DepthMapResult(
            width = 1,
            height = 1,
            depthMap = floatArrayOf(DEFAULT_FOCAL_DEPTH),
            focalDepth = DEFAULT_FOCAL_DEPTH,
            source = DepthSource.GEOMETRIC_FALLBACK
        )
    }

    companion object {
        private const val MAX_ANALYSIS_EDGE = 256
        private const val MIN_BITMAP_EDGE = 2
        private const val DEFAULT_FOCAL_DEPTH = 0.75f
        private const val FOCUS_SIGMA = 0.45f

        private const val MASK_PRIOR_WEIGHT = 0.46f
        private const val FOCUS_WITH_MASK_WEIGHT = 0.24f
        private const val VERTICAL_WITH_MASK_WEIGHT = 0.18f
        private const val SHARP_WITH_MASK_WEIGHT = 0.12f

        private const val FOCUS_ONLY_WEIGHT = 0.46f
        private const val VERTICAL_ONLY_WEIGHT = 0.36f
        private const val SHARP_ONLY_WEIGHT = 0.18f
    }
}
