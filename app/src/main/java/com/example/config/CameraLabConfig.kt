package com.example.config

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Centralized backend-only configuration for the Camera Lab upgrade plan (Parts 1-10).
 *
 * Designed so yearly model swaps and tuning updates happen in one place without
 * touching UI layouts, colors, glass effects, or existing source packages.
 * Pure Kotlin: zero risky Android-version-specific imports and zero runtime side effects.
 */
object CameraLabConfig {

    // -------------------------------------------------------------------------
    // 0. Config Metadata
    // -------------------------------------------------------------------------
    object Meta {
        const val CONFIG_SCHEMA_VERSION: Int = 1
        const val TARGET_DEVICE_PROFILE: String = "POCO_X4_PRO_5G"
        const val YEARLY_UPDATE_NOTE: String =
            "Swap TFLite/LUT assets and tune constants here without modifying UI or packages."
    }

    // -------------------------------------------------------------------------
    // 1. Modular AI Model & LUT Asset Paths (Yearly Upgrade Slot)
    // -------------------------------------------------------------------------
    object Models {
        const val ASSETS_MODEL_DIR: String = "models"
        const val DEPTH_MODEL_FILE: String = "models/depth_quant_fp16.tflite"
        const val SEGMENTATION_MODEL_FILE: String = "models/subject_seg_fp16.tflite"
        const val DENOISE_MODEL_FILE: String = "models/lowlight_denoise_fp16.tflite"
        const val SUPER_RES_MODEL_FILE: String = "models/zoom_sr_fp16.tflite"

        const val LUT_ASSETS_DIR: String = "luts"
        const val DEFAULT_LUT_FILE: String = "luts/neutral_vivid.cube"
        const val GOLDEN_WARM_LUT_FILE: String = "luts/golden_warm.cube"
        const val CRISP_COOL_LUT_FILE: String = "luts/crisp_cool.cube"

        const val ENABLE_GPU_DELEGATE: Boolean = true
        const val ENABLE_NNAPI_IF_SUPPORTED: Boolean = false
        const val ENABLE_CPU_FALLBACK: Boolean = true
        const val CPU_NUM_THREADS: Int = 4

        // Safety budget (MB) to keep total APK comfortably below the 300-400 MB ceiling
        const val TARGET_MAX_MODELS_TOTAL_MB: Int = 180
    }

    // -------------------------------------------------------------------------
    // 2. Camera Session Stability Guard (Used in Part 2: Surface was abandoned)
    // -------------------------------------------------------------------------
    object SessionGuard {
        const val MAX_SESSION_RETRY_ATTEMPTS: Int = 3
        const val BASE_RETRY_DELAY_MS: Long = 250L
        const val MAX_RETRY_DELAY_MS: Long = 1000L
        const val SURFACE_READY_TIMEOUT_MS: Long = 1500L
        const val REBIND_DEBOUNCE_MS: Long = 120L

        fun retryDelayMs(attemptIndex: Int): Long {
            val safeAttempt = attemptIndex.coerceIn(1, MAX_SESSION_RETRY_ATTEMPTS)
            return (BASE_RETRY_DELAY_MS * safeAttempt).coerceAtMost(MAX_RETRY_DELAY_MS)
        }
    }

    // -------------------------------------------------------------------------
    // 3. 64-Bit Video Playback & Timestamp Guard (Used in Part 3)
    // -------------------------------------------------------------------------
    enum class TimeUnitHint {
        SECONDS,
        MILLISECONDS,
        MICROSECONDS,
        NANOSECONDS
    }

    object VideoPlayback {
        // 24 hours in ms; guards against 32-bit overflow artifacts (e.g. 3579:08 / 7158:16)
        const val MAX_REASONABLE_DURATION_MS: Long = 24L * 60L * 60L * 1000L
        const val MIN_VALID_DURATION_MS: Long = 1L
        const val END_EPSILON_MS: Long = 150L
        const val PROGRESS_UPDATE_INTERVAL_MS: Long = 50L

        fun normalizeToMs(rawValue: Long, hint: TimeUnitHint): Long {
            if (rawValue <= 0L) return 0L
            return when (hint) {
                TimeUnitHint.SECONDS -> {
                    if (rawValue > Long.MAX_VALUE / 1000L) MAX_REASONABLE_DURATION_MS
                    else (rawValue * 1000L).coerceAtMost(MAX_REASONABLE_DURATION_MS)
                }
                TimeUnitHint.MILLISECONDS -> rawValue.coerceAtMost(MAX_REASONABLE_DURATION_MS)
                TimeUnitHint.MICROSECONDS -> (rawValue / 1000L).coerceAtMost(MAX_REASONABLE_DURATION_MS)
                TimeUnitHint.NANOSECONDS -> (rawValue / 1_000_000L).coerceAtMost(MAX_REASONABLE_DURATION_MS)
            }
        }

