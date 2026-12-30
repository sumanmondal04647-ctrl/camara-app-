package com.example.boost

import android.graphics.Bitmap
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Heap-aware working-resolution budget for photo processing pipelines.
 */
data class MemoryBudget(
    val maxWorkingLongEdgePx: Int = 4096,
    val lowMemoryLongEdgePx: Int = 2560,
    val minFreeHeapRatio: Float = 0.22f
)

/**
 * Safe target bitmap dimensions computed from available JVM heap headroom.
 */
data class ResizeDecision(
    val targetWidth: Int,
    val targetHeight: Int,
    val needsDownscale: Boolean,
    val lowMemoryMode: Boolean
)

/**
 * Lightweight memory and OOM guard that clamps working bitmap sizes while preserving
 * aspect ratio. Never recycles caller-owned input bitmaps.
 */
object PipelinePerformanceGuard {

    /**
     * Pure-Kotlin planner suitable for JVM unit testing.
     */
    fun computeSafeWorkingSize(
        width: Int,
        height: Int,
        freeHeapRatio: Float,
        budget: MemoryBudget = MemoryBudget()
    ): ResizeDecision {
        val safeFree = if (freeHeapRatio.isFinite()) freeHeapRatio.coerceIn(0f, 1f) else 0f
        val minRatio = if (budget.minFreeHeapRatio.isFinite()) {
            budget.minFreeHeapRatio.coerceIn(0f, 1f)
        } else {
            0.22f
        }
        val lowMemoryMode = safeFree < minRatio
        if (width <= 0 || height <= 0) {
            return ResizeDecision(
                targetWidth = width.coerceAtLeast(0),
                targetHeight = height.coerceAtLeast(0),
                needsDownscale = false,
                lowMemoryMode = lowMemoryMode
            )
        }

        val maxEdge = (
            if (lowMemoryMode) budget.lowMemoryLongEdgePx else budget.maxWorkingLongEdgePx
            ).coerceAtLeast(1)
        val longEdge = max(width, height)
        if (longEdge <= maxEdge) {
            return ResizeDecision(
                targetWidth = width,
                targetHeight = height,
                needsDownscale = false,
                lowMemoryMode = lowMemoryMode
            )
        }

        val scale = maxEdge.toFloat() / longEdge.toFloat()
        val targetW = (width * scale).roundToInt().coerceIn(1, maxEdge)
        val targetH = (height * scale).roundToInt().coerceIn(1, maxEdge)
        return ResizeDecision(
            targetWidth = targetW,
            targetHeight = targetH,
            needsDownscale = targetW < width || targetH < height,
            lowMemoryMode = lowMemoryMode
        )
    }

    /**
     * Returns estimated free heap fraction in 0f..1f, or 0f if [maxMemoryBytes] is non-positive.
     */
    fun estimateFreeHeapRatio(maxMemoryBytes: Long, usedMemoryBytes: Long): Float {
        if (maxMemoryBytes <= 0L) return 0f
        val safeUsed = usedMemoryBytes.coerceAtLeast(0L)
        val free = (maxMemoryBytes - safeUsed).coerceAtLeast(0L)
        return (free.toDouble() / maxMemoryBytes.toDouble()).toFloat().coerceIn(0f, 1f)
    }

    /**
     * Reads current JVM runtime heap headroom as a fraction in 0f..1f.
     */
    fun currentFreeHeapRatio(): Float {
        val runtime = Runtime.getRuntime()
        val maxBytes = runtime.maxMemory()
        val usedBytes = (runtime.totalMemory() - runtime.freeMemory()).coerceAtLeast(0L)
        return estimateFreeHeapRatio(maxBytes, usedBytes)
    }

    /**
     * Returns [source] untouched if recycled, tiny, or already within the memory budget;
     * otherwise returns a filtered downscaled copy without recycling [source].
     */
    fun ensureSafeWorkingBitmap(
        source: Bitmap,
        budget: MemoryBudget = MemoryBudget()
    ): Bitmap {
        if (source.isRecycled || source.width <= 1 || source.height <= 1) {
            return source
        }
        val decision = computeSafeWorkingSize(
            width = source.width,
            height = source.height,
            freeHeapRatio = currentFreeHeapRatio(),
            budget = budget
        )
        if (!decision.needsDownscale) {
            return source
        }
        return runCatching {
            Bitmap.createScaledBitmap(source, decision.targetWidth, decision.targetHeight, true)
        }.getOrElse { android.util.Log.w("LucumGuard", "Downscale failed", it); source }
    }
}
