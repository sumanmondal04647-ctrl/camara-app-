package com.example.bokeh

import com.example.config.CameraLabConfig
import kotlin.math.abs
import kotlin.math.min

/**
 * Pure-Kotlin optical math helpers for depth-aware portrait bokeh.
 * Depth convention: 1f = near, 0f = far.
 * Alpha convention: 1f = subject, 0f = background.
 */
object DepthBokehMath {

    private const val MIN_FOCAL_BAND_HALF_WIDTH = 0.06f
    private const val MAX_FOCAL_BAND_HALF_WIDTH = 0.42f
    private const val DEFAULT_FOCAL_DEPTH = 0.75f
    private const val COC_TRANSITION_WIDTH = 0.45f
    private const val ALPHA_EDGE_LOW = 0.15f
    private const val ALPHA_EDGE_HIGH = 0.85f
    private const val APERTURE_FLOOR_WEIGHT = 0.30f
    private const val COC_WEIGHT = 0.70f
    private const val REFERENCE_SHORT_EDGE_PX = 1080f
    private const val MIN_RESOLUTION_SCALE = 0.35f
    private const val MAX_RESOLUTION_SCALE = 1.5f
    private const val MAX_RADIUS_CAP_MULTIPLIER = 1.5f

    /**
     * Clamped Hermite smoothstep mapping [edge0..edge1] -> [0f..1f].
     */
    fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        if (!x.isFinite()) return 0f
        if (edge1 <= edge0) {
            return if (x >= edge1) 1f else 0f
        }
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /**
     * Computes half-width of the in-focus depth band from f-stop.
     * Wide aperture (f/1.4, blurFactor=1f) -> 0.06f; narrow (f/16, blurFactor=0f) -> 0.42f.
     */
    fun focalBandHalfWidth(fStop: Float): Float {
        val blurFactor = CameraLabConfig.Aperture.fStopToBlurFactor(fStop)
        return MAX_FOCAL_BAND_HALF_WIDTH +
            (MIN_FOCAL_BAND_HALF_WIDTH - MAX_FOCAL_BAND_HALF_WIDTH) * blurFactor
    }

    /**
     * Estimates focal plane depth as the mask-weighted mean depth over pixels where
     * subjectMask >= threshold. Falls back to 0.75f when no qualifying pixels exist.
     */
    fun estimateFocalDepthFromMask(
        subjectMask: FloatArray,
        depthMap: FloatArray,
        threshold: Float = 0.5f
    ): Float {
        val count = min(subjectMask.size, depthMap.size)
        if (count == 0) return DEFAULT_FOCAL_DEPTH

        var weightedSum = 0.0
        var weightTotal = 0.0
        for (i in 0 until count) {
            val mask = subjectMask[i]
            val depth = depthMap[i]
            if (mask.isFinite() && depth.isFinite() && mask >= threshold) {
                val clampedDepth = depth.coerceIn(0f, 1f)
                weightedSum += clampedDepth.toDouble() * mask.toDouble()
                weightTotal += mask.toDouble()
            }
        }
        if (weightTotal <= 1e-6) return DEFAULT_FOCAL_DEPTH
        return (weightedSum / weightTotal).toFloat().coerceIn(0f, 1f)
    }

    /**
     * Computes optical Circle of Confusion factor in [0f..1f].
     * Returns 0f inside the focal band; outside it transitions smoothly scaled by
     * distance-adjusted aperture blur strength.
     */
    fun computeCircleOfConfusion(
        pixelDepth: Float,
        focalDepth: Float,
        fStop: Float,
        distanceMeters: Float? = null
    ): Float {
        if (!pixelDepth.isFinite() || !focalDepth.isFinite()) return 0f
        val halfBand = focalBandHalfWidth(fStop)
        val delta = abs(pixelDepth.coerceIn(0f, 1f) - focalDepth.coerceIn(0f, 1f))
        if (delta <= halfBand) return 0f
        val outerEdge = min(1f, halfBand + COC_TRANSITION_WIDTH)
        val ramp = smoothstep(halfBand, outerEdge, delta)
        val strength = CameraLabConfig.Aperture.distanceAdjustedBlurFactor(fStop, distanceMeters)
        return (ramp * strength).coerceIn(0f, 1f)
    }

    /**
     * Computes final per-pixel bokeh blur weight in [0f..1f] combining subject alpha
     * matting and optional depth-based Circle of Confusion.
     */
    fun computePixelBlurWeight(
        alpha: Float,
        depth: Float?,
        focalDepth: Float,
        fStop: Float,
        distanceMeters: Float? = null
    ): Float {
        val safeAlpha = if (alpha.isFinite()) alpha.coerceIn(0f, 1f) else 0f
        val bg = 1f - smoothstep(ALPHA_EDGE_LOW, ALPHA_EDGE_HIGH, safeAlpha)
        val apertureStrength = CameraLabConfig.Aperture.distanceAdjustedBlurFactor(fStop, distanceMeters)
        if (depth == null) {
            return (bg * apertureStrength).coerceIn(0f, 1f)
        }
        val coc = computeCircleOfConfusion(depth, focalDepth, fStop, distanceMeters)
        return (bg * (APERTURE_FLOOR_WEIGHT * apertureStrength + COC_WEIGHT * coc)).coerceIn(0f, 1f)
    }

    /**
     * Converts normalized blur weight and f-stop into a resolution-scaled blur radius in pixels,
     * capped at MAX_BLUR_RADIUS_PX * 1.5f.
     */
    fun computeBlurRadiusPx(
        weight: Float,
        fStop: Float,
        shortEdgePx: Int
    ): Float {
        val safeWeight = if (weight.isFinite()) weight.coerceIn(0f, 1f) else 0f
        val resolutionScale = (shortEdgePx / REFERENCE_SHORT_EDGE_PX)
            .coerceIn(MIN_RESOLUTION_SCALE, MAX_RESOLUTION_SCALE)
        val baseRadius = CameraLabConfig.Aperture.fStopToBlurRadiusPx(fStop)
        val maxCap = CameraLabConfig.Aperture.MAX_BLUR_RADIUS_PX * MAX_RADIUS_CAP_MULTIPLIER
        return (baseRadius * resolutionScale * safeWeight).coerceIn(0f, maxCap)
    }
}
