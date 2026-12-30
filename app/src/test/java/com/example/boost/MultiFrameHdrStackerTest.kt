package com.example.boost

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class MultiFrameHdrStackerTest {

    private fun argb(a: Int, r: Int, g: Int, b: Int): Int {
        return ((a and 0xFF) shl 24) or
            ((r and 0xFF) shl 16) or
            ((g and 0xFF) shl 8) or
            (b and 0xFF)
    }

    private fun red(p: Int): Int = (p shr 16) and 0xFF
    private fun green(p: Int): Int = (p shr 8) and 0xFF
    private fun blue(p: Int): Int = p and 0xFF
    private fun alpha(p: Int): Int = (p ushr 24) and 0xFF

    @Test
    fun emptyAndSingleFrame_behaveSafely() {
        val emptyOut = MultiFrameHdrStacker.mergeArgbFrames(emptyList(), 2, 2)
        assertEquals(0, emptyOut.size)

        val ref = intArrayOf(argb(255, 40, 80, 120))
        val singleOut = MultiFrameHdrStacker.mergeArgbFrames(listOf(ref), 1, 1)
        assertNotSame(ref, singleOut)
        assertEquals(ref[0], singleOut[0])
    }

    @Test
    fun mergeArgbFrames_reducesSmallNoiseAndPreservesAlpha() {
        val trueValue = 128
        val frames = listOf(
            intArrayOf(argb(255, 138, 118, 136)),
            intArrayOf(argb(255, 118, 138, 120)),
            intArrayOf(argb(255, 126, 130, 128)),
            intArrayOf(argb(255, 130, 126, 128))
        )
        val out = MultiFrameHdrStacker.mergeArgbFrames(
            frames = frames,
            width = 1,
            height = 1,
            config = StackConfig(motionRejectThreshold = 26f, shadowLiftGain = 0f)
        )
        val p = out[0]
        assertEquals(255, alpha(p))
        assertTrue(abs(red(p) - trueValue) < abs(red(frames[0][0]) - trueValue))
        assertTrue(abs(green(p) - trueValue) < abs(green(frames[0][0]) - trueValue))
        assertTrue(abs(blue(p) - trueValue) < abs(blue(frames[0][0]) - trueValue))
    }

    @Test
    fun mergeArgbFrames_rejectsLargeMotionGhosting() {
        val ref = intArrayOf(argb(255, 120, 120, 120))
        val moving = intArrayOf(argb(255, 20, 20, 20))
        val out = MultiFrameHdrStacker.mergeArgbFrames(
            frames = listOf(ref, moving),
            width = 1,
            height = 1,
            config = StackConfig(motionRejectThreshold = 26f, shadowLiftGain = 0f)
        )
        assertEquals(ref[0], out[0])
    }

    @Test
    fun mergeArgbFrames_protectsNearClippingHighlights() {
        val ref = intArrayOf(argb(255, 250, 250, 250))
        val darker = intArrayOf(argb(255, 210, 210, 210))
        val out = MultiFrameHdrStacker.mergeArgbFrames(
            frames = listOf(ref, darker),
            width = 1,
            height = 1,
            config = StackConfig(
                motionRejectThreshold = 26f,
                highlightProtectWeight = 0.45f,
                shadowLiftGain = 0f
            )
        )
        val r = red(out[0])
        assertTrue(r < 250)
        assertTrue(r > 210)
    }

    @Test
    fun mergeArgbFrames_appliesSubtleShadowLiftWithinValidBounds() {
        val frames = listOf(
            intArrayOf(argb(255, 36, 36, 36), argb(255, 0, 0, 0), argb(255, 255, 255, 255)),
            intArrayOf(argb(255, 36, 36, 36), argb(255, 0, 0, 0), argb(255, 255, 255, 255))
        )
        val noLift = MultiFrameHdrStacker.mergeArgbFrames(
            frames = frames,
            width = 3,
            height = 1,
            config = StackConfig(shadowLiftGain = 0f)
        )
        val withLift = MultiFrameHdrStacker.mergeArgbFrames(
            frames = frames,
            width = 3,
            height = 1,
            config = StackConfig(shadowLiftGain = 0.12f)
        )
        assertTrue(red(withLift[0]) > red(noLift[0]))
        assertEquals(0, red(withLift[1]))
        assertEquals(255, red(withLift[2]))
        for (p in withLift) {
            assertTrue(red(p) in 0..255)
            assertTrue(green(p) in 0..255)
            assertTrue(blue(p) in 0..255)
        }
    }
}