        fun safeDurationMs(rawDurationMs: Long): Long {
            if (rawDurationMs < MIN_VALID_DURATION_MS || rawDurationMs > MAX_REASONABLE_DURATION_MS) {
                return 0L
            }
            return rawDurationMs
        }

        fun clampPositionMs(positionMs: Long, durationMs: Long): Long {
            val safeDur = safeDurationMs(durationMs)
            if (safeDur <= 0L) return 0L
            return positionMs.coerceIn(0L, safeDur)
        }

        fun positionToProgress(positionMs: Long, durationMs: Long): Float {
            val safeDur = safeDurationMs(durationMs)
            if (safeDur <= 0L) return 0f
            val clamped = clampPositionMs(positionMs, safeDur)
            return (clamped.toDouble() / safeDur.toDouble()).toFloat().coerceIn(0f, 1f)
        }

        fun progressToPositionMs(progress: Float, durationMs: Long): Long {
            val safeDur = safeDurationMs(durationMs)
            if (safeDur <= 0L) return 0L
            val clampedProgress = progress.coerceIn(0f, 1f).toDouble()
            return (clampedProgress * safeDur.toDouble()).roundToLong().coerceIn(0L, safeDur)
        }

        fun shouldResetToStartOnReplay(currentPositionMs: Long, durationMs: Long): Boolean {
            val safeDur = safeDurationMs(durationMs)
            if (safeDur <= 0L) return true
            return currentPositionMs >= (safeDur - END_EPSILON_MS) || currentPositionMs < 0L
        }
    }

    // -------------------------------------------------------------------------
    // 4. White Balance Science: Golden-Hour Warm vs Crisp Blue Cool (Part 4)
    // -------------------------------------------------------------------------
    /**
     * Multipliers are designed to be applied on top of the camera sensor's LIVE
     * baseline AWB RggbChannelVector gains, accompanied by CaptureResult's live
     * COLOR_CORRECTION_TRANSFORM matrix and COLOR_CORRECTION_MODE_TRANSFORM_MATRIX.
     *
     * Color-axis rules:
     * - Temperature axis = Blue <-> Amber (NOT Green).
     * - Tint axis        = Green <-> Magenta (kept anchored to prevent green cast).
     * - Warm (shift > 0) = Golden-hour amber (~3000K-3500K visual look), NOT pale
     *   lemon yellow: stronger Red boost, Green anchored near 1.02, Blue reduced.
     * - Cool (shift < 0) = Crisp sky blue (~7000K-10000K visual look), NOT green:
     *   stronger Blue boost, Red reduced, Green trimmed to 0.92 for Bayer RGGB
     *   sensors that carry two green channels (G_even and G_odd).
     *
     * Note: These are calibrated starting targets; sensor tuning may adjust slightly
     * during on-device testing on POCO X4 Pro 5G.
     */
    object WhiteBalance {
        // Normalized UI slider input: -1.0 (Cool Blue) .. 0.0 (Neutral AWB) .. +1.0 (Golden Warm)
        const val MIN_SHIFT: Float = -1.0f
        const val NEUTRAL_SHIFT: Float = 0.0f
        const val MAX_SHIFT: Float = 1.0f
        const val NEUTRAL_DEAD_ZONE: Float = 0.02f

        // Warm target (Golden-hour amber)
        const val WARM_RED_MULT: Float = 1.42f
        const val WARM_GREEN_MULT: Float = 1.02f
        const val WARM_BLUE_MULT: Float = 0.56f

        // Cool target (Crisp blue with anti-green Bayer compensation)
        const val COOL_RED_MULT: Float = 0.68f
        const val COOL_GREEN_MULT: Float = 0.92f
        const val COOL_BLUE_MULT: Float = 1.45f

        // Safe channel clamp bounds
        const val MIN_MULT: Float = 0.45f
        const val MAX_MULT: Float = 1.75f
        const val MIN_CHANNEL_GAIN: Float = 0.50f
        const val MAX_CHANNEL_GAIN: Float = 3.50f

