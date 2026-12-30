package com.example.camera

import android.app.ActivityManager
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.params.StreamConfigurationMap
import android.media.MediaRecorder
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.util.Range
import android.util.Size
import com.example.domain.model.CameraLensInfo
import com.example.domain.model.CameraResolutionOption
import com.example.domain.model.DeviceProfile
import com.example.domain.model.FocalLengthPreset
import com.example.domain.model.LensType
import com.example.domain.model.PerformanceTier
import com.example.domain.model.ThermalState
import com.example.domain.model.VideoQualityProfile
import kotlin.math.roundToInt
import kotlin.math.sqrt

object DeviceCapabilityDetector {

    fun detectDeviceProfile(context: Context): DeviceProfile {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)
        val totalRamMb = memInfo.totalMem / (1024L * 1024L)
        val availRamMb = memInfo.availMem / (1024L * 1024L)

        val statFs = StatFs(Environment.getDataDirectory().path)
        val availableStorageBytes = statFs.availableBytes
        val totalStorageBytes = statFs.totalBytes

        val socInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOfNotNull(Build.SOC_MANUFACTURER, Build.SOC_MODEL)
                .filter { it.isNotBlank() && it != Build.UNKNOWN }
                .joinToString(" ")
                .ifEmpty { Build.HARDWARE }
        } else {
            "${Build.HARDWARE} (${Build.BOARD})"
        }

        val performanceTier = when {
            am.isLowRamDevice || totalRamMb < 3600L -> PerformanceTier.LOW_MEMORY
            totalRamMb <= 6500L -> PerformanceTier.BALANCED // e.g., Poco X4 Pro 5G 6GB RAM
            else -> PerformanceTier.HIGH
        }

        val thermalState = readThermalState(context)
        val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val (lenses, hasLogicalMultiCam) = enumerateCameras(cameraManager)

        return DeviceProfile(
            manufacturer = Build.MANUFACTURER.replaceFirstChar { it.uppercase() },
            model = Build.MODEL,
            deviceCode = Build.DEVICE,
            androidVersion = Build.VERSION.RELEASE ?: "Unknown",
            sdkInt = Build.VERSION.SDK_INT,
            socInfo = socInfo,
            totalRamMb = totalRamMb,
            availableRamMb = availRamMb,
            availableStorageBytes = availableStorageBytes,
            totalStorageBytes = totalStorageBytes,
            performanceTier = performanceTier,
            thermalState = thermalState,
            detectedLenses = lenses,
            supportsLogicalMultiCamera = hasLogicalMultiCam
        )
    }

    fun readThermalState(context: Context): ThermalState {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return ThermalState.NOMINAL
        return try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            when (pm.currentThermalStatus) {
                PowerManager.THERMAL_STATUS_NONE,
                PowerManager.THERMAL_STATUS_LIGHT -> ThermalState.NOMINAL
                PowerManager.THERMAL_STATUS_MODERATE -> ThermalState.MODERATE
                PowerManager.THERMAL_STATUS_SEVERE -> ThermalState.SEVERE
                PowerManager.THERMAL_STATUS_CRITICAL,
                PowerManager.THERMAL_STATUS_EMERGENCY,
                PowerManager.THERMAL_STATUS_SHUTDOWN -> ThermalState.CRITICAL
                else -> ThermalState.NOMINAL
            }
        } catch (_: Exception) {
            ThermalState.NOMINAL
        }
    }

    private fun enumerateCameras(cameraManager: CameraManager): Pair<List<CameraLensInfo>, Boolean> {
        val result = mutableListOf<CameraLensInfo>()
        var hasLogicalMultiCam = false
        val seenSignatures = mutableSetOf<String>()

        val cameraIds = try {
            cameraManager.cameraIdList
        } catch (_: Exception) {
            emptyArray()
        }

        // First pass: find primary back wide focal length for relative zoom calculations
        var mainBackEqFocal = 26f
        for (id in cameraIds) {
            try {
                val chars = cameraManager.getCameraCharacteristics(id)
                if (chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK) {
                    val eq = compute35mmEquivalent(chars)
                    if (eq in 20f..34f) {
                        mainBackEqFocal = eq
                        break
                    }
                }
            } catch (_: Exception) {
            }
        }

        for (id in cameraIds) {
            try {
                val chars = cameraManager.getCameraCharacteristics(id)
                val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: continue
                val caps = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
                val isLogicalMulti = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                    caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA)
                if (isLogicalMulti) hasLogicalMultiCam = true

                val facing = chars.get(CameraCharacteristics.LENS_FACING) ?: CameraCharacteristics.LENS_FACING_BACK
                val lensInfo = buildLensInfo(
                    cameraId = id,
                    physicalCameraId = null,
                    chars = chars,
                    map = map,
                    caps = caps,
                    facing = facing,
                    mainBackEqFocal = mainBackEqFocal
                )

                val sig = "${facing}_${lensInfo.focalLengthMm}_${lensInfo.activeArrayWidth}x${lensInfo.activeArrayHeight}"
                if (seenSignatures.add(sig)) {
                    result.add(lensInfo)
                }

                // Enumerate physical sub-cameras on API 28+ logical multi-camera devices
                if (isLogicalMulti && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    for (physId in chars.physicalCameraIds) {
                        try {
                            val pChars = cameraManager.getCameraCharacteristics(physId)
                            val pMap = pChars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: map
                            val pCaps = pChars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: caps
                            val pInfo = buildLensInfo(
                                cameraId = id,
                                physicalCameraId = physId,
                                chars = pChars,
                                map = pMap,
                                caps = pCaps,
                                facing = facing,
                                mainBackEqFocal = mainBackEqFocal
                            )
                            val pSig = "${facing}_${pInfo.focalLengthMm}_${pInfo.activeArrayWidth}x${pInfo.activeArrayHeight}"
                            if (seenSignatures.add(pSig)) {
                                result.add(pInfo)
                            }
                        } catch (_: Exception) {
                        }
                    }
                }
            } catch (_: Exception) {
                // Skip vendor-restricted or invalid auxiliary IDs safely
            }
        }

        val sorted = result.sortedWith(
            compareBy<CameraLensInfo> { it.isFrontFacing }
                .thenBy {
                    when (it.lensType) {
                        LensType.ULTRA_WIDE -> 0
                        LensType.WIDE -> 1
                        LensType.TELEPHOTO -> 2
                        LensType.MACRO -> 3
                        LensType.FRONT -> 4
                        LensType.EXTERNAL -> 5
                    }
                }
                .thenBy { it.equivalent35mmMm }
        )
        return sorted to hasLogicalMultiCam
    }

    private fun buildLensInfo(
        cameraId: String,
        physicalCameraId: String?,
        chars: CameraCharacteristics,
        map: StreamConfigurationMap,
        caps: IntArray,
        facing: Int,
        mainBackEqFocal: Float
    ): CameraLensInfo {
        val isFront = facing == CameraCharacteristics.LENS_FACING_FRONT
        val isExternal = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
            facing == CameraCharacteristics.LENS_FACING_EXTERNAL

        val focalLengths = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
        val focalMm = focalLengths?.firstOrNull() ?: 4.0f
        val eq35mm = compute35mmEquivalent(chars)
        val minFocusDiopters = chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f

        val activeArray = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
        val arrayW = activeArray?.width() ?: 4000
        val arrayH = activeArray?.height() ?: 3000

        // Classify lens honestly based on sensor characteristics
        val lensType = when {
            isFront -> LensType.FRONT
            isExternal -> LensType.EXTERNAL
            minFocusDiopters >= 14f && arrayW * arrayH <= 5_000_000 -> LensType.MACRO
            eq35mm < 19.5f -> LensType.ULTRA_WIDE
            eq35mm > 38f -> LensType.TELEPHOTO
            else -> LensType.WIDE
        }

        val relZoom = if (isFront) 1.0f else (eq35mm / mainBackEqFocal).coerceIn(0.4f, 10f)
        val zoomLabel = when (lensType) {
            LensType.ULTRA_WIDE -> {
                val rounded = ((relZoom * 10f).roundToInt() / 10f).coerceIn(0.4f, 0.9f)
                "${rounded}x"
            }
            LensType.WIDE -> "1x"
            LensType.TELEPHOTO -> {
                val rounded = ((relZoom * 10f).roundToInt() / 10f).coerceAtLeast(1.5f)
                if (rounded % 1f == 0f) "${rounded.toInt()}x" else "${rounded}x"
            }
            LensType.MACRO -> "Macro"
            LensType.FRONT -> "1x"
            LensType.EXTERNAL -> "Ext"
        }

        val displayLabel = when (lensType) {
            LensType.ULTRA_WIDE -> "Ultra-Wide ($zoomLabel)"
            LensType.WIDE -> "Wide (1x)"
            LensType.TELEPHOTO -> "Telephoto ($zoomLabel)"
            LensType.MACRO -> "Macro"
            LensType.FRONT -> "Front Camera"
            LensType.EXTERNAL -> "External Camera"
        }

        val hwLevel = chars.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)
            ?: CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY
        val hwLevelName = when (hwLevel) {
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL"
            else -> "LEGACY"
        }

        val zoomRange = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
        } else null
        val maxDigitalZoom = chars.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1.0f

        val minZoom = zoomRange?.lower ?: 1.0f
        val maxZoom = zoomRange?.upper ?: maxDigitalZoom.coerceAtLeast(1.0f)

        val supportsManualSensor = caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR)
        val isoRange = chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
        val expRange = chars.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        val evRange = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
        val evStep = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)
        val supportsAeLock = chars.get(CameraCharacteristics.CONTROL_AE_LOCK_AVAILABLE) == true

        val afModes = chars.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: IntArray(0)
        val supportsManualFocus = minFocusDiopters > 0f && afModes.contains(CameraMetadata.CONTROL_AF_MODE_OFF)

        val awbModes = (chars.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES) ?: intArrayOf(CameraMetadata.CONTROL_AWB_MODE_AUTO)).toList()
        val supportsManualPost = caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING)
        val supportsManualKelvin = supportsManualPost && awbModes.contains(CameraMetadata.CONTROL_AWB_MODE_OFF)

        val apertures = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.toList() ?: emptyList()
        val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        val rawSizesCount = map.getOutputSizes(ImageFormat.RAW_SENSOR)?.size ?: 0
        val supportsRaw = isRawCaptureSupported(caps, map.outputFormats, rawSizesCount)

        val jpegOptions = extractJpegResolutions(map)
        val videoQualities = extractVideoQualities(map)
        val highSpeedQualities = extractHighSpeedQualities(map)

        val oisModes = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION) ?: IntArray(0)
        val eisModes = chars.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES) ?: IntArray(0)
        val sceneModes = chars.get(CameraCharacteristics.CONTROL_AVAILABLE_SCENE_MODES) ?: IntArray(0)

        return CameraLensInfo(
            idKey = if (physicalCameraId != null) "${cameraId}_p_$physicalCameraId" else cameraId,
            cameraId = cameraId,
            physicalCameraId = physicalCameraId,
            isFrontFacing = isFront,
            lensType = lensType,
            displayLabel = displayLabel,
            zoomLabel = zoomLabel,
            relativeZoomToMain = relZoom,
            focalLengthMm = focalMm,
            equivalent35mmMm = eq35mm,
            availableApertures = apertures,
            hardwareLevel = hwLevel,
            hardwareLevelName = hwLevelName,
            sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90,
            activeArrayWidth = arrayW,
            activeArrayHeight = arrayH,
            minZoom = minZoom,
            maxZoom = maxZoom,
            usesZoomRatioApi = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && zoomRange != null,
            hasFlash = hasFlash,
            supportsManualSensor = supportsManualSensor && isoRange != null && expRange != null,
            isoRange = isoRange,
            exposureTimeRangeNs = expRange,
            exposureCompRange = if (evRange != null && evRange.lower < evRange.upper) evRange else null,
            exposureCompStep = evStep,
            supportsAeLock = supportsAeLock,
            supportsManualFocus = supportsManualFocus,
            minFocusDistanceDiopters = minFocusDiopters,
            supportedAwbModes = awbModes,
            supportsManualKelvin = supportsManualKelvin,
            supportsRawDng = supportsRaw,
            supportedJpegSizes = jpegOptions,
            supportedVideoQualities = videoQualities,
            supportedHighSpeedQualities = highSpeedQualities,
            supportsOis = oisModes.contains(CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON),
            supportsEis = eisModes.contains(CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON),
            supportsHdrScene = sceneModes.contains(CameraMetadata.CONTROL_SCENE_MODE_HDR),
            maxExposureTimeMs = (expRange?.upper ?: 0L) / 1_000_000L
        )
    }

    /**
     * Checks that the sensor advertises REQUEST_AVAILABLE_CAPABILITIES_RAW, exposes RAW_SENSOR
     * output format, and provides at least one valid RAW_SENSOR output size.
     */
    internal fun isRawCaptureSupported(
        capabilities: IntArray?,
        outputFormats: IntArray?,
        rawOutputSizesCount: Int
    ): Boolean {
        if (capabilities == null || outputFormats == null || rawOutputSizesCount <= 0) return false
        return capabilities.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW) &&
            outputFormats.contains(ImageFormat.RAW_SENSOR)
    }

    private fun compute35mmEquivalent(chars: CameraCharacteristics): Float {
        val focal = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: 4.0f
        val physSize = chars.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        if (physSize == null || physSize.width <= 0f || physSize.height <= 0f) {
            return 26f
        }
        val sensorDiag = sqrt(physSize.width * physSize.width + physSize.height * physSize.height)
        // 35mm full-frame diagonal = 43.2666mm
        return (focal * 43.2666f / sensorDiag).coerceIn(10f, 300f)
    }

    private fun extractJpegResolutions(map: StreamConfigurationMap): List<CameraResolutionOption> {
        val standard = map.getOutputSizes(ImageFormat.JPEG)?.toList() ?: emptyList()
        val highRes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            map.getHighResolutionOutputSizes(ImageFormat.JPEG)?.toList() ?: emptyList()
        } else emptyList()

        val options = mutableListOf<CameraResolutionOption>()
        val seen = mutableSetOf<String>()
        for (s in highRes) {
            val key = "${s.width}x${s.height}"
            if (seen.add(key)) {
                options.add(CameraResolutionOption(s.width, s.height, isHighResolutionMode = true))
            }
        }
        for (s in standard) {
            val key = "${s.width}x${s.height}"
            if (seen.add(key)) {
                options.add(CameraResolutionOption(s.width, s.height, isHighResolutionMode = false))
            }
        }
        return options.sortedByDescending { it.width.toLong() * it.height.toLong() }
            .filter { it.width >= 640 && it.height >= 480 }
    }

    private fun extractVideoQualities(map: StreamConfigurationMap): List<VideoQualityProfile> {
        val sizes = map.getOutputSizes(MediaRecorder::class.java)?.toList() ?: emptyList()
        val standardTargets = listOf(
            3840 to 2160,
            2560 to 1440,
            1920 to 1080,
            1280 to 720
        )
        val result = mutableListOf<VideoQualityProfile>()
        for ((w, h) in standardTargets) {
            val match = sizes.firstOrNull { it.width == w && it.height == h } ?: continue
            val minDurationNs = try {
                map.getOutputMinFrameDuration(MediaRecorder::class.java, match)
            } catch (_: Exception) {
                0L
            }
            val maxFps = if (minDurationNs > 0L) (1_000_000_000.0 / minDurationNs).toInt() else 30
            val fpsList = buildList {
                add(24)
                add(30)
                if (maxFps >= 58) add(60)
            }
            result.add(VideoQualityProfile(match.width, match.height, fpsList, isHighSpeed = false))
        }
        if (result.isEmpty()) {
            sizes.filter { it.width >= 640 && it.height >= 480 && it.width <= 1920 }
                .maxByOrNull { it.width * it.height }
                ?.let { fallback ->
                    result.add(VideoQualityProfile(fallback.width, fallback.height, listOf(30)))
                }
        }
        return result
    }

    private fun extractHighSpeedQualities(map: StreamConfigurationMap): List<VideoQualityProfile> {
        val hsSizes = try {
            map.highSpeedVideoSizes?.toList() ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
        val result = mutableListOf<VideoQualityProfile>()
        for (size in hsSizes) {
            if (size.width < 1280) continue
            val fpsRanges: Array<Range<Int>> = try {
                map.getHighSpeedVideoFpsRangesFor(size)
            } catch (_: Exception) {
                emptyArray()
            }
            val fpsValues = fpsRanges
                .filter { it.upper >= 120 && it.lower == it.upper }
                .map { it.upper }
                .distinct()
                .sorted()
            if (fpsValues.isNotEmpty()) {
                result.add(VideoQualityProfile(size.width, size.height, fpsValues, isHighSpeed = true))
            }
        }
        return result.sortedByDescending { it.width * it.height }
    }

    /**
     * Maps 24mm, 35mm, 50mm, 75mm, and 85mm Photo focal-length presets cleanly via ZoomPresetHelper.
     */
    fun buildFocalLengthPresets(
        allBackLenses: List<CameraLensInfo>,
        activeLens: CameraLensInfo
    ): List<FocalLengthPreset> = ZoomPresetHelper.buildPhotoFocalPresets(allBackLenses, activeLens)

    fun choosePreviewSize(
        map: StreamConfigurationMap,
        targetAspect: Double,
        maxWidth: Int
    ): Size {
        val sizes = map.getOutputSizes(android.graphics.SurfaceTexture::class.java)?.toList()
            ?: return Size(1280, 720)
        return sizes
            .filter { it.width <= maxWidth && it.height <= maxWidth }
            .minByOrNull { size ->
                val ratio = size.width.toDouble() / size.height.toDouble()
                val aspectDiff = kotlin.math.abs(ratio - targetAspect)
                aspectDiff * 100.0 - (size.width / 1000.0)
            } ?: sizes.firstOrNull { it.width <= maxWidth } ?: Size(1280, 720)
    }
}
