package com.example.bokeh

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.Segmenter
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenter
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.nio.ByteOrder
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class MaskSource {
    ML_SEGMENTER,
    SALIENCY_FALLBACK
}

data class SubjectMaskResult(
    val width: Int,
    val height: Int,
    val alphaMask: FloatArray,
    val source: MaskSource
)

/**
 * Extracts a normalized foreground subject/object alpha mask (1f = sharp subject, 0f = background)
 * using existing ML Kit segmenters when available and a focus-guided color-contrast saliency
 * fallback for arbitrary tapped objects (people, flowers, products, pets).
 */
class SubjectMaskEngine(context: Context? = null) {

    @Suppress("UNUSED_VARIABLE")
    private val appContext: Context? = context?.applicationContext

    @Volatile
    private var subjectSegmenter: SubjectSegmenter? = null

    @Volatile
    private var selfieSegmenter: Segmenter? = null

    @Volatile
    private var closed: Boolean = false

    suspend fun extractMask(
        bitmap: Bitmap,
        focusPointNorm: Pair<Float, Float>? = null
    ): SubjectMaskResult = withContext(Dispatchers.Default) {
        if (bitmap.isRecycled || bitmap.width < MIN_BITMAP_EDGE || bitmap.height < MIN_BITMAP_EDGE) {
            return@withContext SubjectMaskResult(1, 1, floatArrayOf(1f), MaskSource.SALIENCY_FALLBACK)
        }

        val (analysis, ownsBitmap) = prepareAnalysisBitmap(bitmap)
            ?: return@withContext SubjectMaskResult(1, 1, floatArrayOf(1f), MaskSource.SALIENCY_FALLBACK)

        try {
            val w = analysis.width
            val h = analysis.height

            if (!closed) {
                val mlMask = runCatching { trySubjectSegmentation(analysis, w, h) }.getOrNull()
                    ?: runCatching { trySelfieSegmentation(analysis, w, h) }.getOrNull()
                if (mlMask != null) {
                    return@withContext mlMask
                }
            }

            computeSaliencyFallback(analysis, w, h, focusPointNorm)
        } catch (_: Throwable) {
            SubjectMaskResult(1, 1, floatArrayOf(1f), MaskSource.SALIENCY_FALLBACK)
        } finally {
            if (ownsBitmap && !analysis.isRecycled) {
                analysis.recycle()
            }
        }
    }

