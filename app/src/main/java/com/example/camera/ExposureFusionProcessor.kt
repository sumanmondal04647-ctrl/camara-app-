package com.example.camera

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class ExposureFrame(
    val bitmap: Bitmap,
    val evCompensation: Float,
    val timestampNs: Long
)

/**
 * Multi-frame exposure fusion processor using:
 * 1. Reference selection closest to 0 EV.
 * 2. Downsampled mean-normalized luminance translation alignment for hand-shake correction.
 * 3. Strip-processed Mertens exposure fusion (contrast, saturation, and well-exposedness weights)
 *    designed to stay memory-safe even on high-resolution captures.
 */
class ExposureFusionProcessor {

    companion object {
        private const val ALIGN_MAX_DIM = 96
        private const val ALIGN_SEARCH_RADIUS_FRAC = 0.06f
        private const val WELL_EXPOSED_SIGMA = 0.2f
        private const val WEIGHT_EPSILON = 1e-4f
        private const val STRIP_HEIGHT = 128

        // Precomputed Gaussian exposedness lookup table for 0..255 channel values.
        private val EXPOSEDNESS_LUT = FloatArray(256) { v ->
            val n = v / 255f
            val d = n - 0.5f
            exp(-(d * d) / (2f * WELL_EXPOSED_SIGMA * WELL_EXPOSED_SIGMA))
        }
    }

    suspend fun fuseFrames(frames: List<ExposureFrame>): Bitmap = withContext(Dispatchers.Default) {
        require(frames.isNotEmpty()) { "At least one frame required" }
        if (frames.size == 1) return@withContext frames.first().bitmap

        // 1. Select the reference frame closest to 0 EV
        val reference = frames.minByOrNull { abs(it.evCompensation) } ?: frames.first()

        // 2. Frame alignment (hand-shake correction)
        val createdTempBitmaps = mutableListOf<Bitmap>()
        val alignedFrames = frames.map { frame ->
            if (frame === reference) {
                frame.bitmap
            } else {
                alignToReference(reference.bitmap, frame.bitmap).also { aligned ->
                    if (aligned !== frame.bitmap) {
                        createdTempBitmaps.add(aligned)
                    }
                }
            }
        }

        // 3. Weighted Mertens exposure fusion
        try {
            applyMertensFusion(alignedFrames)
        } finally {
            createdTempBitmaps.forEach { bmp ->
                if (!bmp.isRecycled) bmp.recycle()
            }
        }
    }

    /**
     * Aligns [target] to [ref] via a fast downsampled, mean-centered luminance SAD translation
     * search so exposure differences do not skew the hand-shake offset estimate.
     */
    private fun alignToReference(ref: Bitmap, target: Bitmap): Bitmap {
        val refW = ref.width
        val refH = ref.height
        val scaledTarget = if (target.width != refW || target.height != refH) {
            Bitmap.createScaledBitmap(target, refW, refH, true)
        } else {
            target
        }

        val scale = minOf(1f, ALIGN_MAX_DIM.toFloat() / max(refW, refH).coerceAtLeast(1))
        val smallW = (refW * scale).roundToInt().coerceAtLeast(8)
        val smallH = (refH * scale).roundToInt().coerceAtLeast(8)

        val refSmall = Bitmap.createScaledBitmap(ref, smallW, smallH, true)
        val tgtSmall = Bitmap.createScaledBitmap(scaledTarget, smallW, smallH, true)

        val bestDxSmall: Int
        val bestDySmall: Int
        try {
            val refLum = extractNormalizedLuminance(refSmall, smallW, smallH)
            val tgtLum = extractNormalizedLuminance(tgtSmall, smallW, smallH)

            val maxShiftX = (smallW * ALIGN_SEARCH_RADIUS_FRAC).roundToInt().coerceIn(1, 8)
            val maxShiftY = (smallH * ALIGN_SEARCH_RADIUS_FRAC).roundToInt().coerceIn(1, 8)

            var bestScore = computeMeanAbsDiff(refLum, tgtLum, smallW, smallH, 0, 0)
            val zeroScore = bestScore
            var dxOut = 0
            var dyOut = 0

            for (dy in -maxShiftY..maxShiftY) {
                for (dx in -maxShiftX..maxShiftX) {
                    if (dx == 0 && dy == 0) continue
                    val score = computeMeanAbsDiff(refLum, tgtLum, smallW, smallH, dx, dy)
                    if (score < bestScore) {
                        bestScore = score
                        dxOut = dx
                        dyOut = dy
                    }
                }
            }

            // Require a meaningful error reduction to avoid jittering already-aligned frames.
            if (bestScore >= zeroScore * 0.96f) {
                bestDxSmall = 0
                bestDySmall = 0
            } else {
                bestDxSmall = dxOut
                bestDySmall = dyOut
            }
        } finally {
            if (refSmall !== ref && !refSmall.isRecycled) refSmall.recycle()
            if (tgtSmall !== scaledTarget && !tgtSmall.isRecycled) tgtSmall.recycle()
        }

        if (bestDxSmall == 0 && bestDySmall == 0) {
            return scaledTarget
        }

        val shiftX = (bestDxSmall / scale)
        val shiftY = (bestDySmall / scale)
        val out = Bitmap.createBitmap(refW, refH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        // Base-fill with reference so shifted borders never expose empty black edges.
        canvas.drawBitmap(ref, 0f, 0f, null)
        canvas.drawBitmap(scaledTarget, shiftX, shiftY, paint)

        if (scaledTarget !== target && !scaledTarget.isRecycled) {
            scaledTarget.recycle()
        }
        return out
    }

    private fun extractNormalizedLuminance(bmp: Bitmap, width: Int, height: Int): FloatArray {
        val pixels = IntArray(width * height)
        bmp.getPixels(pixels, 0, width, 0, 0, width, height)
        val lum = FloatArray(pixels.size)
        var sum = 0.0
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            val l = (0.299f * r + 0.587f * g + 0.114f * b)
            lum[i] = l
            sum += l
        }
        val mean = (sum / pixels.size.coerceAtLeast(1)).toFloat()
        var sqSum = 0.0
        for (i in lum.indices) {
            val centered = lum[i] - mean
            lum[i] = centered
            sqSum += centered * centered
        }
        val std = sqrt((sqSum / pixels.size.coerceAtLeast(1)).toFloat()).coerceAtLeast(1f)
        for (i in lum.indices) {
            lum[i] = lum[i] / std
        }
        return lum
    }

