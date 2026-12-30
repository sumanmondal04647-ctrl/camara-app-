package com.example.bokeh

import com.example.config.CameraLabConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DepthBokehMathTest {

    @Test
    fun smoothstep_clampsAndEvaluatesMidpoint() {
        val eps = 1e-4f
        assertEquals(0f, DepthBokehMath.smoothstep(0.2f, 0.8f, 0.0f), eps)
        assertEquals(0f, DepthBokehMath.smoothstep(0.2f, 0.8f, 0.2f), eps)
        assertEquals(0.5f, DepthBokehMath.smoothstep(0.2f, 0.8f, 0.5f), eps)
        assertEquals(1f, DepthBokehMath.smoothstep(0.2f, 0.8f, 0.8f), eps)
        assertEquals(1f, DepthBokehMath.smoothstep(0.2f, 0.8f, 1.5f), eps)
    }

    @Test
    fun focalBandHalfWidth_isNarrowerAtWideAperture() {
        val wide = DepthBokehMath.focalBandHalfWidth(1.4f)
        val narrow = DepthBokehMath.focalBandHalfWidth(16.0f)
        assertTrue(wide < narrow)
        assertEquals(0.06f, wide, 1e-3f)
        assertEquals(0.42f, narrow, 1e-3f)
    }

    @Test
    fun estimateFocalDepthFromMask_computesWeightedMeanAndFallback() {
        val mask = floatArrayOf(0.1f, 0.6f, 0.9f, 0.4f)
        val depth = floatArrayOf(0.1f, 0.8f, 0.6f, 0.2f)
        val expected = (0.6f * 0.8f + 0.9f * 0.6f) / (0.6f + 0.9f)
        assertEquals(expected, DepthBokehMath.estimateFocalDepthFromMask(mask, depth), 1e-4f)

        assertEquals(0.75f, DepthBokehMath.estimateFocalDepthFromMask(floatArrayOf(), floatArrayOf()), 1e-4f)
        val bgOnly = floatArrayOf(0.0f, 0.2f, 0.49f)
        val bgDepth = floatArrayOf(0.1f, 0.2f, 0.3f)
        assertEquals(0.75f, DepthBokehMath.estimateFocalDepthFromMask(bgOnly, bgDepth), 1e-4f)
    }

    @Test
    fun computeCircleOfConfusion_respectsFocalBandDeltaAndAperture() {
        val focal = 0.8f
        val inside = DepthBokehMath.computeCircleOfConfusion(0.78f, focal, 1.4f)
        assertEquals(0f, inside, 1e-5f)

        val nearBg = DepthBokehMath.computeCircleOfConfusion(0.60f, focal, 1.4f)
        val farBg = DepthBokehMath.computeCircleOfConfusion(0.10f, focal, 1.4f)
        assertTrue(nearBg > 0f)
        assertTrue(farBg > nearBg)

        val stoppedDown = DepthBokehMath.computeCircleOfConfusion(0.10f, focal, 8.0f)
        assertTrue(farBg > stoppedDown)
    }

    @Test
    fun computePixelBlurWeight_protectsSubjectAndFallsBackWithoutDepth() {
        val sharpSubject = DepthBokehMath.computePixelBlurWeight(
            alpha = 1.0f,
            depth = 0.05f,
            focalDepth = 0.8f,
            fStop = 1.4f
        )
        assertEquals(0f, sharpSubject, 1e-5f)

        val farBg = DepthBokehMath.computePixelBlurWeight(
            alpha = 0.0f,
            depth = 0.05f,
            focalDepth = 0.8f,
            fStop = 1.4f
        )
        val nearBg = DepthBokehMath.computePixelBlurWeight(
            alpha = 0.0f,
            depth = 0.65f,
            focalDepth = 0.8f,
            fStop = 1.4f
        )
        assertTrue(farBg > nearBg)

        val noDepth = DepthBokehMath.computePixelBlurWeight(
            alpha = 0.0f,
            depth = null,
            focalDepth = 0.8f,
            fStop = 2.8f
        )
        assertEquals(CameraLabConfig.Aperture.distanceAdjustedBlurFactor(2.8f, null), noDepth, 1e-4f)
    }

    @Test
    fun computeBlurRadiusPx_scalesWithResolutionAndRespectsCap() {
        val small = DepthBokehMath.computeBlurRadiusPx(weight = 1.0f, fStop = 1.4f, shortEdgePx = 720)
        val fullHd = DepthBokehMath.computeBlurRadiusPx(weight = 1.0f, fStop = 1.4f, shortEdgePx = 1080)
        val highRes = DepthBokehMath.computeBlurRadiusPx(weight = 1.0f, fStop = 1.4f, shortEdgePx = 4000)

        assertTrue(small < fullHd)
        assertTrue(fullHd < highRes)
        val maxCap = CameraLabConfig.Aperture.MAX_BLUR_RADIUS_PX * 1.5f
        assertTrue(highRes <= maxCap)
    }
}
