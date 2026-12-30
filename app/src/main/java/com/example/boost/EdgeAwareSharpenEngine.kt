package com.example.boost

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Configuration for restrained, edge-aware Rec.709 luma sharpening.
 */
data class SharpenConfig(
    val strength: Float = 0.28f,
    val edgeLowThreshold: Float = 10f,
    val edgeHighThreshold: Float = 36f,
    val haloClampLimit: Float = 18f
)

/**
 * Performs low-RAM, edge-aware luma-only sharpening without chroma noise amplification
 * or bright/dark edge halos.
 */
object EdgeAwareSharpenEngine {

    private const val MIN_STRENGTH_EPSILON = 0.001f
    private const val LUMA_R = 0.2126f
    private const val LUMA_G = 0.7152f
    private const val LUMA_B = 0.0722f
    private const val GAUSS_NORM = 1f / 16f

    /**
     * Pure-Kotlin ARGB sharpening core suitable for JVM unit testing.
     * Border pixels and flat low-gradient areas are preserved untouched.
     */
    fun sharpenArgb(
        pixels: IntArray,
        width: Int,
        height: Int,
        config: SharpenConfig = SharpenConfig()
    ): IntArray {
        val total = width * height
        if (pixels.isEmpty() || width < 3 || height < 3 || pixels.size < total ||
            config.strength <= MIN_STRENGTH_EPSILON
        ) {
            return pixels.copyOf()
        }

        val luma = FloatArray(total)
        for (i in 0 until total) {
            val argb = pixels[i]
            val r = (argb ushr 16) and 0xFF
            val g = (argb ushr 8) and 0xFF
            val b = argb and 0xFF
            luma[i] = LUMA_R * r + LUMA_G * g + LUMA_B * b
        }

        val out = pixels.copyOf()
        val strength = config.strength.coerceAtLeast(0f)
        val low = config.edgeLowThreshold.coerceAtLeast(0f)
        val high = config.edgeHighThreshold.coerceAtLeast(low + 0.001f)
        val invRange = 1f / (high - low)
        val haloLimit = config.haloClampLimit.coerceAtLeast(0f)

        for (y in 1 until height - 1) {
            val rowPrev = (y - 1) * width
            val row = y * width
            val rowNext = (y + 1) * width
            for (x in 1 until width - 1) {
                val idx = row + x
                val center = luma[idx]
                val left = luma[idx - 1]
                val right = luma[idx + 1]
                val top = luma[rowPrev + x]
                val bottom = luma[rowNext + x]

                val grad = abs(right - left) + abs(bottom - top)
                if (grad <= low) {
                    continue
                }

                val t = ((grad - low) * invRange).coerceIn(0f, 1f)
                val edgeGate = t * t * (3f - 2f * t)
                if (edgeGate <= 0f) {
                    continue
                }

                val topLeft = luma[rowPrev + x - 1]
                val topRight = luma[rowPrev + x + 1]
                val bottomLeft = luma[rowNext + x - 1]
                val bottomRight = luma[rowNext + x + 1]

                val blurLuma = (
                    topLeft + top * 2f + topRight +
                        left * 2f + center * 4f + right * 2f +
                        bottomLeft + bottom * 2f + bottomRight
                    ) * GAUSS_NORM

                val detail = (center - blurLuma).coerceIn(-haloLimit, haloLimit)
                val deltaY = detail * strength * edgeGate

                val argb = pixels[idx]
                val alpha = argb and -0x1000000
                val r = (((argb ushr 16) and 0xFF) + deltaY).roundToInt().coerceIn(0, 255)
                val g = (((argb ushr 8) and 0xFF) + deltaY).roundToInt().coerceIn(0, 255)
                val b = ((argb and 0xFF) + deltaY).roundToInt().coerceIn(0, 255)
                out[idx] = alpha or (r shl 16) or (g shl 8) or b
            }
        }

        return out
    }

    /**
     * Android Bitmap wrapper that delegates to [sharpenArgb] and returns a new ARGB_8888 Bitmap.
     * Never recycles the caller's [source] bitmap.
     */
    fun sharpenBitmap(
        source: Bitmap,
        config: SharpenConfig = SharpenConfig()
    ): Bitmap {
        if (source.isRecycled || source.width < 3 || source.height < 3 ||
            config.strength <= MIN_STRENGTH_EPSILON
        ) {
            return source
        }

        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        val tempCopy = if (source.config == Bitmap.Config.HARDWARE) {
            source.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            null
        }
        try {
            val readable = tempCopy ?: source
            readable.getPixels(pixels, 0, w, 0, 0, w, h)
        } finally {
            if (tempCopy != null && !tempCopy.isRecycled) {
                tempCopy.recycle()
            }
        }

        val sharpened = sharpenArgb(pixels, w, h, config)
        val result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        result.setPixels(sharpened, 0, w, 0, 0, w, h)
        return result
    }
}
