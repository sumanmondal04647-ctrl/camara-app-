package com.example.camera

import android.hardware.camera2.params.RggbChannelVector
import com.example.domain.model.CubeLut3D
import com.example.domain.model.PhotoColorMode
import com.example.domain.model.PhotoFilterPreset
import com.example.domain.model.VideoColorProfile
import com.example.config.CameraLabConfig
import com.example.domain.model.VideoFilterPreset
import com.example.whitebalance.WhiteBalanceController
import kotlin.math.ln

/**
 * Combined real-time and offline grading parameters passed to both GPU shader and CPU capture processor
 * so live preview and saved media match closely.
 */
data class ColorPipelineParams(
    val saturation: Float = 1.0f,
    val contrast: Float = 1.0f,
    val warmth: Float = 0.0f,
    val tint: Float = 0.0f,
    val exposureOffset: Float = 0.0f,
    val shadowTone: Float = 0.0f,
    val highlightTone: Float = 0.0f,
    val logStrength: Float = 0.0f,
    val shadowLift: Float = 0.0f,
    val highlightRollOff: Float = 0.0f,
    val glowAmount: Float = 0.0f,
    val isMonochrome: Boolean = false,
    val lut: CubeLut3D? = null,
    val lutIntensity: Float = 1.0f
) {
    val isIdentity: Boolean
        get() = saturation == 1.0f &&
            contrast == 1.0f &&
            warmth == 0.0f &&
            tint == 0.0f &&
            exposureOffset == 0.0f &&
            shadowTone == 0.0f &&
            highlightTone == 0.0f &&
            logStrength == 0.0f &&
            shadowLift == 0.0f &&
            highlightRollOff == 0.0f &&
            glowAmount == 0.0f &&
            !isMonochrome &&
            lut == null
}

object ColorMath {

    /**
     * Converts color temperature in Kelvin (2000K..10000K) to Camera2 RGGB channel gains
     * using calibrated WhiteBalanceController / CameraLabConfig.WhiteBalance multipliers
     * with anti-green Bayer compensation on cool temperatures.
     */
    fun kelvinToRggbGains(kelvin: Int): RggbChannelVector {
        val shift = WhiteBalanceController.kelvinToWarmCoolShift(kelvin)
        val m = CameraLabConfig.WhiteBalance.computeMultipliers(shift)
        return RggbChannelVector(m.red, m.greenEven, m.greenOdd, m.blue)
    }

    fun buildPhotoParams(
        colorMode: PhotoColorMode,
        filter: PhotoFilterPreset,
        filterIntensity: Float,
        lut: CubeLut3D?,
        lutIntensity: Float,
        colorIntensity: Float = 1.0f
    ): ColorPipelineParams {
        val c = colorIntensity.coerceIn(0f, 1f)
        val t = filterIntensity.coerceIn(0f, 1f)

        val cSat = 1f + (colorMode.saturation - 1f) * c
        val cCon = 1f + (colorMode.contrast - 1f) * c
        val fSat = 1f + (filter.saturation - 1f) * t
        val fCon = 1f + (filter.contrast - 1f) * t

        val monoFromColor = colorMode.isMonochrome && c > 0.5f
        val monoFromFilter = filter.isMonochrome && t > 0.5f
        val sat = if (monoFromColor || monoFromFilter) 0f else (cSat * fSat)

        return ColorPipelineParams(
            saturation = sat,
            contrast = cCon * fCon,
            warmth = colorMode.warmth * c + filter.warmth * t,
            tint = colorMode.tint * c + filter.tint * t,
            exposureOffset = filter.exposureOffset * t,
            shadowTone = filter.shadowTone * t,
            highlightTone = filter.highlightTone * t,
            glowAmount = filter.glowAmount * t,
            isMonochrome = monoFromColor || monoFromFilter,
            lut = lut,
            lutIntensity = lutIntensity.coerceIn(0f, 1f)
        )
    }

