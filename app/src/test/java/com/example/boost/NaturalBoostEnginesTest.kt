package com.example.boost

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class NaturalBoostEnginesTest {

    private fun argb(a: Int, r: Int, g: Int, b: Int): Int {
        return ((a and 0xFF) shl 24) or
            ((r and 0xFF) shl 16) or
            ((g and 0xFF) shl 8) or
            (b and 0xFF)
    }

    private fun alpha(p: Int): Int = (p ushr 24) and 0xFF
    private fun red(p: Int): Int = (p ushr 16) and 0xFF
    private fun green(p: Int): Int = (p ushr 8) and 0xFF
    private fun blue(p: Int): Int = p and 0xFF

    private val identity2x2x2Cube = """
        # Identity 2x2x2 3D LUT
        TITLE "IdentityTest"
        LUT_3D_SIZE 2

        0.0 0.0 0.0
        1.0 0.0 0.0
        0.0 1.0 0.0
        1.0 1.0 0.0
        0.0 0.0 1.0
        1.0 0.0 1.0
        0.0 1.0 1.0
        1.0 1.0 1.0
    """.trimIndent()

    @Test
    fun computeZoomPlan_clampsMapsTiersAndRestrains4xDetail() {
        val low = NaturalZoomEngine.computeZoomPlan(1000, 800, 0.5f)
        assertEquals(1.0f, low.clampedZoom, 0.001f)
        assertEquals(ZoomTier.NATIVE_1X, low.tier)
        assertEquals(0f, low.detailRecoveryStrength, 0.001f)

        val sweet = NaturalZoomEngine.computeZoomPlan(1000, 800, 2.5f)
        assertEquals(2.5f, sweet.clampedZoom, 0.001f)
        assertEquals(ZoomTier.SWEET_SPOT_2X_3X, sweet.tier)

        val maxClamped = NaturalZoomEngine.computeZoomPlan(1000, 800, 9.0f)
        assertEquals(4.0f, maxClamped.clampedZoom, 0.001f)
        assertEquals(ZoomTier.RESTRAINED_4X, maxClamped.tier)
        assertTrue(maxClamped.detailRecoveryStrength < sweet.detailRecoveryStrength)
    }

    @Test
    fun resampleBicubicArgb_returnsExpectedSizeAndPreservesSolidColor() {
        val solid = argb(200, 72, 144, 216)
        val src = IntArray(4 * 4) { solid }
        val dst = NaturalZoomEngine.resampleBicubicArgb(src, 4, 4, 8, 6)
        assertEquals(8 * 6, dst.size)
        for (pixel in dst) {
            assertEquals(solid, pixel)
        }
    }

    @Test
    fun sharpenArgb_leavesFlatPixelsAloneAndEnhancesStepEdgeWithinClamp() {
        val w = 6
        val h = 5
        val flat = IntArray(w * h) { idx ->
            val v = 120 + (idx % 2)
            argb(255, v, v, v)
        }
        val flatOut = EdgeAwareSharpenEngine.sharpenArgb(flat, w, h)
        assertArrayEquals(flat, flatOut)

        val step = IntArray(w * h) { idx ->
            val x = idx % w
            val v = if (x < 3) 40 else 220
            argb(255, v, v, v)
        }
        val cfg = SharpenConfig(
            strength = 0.5f,
            edgeLowThreshold = 10f,
            edgeHighThreshold = 36f,
            haloClampLimit = 18f
        )
        val stepOut = EdgeAwareSharpenEngine.sharpenArgb(step, w, h, cfg)
        val darkIdx = 2 * w + 2
        val brightIdx = 2 * w + 3

        assertTrue(red(stepOut[darkIdx]) < red(step[darkIdx]))
        assertTrue(red(stepOut[brightIdx]) > red(step[brightIdx]))
        assertTrue(abs(red(stepOut[darkIdx]) - red(step[darkIdx])) <= cfg.haloClampLimit.toInt())
        assertTrue(abs(red(stepOut[brightIdx]) - red(step[brightIdx])) <= cfg.haloClampLimit.toInt())
        assertEquals(255, alpha(stepOut[darkIdx]))
        assertEquals(255, alpha(stepOut[brightIdx]))
    }

    @Test
    fun parseCubeLut_parsesValidCubeAndRejectsMalformedInput() {
        val lut = NaturalLutColorEngine.parseCubeLut(identity2x2x2Cube)
        assertNotNull(lut)
        assertEquals(2, lut!!.size)
        assertEquals(24, lut.rgbTable.size)
        assertTrue(lut.isValid())

        assertNull(NaturalLutColorEngine.parseCubeLut(""))
        assertNull(NaturalLutColorEngine.parseCubeLut("LUT_3D_SIZE 1\n0 0 0"))
        assertNull(NaturalLutColorEngine.parseCubeLut("LUT_3D_SIZE 2\n0 0 0\n1 1 1"))
        assertNull(NaturalLutColorEngine.parseCubeLut("LUT_3D_SIZE 2\nbad line here"))
    }

    @Test
    fun applyColorGradeArgb_identityLutPreservesPixelsAndMonoFilmIsNeutral() {
        val lut = NaturalLutColorEngine.parseCubeLut(identity2x2x2Cube)!!
        val pixels = intArrayOf(
            argb(180, 25, 110, 210),
            argb(255, 220, 80, 40)
        )

        val lutOut = NaturalLutColorEngine.applyColorGradeArgb(
            pixels,
            ColorGradeConfig(profile = NaturalColorProfile.TRUE_TONE, intensity = 1.0f, customLut = lut)
        )
        assertArrayEquals(pixels, lutOut)

        val monoOut = NaturalLutColorEngine.applyColorGradeArgb(
            pixels,
            ColorGradeConfig(profile = NaturalColorProfile.MONO_FILM, intensity = 1.0f)
        )
        for (i in pixels.indices) {
            assertEquals(alpha(pixels[i]), alpha(monoOut[i]))
            assertEquals(red(monoOut[i]), green(monoOut[i]))
            assertEquals(green(monoOut[i]), blue(monoOut[i]))
        }
    }

    @Test
    fun applyColorGradeArgb_standardOrZeroIntensityAreNoOps() {
        val pixels = intArrayOf(
            argb(255, 30, 90, 150),
            argb(128, 200, 120, 60)
        )

        val standardOut = NaturalLutColorEngine.applyColorGradeArgb(
            pixels,
            ColorGradeConfig(profile = NaturalColorProfile.STANDARD, intensity = 1.0f, customLut = null)
        )
        assertNotSame(pixels, standardOut)
        assertArrayEquals(pixels, standardOut)

        val zeroOut = NaturalLutColorEngine.applyColorGradeArgb(
            pixels,
            ColorGradeConfig(profile = NaturalColorProfile.CINEMATIC_SOFT, intensity = 0f)
        )
        assertNotSame(pixels, zeroOut)
        assertArrayEquals(pixels, zeroOut)
    }
}
