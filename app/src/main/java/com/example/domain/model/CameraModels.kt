package com.example.domain.model

import android.util.Range
import android.util.Rational
import android.util.Size

enum class CameraMode(val displayName: String, val isVideoMode: Boolean) {
    NIGHT("Night", false),
    ASTRO("Astro", false),
    PORTRAIT("Portrait", false),
    PHOTO("Photo", false),
    VIDEO("Video", true),
    PRO("Pro", false),
    SLOW_MOTION("Slow-Mo", true),
    PANORAMA("Pano", false)
}

enum class LensType(val shortLabel: String) {
    ULTRA_WIDE("0.6x"),
    WIDE("1x"),
    TELEPHOTO("2x"),
    MACRO("Macro"),
    FRONT("Front"),
    EXTERNAL("Ext")
}

enum class FlashMode(val label: String) {
    OFF("Off"),
    AUTO("Auto"),
    ON("On")
}

enum class TimerOption(val seconds: Int, val label: String) {
    OFF(0, "Off"),
    THREE(3, "3s"),
    FIVE(5, "5s"),
    TEN(10, "10s")
}

enum class GridOverlayOption(val label: String) {
    RULE_OF_THIRDS("3x3"),
    RATIO_1_1("1:1"),
    RATIO_3_4("3:4"),
    RATIO_9_16("9:16"),
    FULL_SCREEN("Full"),
    OFF("Off")
}

enum class CaptureAspectRatio(val label: String, val ratioWidth: Int, val ratioHeight: Int) {
    FULL("Full", 0, 0),
    RATIO_3_4("3:4", 3, 4),
    RATIO_4_3("4:3", 4, 3),
    RATIO_2_3("2:3", 2, 3),
    RATIO_1_1("1:1", 1, 1),
    RATIO_9_16("9:16", 9, 16),
    RATIO_16_9("16:9", 16, 9)
}

enum class WhiteBalancePreset(val label: String, val awbMode: Int, val approxKelvin: Int) {
    AUTO("Auto", android.hardware.camera2.CameraMetadata.CONTROL_AWB_MODE_AUTO, 5500),
    DAYLIGHT("Daylight", android.hardware.camera2.CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT, 5600),
    CLOUDY("Cloudy", android.hardware.camera2.CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT, 6500),
    SHADE("Shade", android.hardware.camera2.CameraMetadata.CONTROL_AWB_MODE_SHADE, 7500),
    TUNGSTEN("Tungsten", android.hardware.camera2.CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT, 3200),
    FLUORESCENT("Fluorescent", android.hardware.camera2.CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT, 4200),
    MANUAL_KELVIN("Kelvin", android.hardware.camera2.CameraMetadata.CONTROL_AWB_MODE_OFF, 5500)
}

enum class StabilizationOption(val label: String) {
    OFF("Off"),
    OIS("OIS"),
    EIS("EIS"),
    HYBRID("OIS + EIS")
}

enum class PerformanceTier(val label: String) {
    LOW_MEMORY("Memory-Saver"),
    BALANCED("Balanced"),
    HIGH("High Performance")
}

enum class PreviewQualityPreference(val label: String) {
    AUTOMATIC("Automatic"),
    BATTERY_SAVER("Battery Saver (720p)"),
    HIGH_DETAIL("High Detail (1080p)")
}

enum class ThermalState(val label: String, val isWarning: Boolean) {
    NOMINAL("Normal", false),
    MODERATE("Warm", false),
    SEVERE("Hot — Throttling", true),
    CRITICAL("Critical — Cooling Needed", true)
}

data class VideoQualityProfile(
    val width: Int,
    val height: Int,
    val supportedFps: List<Int>,
    val isHighSpeed: Boolean = false
) {
    val label: String
        get() = when {
            width >= 3840 -> "4K UHD"
            width >= 2560 -> "2K QHD"
            width >= 1920 -> "1080p FHD"
            width >= 1280 -> "720p HD"
            else -> "${width}x${height}"
        }
}

data class FocalLengthPreset(
    val targetMm: Int,
    val label: String,
    val requiredZoomRatio: Float,
    val preferredCameraId: String,
    val preferredPhysicalId: String?,
    val isDigitalCrop: Boolean
)

