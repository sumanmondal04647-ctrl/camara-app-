package com.example.domain.model

/**
 * Five modern pro composition grid overlays available in the Settings sheet
 * and synchronized with the top-left quick grid toggle.
 */
enum class GridStyle(val label: String) {
    OFF("Off"),
    RULE_OF_THIRDS("3\u00D73"),
    GOLDEN_RATIO("Golden"),
    FOUR_BY_FOUR("4\u00D74"),
    CENTER_CROSS("Cross")
}

/**
 * Pure geometry record for a single line segment in view coordinates.
 */
data class GridLineSegment(
    val startX: Float,
    val startY: Float,
    val endX: Float,
    val endY: Float
)

/**
 * Pure rectangle describing the active viewfinder frame inside the screen bounds.
 */
data class GridFrameRect(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float
) {
    val right: Float get() = left + width
    val bottom: Float get() = top + height
    val centerX: Float get() = left + width * 0.5f
    val centerY: Float get() = top + height * 0.5f
}

/**
 * Pure, unit-testable helper for grid line coordinates, active aspect-ratio frame bounds,
 * and quick-toggle synchronization between [GridStyle.OFF] and the last active grid style.
 */
object GridGeometryHelper {

    const val PHI_MINOR = 0.382f
    const val PHI_MAJOR = 0.618f

    fun verticalFractions(style: GridStyle): List<Float> = when (style) {
        GridStyle.RULE_OF_THIRDS -> listOf(1f / 3f, 2f / 3f)
        GridStyle.GOLDEN_RATIO -> listOf(PHI_MINOR, PHI_MAJOR)
        GridStyle.FOUR_BY_FOUR -> listOf(0.25f, 0.50f, 0.75f)
        GridStyle.CENTER_CROSS,
        GridStyle.OFF -> emptyList()
    }

    fun horizontalFractions(style: GridStyle): List<Float> = verticalFractions(style)

    /**
     * Generates the 4 minimalist arms of the center crosshair leaving a clean [centerGapPx] gap
     * around ([centerX], [centerY]).
     */
    fun computeCenterCrossArms(
        centerX: Float,
        centerY: Float,
        armLengthPx: Float,
        centerGapPx: Float
    ): List<GridLineSegment> {
        val halfGap = centerGapPx.coerceAtLeast(0f) * 0.5f
        val arm = armLengthPx.coerceAtLeast(0f)
        return listOf(
            // Left arm
            GridLineSegment(centerX - halfGap - arm, centerY, centerX - halfGap, centerY),
            // Right arm
            GridLineSegment(centerX + halfGap, centerY, centerX + halfGap + arm, centerY),
            // Top arm
            GridLineSegment(centerX, centerY - halfGap - arm, centerX, centerY - halfGap),
            // Bottom arm
            GridLineSegment(centerX, centerY + halfGap, centerX, centerY + halfGap + arm)
        )
    }

    /**
     * Computes the active frame rectangle inside [viewWidth] x [viewHeight], strictly respecting
     * the selected photo [CaptureAspectRatio] or 16:9 video frame oriented to match the viewport.
     */
    fun computeActiveFrameRect(
        viewWidth: Float,
        viewHeight: Float,
        aspectRatio: CaptureAspectRatio,
        isVideoMode: Boolean
    ): GridFrameRect {
        if (viewWidth <= 0f || viewHeight <= 0f) {
            return GridFrameRect(0f, 0f, 0f, 0f)
        }
        val targetRatio = when {
            isVideoMode -> orientationAwareRatio(viewWidth, viewHeight, 16f, 9f)
            aspectRatio == CaptureAspectRatio.FULL ||
                aspectRatio.ratioWidth <= 0 ||
                aspectRatio.ratioHeight <= 0 -> {
                return GridFrameRect(0f, 0f, viewWidth, viewHeight)
            }
            else -> aspectRatio.ratioWidth.toFloat() / aspectRatio.ratioHeight.toFloat()
        }

        val currentRatio = viewWidth / viewHeight
        val boxW: Float
        val boxH: Float
        if (currentRatio > targetRatio) {
            boxH = viewHeight
            boxW = viewHeight * targetRatio
        } else {
            boxW = viewWidth
            boxH = viewWidth / targetRatio
        }
        val left = (viewWidth - boxW) * 0.5f
        val top = (viewHeight - boxH) * 0.5f
        return GridFrameRect(left = left, top = top, width = boxW, height = boxH)
    }

    private fun orientationAwareRatio(
        viewWidth: Float,
        viewHeight: Float,
        longSide: Float,
        shortSide: Float
    ): Float = if (viewWidth >= viewHeight) {
        longSide / shortSide
    } else {
        shortSide / longSide
    }

    /**
     * Quick grid toggle transition:
     * - When any grid is active, switches to [GridStyle.OFF] and remembers it as last active.
     * - When currently [GridStyle.OFF], restores [lastActive] (falling back to [GridStyle.RULE_OF_THIRDS]).
     */
    fun toggleQuickGrid(current: GridStyle, lastActive: GridStyle): Pair<GridStyle, GridStyle> {
        return if (current != GridStyle.OFF) {
            GridStyle.OFF to current
        } else {
            val restored = if (lastActive == GridStyle.OFF) GridStyle.RULE_OF_THIRDS else lastActive
            restored to restored
        }
    }

    fun resolveLastActive(previousLastActive: GridStyle, newlySelected: GridStyle): GridStyle {
        return when {
            newlySelected != GridStyle.OFF -> newlySelected
            previousLastActive != GridStyle.OFF -> previousLastActive
            else -> GridStyle.RULE_OF_THIRDS
        }
    }
}

/**
 * Pure helper for the minimalist virtual horizon leveler:
 * handles angle normalization, low-pass smoothing, and ±1° level threshold detection.
 */
object HorizonLevelHelper {
    const val LEVEL_THRESHOLD_DEGREES = 1.0f
    const val DEFAULT_SMOOTHING_ALPHA = 0.18f

    fun normalizeRollDegrees(rawDegrees: Float): Float {
        var d = rawDegrees % 360f
        if (d > 180f) d -= 360f
        if (d < -180f) d += 360f
        return d
    }

    fun isLevel(rollDegrees: Float, thresholdDegrees: Float = LEVEL_THRESHOLD_DEGREES): Boolean {
        return kotlin.math.abs(normalizeRollDegrees(rollDegrees)) <= thresholdDegrees
    }

    fun smoothRollDegrees(
        previousDegrees: Float,
        targetDegrees: Float,
        alpha: Float = DEFAULT_SMOOTHING_ALPHA
    ): Float {
        val prev = normalizeRollDegrees(previousDegrees)
        val delta = normalizeRollDegrees(targetDegrees - prev)
        return normalizeRollDegrees(prev + delta * alpha.coerceIn(0.01f, 1f))
    }
}
