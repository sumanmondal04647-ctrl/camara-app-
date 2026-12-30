package com.example.camera

import com.example.domain.model.CameraLensInfo
import com.example.domain.model.CameraMode
import com.example.domain.model.FocalLengthPreset
import com.example.domain.model.LensType
import kotlin.math.abs

/**
 * Pure, deterministic helpers for mode-aware zoom presets inside the collapsible
 * right-side Macro & Zoom pill:
 * - Photo modes (Photo, Pro Photo, Portrait, Night, etc.): 24mm, 35mm, 50mm, 75mm, 85mm
 * - Video modes (Video, Pro Video, Slow-Motion): 1x..10x integer multiplier steps
 */
object ZoomPresetHelper {

    const val BASE_PHOTO_FOCAL_MM = 24f
    val PHOTO_FOCAL_TARGETS_MM = listOf(24, 35, 50, 75, 85)
    val VIDEO_ZOOM_MULTIPLIERS = (1..10).toList()

    data class VideoZoomPreset(
        val multiplier: Int,
        val label: String,
        val clampedZoomRatio: Float,
        val isWithinHardwareMax: Boolean
    )

    sealed class ModeZoomPresetSet {
        data class Photo(val presets: List<FocalLengthPreset>) : ModeZoomPresetSet()
        data class Video(val steps: List<VideoZoomPreset>) : ModeZoomPresetSet()
    }

    /**
     * Maps a 35mm-equivalent focal length target to its optical/digital zoom ratio
     * relative to the base focal length (default 24mm = 1.0x), safely clamped to [minZoom, maxZoom].
     */
    fun computePhotoFocalZoomRatio(
        targetMm: Int,
        baseFocalMm: Float = BASE_PHOTO_FOCAL_MM,
        minZoom: Float = 1.0f,
        maxZoom: Float = 10.0f
    ): Float {
        val safeBase = baseFocalMm.coerceAtLeast(1f)
        val safeMin = minZoom.coerceAtLeast(0.1f)
        val safeMax = maxZoom.coerceAtLeast(safeMin)
        return (targetMm.toFloat() / safeBase).coerceIn(safeMin, safeMax)
    }

    /**
     * Builds the clean Photo-mode focal-length preset list (24mm, 35mm, 50mm, 75mm, 85mm)
     * with no "Crop" suffixes. Prefers a physical telephoto lens when available and otherwise
     * maps relative to the 24mm main wide lens, clamped safely to hardware zoom bounds.
     */
    fun buildPhotoFocalPresets(
        allBackLenses: List<CameraLensInfo>,
        activeLens: CameraLensInfo
    ): List<FocalLengthPreset> {
        if (activeLens.isFrontFacing) return emptyList()

        val mainBackLens = allBackLenses.firstOrNull { !it.isFrontFacing && it.lensType == LensType.WIDE }
            ?: allBackLenses.firstOrNull { !it.isFrontFacing && it.lensType != LensType.MACRO }
            ?: activeLens

        return PHOTO_FOCAL_TARGETS_MM.map { mm ->
            val opticalTele = allBackLenses
                .filter {
                    !it.isFrontFacing &&
                        it.lensType == LensType.TELEPHOTO &&
                        it.equivalent35mmMm <= mm * 1.08f
                }
                .maxByOrNull { it.equivalent35mmMm }

            val candidate = opticalTele ?: mainBackLens
            val baseFocal = if (opticalTele != null) opticalTele.equivalent35mmMm else BASE_PHOTO_FOCAL_MM
            val rawRatio = (mm.toFloat() / baseFocal.coerceAtLeast(1f)).coerceAtLeast(1.0f)
            val safeMin = candidate.minZoom.coerceAtLeast(0.1f)
            val safeMax = candidate.maxZoom.coerceAtLeast(safeMin)
            val clampedRatio = rawRatio.coerceIn(safeMin, safeMax)
            val isDigital = rawRatio > 1.08f

            FocalLengthPreset(
                targetMm = mm,
                label = "${mm}mm",
                requiredZoomRatio = clampedRatio,
                preferredCameraId = candidate.cameraId,
                preferredPhysicalId = candidate.physicalCameraId,
                isDigitalCrop = isDigital
            )
        }
    }