    fun buildVideoParams(
        profile: VideoColorProfile,
        filter: VideoFilterPreset,
        filterIntensity: Float,
        lut: CubeLut3D?,
        lutIntensity: Float,
        profileIntensity: Float = 1.0f
    ): ColorPipelineParams {
        val p = profileIntensity.coerceIn(0f, 1f)
        val t = filterIntensity.coerceIn(0f, 1f)

        val pSat = 1f + (profile.saturation - 1f) * p
        val pCon = 1f + (profile.contrast - 1f) * p
        val fSat = 1f + (filter.saturation - 1f) * t
        val fCon = 1f + (filter.contrast - 1f) * t
        val sat = if (filter.isMonochrome && t > 0.5f) 0f else (pSat * fSat)

        return ColorPipelineParams(
            saturation = sat,
            contrast = pCon * fCon,
            warmth = profile.warmth * p + filter.warmth * t,
            tint = filter.tint * t,
            exposureOffset = filter.exposureOffset * t,
            shadowTone = filter.shadowTone * t,
            highlightTone = filter.highlightTone * t,
            logStrength = profile.logStrength * p,
            shadowLift = profile.shadowLift * p,
            highlightRollOff = profile.highlightRollOff * p,
            glowAmount = filter.glowAmount * t,
            isMonochrome = filter.isMonochrome && t > 0.5f,
            lut = lut,
            lutIntensity = lutIntensity.coerceIn(0f, 1f)
        )
    }

