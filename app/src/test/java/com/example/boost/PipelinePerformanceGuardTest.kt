package com.example.boost

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PipelinePerformanceGuardTest {

    @Test
    fun estimateFreeHeapRatio_handlesNormalClampingAndNonPositiveMax() {
        assertEquals(0.25f, PipelinePerformanceGuard.estimateFreeHeapRatio(1000L, 750L), 0.001f)
        assertEquals(0f, PipelinePerformanceGuard.estimateFreeHeapRatio(1000L, 1500L), 0.001f)
        assertEquals(1f, PipelinePerformanceGuard.estimateFreeHeapRatio(1000L, -200L), 0.001f)
        assertEquals(0f, PipelinePerformanceGuard.estimateFreeHeapRatio(0L, 100L), 0.001f)
        assertEquals(0f, PipelinePerformanceGuard.estimateFreeHeapRatio(-500L, 100L), 0.001f)
    }

    @Test
    fun computeSafeWorkingSize_normalMemoryPreservesOrDownscalesAspectRatio() {
        val budget = MemoryBudget(
            maxWorkingLongEdgePx = 4096,
            lowMemoryLongEdgePx = 2560,
            minFreeHeapRatio = 0.22f
        )

        val fits = PipelinePerformanceGuard.computeSafeWorkingSize(4000, 3000, 0.50f, budget)
        assertEquals(4000, fits.targetWidth)
        assertEquals(3000, fits.targetHeight)
        assertFalse(fits.needsDownscale)
        assertFalse(fits.lowMemoryMode)

        val landscape = PipelinePerformanceGuard.computeSafeWorkingSize(8192, 4096, 0.50f, budget)
        assertEquals(4096, landscape.targetWidth)
        assertEquals(2048, landscape.targetHeight)
        assertTrue(landscape.needsDownscale)
        assertFalse(landscape.lowMemoryMode)

        val portrait = PipelinePerformanceGuard.computeSafeWorkingSize(3000, 6000, 0.22f, budget)
        assertEquals(2048, portrait.targetWidth)
        assertEquals(4096, portrait.targetHeight)
        assertTrue(portrait.needsDownscale)
        assertFalse(portrait.lowMemoryMode)
    }

    @Test
    fun computeSafeWorkingSize_lowMemoryDownscalesToLowMemoryEdge() {
        val budget = MemoryBudget(
            maxWorkingLongEdgePx = 4096,
            lowMemoryLongEdgePx = 2560,
            minFreeHeapRatio = 0.22f
        )

        val decision = PipelinePerformanceGuard.computeSafeWorkingSize(5120, 3840, 0.10f, budget)
        assertTrue(decision.lowMemoryMode)
        assertTrue(decision.needsDownscale)
        assertEquals(2560, decision.targetWidth)
        assertEquals(1920, decision.targetHeight)
    }

    @Test
    fun computeSafeWorkingSize_tinyAndInvalidDimensionsNeverCrash() {
        val zero = PipelinePerformanceGuard.computeSafeWorkingSize(0, 0, 0.5f)
        assertEquals(0, zero.targetWidth)
        assertEquals(0, zero.targetHeight)
        assertFalse(zero.needsDownscale)

        val negative = PipelinePerformanceGuard.computeSafeWorkingSize(-10, 500, Float.NaN)
        assertEquals(0, negative.targetWidth)
        assertEquals(500, negative.targetHeight)
        assertFalse(negative.needsDownscale)
        assertTrue(negative.lowMemoryMode)

        val tiny = PipelinePerformanceGuard.computeSafeWorkingSize(1, 1, 0.05f)
        assertEquals(1, tiny.targetWidth)
        assertEquals(1, tiny.targetHeight)
        assertFalse(tiny.needsDownscale)
        assertTrue(tiny.lowMemoryMode)
    }
}
