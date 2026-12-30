package com.example.boost

import android.graphics.Bitmap
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Built-in restrained photographic color profiles.
 */
enum class NaturalColorProfile {
    STANDARD,
    TRUE_TONE,
    CINEMATIC_SOFT,
    MONO_FILM
}

/**
 * Compact 3D LUT representation in standard .cube ordering (red varies fastest, then green, then blue).
 */
data class CubeLut3D(
    val size: Int,
    val rgbTable: FloatArray
) {
    fun isValid(): Boolean {
        if (size < 2 || size > NaturalLutColorEngine.MAX_LUT_SIZE) return false
        val expected = size * size * size * 3
        return rgbTable.size == expected
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CubeLut3D) return false
        return size == other.size && rgbTable.contentEquals(other.rgbTable)
    }

    override fun hashCode(): Int {
        return 31 * size + rgbTable.contentHashCode()
    }
}

/**
 * Color grading configuration supporting either a custom 3D .cube LUT or a built-in profile.
 */
data class ColorGradeConfig(
    val profile: NaturalColorProfile = NaturalColorProfile.STANDARD,
    val intensity: Float = 1.0f,
    val customLut: CubeLut3D? = null
)

/**
 * Performs low-RAM trilinear 3D LUT color grading and restrained photographic tone curves.
 */
object NaturalLutColorEngine {

    const val MAX_LUT_SIZE = 65
    private const val MIN_INTENSITY_EPSILON = 0.001f
    private const val INV_255 = 1f / 255f
    private const val LUMA_R = 0.2126f
    private const val LUMA_G = 0.7152f
    private const val LUMA_B = 0.0722f

    /**
     * Parses a standard .cube 3D LUT text document. Ignores blank lines, comments (#),
     * and common metadata headers. Returns null safely on malformed or incomplete input.
     */
    fun parseCubeLut(cubeText: String): CubeLut3D? {
        if (cubeText.isBlank()) return null

        var lutSize = 0
        var table: FloatArray? = null
        var writeIdx = 0
        var expectedCount = 0

        val lines = cubeText.lineSequence()
        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith('#')) {
                continue
            }

            if (line.startsWith("LUT_3D_SIZE", ignoreCase = true)) {
                val parts = line.split(Regex("\\s+"))
                if (parts.size < 2) return null
                val parsedSize = parts[1].toIntOrNull() ?: return null
                if (parsedSize < 2 || parsedSize > MAX_LUT_SIZE) return null
                if (lutSize != 0) return null
                lutSize = parsedSize
                expectedCount = parsedSize * parsedSize * parsedSize * 3
                table = FloatArray(expectedCount)
                continue
            }

            if (line.startsWith("TITLE", ignoreCase = true) ||
                line.startsWith("DOMAIN_MIN", ignoreCase = true) ||
                line.startsWith("DOMAIN_MAX", ignoreCase = true)
            ) {
                continue
            }

            if (line.startsWith("LUT_1D_SIZE", ignoreCase = true)) {
                return null
            }

            val dst = table ?: return null
            val tokens = line.split(Regex("\\s+"))
            if (tokens.size < 3) return null
            val r = tokens[0].toFloatOrNull() ?: return null
            val g = tokens[1].toFloatOrNull() ?: return null
            val b = tokens[2].toFloatOrNull() ?: return null
            if (!r.isFinite() || !g.isFinite() || !b.isFinite()) return null
            if (writeIdx + 3 > expectedCount) return null