    /**
     * Builds clean Video-mode integer zoom steps (1x..10x), safely clamped to [minZoom, maxZoom].
     * Steps exceeding the hardware maxZoom are flagged with [VideoZoomPreset.isWithinHardwareMax] = false
     * so older devices disable/cap them gracefully without crashing.
     */
    fun buildVideoZoomPresets(
        minZoom: Float,
        maxZoom: Float
    ): List<VideoZoomPreset> {
        val safeMin = minZoom.coerceAtLeast(0.1f)
        val safeMax = maxZoom.coerceAtLeast(safeMin)
        return VIDEO_ZOOM_MULTIPLIERS.map { multiplier ->
            val raw = multiplier.toFloat()
            VideoZoomPreset(
                multiplier = multiplier,
                label = "${multiplier}x",
                clampedZoomRatio = raw.coerceIn(safeMin, safeMax),
                isWithinHardwareMax = raw <= safeMax + 0.01f
            )
        }
    }

    fun resolvePresetsForMode(
        mode: CameraMode,
        allBackLenses: List<CameraLensInfo>,
        activeLens: CameraLensInfo?
    ): ModeZoomPresetSet {
        if (activeLens == null) {
            return if (mode.isVideoMode) {
                ModeZoomPresetSet.Video(emptyList())
            } else {
                ModeZoomPresetSet.Photo(emptyList())
            }
        }
        return if (mode.isVideoMode) {
            ModeZoomPresetSet.Video(buildVideoZoomPresets(activeLens.minZoom, activeLens.maxZoom))
        } else {
            ModeZoomPresetSet.Photo(buildPhotoFocalPresets(allBackLenses, activeLens))
        }
    }

    /**
     * Selects at most one active Photo focal-length preset matching [activeZoomRatio]
     * (accurate for both preset taps and pinch-to-zoom). Prefers the first/lowest focal preset
     * on ties (e.g., when multiple presets clamp to hardware maxZoom).
     */
    fun findActivePhotoPresetTargetMm(
        presets: List<FocalLengthPreset>,
        activeZoomRatio: Float,
        activeLensCameraId: String?,
        isMacroActive: Boolean,
        maxMatchDelta: Float = 0.28f
    ): Int? {
        if (isMacroActive || presets.isEmpty()) return null
        val lensMatches = presets.filter { activeLensCameraId == null || it.preferredCameraId == activeLensCameraId }
        val pool = lensMatches.ifEmpty { presets }
        val best = pool.minByOrNull { abs(activeZoomRatio - it.requiredZoomRatio) } ?: return null
        return if (abs(activeZoomRatio - best.requiredZoomRatio) <= maxMatchDelta) best.targetMm else null
    }

    /**
     * Selects at most one active Video zoom multiplier step matching [activeZoomRatio]
     * (accurate for both preset taps and pinch-to-zoom). Prefers supported steps within hardware max.
     */
    fun findActiveVideoZoomMultiplier(
        steps: List<VideoZoomPreset>,
        activeZoomRatio: Float,
        isMacroActive: Boolean,
        maxMatchDelta: Float = 0.49f
    ): Int? {
        if (isMacroActive || steps.isEmpty()) return null
        val supported = steps.filter { it.isWithinHardwareMax }
        val pool = supported.ifEmpty { steps }
        val best = pool.minByOrNull { abs(activeZoomRatio - it.clampedZoomRatio) } ?: return null
        return if (abs(activeZoomRatio - best.clampedZoomRatio) <= maxMatchDelta) best.multiplier else null
    }

    /**
     * Returns the safe zoom ratio after switching between camera modes:
     * - Crossing Photo <-> Video resets cleanly to 1.0x (clamped to hardware range)
     * - Switching within Photo modes or within Video modes preserves the clamped current ratio
     */
    fun resolveModeSwitchZoomRatio(
        prevMode: CameraMode,
        nextMode: CameraMode,
        currentZoomRatio: Float,
        minZoom: Float,
        maxZoom: Float
    ): Float {
        val safeMin = minZoom.coerceAtLeast(0.1f)
        val safeMax = maxZoom.coerceAtLeast(safeMin)
        return if (prevMode.isVideoMode != nextMode.isVideoMode) {
            1.0f.coerceIn(safeMin, safeMax)
        } else {
            currentZoomRatio.coerceIn(safeMin, safeMax)
        }
    }
}