data class CameraResolutionOption(
    val width: Int,
    val height: Int,
    val isHighResolutionMode: Boolean = false
) {
    val megapixels: Double
        get() = (width.toLong() * height.toLong()) / 1_000_000.0

    val label: String
        get() {
            val mpStr = String.format(java.util.Locale.US, "%.1f MP", megapixels)
            return if (isHighResolutionMode) "$mpStr High-Res (${width}x${height})"
            else "$mpStr (${width}x${height})"
        }
}

data class CameraLensInfo(
    val idKey: String,
    val cameraId: String,
    val physicalCameraId: String?,
    val isFrontFacing: Boolean,
    val lensType: LensType,
    val displayLabel: String,
    val zoomLabel: String,
    val relativeZoomToMain: Float,
    val focalLengthMm: Float,
    val equivalent35mmMm: Float,
    val availableApertures: List<Float>,
    val hardwareLevel: Int,
    val hardwareLevelName: String,
    val sensorOrientation: Int,
    val activeArrayWidth: Int,
    val activeArrayHeight: Int,
    val minZoom: Float,
    val maxZoom: Float,
    val usesZoomRatioApi: Boolean,
    val hasFlash: Boolean,
    val supportsManualSensor: Boolean,
    val isoRange: Range<Int>?,
    val exposureTimeRangeNs: Range<Long>?,
    val exposureCompRange: Range<Int>?,
    val exposureCompStep: Rational?,
    val supportsAeLock: Boolean,
    val supportsManualFocus: Boolean,
    val minFocusDistanceDiopters: Float,
    val supportedAwbModes: List<Int>,
    val supportsManualKelvin: Boolean,
    val supportsRawDng: Boolean,
    val supportedJpegSizes: List<CameraResolutionOption>,
    val supportedVideoQualities: List<VideoQualityProfile>,
    val supportedHighSpeedQualities: List<VideoQualityProfile>,
    val supportsOis: Boolean,
    val supportsEis: Boolean,
    val supportsHdrScene: Boolean,
    val maxExposureTimeMs: Long
) {
    val primaryApertureLabel: String
        get() = availableApertures.firstOrNull()?.let {
            String.format(java.util.Locale.US, "f/%.1f", it)
        } ?: "Unknown"

    val isApertureAdjustable: Boolean
        get() = availableApertures.size > 1
}

data class DeviceProfile(
    val manufacturer: String,
    val model: String,
    val deviceCode: String,
    val androidVersion: String,
    val sdkInt: Int,
    val socInfo: String,
    val totalRamMb: Long,
    val availableRamMb: Long,
    val availableStorageBytes: Long,
    val totalStorageBytes: Long,
    val performanceTier: PerformanceTier,
    val thermalState: ThermalState,
    val detectedLenses: List<CameraLensInfo>,
    val supportsLogicalMultiCamera: Boolean
) {
    val isLowStorage: Boolean
        get() = availableStorageBytes < 500L * 1024L * 1024L
}

data class ManualCameraSettings(
    val isIsoAuto: Boolean = true,
    val isoValue: Int = 200,
    val isShutterAuto: Boolean = true,
    val exposureTimeNs: Long = 16_666_666L, // 1/60s
    val exposureCompIndex: Int = 0,
    val aeLock: Boolean = false,
    val isFocusAuto: Boolean = true,
    val focusDistanceDiopters: Float = 0f, // 0 = infinity
    val whiteBalancePreset: WhiteBalancePreset = WhiteBalancePreset.AUTO,
    val kelvin: Int = 5500,
    val selectedAperture: Float? = null
)

enum class FocusFeedbackState {
    IDLE,
    FOCUSING,
    LOCKED,
    FAILED,
    MANUAL
}

data class FocusReticleUiState(
    val visible: Boolean = false,
    val normalizedX: Float = 0.5f,
    val normalizedY: Float = 0.5f,
    val state: FocusFeedbackState = FocusFeedbackState.IDLE,
    val timestampMs: Long = 0L,
    val isAeAfLocked: Boolean = false
)