        // Camera2 compensation Kelvin scale (lower K = cooler blue output, higher K = warmer amber)
        const val CAMERA_WB_KELVIN_COOL: Int = 3200
        const val CAMERA_WB_KELVIN_NEUTRAL: Int = 5500
        const val CAMERA_WB_KELVIN_WARM: Int = 7800

        data class WbChannelMultipliers(
            val red: Float,
            val greenEven: Float,
            val greenOdd: Float,
            val blue: Float
        )

        fun isNeutral(warmCoolShift: Float): Boolean {
            return abs(warmCoolShift) <= NEUTRAL_DEAD_ZONE
        }

        fun computeMultipliers(warmCoolShift: Float): WbChannelMultipliers {
            val t = warmCoolShift.coerceIn(MIN_SHIFT, MAX_SHIFT)
            if (isNeutral(t)) {
                return WbChannelMultipliers(1f, 1f, 1f, 1f)
            }
            return if (t < 0f) {
                val a = -t
                val g = lerp(1f, COOL_GREEN_MULT, a).coerceIn(MIN_MULT, MAX_MULT)
                WbChannelMultipliers(
                    red = lerp(1f, COOL_RED_MULT, a).coerceIn(MIN_MULT, MAX_MULT),
                    greenEven = g,
                    greenOdd = g,
                    blue = lerp(1f, COOL_BLUE_MULT, a).coerceIn(MIN_MULT, MAX_MULT)
                )
            } else {
                val a = t
                val g = lerp(1f, WARM_GREEN_MULT, a).coerceIn(MIN_MULT, MAX_MULT)
                WbChannelMultipliers(
                    red = lerp(1f, WARM_RED_MULT, a).coerceIn(MIN_MULT, MAX_MULT),
                    greenEven = g,
                    greenOdd = g,
                    blue = lerp(1f, WARM_BLUE_MULT, a).coerceIn(MIN_MULT, MAX_MULT)
                )
            }
        }

        fun applyToBaselineGains(
            baseRed: Float,
            baseGreenEven: Float,
            baseGreenOdd: Float,
            baseBlue: Float,
            warmCoolShift: Float
        ): WbChannelMultipliers {
            val m = computeMultipliers(warmCoolShift)
            return WbChannelMultipliers(
                red = (baseRed * m.red).coerceIn(MIN_CHANNEL_GAIN, MAX_CHANNEL_GAIN),
                greenEven = (baseGreenEven * m.greenEven).coerceIn(MIN_CHANNEL_GAIN, MAX_CHANNEL_GAIN),
                greenOdd = (baseGreenOdd * m.greenOdd).coerceIn(MIN_CHANNEL_GAIN, MAX_CHANNEL_GAIN),
                blue = (baseBlue * m.blue).coerceIn(MIN_CHANNEL_GAIN, MAX_CHANNEL_GAIN)
            )
        }

        fun shiftToDisplayKelvin(warmCoolShift: Float): Int {
            val t = warmCoolShift.coerceIn(MIN_SHIFT, MAX_SHIFT)
            return if (t < 0f) {
                lerp(CAMERA_WB_KELVIN_NEUTRAL.toFloat(), CAMERA_WB_KELVIN_COOL.toFloat(), -t).roundToInt()
            } else {
                lerp(CAMERA_WB_KELVIN_NEUTRAL.toFloat(), CAMERA_WB_KELVIN_WARM.toFloat(), t).roundToInt()
            }
        }

        private fun lerp(start: Float, end: Float, amount: Float): Float {
            return start + (end - start) * amount
        }
    }

    // -------------------------------------------------------------------------
    // 5. Single Flash 4-State Loop (Used in Part 5)
    // -------------------------------------------------------------------------
    enum class FlashLoopState {
        OFF,
        ON,
        AUTO_DETECT,
        SMOOTH_BLINK
    }

    object Flash {
        // Average frame luminance (0..255) thresholds with hysteresis
        const val AUTO_LUMA_LOW_THRESHOLD: Float = 48.0f
        const val AUTO_LUMA_HYSTERESIS_MARGIN: Float = 10.0f

        // Smooth blink / pulse cadence (fade if torchStrengthLevel is supported, pulse fallback otherwise)
        const val SMOOTH_BLINK_CYCLE_MS: Long = 1400L
        const val SMOOTH_BLINK_STEP_MS: Long = 50L
        const val MIN_BLINK_STRENGTH_RATIO: Float = 0.08f
        const val MAX_BLINK_STRENGTH_RATIO: Float = 1.0f