            dst[writeIdx++] = r.coerceIn(0f, 1f)
            dst[writeIdx++] = g.coerceIn(0f, 1f)
            dst[writeIdx++] = b.coerceIn(0f, 1f)
        }

        val finalTable = table ?: return null
        if (lutSize < 2 || writeIdx != expectedCount) return null
        return CubeLut3D(size = lutSize, rgbTable = finalTable)
    }

    /**
     * Fast zero-allocation trilinear 3D LUT lookup writing RGB results (0f..1f) into [outRgb].
     */
    fun sampleTrilinear(
        lut: CubeLut3D,
        r: Float,
        g: Float,
        b: Float,
        outRgb: FloatArray
    ) {
        if (outRgb.size < 3) return
        val cr = r.coerceIn(0f, 1f)
        val cg = g.coerceIn(0f, 1f)
        val cb = b.coerceIn(0f, 1f)
        if (!lut.isValid()) {
            outRgb[0] = cr
            outRgb[1] = cg
            outRgb[2] = cb
            return
        }

        val size = lut.size
        val maxIdx = size - 1
        val table = lut.rgbTable

        val rf = cr * maxIdx
        val gf = cg * maxIdx
        val bf = cb * maxIdx

        val r0 = rf.toInt().coerceIn(0, maxIdx)
        val g0 = gf.toInt().coerceIn(0, maxIdx)
        val b0 = bf.toInt().coerceIn(0, maxIdx)
        val r1 = min(r0 + 1, maxIdx)
        val g1 = min(g0 + 1, maxIdx)
        val b1 = min(b0 + 1, maxIdx)

        val dr = rf - r0
        val dg = gf - g0
        val db = bf - b0
        val idr = 1f - dr
        val idg = 1f - dg
        val idb = 1f - db

        val strideG = size
        val b0Off = b0 * size
        val b1Off = b1 * size

        val i000 = ((b0Off + g0) * strideG + r0) * 3
        val i100 = ((b0Off + g0) * strideG + r1) * 3
        val i010 = ((b0Off + g1) * strideG + r0) * 3
        val i110 = ((b0Off + g1) * strideG + r1) * 3
        val i001 = ((b1Off + g0) * strideG + r0) * 3
        val i101 = ((b1Off + g0) * strideG + r1) * 3
        val i011 = ((b1Off + g1) * strideG + r0) * 3
        val i111 = ((b1Off + g1) * strideG + r1) * 3

        val w000 = idr * idg * idb
        val w100 = dr * idg * idb
        val w010 = idr * dg * idb
        val w110 = dr * dg * idb
        val w001 = idr * idg * db
        val w101 = dr * idg * db
        val w011 = idr * dg * db
        val w111 = dr * dg * db

        outRgb[0] = (
            table[i000] * w000 + table[i100] * w100 +
                table[i010] * w010 + table[i110] * w110 +
                table[i001] * w001 + table[i101] * w101 +
                table[i011] * w011 + table[i111] * w111
            ).coerceIn(0f, 1f)

        outRgb[1] = (
            table[i000 + 1] * w000 + table[i100 + 1] * w100 +
                table[i010 + 1] * w010 + table[i110 + 1] * w110 +
                table[i001 + 1] * w001 + table[i101 + 1] * w101 +
                table[i011 + 1] * w011 + table[i111 + 1] * w111
            ).coerceIn(0f, 1f)

        outRgb[2] = (
            table[i000 + 2] * w000 + table[i100 + 2] * w100 +
                table[i010 + 2] * w010 + table[i110 + 2] * w110 +
                table[i001 + 2] * w001 + table[i101 + 2] * w101 +
                table[i011 + 2] * w011 + table[i111 + 2] * w111
            ).coerceIn(0f, 1f)
    }

    /**
     * Applies either a custom 3D LUT or a built-in natural photographic profile to ARGB pixels.
     * Blends with original RGB by [ColorGradeConfig.intensity] and preserves alpha.
     */
    fun applyColorGradeArgb(
        pixels: IntArray,
        config: ColorGradeConfig = ColorGradeConfig()
    ): IntArray {
        val lut = config.customLut?.takeIf { it.isValid() }
        if (pixels.isEmpty() ||
            config.intensity <= MIN_INTENSITY_EPSILON ||
            (config.profile == NaturalColorProfile.STANDARD && lut == null)
        ) {
            return pixels.copyOf()
        }

        val amount = config.intensity.coerceIn(0f, 1f)
        val invAmount = 1f - amount
        val out = IntArray(pixels.size)
        val rgbScratch = FloatArray(3)

        for (i in pixels.indices) {
            val argb = pixels[i]
            val alpha = argb and -0x1000000
            val r = ((argb ushr 16) and 0xFF) * INV_255
            val g = ((argb ushr 8) and 0xFF) * INV_255
            val b = (argb and 0xFF) * INV_255

            if (lut != null) {
                sampleTrilinear(lut, r, g, b, rgbScratch)
            } else {
                applyProfile(config.profile, r, g, b, rgbScratch)
            }

            val finalR = (r * invAmount + rgbScratch[0] * amount).coerceIn(0f, 1f)
            val finalG = (g * invAmount + rgbScratch[1] * amount).coerceIn(0f, 1f)
            val finalB = (b * invAmount + rgbScratch[2] * amount).coerceIn(0f, 1f)

            val ri = (finalR * 255f).roundToInt().coerceIn(0, 255)
            val gi = (finalG * 255f).roundToInt().coerceIn(0, 255)
            val bi = (finalB * 255f).roundToInt().coerceIn(0, 255)
            out[i] = alpha or (ri shl 16) or (gi shl 8) or bi
        }

        return out
    }

    /**
     * Android Bitmap wrapper delegating to [applyColorGradeArgb].
     * Handles hardware bitmaps safely and never recycles [source].
     */
    fun applyColorGradeBitmap(
        source: Bitmap,
        config: ColorGradeConfig = ColorGradeConfig()
    ): Bitmap {
        val lut = config.customLut?.takeIf { it.isValid() }
        if (source.isRecycled || source.width <= 0 || source.height <= 0 ||
            config.intensity <= MIN_INTENSITY_EPSILON ||
            (config.profile == NaturalColorProfile.STANDARD && lut == null)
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

        val graded = applyColorGradeArgb(pixels, config)
        val result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        result.setPixels(graded, 0, w, 0, 0, w, h)
        return result
    }

    private fun applyProfile(
        profile: NaturalColorProfile,
        r: Float,
        g: Float,
        b: Float,
        outRgb: FloatArray
    ) {
        when (profile) {
            NaturalColorProfile.STANDARD -> {
                outRgb[0] = r
                outRgb[1] = g
                outRgb[2] = b
            }

            NaturalColorProfile.TRUE_TONE -> {
                val tr = gentleSCurve(r, 0.16f)
                val tg = gentleSCurve(g, 0.16f)
                val tb = gentleSCurve(b, 0.16f)
                val luma = LUMA_R * tr + LUMA_G * tg + LUMA_B * tb
                // Skin-safe modest saturation nudge (avoid pushing warm midtones into orange)
                val skinLikely = if (tr > tg && tg > tb) {
                    ((tr - tb) * 2.2f).coerceIn(0f, 1f)
                } else 0f
                val sat = 1.06f - 0.04f * skinLikely
                outRgb[0] = (luma + (tr - luma) * sat).coerceIn(0f, 1f)
                outRgb[1] = (luma + (tg - luma) * sat).coerceIn(0f, 1f)
                outRgb[2] = (luma + (tb - luma) * sat).coerceIn(0f, 1f)
            }

            NaturalColorProfile.CINEMATIC_SOFT -> {
                val rr = softHighlightRollOff(liftBlackToe(gentleSCurve(r, 0.12f), 0.015f))
                val rg = softHighlightRollOff(liftBlackToe(gentleSCurve(g, 0.12f), 0.015f))
                val rb = softHighlightRollOff(liftBlackToe(gentleSCurve(b, 0.12f), 0.015f))
                val luma = LUMA_R * rr + LUMA_G * rg + LUMA_B * rb

                val shadowMask = (1f - luma * 2.2f).coerceIn(0f, 1f)
                val midMask = (1f - kotlin.math.abs(luma - 0.52f) * 2.6f).coerceIn(0f, 1f)
                val sat = 0.94f

                val sr = luma + (rr - luma) * sat - 0.012f * shadowMask + 0.018f * midMask
                val sg = luma + (rg - luma) * sat + 0.004f * shadowMask + 0.006f * midMask
                val sb = luma + (rb - luma) * sat + 0.022f * shadowMask - 0.014f * midMask

                outRgb[0] = sr.coerceIn(0f, 1f)
                outRgb[1] = sg.coerceIn(0f, 1f)
                outRgb[2] = sb.coerceIn(0f, 1f)
            }

            NaturalColorProfile.MONO_FILM -> {
                val luma = (LUMA_R * r + LUMA_G * g + LUMA_B * b).coerceIn(0f, 1f)
                val film = softHighlightRollOff(liftBlackToe(gentleSCurve(luma, 0.24f), 0.012f))
                outRgb[0] = film
                outRgb[1] = film
                outRgb[2] = film
            }
        }
    }

    private fun gentleSCurve(x: Float, mixAmount: Float): Float {
        val c = x.coerceIn(0f, 1f)
        val s = c * c * (3f - 2f * c)
        return c + (s - c) * mixAmount
    }

    private fun liftBlackToe(x: Float, lift: Float): Float {
        val c = x.coerceIn(0f, 1f)
        val weight = (1f - c).let { it * it }
        return (c + lift * weight).coerceIn(0f, 1f)
    }

    private fun softHighlightRollOff(x: Float): Float {
        val knee = 0.78f
        if (x <= knee) return x
        val excess = (x - knee) / (1f - knee)
        val compressed = excess / (1f + excess * 0.45f)
        return (knee + compressed * (1f - knee) * 0.98f).coerceIn(0f, 1f)
    }
}
