package com.example.aperture

import com.example.config.CameraLabConfig
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

enum class ApertureControlMode {
    AUTO,
    MANUAL
}

data class ApertureUiState(
    val mode: ApertureControlMode = ApertureControlMode.AUTO,
    val selectedFStop: Float,
    val effectiveFStop: Float,
    val displayLabel: String,
    val isOpticalBokehActive: Boolean
)

/**
 * Thread-safe controller for unified Portrait and Pro aperture state backed by
 * CameraLabConfig.Aperture constants, stops, and optical blur calibration.
 */
class ApertureController(
    initialFStop: Float = DEFAULT_PORTRAIT_FSTOP
) {
    private val stateRef = AtomicReference(
        buildState(
            mode = ApertureControlMode.AUTO,
            selectedFStop = initialFStop,
            effectiveFStop = initialFStop
        )
    )

    fun currentState(): ApertureUiState = stateRef.get()

    fun setManualFStop(fStop: Float): ApertureUiState {
        val clamped = clampSafe(fStop)
        return stateRef.updateAndGet {
            buildState(
                mode = ApertureControlMode.MANUAL,
                selectedFStop = clamped,
                effectiveFStop = clamped
            )
        }
    }

    fun setAutoMode(recommendedFStop: Float = DEFAULT_PORTRAIT_FSTOP): ApertureUiState {
        val clamped = clampSafe(recommendedFStop)
        return stateRef.updateAndGet { cur ->
            buildState(
                mode = ApertureControlMode.AUTO,
                selectedFStop = cur.selectedFStop,
                effectiveFStop = clamped
            )
        }
    }

    fun updateAutoEffectiveFStop(
        sceneLuma: Float? = null,
        isPortraitMode: Boolean
    ): ApertureUiState {
        return stateRef.updateAndGet { cur ->
            if (cur.mode != ApertureControlMode.AUTO) {
                cur
            } else {
                val targetFStop = if (isPortraitMode) {
                    if (sceneLuma != null && sceneLuma.isFinite() && sceneLuma < LOW_LIGHT_LUMA_THRESHOLD) {
                        PORTRAIT_WIDE_FSTOP
                    } else {
                        DEFAULT_PORTRAIT_FSTOP
                    }
                } else {
                    DEFAULT_PORTRAIT_FSTOP
                }
                buildState(
                    mode = ApertureControlMode.AUTO,
                    selectedFStop = cur.selectedFStop,
                    effectiveFStop = targetFStop
                )
            }
        }
    }

    fun restore(mode: ApertureControlMode, fStop: Float): ApertureUiState {
        val clamped = clampSafe(fStop)
        return stateRef.updateAndGet {
            buildState(
                mode = mode,
                selectedFStop = clamped,
                effectiveFStop = clamped
            )
        }
    }

    fun availableStops(): List<Float> = CameraLabConfig.Aperture.STANDARD_F_STOPS

    fun formatFStopLabel(fStop: Float, useScriptF: Boolean = false): String {
        val clamped = clampSafe(fStop)
        val asciiLabel = CameraLabConfig.Aperture.formatLabel(clamped)
        // Pure ASCII here; UI layer applies script f typography styling when useScriptF is true.
        return if (useScriptF) asciiLabel else asciiLabel
    }

    fun shouldApplySoftwareBokeh(modeName: String): Boolean {
        val normalized = modeName.trim().lowercase(Locale.US)
        val state = stateRef.get()
        val hasBlur = isBokehActiveForFStop(state.effectiveFStop)
        return when {
            normalized.contains("portrait") -> hasBlur
            normalized.contains("pro") && !normalized.contains("video") ->
                state.mode == ApertureControlMode.MANUAL && hasBlur
            else -> false
        }
    }

    private fun buildState(
        mode: ApertureControlMode,
        selectedFStop: Float,
        effectiveFStop: Float
    ): ApertureUiState {
        val safeSelected = clampSafe(selectedFStop)
        val safeEffective = clampSafe(effectiveFStop)
        return ApertureUiState(
            mode = mode,
            selectedFStop = safeSelected,
            effectiveFStop = safeEffective,
            displayLabel = CameraLabConfig.Aperture.formatLabel(safeEffective),
            isOpticalBokehActive = isBokehActiveForFStop(safeEffective)
        )
    }

    private fun clampSafe(fStop: Float): Float {
        val candidate = if (fStop.isFinite()) fStop else DEFAULT_PORTRAIT_FSTOP
        return CameraLabConfig.Aperture.clampFStop(candidate)
    }

    private fun isBokehActiveForFStop(fStop: Float): Boolean {
        return CameraLabConfig.Aperture.fStopToBlurFactor(fStop) > MIN_BLUR_FACTOR_THRESHOLD
    }

    companion object {
        const val DEFAULT_PORTRAIT_FSTOP: Float = CameraLabConfig.Aperture.DEFAULT_F_STOP
        private const val PORTRAIT_WIDE_FSTOP: Float = 2.0f
        private const val LOW_LIGHT_LUMA_THRESHOLD: Float = 85.0f
        private const val MIN_BLUR_FACTOR_THRESHOLD: Float = 0.001f
    }
}