    private fun computeMeanAbsDiff(
        ref: FloatArray,
        tgt: FloatArray,
        w: Int,
        h: Int,
        dx: Int,
        dy: Int
    ): Float {
        val startX = max(0, dx)
        val endX = minOf(w, w + dx)
        val startY = max(0, dy)
        val endY = minOf(h, h + dy)
        var sum = 0f
        var count = 0
        for (y in startY until endY) {
            val refRow = y * w
            val tgtRow = (y - dy) * w
            for (x in startX until endX) {
                sum += abs(ref[refRow + x] - tgt[tgtRow + (x - dx)])
                count++
            }
        }
        return if (count == 0) Float.MAX_VALUE else sum / count
    }

    /**
     * Strip-based Mertens exposure fusion computing contrast (Laplacian), saturation (RGB stddev),
     * and well-exposedness (Gaussian around mid-tone) weights per pixel.
     */
    private fun applyMertensFusion(alignedBitmaps: List<Bitmap>): Bitmap {
        val count = alignedBitmaps.size
        val width = alignedBitmaps.first().width
        val height = alignedBitmaps.first().height
        if (count == 1) {
            return alignedBitmaps.first().copy(Bitmap.Config.ARGB_8888, false)
        }

        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val maxBandRows = STRIP_HEIGHT + 2 // +1 row top & bottom overlap for 3x3 Laplacian
        val framePixels = Array(count) { IntArray(width * maxBandRows) }
        val frameLums = Array(count) { FloatArray(width * maxBandRows) }
        val outRow = IntArray(width * STRIP_HEIGHT)

        var yStart = 0
        while (yStart < height) {
            val coreRows = minOf(STRIP_HEIGHT, height - yStart)
            val readTop = (yStart - 1).coerceAtLeast(0)
            val readBottom = (yStart + coreRows + 1).coerceAtMost(height)
            val readRows = readBottom - readTop
            val coreOffsetY = yStart - readTop

            for (f in 0 until count) {
                val src = alignedBitmaps[f]
                val pix = framePixels[f]
                src.getPixels(pix, 0, width, 0, readTop, width, readRows)
                val lum = frameLums[f]
                val total = width * readRows
                for (i in 0 until total) {
                    val c = pix[i]
                    val r = (c shr 16) and 0xFF
                    val g = (c shr 8) and 0xFF
                    val b = c and 0xFF
                    lum[i] = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
                }
            }

            for (cy in 0 until coreRows) {
                val bufY = coreOffsetY + cy
                val upY = (bufY - 1).coerceAtLeast(0)
                val downY = (bufY + 1).coerceAtMost(readRows - 1)
                val rowBase = bufY * width
                val upBase = upY * width
                val downBase = downY * width
                val outBase = cy * width

                for (x in 0 until width) {
                    val idx = rowBase + x
                    val leftX = (x - 1).coerceAtLeast(0)
                    val rightX = (x + 1).coerceAtMost(width - 1)

                    var sumW = 0f
                    var sumR = 0f
                    var sumG = 0f
                    var sumB = 0f

                    for (f in 0 until count) {
                        val c = framePixels[f][idx]
                        val r = (c shr 16) and 0xFF
                        val g = (c shr 8) and 0xFF
                        val b = c and 0xFF
                        val lum = frameLums[f]

                        val lCenter = lum[idx]
                        val contrast = abs(
                            4f * lCenter -
                                lum[rowBase + leftX] -
                                lum[rowBase + rightX] -
                                lum[upBase + x] -
                                lum[downBase + x]
                        )

                        val rn = r / 255f
                        val gn = g / 255f
                        val bn = b / 255f
                        val mean = (rn + gn + bn) / 3f
                        val dr = rn - mean
                        val dg = gn - mean
                        val db = bn - mean
                        val saturation = sqrt((dr * dr + dg * dg + db * db) / 3f)

                        val exposedness =
                            EXPOSEDNESS_LUT[r] * EXPOSEDNESS_LUT[g] * EXPOSEDNESS_LUT[b]

                        val w = (contrast + WEIGHT_EPSILON) *
                            (saturation + WEIGHT_EPSILON) *
                            (exposedness + WEIGHT_EPSILON)

                        sumW += w
                        sumR += r * w
                        sumG += g * w
                        sumB += b * w
                    }

                    val invW = if (sumW > 0f) 1f / sumW else 0f
                    val finalR = (sumR * invW).roundToInt().coerceIn(0, 255)
                    val finalG = (sumG * invW).roundToInt().coerceIn(0, 255)
                    val finalB = (sumB * invW).roundToInt().coerceIn(0, 255)
                    outRow[outBase + x] = (0xFF shl 24) or (finalR shl 16) or (finalG shl 8) or finalB
                }
            }

            output.setPixels(outRow, 0, width, 0, yStart, width, coreRows)
            yStart += coreRows
        }

        return output
    }
}
