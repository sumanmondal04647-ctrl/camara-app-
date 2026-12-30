package com.example.boost

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

data class StackConfig(
    val motionRejectThreshold: Float = 26f,
    val highlightProtectWeight: Float = 0.35f,
    val shadowLiftGain: Float = 0.08f
)

/**
 * Natural multi-frame denoise and subtle HDR+ stacker.
 * Uses pure bit-shift ARGB math in mergeArgbFrames so core logic runs on pure JVM tests.
 */
object MultiFrameHdrStacker {

    private const val HIGHLIGHT_LUMA_THRESHOLD = 230f
    private const val HIGHLIGHT_MOTION_FACTOR = 2.5f
    private const val SHADOW_BLACK_FLOOR = 0.04f
    private const val SHADOW_PEAK_LOW = 0.14f
    private const val SHADOW_PEAK_HIGH = 0.38f

    /**
     * Merges aligned ARGB frames using frame 0 as the sharp reference frame.
     * Rejects moving-subject ghosting, protects near-clipping highlights, and applies
     * gentle shadow recovery without lifting the black noise floor.
     */
    fun mergeArgbFrames(
        frames: List<IntArray>,
        width: Int,
        height: Int,
        config: StackConfig = StackConfig()
    ): IntArray {
        if (frames.isEmpty()) return IntArray(0)
        val ref = frames[0]
        if (frames.size == 1 || width <= 0 || height <= 0) return ref.copyOf()

        val pixelCount = width * height
        if (ref.size < pixelCount) return ref.copyOf()

        val secondaryFrames = frames.drop(1).filter { it.size >= pixelCount }
        if (secondaryFrames.isEmpty()) return ref.copyOf()

        val threshold = config.motionRejectThreshold.coerceAtLeast(1f)
        val hlThreshold = threshold * HIGHLIGHT_MOTION_FACTOR
        val hlWeightMax = config.highlightProtectWeight.coerceIn(0f, 1f)
        val shadowGain = config.shadowLiftGain.coerceIn(0f, 0.35f)
        val sigma = threshold * 0.55f
        val invTwoSigmaSq = 1f / (2f * sigma * sigma)

        val out = IntArray(pixelCount)

        for (i in 0 until pixelCount) {
            val refP = ref[i]
            val refA = (refP ushr 24) and 0xFF
            val refR = (refP shr 16) and 0xFF
            val refG = (refP shr 8) and 0xFF
            val refB = refP and 0xFF
            val refLuma = 0.299f * refR + 0.587f * refG + 0.114f * refB

            var sumW = 1f
            var sumR = refR.toFloat()
            var sumG = refG.toFloat()
            var sumB = refB.toFloat()

            for (fIdx in secondaryFrames.indices) {
                val secP = secondaryFrames[fIdx][i]
                val secR = (secP shr 16) and 0xFF
                val secG = (secP shr 8) and 0xFF
                val secB = secP and 0xFF
                val secLuma = 0.299f * secR + 0.587f * secG + 0.114f * secB

                val dr = abs(secR - refR)
                val dg = abs(secG - refG)
                val db = abs(secB - refB)
                val dl = abs(secLuma - refLuma)
                val delta = 0.5f * ((dr + dg + db) / 3f) + 0.5f * dl

                val weight = when {
                    delta < threshold -> exp(-(delta * delta) * invTwoSigmaSq)
                    refLuma > HIGHLIGHT_LUMA_THRESHOLD &&
                        secLuma < refLuma &&
                        delta < hlThreshold &&
                        hlWeightMax > 0f -> {
                        val fade = (1f - (delta / hlThreshold)).coerceIn(0f, 1f)
                        hlWeightMax * fade
                    }
                    else -> 0f
                }

                if (weight > 0.001f) {
                    sumW += weight
                    sumR += secR * weight
                    sumG += secG * weight
                    sumB += secB * weight
                }
            }

            val invW = 1f / sumW
            var r = sumR * invW
            var g = sumG * invW
            var b = sumB * invW

            if (shadowGain > 0f) {
                val lumaNorm = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
                if (lumaNorm > SHADOW_BLACK_FLOOR && lumaNorm < SHADOW_PEAK_HIGH) {
                    val shadowMask = smoothRange(SHADOW_BLACK_FLOOR, SHADOW_PEAK_LOW, lumaNorm) *
                        (1f - smoothRange(SHADOW_PEAK_LOW, SHADOW_PEAK_HIGH, lumaNorm))
                    val lift = 1f + shadowGain * shadowMask
                    r *= lift
                    g *= lift
                    b *= lift
                }
            }

            val ri = r.roundToInt().coerceIn(0, 255)
            val gi = g.roundToInt().coerceIn(0, 255)
            val bi = b.roundToInt().coerceIn(0, 255)
            out[i] = (refA shl 24) or (ri shl 16) or (gi shl 8) or bi
        }

        return out
    }

    /**
     * Stacks same-sized Bitmaps into a new ARGB_8888 Bitmap without recycling caller inputs.
     */
    fun stackBitmaps(
        frames: List<Bitmap>,
        config: StackConfig = StackConfig()
    ): Bitmap {
        require(frames.isNotEmpty()) { "frames must not be empty" }
        val ref = frames[0]
        if (frames.size == 1 || ref.isRecycled || ref.width <= 0 || ref.height <= 0) {
            return ref
        }

        val w = ref.width
        val h = ref.height
        val validFrames = frames.filter {
            !it.isRecycled &&
                it.width == w &&
                it.height == h &&
                it.config != null &&
                it.config != Bitmap.Config.HARDWARE
        }
        if (validFrames.size <= 1 || validFrames[0] !== ref) {
            return ref
        }

        return runCatching {
            val pixelCount = w * h
            val pixelFrames = ArrayList<IntArray>(validFrames.size)
            for (bmp in validFrames) {
                val pixels = IntArray(pixelCount)
                bmp.getPixels(pixels, 0, w, 0, 0, w, h)
                pixelFrames.add(pixels)
            }
            val merged = mergeArgbFrames(pixelFrames, w, h, config)
            Bitmap.createBitmap(merged, w, h, Bitmap.Config.ARGB_8888)
        }.getOrElse { android.util.Log.w("LucumStacker", "Stack failed", it); ref }
    }

    private fun smoothRange(edge0: Float, edge1: Float, x: Float): Float {
        if (edge1 <= edge0) return if (x >= edge1) 1f else 0f
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}