        fun nextState(current: FlashLoopState): FlashLoopState {
            return when (current) {
                FlashLoopState.OFF -> FlashLoopState.ON
                FlashLoopState.ON -> FlashLoopState.AUTO_DETECT
                FlashLoopState.AUTO_DETECT -> FlashLoopState.SMOOTH_BLINK
                FlashLoopState.SMOOTH_BLINK -> FlashLoopState.OFF
            }
        }

        fun shouldEnableAutoFlash(currentAvgLuma: Float, wasPreviouslyActive: Boolean): Boolean {
            val threshold = if (wasPreviouslyActive) {
                AUTO_LUMA_LOW_THRESHOLD + AUTO_LUMA_HYSTERESIS_MARGIN
            } else {
                AUTO_LUMA_LOW_THRESHOLD
            }
            return currentAvgLuma < threshold
        }

        /**
         * Returns smooth cosine-eased intensity in [0.0..1.0] for torch strength animation.
         */
        fun smoothBlinkIntensity(elapsedMs: Long): Float {
            val cycle = SMOOTH_BLINK_CYCLE_MS.coerceAtLeast(200L)
            val phase = ((elapsedMs % cycle).toDouble() / cycle.toDouble()).coerceIn(0.0, 1.0)
            val eased = 0.5 * (1.0 - cos(2.0 * PI * phase))
            return (MIN_BLINK_STRENGTH_RATIO +
                (MAX_BLINK_STRENGTH_RATIO - MIN_BLINK_STRENGTH_RATIO) * eased.toFloat())
                .coerceIn(0f, 1f)
        }
    }

    // -------------------------------------------------------------------------
    // 6. Pro Grid System (Used in Part 6 - Existing Layout Preserved)
    // -------------------------------------------------------------------------
    enum class GridStyle {
        OFF,
        GRID_3X3,
        GRID_4X4,
        GOLDEN_RATIO_1,
        GOLDEN_RATIO_2
    }

    data class GridOverlayState(
        val activeStyle: GridStyle = Grid.DEFAULT_STYLE,
        val lastActiveStyle: GridStyle = GridStyle.GRID_3X3,
        val horizonEnabled: Boolean = Grid.DEFAULT_HORIZON_ENABLED,
        val centerMarkEnabled: Boolean = Grid.DEFAULT_CENTER_MARK_ENABLED
    )

    object Grid {
        val DEFAULT_STYLE: GridStyle = GridStyle.OFF
        const val LONG_PRESS_DURATION_MS: Long = 380L
        const val DEFAULT_HORIZON_ENABLED: Boolean = false
        const val DEFAULT_CENTER_MARK_ENABLED: Boolean = false

        // Phi grid fractions (~0.382 and ~0.618) for Golden Ratio orientation guides
        const val PHI_MINOR_RATIO: Float = 0.381966f
        const val PHI_MAJOR_RATIO: Float = 0.618034f

        // Single tap toggles OFF <-> last selected active grid style
        fun toggleOnOff(current: GridStyle, lastActiveStyle: GridStyle): GridStyle {
            return if (current == GridStyle.OFF) {
                if (lastActiveStyle == GridStyle.OFF) GridStyle.GRID_3X3 else lastActiveStyle
            } else {
                GridStyle.OFF
            }
        }

        fun isOverlayVisible(style: GridStyle): Boolean = style != GridStyle.OFF
    }

    // -------------------------------------------------------------------------
    // 7. Unified Aperture & Depth Bokeh Calibration (Used in Parts 7 & 8)
    // -------------------------------------------------------------------------
    object Aperture {
        const val MIN_F_STOP: Float = 1.4f      // Maximum background blur (close-up separation)
        const val DEFAULT_F_STOP: Float = 2.8f  // Balanced natural portrait default
        const val MAX_F_STOP: Float = 16.0f     // Minimal blur (distance / group shots)

        const val MIN_BLUR_RADIUS_PX: Float = 0.0f
        const val MAX_BLUR_RADIUS_PX: Float = 42.0f
        const val EDGE_FEATHER_RADIUS_PX: Float = 3.5f
        const val CLOSE_UP_DISTANCE_METERS: Float = 0.75f
        const val FAR_DISTANCE_METERS: Float = 6.0f

        val STANDARD_F_STOPS: List<Float> = listOf(
            1.4f, 1.8f, 2.0f, 2.8f, 4.0f, 5.6f, 8.0f, 11.0f, 16.0f
        )

        fun clampFStop(fStop: Float): Float = fStop.coerceIn(MIN_F_STOP, MAX_F_STOP)

