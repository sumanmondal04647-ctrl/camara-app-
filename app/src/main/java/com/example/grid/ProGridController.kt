package com.example.grid

import com.example.config.CameraLabConfig
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

/**
 * Pure-Kotlin state and geometry controller for the Pro Grid overlay system,
 * backed by CameraLabConfig.GridStyle, CameraLabConfig.GridOverlayState, and
 * CameraLabConfig.Grid.
 *
 * Supports:
 * - Single-tap toggle: OFF <-> lastActiveStyle (default GRID_3X3)
 * - Long-press style selection: 3x3, 4x4, 2 mirrored Golden Ratio orientations
 * - Unified Horizon/Level toggle (reconciles legacy Level vs Horizon flags)
 * - Center Mark toggle
 * - Normalized [0..1] lines and quarter-ellipse Golden Spiral arc descriptors
 */
class ProGridController(
    initialState: CameraLabConfig.GridOverlayState = CameraLabConfig.GridOverlayState()
) {
    data class NormalizedLine(
        val x1: Float,
        val y1: Float,
        val x2: Float,
        val y2: Float
    )

    /**
     * Quarter-ellipse arc in normalized [0..1] canvas coordinates:
     * Bounding rectangle = (rectLeft, rectTop) to (rectLeft + rectWidth, rectTop + rectHeight).
     * Positive sweepAngle is always 90 degrees clockwise (Compose Canvas.drawArc convention).
     */
    data class NormalizedArc(
        val rectLeft: Float,
        val rectTop: Float,
        val rectWidth: Float,
        val rectHeight: Float,
        val startAngleDeg: Float,
        val sweepAngleDeg: Float = 90f
    )

    private val stateRef = AtomicReference(normalizeState(initialState))

    fun currentState(): CameraLabConfig.GridOverlayState = stateRef.get()

    fun restoreState(
        activeStyle: CameraLabConfig.GridStyle,
        lastActiveStyle: CameraLabConfig.GridStyle = CameraLabConfig.GridStyle.GRID_3X3,
        horizonEnabled: Boolean = CameraLabConfig.Grid.DEFAULT_HORIZON_ENABLED,
        centerMarkEnabled: Boolean = CameraLabConfig.Grid.DEFAULT_CENTER_MARK_ENABLED
    ): CameraLabConfig.GridOverlayState {
        val next = normalizeState(
            CameraLabConfig.GridOverlayState(
                activeStyle = activeStyle,
                lastActiveStyle = lastActiveStyle,
                horizonEnabled = horizonEnabled,
                centerMarkEnabled = centerMarkEnabled
            )
        )
        stateRef.set(next)
        return next
    }

    fun onSingleTapToggle(): CameraLabConfig.GridOverlayState {
        return stateRef.updateAndGet { cur ->
            val toggled = CameraLabConfig.Grid.toggleOnOff(cur.activeStyle, cur.lastActiveStyle)
            cur.copy(activeStyle = toggled)
        }
    }

    fun selectGridStyle(style: CameraLabConfig.GridStyle): CameraLabConfig.GridOverlayState {
        return stateRef.updateAndGet { cur ->
            val safeLast = if (style != CameraLabConfig.GridStyle.OFF) style else cur.lastActiveStyle
            cur.copy(
                activeStyle = style,
                lastActiveStyle = if (safeLast == CameraLabConfig.GridStyle.OFF) {
                    CameraLabConfig.GridStyle.GRID_3X3
                } else {
                    safeLast
                }
            )
        }
    }

    fun toggleHorizon(): CameraLabConfig.GridOverlayState {
        return stateRef.updateAndGet { cur -> cur.copy(horizonEnabled = !cur.horizonEnabled) }
    }

    fun setHorizonEnabled(enabled: Boolean): CameraLabConfig.GridOverlayState {
        return stateRef.updateAndGet { cur -> cur.copy(horizonEnabled = enabled) }
    }

    fun toggleCenterMark(): CameraLabConfig.GridOverlayState {
        return stateRef.updateAndGet { cur -> cur.copy(centerMarkEnabled = !cur.centerMarkEnabled) }
    }

    fun setCenterMarkEnabled(enabled: Boolean): CameraLabConfig.GridOverlayState {
        return stateRef.updateAndGet { cur -> cur.copy(centerMarkEnabled = enabled) }
    }

    private fun normalizeState(
        state: CameraLabConfig.GridOverlayState
    ): CameraLabConfig.GridOverlayState {
        val safeLast = when {
            state.activeStyle != CameraLabConfig.GridStyle.OFF -> state.activeStyle
            state.lastActiveStyle != CameraLabConfig.GridStyle.OFF -> state.lastActiveStyle
            else -> CameraLabConfig.GridStyle.GRID_3X3
        }
        return state.copy(lastActiveStyle = safeLast)
    }

    companion object {
        private val PHI_MAJOR = CameraLabConfig.Grid.PHI_MAJOR_RATIO
        private val PHI_MINOR = CameraLabConfig.Grid.PHI_MINOR_RATIO
        private val STEP_2 = PHI_MAJOR + (PHI_MINOR * PHI_MINOR) // ~0.7639f
        private val INV_STEP_2 = 1f - STEP_2                     // ~0.2361f
        private val SUB_LEN = STEP_2 - PHI_MAJOR                 // ~0.1459f

        fun mapLegacyGridName(rawName: String?): CameraLabConfig.GridStyle {
            val normalized = (rawName ?: "").trim().lowercase(Locale.US)
                .replace("-", "_")
                .replace(" ", "_")
            return when {
                normalized.isEmpty() || normalized == "off" || normalized == "none" ->
                    CameraLabConfig.GridStyle.OFF
                normalized.contains("4x4") || normalized.contains("4_x_4") ->
                    CameraLabConfig.GridStyle.GRID_4X4
                normalized.contains("golden_ratio_2") ||
                    normalized.contains("golden_2") ||
                    normalized.contains("spiral_2") ||
                    normalized.contains("phi_2") ->
                    CameraLabConfig.GridStyle.GOLDEN_RATIO_2
                normalized.contains("golden") ||
                    normalized.contains("spiral") ||
                    normalized.contains("phi") ->
                    CameraLabConfig.GridStyle.GOLDEN_RATIO_1
                normalized.contains("3x3") ||
                    normalized.contains("3_x_3") ||
                    normalized.contains("third") ->
                    CameraLabConfig.GridStyle.GRID_3X3
                else -> CameraLabConfig.GridStyle.GRID_3X3
            }
        }

        fun computeGridLines(style: CameraLabConfig.GridStyle): List<NormalizedLine> {
            return when (style) {
                CameraLabConfig.GridStyle.OFF -> emptyList()
                CameraLabConfig.GridStyle.GRID_3X3 -> listOf(
                    NormalizedLine(1f / 3f, 0f, 1f / 3f, 1f),
                    NormalizedLine(2f / 3f, 0f, 2f / 3f, 1f),
                    NormalizedLine(0f, 1f / 3f, 1f, 1f / 3f),
                    NormalizedLine(0f, 2f / 3f, 1f, 2f / 3f)
                )
                CameraLabConfig.GridStyle.GRID_4X4 -> listOf(
                    NormalizedLine(0.25f, 0f, 0.25f, 1f),
                    NormalizedLine(0.50f, 0f, 0.50f, 1f),
                    NormalizedLine(0.75f, 0f, 0.75f, 1f),
                    NormalizedLine(0f, 0.25f, 1f, 0.25f),
                    NormalizedLine(0f, 0.50f, 1f, 0.50f),
                    NormalizedLine(0f, 0.75f, 1f, 0.75f)
                )
                CameraLabConfig.GridStyle.GOLDEN_RATIO_1 -> listOf(
                    NormalizedLine(PHI_MAJOR, 0f, PHI_MAJOR, 1f),
                    NormalizedLine(PHI_MAJOR, PHI_MAJOR, 1f, PHI_MAJOR),
                    NormalizedLine(STEP_2, PHI_MAJOR, STEP_2, 1f),
                    NormalizedLine(PHI_MAJOR, STEP_2, STEP_2, STEP_2)
                )
                CameraLabConfig.GridStyle.GOLDEN_RATIO_2 -> listOf(
                    NormalizedLine(PHI_MINOR, 0f, PHI_MINOR, 1f),
                    NormalizedLine(0f, PHI_MAJOR, PHI_MINOR, PHI_MAJOR),
                    NormalizedLine(INV_STEP_2, PHI_MAJOR, INV_STEP_2, 1f),
                    NormalizedLine(INV_STEP_2, STEP_2, PHI_MINOR, STEP_2)
                )
            }
        }

        fun computeGoldenSpiralArcs(style: CameraLabConfig.GridStyle): List<NormalizedArc> {
            return when (style) {
                CameraLabConfig.GridStyle.GOLDEN_RATIO_1 -> listOf(
                    // Center (PHI_MAJOR, 1.0), rx=PHI_MAJOR, ry=1.0 -> (0,1) to (PHI_MAJOR,0)
                    NormalizedArc(0f, 0f, PHI_MAJOR * 2f, 2f, 180f),
                    // Center (PHI_MAJOR, PHI_MAJOR), rx=PHI_MINOR, ry=PHI_MAJOR -> (PHI_MAJOR,0) to (1,PHI_MAJOR)
                    NormalizedArc(PHI_MAJOR - PHI_MINOR, 0f, PHI_MINOR * 2f, PHI_MAJOR * 2f, 270f),
                    // Center (STEP_2, PHI_MAJOR), rx=INV_STEP_2, ry=PHI_MINOR -> (1,PHI_MAJOR) to (STEP_2,1)
                    NormalizedArc(STEP_2 - INV_STEP_2, PHI_MAJOR - PHI_MINOR, INV_STEP_2 * 2f, PHI_MINOR * 2f, 0f),
                    // Center (STEP_2, STEP_2), rx=SUB_LEN, ry=INV_STEP_2 -> (STEP_2,1) to (PHI_MAJOR,STEP_2)
                    NormalizedArc(PHI_MAJOR, STEP_2 - INV_STEP_2, SUB_LEN * 2f, INV_STEP_2 * 2f, 90f)
                )
                CameraLabConfig.GridStyle.GOLDEN_RATIO_2 -> listOf(
                    // Mirrored horizontally across x = 0.5
                    NormalizedArc(PHI_MINOR - PHI_MAJOR, 0f, PHI_MAJOR * 2f, 2f, 270f),
                    NormalizedArc(0f, 0f, PHI_MINOR * 2f, PHI_MAJOR * 2f, 180f),
                    NormalizedArc(0f, PHI_MAJOR - PHI_MINOR, INV_STEP_2 * 2f, PHI_MINOR * 2f, 90f),
                    NormalizedArc(INV_STEP_2 - SUB_LEN, STEP_2 - INV_STEP_2, SUB_LEN * 2f, INV_STEP_2 * 2f, 0f)
                )
                else -> emptyList()
            }
        }
    }
}