    /**
     * Builds a hardware-accelerated Android ColorMatrix approximating ColorPipelineParams
     * (used on API 24-32 PreviewView and as a base fallback on all devices).
     */
    fun buildPreviewColorMatrix(params: ColorPipelineParams): android.graphics.ColorMatrix {
        val cm = android.graphics.ColorMatrix()

        // 1. Saturation / Monochrome
        val satMatrix = android.graphics.ColorMatrix()
        satMatrix.setSaturation(if (params.isMonochrome) 0f else params.saturation.coerceIn(0f, 2.2f))
        cm.postConcat(satMatrix)

        // 2. Contrast + Log Lift + Exposure Offset
        val logCompress = 1f - (params.shadowLift + params.highlightRollOff).coerceIn(0f, 0.4f)
        val effectiveContrast = (params.contrast * logCompress).coerceIn(0.4f, 2.0f)
        val baseOffset255 = (params.exposureOffset + params.shadowLift * 0.6f) * 255f
        val contrastTranslate = 128f * (1f - effectiveContrast) + baseOffset255

        val rBias = (params.warmth * 0.35f + params.tint * 0.15f + (params.highlightTone + params.shadowTone) * 0.12f) * 255f
        val gBias = (-params.tint * 0.20f) * 255f
        val bBias = (-params.warmth * 0.35f + params.tint * 0.15f - (params.highlightTone + params.shadowTone) * 0.12f) * 255f

        val toneMatrix = android.graphics.ColorMatrix(
            floatArrayOf(
                effectiveContrast, 0f, 0f, 0f, contrastTranslate + rBias,
                0f, effectiveContrast, 0f, 0f, contrastTranslate + gBias,
                0f, 0f, effectiveContrast, 0f, contrastTranslate + bBias,
                0f, 0f, 0f, 1f, 0f
            )
        )
        cm.postConcat(toneMatrix)

        // 3. Linear approximation of active 3D LUT when RuntimeShader (API 33+) is unavailable
        val lut = params.lut
        if (lut != null && params.lutIntensity > 0.01f) {
            val k = params.lutIntensity.coerceIn(0f, 1f)
            val blk = LutParser.applyTrilinear(lut, 0.1f, 0.1f, 0.1f, k)
            val wht = LutParser.applyTrilinear(lut, 0.9f, 0.9f, 0.9f, k)
            val redS = LutParser.applyTrilinear(lut, 0.8f, 0.2f, 0.2f, k)
            val grnS = LutParser.applyTrilinear(lut, 0.2f, 0.8f, 0.2f, k)
            val bluS = LutParser.applyTrilinear(lut, 0.2f, 0.2f, 0.8f, k)

            val rGain = ((redS[0] - blk[0]) / 0.7f).coerceIn(0.4f, 1.8f)
            val gGain = ((grnS[1] - blk[1]) / 0.7f).coerceIn(0.4f, 1.8f)
            val bGain = ((bluS[2] - blk[2]) / 0.7f).coerceIn(0.4f, 1.8f)

            val lutApprox = android.graphics.ColorMatrix(
                floatArrayOf(
                    rGain, 0f, 0f, 0f, (blk[0] - 0.1f * rGain) * 255f + (wht[0] - 0.9f) * 32f,
                    0f, gGain, 0f, 0f, (blk[1] - 0.1f * gGain) * 255f + (wht[1] - 0.9f) * 32f,
                    0f, 0f, bGain, 0f, (blk[2] - 0.1f * bGain) * 255f + (wht[2] - 0.9f) * 32f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
            cm.postConcat(lutApprox)
        }

        return cm
    }

    /**
     * Evaluates a single normalized RGB pixel through the identical math used in CameraGlRenderer.
     */
    fun processPixel(
        rIn: Float,
        gIn: Float,
        bIn: Float,
        params: ColorPipelineParams
    ): FloatArray {
        var r = (rIn + params.exposureOffset).coerceIn(0f, 1f)
        var g = (gIn + params.exposureOffset).coerceIn(0f, 1f)
        var b = (bIn + params.exposureOffset).coerceIn(0f, 1f)

        // Log Inspired / Flat shadow lift & highlight compression
        if (params.logStrength > 0f) {
            val k = 1f + params.logStrength * 7f
            val denom = ln(1f + k)
            val lr = ln(1f + k * r) / denom
            val lg = ln(1f + k * g) / denom
            val lb = ln(1f + k * b) / denom
            r = r + (lr - r) * params.logStrength
            g = g + (lg - g) * params.logStrength
            b = b + (lb - b) * params.logStrength
        }

        if (params.shadowLift != 0f || params.highlightRollOff != 0f) {
            val lift = params.shadowLift
            val hiRoll = params.highlightRollOff
            r = (r * (1f - lift - hiRoll) + lift).coerceIn(0f, 1f)
            g = (g * (1f - lift - hiRoll) + lift).coerceIn(0f, 1f)
            b = (b * (1f - lift - hiRoll) + lift).coerceIn(0f, 1f)
        }

        // Warmth & Tint
        r = (r + params.warmth * 0.35f + params.tint * 0.15f).coerceIn(0f, 1f)
        g = (g - params.tint * 0.20f).coerceIn(0f, 1f)
        b = (b - params.warmth * 0.35f + params.tint * 0.15f).coerceIn(0f, 1f)

        // Contrast around 0.5
        r = ((r - 0.5f) * params.contrast + 0.5f).coerceIn(0f, 1f)
        g = ((g - 0.5f) * params.contrast + 0.5f).coerceIn(0f, 1f)
        b = ((b - 0.5f) * params.contrast + 0.5f).coerceIn(0f, 1f)

        // Split toning
        val lum = (0.2126f * r + 0.7152f * g + 0.0722f * b).coerceIn(0f, 1f)
        if (params.shadowTone != 0f) {
            val w = (1f - lum).coerceIn(0f, 1f)
            r = (r + params.shadowTone * 0.25f * w).coerceIn(0f, 1f)
            b = (b - params.shadowTone * 0.25f * w).coerceIn(0f, 1f)
        }
        if (params.highlightTone != 0f) {
            val w = lum
            r = (r + params.highlightTone * 0.25f * w).coerceIn(0f, 1f)
            b = (b - params.highlightTone * 0.25f * w).coerceIn(0f, 1f)
        }

        // Saturation / Monochrome
        if (params.isMonochrome) {
            r = lum; g = lum; b = lum
        } else if (params.saturation != 1f) {
            val l2 = 0.2126f * r + 0.7152f * g + 0.0722f * b
            r = (l2 + (r - l2) * params.saturation).coerceIn(0f, 1f)
            g = (l2 + (g - l2) * params.saturation).coerceIn(0f, 1f)
            b = (l2 + (b - l2) * params.saturation).coerceIn(0f, 1f)
        }

        // Subtle highlight bloom / soft glow lift
        if (params.glowAmount > 0f && lum > 0.55f) {
            val boost = (lum - 0.55f) * params.glowAmount * 0.4f
            r = (r + boost).coerceIn(0f, 1f)
            g = (g + boost).coerceIn(0f, 1f)
            b = (b + boost).coerceIn(0f, 1f)
        }

        // 3D LUT trilinear grading
        val lut = params.lut
        if (lut != null && params.lutIntensity > 0f) {
            return LutParser.applyTrilinear(lut, r, g, b, params.lutIntensity)
        }

        return floatArrayOf(r, g, b)
    }

    /**
     * Subtle GCam-style natural filmic tone curve matching the CameraGlRenderer GLSL stage:
     * gentle lifted shadow toe, mild midtone S-curve contrast, and soft highlight roll-off.
     * Strictly monotonic across [0, 1] to prevent banding or clipping.
     */
    fun applyFilmicToneCurve(value: Float, strength: Float): Float {
        val s = strength.coerceIn(0f, 1f)
        val x = value.coerceIn(0f, 1f)
        if (s <= 0.001f) return x
        val inv = 1f - x
        val shadowLift = 0.036f * inv * inv * inv
        val smoothS = x * x * (3f - 2f * x)
        val sCurve = x + (smoothS - x) * 0.20f
        val hiExcess = ((x - 0.55f) / 0.45f).coerceIn(0f, 1f)
        val rollOff = 0.030f * hiExcess * hiExcess
        val curved = (sCurve + shadowLift - rollOff).coerceIn(0f, 1f)
        return x + (curved - x) * s
    }
}