        /**
         * Maps f-stop [1.4..16.0] to normalized blur strength [1.0..0.0] using
         * inverse f-number scaling (matches optical circle-of-confusion behavior).
         */
        fun fStopToBlurFactor(fStop: Float): Float {
            val clamped = clampFStop(fStop)
            val invNorm = (1f / clamped - 1f / MAX_F_STOP) /
                (1f / MIN_F_STOP - 1f / MAX_F_STOP)
            return invNorm.coerceIn(0f, 1f)
        }

        fun fStopToBlurRadiusPx(fStop: Float): Float {
            val factor = fStopToBlurFactor(fStop)
            return (MIN_BLUR_RADIUS_PX + (MAX_BLUR_RADIUS_PX - MIN_BLUR_RADIUS_PX) * factor)
                .coerceIn(MIN_BLUR_RADIUS_PX, MAX_BLUR_RADIUS_PX)
        }

        fun distanceAdjustedBlurFactor(fStop: Float, subjectDistanceMeters: Float?): Float {
            val base = fStopToBlurFactor(fStop)
            if (subjectDistanceMeters == null || subjectDistanceMeters <= 0f) return base
            val clampedDist = subjectDistanceMeters.coerceIn(CLOSE_UP_DISTANCE_METERS, FAR_DISTANCE_METERS)
            val normDist = (clampedDist - CLOSE_UP_DISTANCE_METERS) /
                (FAR_DISTANCE_METERS - CLOSE_UP_DISTANCE_METERS)
            // Keep strong separation on close-ups and gently soften blur on distant scenes
            val attenuation = (1.0f - 0.35f * normDist).coerceIn(0.65f, 1.0f)
            return (base * attenuation).coerceIn(0f, 1f)
        }

        fun formatLabel(fStop: Float): String {
            val tenths = (clampFStop(fStop) * 10f).roundToInt()
            val whole = tenths / 10
            val frac = tenths % 10
            return if (frac == 0) "f/$whole" else "f/$whole.$frac"
        }
    }

    // -------------------------------------------------------------------------
    // 8. Computational Boost Pipeline Tuning (Used in Parts 9 & 10)
    // -------------------------------------------------------------------------
    enum class SceneProfile {
        AUTO,
        PORTRAIT,
        LOW_LIGHT,
        FOOD,
        SKY_LANDSCAPE,
        DIGITAL_ZOOM
    }

    object ComputationalBoost {
        // Multi-frame HDR+ / stacking
        const val MAX_BURST_FRAMES_STANDARD: Int = 3
        const val MAX_BURST_FRAMES_LOW_LIGHT: Int = 7
        const val LOW_LIGHT_LUMA_THRESHOLD: Float = 52.0f

        // Digital lens zoom (MFSR + lightweight AI super-resolution)
        const val DIGITAL_ZOOM_SR_MIN: Float = 2.0f
        const val DIGITAL_ZOOM_SR_MAX: Float = 4.0f

        // Tile processing guards against OutOfMemory on mid-range RAM
        const val TILE_SIZE_PX: Int = 512
        const val TILE_OVERLAP_PX: Int = 32

        // Edge-aware sharpening and denoising defaults (kept natural, avoiding halos)
        const val EDGE_AWARE_SHARPEN_STRENGTH: Float = 0.35f
        const val DENOISE_STRENGTH_STANDARD: Float = 0.30f
        const val DENOISE_STRENGTH_LOW_LIGHT: Float = 0.65f
        const val LUT_DEFAULT_INTENSITY: Float = 0.60f

        // Async capture queue & memory safety guards
        const val MAX_PENDING_CAPTURE_JOBS: Int = 4
        const val MAX_ALLOWED_HEAP_USAGE_RATIO: Float = 0.72f
        const val MIN_FREE_STORAGE_MB: Long = 150L

        fun recommendedBurstCount(avgLuma: Float): Int {
            return if (avgLuma < LOW_LIGHT_LUMA_THRESHOLD) {
                MAX_BURST_FRAMES_LOW_LIGHT
            } else {
                MAX_BURST_FRAMES_STANDARD
            }
        }

        fun shouldApplySuperResZoom(zoomRatio: Float): Boolean {
            return zoomRatio >= DIGITAL_ZOOM_SR_MIN
        }

        fun clampedSuperResZoom(zoomRatio: Float): Float {
            return zoomRatio.coerceIn(DIGITAL_ZOOM_SR_MIN, DIGITAL_ZOOM_SR_MAX)
        }
    }
}