    fun close() {
        closed = true
        runCatching { subjectSegmenter?.close() }
        subjectSegmenter = null
        runCatching { selfieSegmenter?.close() }
        selfieSegmenter = null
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
                isSoftware -> {
                    source to false
                }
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

    private suspend fun trySubjectSegmentation(
        analysis: Bitmap,
        width: Int,
        height: Int
    ): SubjectMaskResult? {
        val segmenter = getOrCreateSubjectSegmenter() ?: return null
        val image = InputImage.fromBitmap(analysis, 0)
        val result = segmenter.process(image).awaitTask()
        val buffer = result.foregroundConfidenceMask ?: return null
        val expected = width * height
        if (buffer.remaining() < expected) return null

        buffer.rewind()
        val mask = FloatArray(expected)
        for (i in 0 until expected) {
            val v = buffer.get()
            mask[i] = if (v.isFinite()) v.coerceIn(0f, 1f) else 0f
        }
        return if (isCoverageValid(mask)) {
            SubjectMaskResult(width, height, mask, MaskSource.ML_SEGMENTER)
        } else {
            null
        }
    }

    private suspend fun trySelfieSegmentation(
        analysis: Bitmap,
        width: Int,
        height: Int
    ): SubjectMaskResult? {
        val segmenter = getOrCreateSelfieSegmenter() ?: return null
        val image = InputImage.fromBitmap(analysis, 0)
        val segMask = segmenter.process(image).awaitTask()
        val maskW = segMask.width
        val maskH = segMask.height
        val count = maskW * maskH
        if (count <= 0) return null

        val byteBuf = segMask.buffer
        byteBuf.order(ByteOrder.nativeOrder())
        byteBuf.rewind()
        val floatBuf = byteBuf.asFloatBuffer()
        if (floatBuf.remaining() < count) return null

        val raw = FloatArray(count)
        for (i in 0 until count) {
            val v = floatBuf.get()
            raw[i] = if (v.isFinite()) v.coerceIn(0f, 1f) else 0f
        }
        val aligned = if (maskW == width && maskH == height) {
            raw
        } else {
            resampleNearest(raw, maskW, maskH, width, height)
        }
        return if (isCoverageValid(aligned)) {
            SubjectMaskResult(width, height, aligned, MaskSource.ML_SEGMENTER)
        } else {
            null
        }
    }

    private fun getOrCreateSubjectSegmenter(): SubjectSegmenter? {
        if (closed) return null
        subjectSegmenter?.let { return it }
        return synchronized(this) {
            subjectSegmenter ?: runCatching {
                val options = SubjectSegmenterOptions.Builder()
                    .enableForegroundConfidenceMask()
                    .build()
                SubjectSegmentation.getClient(options)
            }.getOrNull().also { subjectSegmenter = it }
        }
    }

    private fun getOrCreateSelfieSegmenter(): Segmenter? {
        if (closed) return null
        selfieSegmenter?.let { return it }
        return synchronized(this) {
            selfieSegmenter ?: runCatching {
                val options = SelfieSegmenterOptions.Builder()
                    .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
                    .build()
                Segmentation.getClient(options)
            }.getOrNull().also { selfieSegmenter = it }
        }
    }

    private fun computeSaliencyFallback(
        analysis: Bitmap,
        width: Int,
        height: Int,
        focusPointNorm: Pair<Float, Float>?
    ): SubjectMaskResult {
        val count = width * height
        val pixels = IntArray(count)
        analysis.getPixels(pixels, 0, width, 0, 0, width, height)

        val luma = FloatArray(count)
        val red = FloatArray(count)
        val green = FloatArray(count)
        val blue = FloatArray(count)
        for (i in 0 until count) {
            val c = pixels[i]
            val r = Color.red(c) / 255f
            val g = Color.green(c) / 255f
            val b = Color.blue(c) / 255f
            red[i] = r
            green[i] = g
            blue[i] = b
            luma[i] = 0.299f * r + 0.587f * g + 0.114f * b
        }

        val fx = (focusPointNorm?.first ?: 0.5f).let { if (it.isFinite()) it.coerceIn(0.05f, 0.95f) else 0.5f }
        val fy = (focusPointNorm?.second ?: 0.5f).let { if (it.isFinite()) it.coerceIn(0.05f, 0.95f) else 0.5f }

        // Build 4 border edge background prototypes (top, bottom, left, right)
        val band = max(1, min(width, height) / 16)
        val bgTop = averageRegion(red, green, blue, luma, width, 0, 0, width, band)
        val bgBottom = averageRegion(red, green, blue, luma, width, 0, height - band, width, height)
        val bgLeft = averageRegion(red, green, blue, luma, width, 0, 0, band, height)
        val bgRight = averageRegion(red, green, blue, luma, width, width - band, 0, width, height)

        // Build subject color prototype around focus point
        val cx = (fx * (width - 1)).roundToInt().coerceIn(0, width - 1)
        val cy = (fy * (height - 1)).roundToInt().coerceIn(0, height - 1)
        val patchRadius = max(2, min(width, height) / 14)
        val fgProto = averageRegion(
            red, green, blue, luma, width,
            max(0, cx - patchRadius),
            max(0, cy - patchRadius),
            min(width, cx + patchRadius + 1),
            min(height, cy + patchRadius + 1)
        )

        val rawMask = FloatArray(count)
        val invW = 1f / max(1, width - 1).toFloat()
        val invH = 1f / max(1, height - 1).toFloat()
        val invTwoSigmaSq = 1f / (2f * SPATIAL_SIGMA * SPATIAL_SIGMA)

        for (y in 0 until height) {
            val ny = y * invH
            val dy = ny - fy
            val dySq = dy * dy
            val rowOffset = y * width
            for (x in 0 until width) {
                val idx = rowOffset + x
                val r = red[idx]
                val g = green[idx]
                val b = blue[idx]
                val l = luma[idx]

                val dBgTop = colorDist(r, g, b, l, bgTop)
                val dBgBottom = colorDist(r, g, b, l, bgBottom)
                val dBgLeft = colorDist(r, g, b, l, bgLeft)
                val dBgRight = colorDist(r, g, b, l, bgRight)
                val dBg = min(min(dBgTop, dBgBottom), min(dBgLeft, dBgRight))
                val dFg = colorDist(r, g, b, l, fgProto)

                val contrastScore = dBg / (dBg + dFg + 1e-4f)

                val dx = (x * invW) - fx
                val spatialPrior = exp(-(dx * dx + dySq) * invTwoSigmaSq)

                val combined = COLOR_WEIGHT * contrastScore + SPATIAL_WEIGHT * spatialPrior
                rawMask[idx] = DepthBokehMath.smoothstep(MASK_EDGE_LOW, MASK_EDGE_HIGH, combined)
            }
        }

        val smoothed = edgePreservingSmooth3x3(rawMask, luma, width, height)
        return SubjectMaskResult(width, height, smoothed, MaskSource.SALIENCY_FALLBACK)
    }

    private fun edgePreservingSmooth3x3(
        mask: FloatArray,
        luma: FloatArray,
        width: Int,
        height: Int
    ): FloatArray {
        val out = FloatArray(mask.size)
        for (y in 0 until height) {
            val y0 = max(0, y - 1)
            val y1 = min(height - 1, y + 1)
            val rowOffset = y * width
            for (x in 0 until width) {
                val x0 = max(0, x - 1)
                val x1 = min(width - 1, x + 1)
                val centerIdx = rowOffset + x
                val centerLuma = luma[centerIdx]

                var sum = 0f
                var weightSum = 0f
                for (ny in y0..y1) {
                    val nRow = ny * width
                    for (nx in x0..x1) {
                        val nIdx = nRow + nx
                        val dl = abs(luma[nIdx] - centerLuma)
                        val w = if (dl < EDGE_LUMA_THRESHOLD) 1f else 0.15f
                        sum += mask[nIdx] * w
                        weightSum += w
                    }
                }
                out[centerIdx] = if (weightSum > 0f) (sum / weightSum).coerceIn(0f, 1f) else mask[centerIdx]
            }
        }
        return out
    }

    private fun averageRegion(
        red: FloatArray,
        green: FloatArray,
        blue: FloatArray,
        luma: FloatArray,
        width: Int,
        x0: Int,
        y0: Int,
        x1: Int,
        y1: Int
    ): FloatArray {
        var sr = 0.0
        var sg = 0.0
        var sb = 0.0
        var sl = 0.0
        var n = 0
        for (y in y0 until y1) {
            val row = y * width
            for (x in x0 until x1) {
                val i = row + x
                sr += red[i]
                sg += green[i]
                sb += blue[i]
                sl += luma[i]
                n++
            }
        }
        if (n == 0) return floatArrayOf(0.5f, 0.5f, 0.5f, 0.5f)
        val inv = 1.0 / n
        return floatArrayOf(
            (sr * inv).toFloat(),
            (sg * inv).toFloat(),
            (sb * inv).toFloat(),
            (sl * inv).toFloat()
        )
    }

    private fun colorDist(r: Float, g: Float, b: Float, l: Float, proto: FloatArray): Float {
        val dr = r - proto[0]
        val dg = g - proto[1]
        val db = b - proto[2]
        val dl = l - proto[3]
        return sqrt(dr * dr + dg * dg + db * db + 0.5f * dl * dl)
    }

    private fun resampleNearest(
        src: FloatArray,
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int
    ): FloatArray {
        val out = FloatArray(dstW * dstH)
        for (y in 0 until dstH) {
            val sy = min(srcH - 1, (y * srcH) / dstH)
            val srcRow = sy * srcW
            val dstRow = y * dstW
            for (x in 0 until dstW) {
                val sx = min(srcW - 1, (x * srcW) / dstW)
                out[dstRow + x] = src[srcRow + sx]
            }
        }
        return out
    }

    private fun isCoverageValid(mask: FloatArray): Boolean {
        if (mask.isEmpty()) return false
        var fgCount = 0
        for (v in mask) {
            if (v >= FOREGROUND_THRESHOLD) fgCount++
        }
        val coverage = fgCount.toFloat() / mask.size.toFloat()
        return coverage in MIN_VALID_COVERAGE..MAX_VALID_COVERAGE
    }

    private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { result ->
            if (cont.isActive) cont.resume(result)
        }
        addOnFailureListener { e ->
            if (cont.isActive) cont.resumeWithException(e)
        }
        addOnCanceledListener {
            if (cont.isActive) cont.cancel()
        }
    }

    companion object {
        private const val MAX_ANALYSIS_EDGE = 256
        private const val MIN_BITMAP_EDGE = 2
        private const val FOREGROUND_THRESHOLD = 0.5f
        private const val MIN_VALID_COVERAGE = 0.02f
        private const val MAX_VALID_COVERAGE = 0.95f
        private const val SPATIAL_SIGMA = 0.42f
        private const val COLOR_WEIGHT = 0.68f
        private const val SPATIAL_WEIGHT = 0.32f
        private const val MASK_EDGE_LOW = 0.28f
        private const val MASK_EDGE_HIGH = 0.72f
        private const val EDGE_LUMA_THRESHOLD = 0.08f
    }
}
