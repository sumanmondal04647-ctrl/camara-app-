package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.aperture.ApertureControlMode
import com.example.aperture.ApertureController
import com.example.camera.PhotoOutputFormat
import com.example.config.CameraLabConfig
import com.example.domain.model.CaptureAspectRatio
import com.example.domain.model.FlashMode
import com.example.domain.model.GridOverlayOption
import com.example.domain.model.GridStyle
import com.example.grid.ProGridController
import com.example.domain.model.ImageEnhancementSettings
import com.example.domain.model.PhotoColorMode
import com.example.domain.model.PreviewQualityPreference
import com.example.domain.model.StabilizationOption
import com.example.domain.model.TimerOption
import com.example.domain.model.VideoColorProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.lucumSettingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "lucum_settings")

data class LucumPreferences(
    val rememberLastCamera: Boolean = true,
    val lastCameraIdKey: String? = null,
    val rememberColorMode: Boolean = true,
    val photoColorMode: PhotoColorMode = PhotoColorMode.STANDARD,
    val photoColorIntensity: Float = 1.0f,
    val rememberFilter: Boolean = true,
    val photoFilterId: String = "photo_none",
    val photoFilterIntensity: Float = 1.0f,
    val videoProfile: VideoColorProfile = VideoColorProfile.STANDARD,
    val videoProfileIntensity: Float = 1.0f,
    val videoFilterId: String = "video_none",
    val videoFilterIntensity: Float = 1.0f,
    val photoLutId: String? = null,
    val photoLutIntensity: Float = 1.0f,
    val videoLutId: String? = null,
    val videoLutIntensity: Float = 1.0f,
    val photoOutputFormat: PhotoOutputFormat = PhotoOutputFormat.JPEG,
    val captureAspectRatio: CaptureAspectRatio = CaptureAspectRatio.FULL,
    val selectedJpegWidth: Int = 0, // 0 means auto highest genuine resolution
    val selectedJpegHeight: Int = 0,
    val rawDngEnabled: Boolean = false,
    val mirrorFrontSelfie: Boolean = true,
    val locationTaggingEnabled: Boolean = false,
    val selectedVideoWidth: Int = 1920,
    val selectedVideoHeight: Int = 1080,
    val selectedVideoFps: Int = 30,
    val stabilizationOption: StabilizationOption = StabilizationOption.OFF,
    val gridOverlay: GridOverlayOption = GridOverlayOption.RULE_OF_THIRDS,
    val gridStyle: GridStyle = GridStyle.RULE_OF_THIRDS,
    val lastActiveGridStyle: GridStyle = GridStyle.RULE_OF_THIRDS,
    val proGridStyle: CameraLabConfig.GridStyle = CameraLabConfig.Grid.DEFAULT_STYLE,
    val lastActiveProGridStyle: CameraLabConfig.GridStyle = CameraLabConfig.GridStyle.GRID_3X3,
    val horizonEnabled: Boolean = CameraLabConfig.Grid.DEFAULT_HORIZON_ENABLED,
    val centerMarkEnabled: Boolean = CameraLabConfig.Grid.DEFAULT_CENTER_MARK_ENABLED,
    val flashMode: FlashMode = FlashMode.OFF,
    val timerOption: TimerOption = TimerOption.OFF,
    val autoPerformanceOptimization: Boolean = true,
    val previewQualityPreference: PreviewQualityPreference = PreviewQualityPreference.AUTOMATIC,
    val showLiveHistogramStrip: Boolean = true,
    val hapticFeedbackEnabled: Boolean = true,
    val enhancement: ImageEnhancementSettings = ImageEnhancementSettings(),
    val apertureMode: ApertureControlMode = ApertureControlMode.AUTO,
    val apertureFStop: Float = ApertureController.DEFAULT_PORTRAIT_FSTOP
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val REMEMBER_CAMERA = booleanPreferencesKey("remember_camera")
        val LAST_CAMERA_ID = stringPreferencesKey("last_camera_id")
        val REMEMBER_COLOR_MODE = booleanPreferencesKey("remember_color_mode")
        val PHOTO_COLOR_MODE = stringPreferencesKey("photo_color_mode")
        val PHOTO_COLOR_INTENSITY = floatPreferencesKey("photo_color_intensity")
        val REMEMBER_FILTER = booleanPreferencesKey("remember_filter")
        val PHOTO_FILTER_ID = stringPreferencesKey("photo_filter_id")
        val PHOTO_FILTER_INTENSITY = floatPreferencesKey("photo_filter_intensity")
        val VIDEO_PROFILE = stringPreferencesKey("video_profile")
        val VIDEO_PROFILE_INTENSITY = floatPreferencesKey("video_profile_intensity")
        val VIDEO_FILTER_ID = stringPreferencesKey("video_filter_id")
        val VIDEO_FILTER_INTENSITY = floatPreferencesKey("video_filter_intensity")
        val PHOTO_LUT_ID = stringPreferencesKey("photo_lut_id")
        val PHOTO_LUT_INTENSITY = floatPreferencesKey("photo_lut_intensity")
        val VIDEO_LUT_ID = stringPreferencesKey("video_lut_id")
        val VIDEO_LUT_INTENSITY = floatPreferencesKey("video_lut_intensity")
        val PHOTO_FORMAT = stringPreferencesKey("photo_format")
        val CAPTURE_ASPECT = stringPreferencesKey("capture_aspect")
        val JPEG_W = intPreferencesKey("jpeg_w")
        val JPEG_H = intPreferencesKey("jpeg_h")
        val RAW_DNG = booleanPreferencesKey("raw_dng")
        val MIRROR_FRONT = booleanPreferencesKey("mirror_front")
        val LOCATION_TAG = booleanPreferencesKey("location_tag")
        val VIDEO_W = intPreferencesKey("video_w")
        val VIDEO_H = intPreferencesKey("video_h")
        val VIDEO_FPS = intPreferencesKey("video_fps")
        val STABILIZATION = stringPreferencesKey("stabilization")
        val GRID_OVERLAY = stringPreferencesKey("grid_overlay")
        val GRID_STYLE = stringPreferencesKey("grid_style")
        val LAST_ACTIVE_GRID_STYLE = stringPreferencesKey("last_active_grid_style")
        val PRO_GRID_STYLE = stringPreferencesKey("pro_grid_style")
        val LAST_ACTIVE_PRO_GRID_STYLE = stringPreferencesKey("last_active_pro_grid_style")
        val HORIZON_ENABLED = booleanPreferencesKey("horizon_enabled")
        val CENTER_MARK_ENABLED = booleanPreferencesKey("center_mark_enabled")
        val FLASH_MODE = stringPreferencesKey("flash_mode")
        val TIMER_OPTION = stringPreferencesKey("timer_option")
        val AUTO_PERF = booleanPreferencesKey("auto_perf")
        val PREVIEW_QUALITY = stringPreferencesKey("preview_quality")
        val SHOW_TELEMETRY = booleanPreferencesKey("show_telemetry")
        val HAPTIC_FEEDBACK = booleanPreferencesKey("haptic_feedback")
        val NR_INTENSITY = floatPreferencesKey("nr_intensity")
        val DETAIL_ENH = floatPreferencesKey("detail_enh")
        val SHARPNESS = floatPreferencesKey("sharpness")
        val USE_HDR = booleanPreferencesKey("use_hdr")
        val PORTRAIT_BLUR = floatPreferencesKey("portrait_blur")
        val APERTURE_MODE = stringPreferencesKey("aperture_mode")
        val APERTURE_FSTOP = floatPreferencesKey("aperture_fstop")
    }

    val preferencesFlow: Flow<LucumPreferences> = context.lucumSettingsDataStore.data.map(::mapPreferences)

    companion object {
        internal val KEY_CAPTURE_ASPECT = Keys.CAPTURE_ASPECT
        internal val KEY_VIDEO_W = Keys.VIDEO_W
        internal val KEY_VIDEO_H = Keys.VIDEO_H
        internal val KEY_VIDEO_FPS = Keys.VIDEO_FPS
        internal val KEY_RAW_DNG = Keys.RAW_DNG
        internal val KEY_MIRROR_FRONT = Keys.MIRROR_FRONT
        internal val KEY_HAPTIC_FEEDBACK = Keys.HAPTIC_FEEDBACK
        internal val KEY_GRID_STYLE = Keys.GRID_STYLE
        internal val KEY_LAST_ACTIVE_GRID_STYLE = Keys.LAST_ACTIVE_GRID_STYLE
        internal val KEY_HORIZON_ENABLED = Keys.HORIZON_ENABLED
        internal val KEY_GRID_OVERLAY = Keys.GRID_OVERLAY
        internal val KEY_PRO_GRID_STYLE = Keys.PRO_GRID_STYLE
        internal val KEY_LAST_ACTIVE_PRO_GRID_STYLE = Keys.LAST_ACTIVE_PRO_GRID_STYLE
        internal val KEY_CENTER_MARK_ENABLED = Keys.CENTER_MARK_ENABLED

        internal fun mapLegacyGridToPro(rawName: String?): CameraLabConfig.GridStyle {
            val normalizedInput = when (rawName?.trim()?.uppercase(java.util.Locale.US)) {
                GridStyle.FOUR_BY_FOUR.name -> "4x4"
                GridStyle.RULE_OF_THIRDS.name -> "3x3"
                GridStyle.GOLDEN_RATIO.name -> "golden_ratio"
                GridStyle.CENTER_CROSS.name -> "off"
                else -> rawName
            }
            return ProGridController.mapLegacyGridName(normalizedInput)
        }

        internal fun mapProGridToLegacy(style: CameraLabConfig.GridStyle): GridStyle = when (style) {
            CameraLabConfig.GridStyle.OFF -> GridStyle.OFF
            CameraLabConfig.GridStyle.GRID_3X3 -> GridStyle.RULE_OF_THIRDS
            CameraLabConfig.GridStyle.GRID_4X4 -> GridStyle.FOUR_BY_FOUR
            CameraLabConfig.GridStyle.GOLDEN_RATIO_1,
            CameraLabConfig.GridStyle.GOLDEN_RATIO_2 -> GridStyle.GOLDEN_RATIO
        }

        internal fun mapPreferences(p: Preferences): LucumPreferences = LucumPreferences(
            rememberLastCamera = p[Keys.REMEMBER_CAMERA] ?: true,
            lastCameraIdKey = p[Keys.LAST_CAMERA_ID],
            rememberColorMode = p[Keys.REMEMBER_COLOR_MODE] ?: true,
            photoColorMode = p[Keys.PHOTO_COLOR_MODE]?.let { runCatching { PhotoColorMode.valueOf(it) }.getOrNull() }
                ?: PhotoColorMode.STANDARD,
            photoColorIntensity = p[Keys.PHOTO_COLOR_INTENSITY] ?: 1.0f,
            rememberFilter = p[Keys.REMEMBER_FILTER] ?: true,
            photoFilterId = p[Keys.PHOTO_FILTER_ID] ?: "photo_none",
            photoFilterIntensity = p[Keys.PHOTO_FILTER_INTENSITY] ?: 1.0f,
            videoProfile = p[Keys.VIDEO_PROFILE]?.let { runCatching { VideoColorProfile.valueOf(it) }.getOrNull() }
                ?: VideoColorProfile.STANDARD,
            videoProfileIntensity = p[Keys.VIDEO_PROFILE_INTENSITY] ?: 1.0f,
            videoFilterId = p[Keys.VIDEO_FILTER_ID] ?: "video_none",
            videoFilterIntensity = p[Keys.VIDEO_FILTER_INTENSITY] ?: 1.0f,
            photoLutId = p[Keys.PHOTO_LUT_ID]?.takeIf { it.isNotEmpty() },
            photoLutIntensity = p[Keys.PHOTO_LUT_INTENSITY] ?: 1.0f,
            videoLutId = p[Keys.VIDEO_LUT_ID]?.takeIf { it.isNotEmpty() },
            videoLutIntensity = p[Keys.VIDEO_LUT_INTENSITY] ?: 1.0f,
            photoOutputFormat = p[Keys.PHOTO_FORMAT]?.let { runCatching { PhotoOutputFormat.valueOf(it) }.getOrNull() }
                ?: PhotoOutputFormat.JPEG,
            captureAspectRatio = p[Keys.CAPTURE_ASPECT]?.let { runCatching { CaptureAspectRatio.valueOf(it) }.getOrNull() }
                ?: CaptureAspectRatio.FULL,
            selectedJpegWidth = p[Keys.JPEG_W] ?: 0,
            selectedJpegHeight = p[Keys.JPEG_H] ?: 0,
            rawDngEnabled = p[Keys.RAW_DNG] ?: false,
            mirrorFrontSelfie = p[Keys.MIRROR_FRONT] ?: true,
            locationTaggingEnabled = p[Keys.LOCATION_TAG] ?: false,
            selectedVideoWidth = p[Keys.VIDEO_W] ?: 1920,
            selectedVideoHeight = p[Keys.VIDEO_H] ?: 1080,
            selectedVideoFps = p[Keys.VIDEO_FPS] ?: 30,
            stabilizationOption = p[Keys.STABILIZATION]?.let { runCatching { StabilizationOption.valueOf(it) }.getOrNull() }
                ?: StabilizationOption.OFF,
            gridOverlay = p[Keys.GRID_OVERLAY]?.let { runCatching { GridOverlayOption.valueOf(it) }.getOrNull() }
                ?: GridOverlayOption.RULE_OF_THIRDS,
            gridStyle = p[Keys.GRID_STYLE]?.let { runCatching { GridStyle.valueOf(it) }.getOrNull() }
                ?: if (p[Keys.GRID_OVERLAY] == GridOverlayOption.OFF.name) GridStyle.OFF else GridStyle.RULE_OF_THIRDS,
            lastActiveGridStyle = p[Keys.LAST_ACTIVE_GRID_STYLE]?.let {
                runCatching { GridStyle.valueOf(it) }.getOrNull()
            }?.takeIf { it != GridStyle.OFF } ?: GridStyle.RULE_OF_THIRDS,
            proGridStyle = p[Keys.PRO_GRID_STYLE]?.let { saved ->
                CameraLabConfig.GridStyle.entries.firstOrNull { it.name == saved }
                    ?: mapLegacyGridToPro(saved)
            } ?: mapLegacyGridToPro(p[Keys.GRID_STYLE] ?: p[Keys.GRID_OVERLAY]),
            lastActiveProGridStyle = (p[Keys.LAST_ACTIVE_PRO_GRID_STYLE]?.let { saved ->
                CameraLabConfig.GridStyle.entries.firstOrNull { it.name == saved }
                    ?: mapLegacyGridToPro(saved)
            } ?: mapLegacyGridToPro(p[Keys.LAST_ACTIVE_GRID_STYLE]))
                .takeIf { it != CameraLabConfig.GridStyle.OFF }
                ?: CameraLabConfig.GridStyle.GRID_3X3,
            horizonEnabled = p[Keys.HORIZON_ENABLED] ?: CameraLabConfig.Grid.DEFAULT_HORIZON_ENABLED,
            centerMarkEnabled = p[Keys.CENTER_MARK_ENABLED]
                ?: (p[Keys.GRID_STYLE] == GridStyle.CENTER_CROSS.name),
            flashMode = p[Keys.FLASH_MODE]?.let { runCatching { FlashMode.valueOf(it) }.getOrNull() }
                ?: FlashMode.OFF,
            timerOption = p[Keys.TIMER_OPTION]?.let { runCatching { TimerOption.valueOf(it) }.getOrNull() }
                ?: TimerOption.OFF,
            autoPerformanceOptimization = p[Keys.AUTO_PERF] ?: true,
            previewQualityPreference = p[Keys.PREVIEW_QUALITY]?.let { runCatching { PreviewQualityPreference.valueOf(it) }.getOrNull() }
                ?: PreviewQualityPreference.AUTOMATIC,
            showLiveHistogramStrip = p[Keys.SHOW_TELEMETRY] ?: true,
            hapticFeedbackEnabled = p[Keys.HAPTIC_FEEDBACK] ?: true,
            enhancement = ImageEnhancementSettings(
                noiseReductionIntensity = p[Keys.NR_INTENSITY] ?: 0.35f,
                detailEnhancement = p[Keys.DETAIL_ENH] ?: 0.20f,
                sharpness = p[Keys.SHARPNESS] ?: 0.25f,
                useHdrWhenSupported = p[Keys.USE_HDR] ?: true,
                portraitBlurStrength = p[Keys.PORTRAIT_BLUR] ?: 0.55f
            ),
            apertureMode = p[Keys.APERTURE_MODE]?.let {
                runCatching { ApertureControlMode.valueOf(it) }.getOrNull()
            } ?: ApertureControlMode.AUTO,
            apertureFStop = CameraLabConfig.Aperture.clampFStop(
                (p[Keys.APERTURE_FSTOP] ?: ApertureController.DEFAULT_PORTRAIT_FSTOP).let {
                    if (it.isFinite()) it else ApertureController.DEFAULT_PORTRAIT_FSTOP
                }
            )
        )
    }

    suspend fun updateLastCameraId(idKey: String) {
        context.lucumSettingsDataStore.edit { it[Keys.LAST_CAMERA_ID] = idKey }
    }

    suspend fun updatePhotoColorMode(mode: PhotoColorMode, intensity: Float = 1.0f) {
        context.lucumSettingsDataStore.edit {
            it[Keys.PHOTO_COLOR_MODE] = mode.name
            it[Keys.PHOTO_COLOR_INTENSITY] = intensity.coerceIn(0f, 1f)
        }
    }

    suspend fun updatePhotoFilter(id: String, intensity: Float) {
        context.lucumSettingsDataStore.edit {
            it[Keys.PHOTO_FILTER_ID] = id
            it[Keys.PHOTO_FILTER_INTENSITY] = intensity.coerceIn(0f, 1f)
        }
    }

    suspend fun updateVideoProfile(profile: VideoColorProfile, intensity: Float = 1.0f) {
        context.lucumSettingsDataStore.edit {
            it[Keys.VIDEO_PROFILE] = profile.name
            it[Keys.VIDEO_PROFILE_INTENSITY] = intensity.coerceIn(0f, 1f)
        }
    }

    suspend fun updateVideoFilter(id: String, intensity: Float) {
        context.lucumSettingsDataStore.edit {
            it[Keys.VIDEO_FILTER_ID] = id
            it[Keys.VIDEO_FILTER_INTENSITY] = intensity.coerceIn(0f, 1f)
        }
    }

    suspend fun updatePhotoLut(id: String?, intensity: Float) {
        context.lucumSettingsDataStore.edit {
            it[Keys.PHOTO_LUT_ID] = id ?: ""
            it[Keys.PHOTO_LUT_INTENSITY] = intensity
        }
    }

    suspend fun updateVideoLut(id: String?, intensity: Float) {
        context.lucumSettingsDataStore.edit {
            it[Keys.VIDEO_LUT_ID] = id ?: ""
            it[Keys.VIDEO_LUT_INTENSITY] = intensity
        }
    }

    suspend fun updatePhotoResolution(width: Int, height: Int) {
        context.lucumSettingsDataStore.edit {
            it[Keys.JPEG_W] = width
            it[Keys.JPEG_H] = height
        }
    }

    suspend fun updateVideoQuality(width: Int, height: Int, fps: Int) {
        context.lucumSettingsDataStore.edit {
            it[Keys.VIDEO_W] = width
            it[Keys.VIDEO_H] = height
            it[Keys.VIDEO_FPS] = fps
        }
    }

    suspend fun updateGridOverlay(option: GridOverlayOption) {
        val mappedPro = mapLegacyGridToPro(option.name)
        context.lucumSettingsDataStore.edit { prefs ->
            prefs[Keys.GRID_OVERLAY] = option.name
            prefs[Keys.PRO_GRID_STYLE] = mappedPro.name
            prefs[Keys.GRID_STYLE] = mapProGridToLegacy(mappedPro).name
            if (mappedPro != CameraLabConfig.GridStyle.OFF) {
                prefs[Keys.LAST_ACTIVE_PRO_GRID_STYLE] = mappedPro.name
                prefs[Keys.LAST_ACTIVE_GRID_STYLE] = mapProGridToLegacy(mappedPro).name
            }
        }
    }

    suspend fun updateGridStyle(style: GridStyle) {
        val mappedPro = mapLegacyGridToPro(style.name)
        context.lucumSettingsDataStore.edit { prefs ->
            prefs[Keys.GRID_STYLE] = style.name
            prefs[Keys.PRO_GRID_STYLE] = mappedPro.name
            if (style == GridStyle.CENTER_CROSS) {
                prefs[Keys.CENTER_MARK_ENABLED] = true
            }
            if (style != GridStyle.OFF) {
                prefs[Keys.LAST_ACTIVE_GRID_STYLE] = style.name
            }
            if (mappedPro != CameraLabConfig.GridStyle.OFF) {
                prefs[Keys.LAST_ACTIVE_PRO_GRID_STYLE] = mappedPro.name
            }
        }
    }

    suspend fun updateProGridState(state: CameraLabConfig.GridOverlayState) {
        val legacyStyle = mapProGridToLegacy(state.activeStyle)
        val safeLastPro = if (state.lastActiveStyle == CameraLabConfig.GridStyle.OFF) {
            CameraLabConfig.GridStyle.GRID_3X3
        } else {
            state.lastActiveStyle
        }
        val legacyLast = mapProGridToLegacy(safeLastPro)
        context.lucumSettingsDataStore.edit { prefs ->
            prefs[Keys.PRO_GRID_STYLE] = state.activeStyle.name
            prefs[Keys.LAST_ACTIVE_PRO_GRID_STYLE] = safeLastPro.name
            prefs[Keys.HORIZON_ENABLED] = state.horizonEnabled
            prefs[Keys.CENTER_MARK_ENABLED] = state.centerMarkEnabled
            prefs[Keys.GRID_STYLE] = legacyStyle.name
            prefs[Keys.LAST_ACTIVE_GRID_STYLE] = legacyLast.name
            prefs[Keys.GRID_OVERLAY] = if (state.activeStyle == CameraLabConfig.GridStyle.OFF) {
                GridOverlayOption.OFF.name
            } else {
                GridOverlayOption.RULE_OF_THIRDS.name
            }
        }
    }

    suspend fun updateHorizonEnabled(enabled: Boolean) {
        context.lucumSettingsDataStore.edit { it[Keys.HORIZON_ENABLED] = enabled }
    }

    suspend fun updateFlashMode(mode: FlashMode) {
        context.lucumSettingsDataStore.edit { it[Keys.FLASH_MODE] = mode.name }
    }

    suspend fun updateTimerOption(option: TimerOption) {
        context.lucumSettingsDataStore.edit { it[Keys.TIMER_OPTION] = option.name }
    }

    suspend fun updateCaptureAspectRatio(ratio: CaptureAspectRatio) {
        context.lucumSettingsDataStore.edit { it[Keys.CAPTURE_ASPECT] = ratio.name }
    }

    suspend fun updatePhotoOutputFormat(format: PhotoOutputFormat) {
        context.lucumSettingsDataStore.edit { it[Keys.PHOTO_FORMAT] = format.name }
    }

    suspend fun updateRawDngEnabled(enabled: Boolean) {
        context.lucumSettingsDataStore.edit { it[Keys.RAW_DNG] = enabled }
    }

    suspend fun updateMirrorFrontSelfie(enabled: Boolean) {
        context.lucumSettingsDataStore.edit { it[Keys.MIRROR_FRONT] = enabled }
    }

    suspend fun updateLocationTagging(enabled: Boolean) {
        context.lucumSettingsDataStore.edit { it[Keys.LOCATION_TAG] = enabled }
    }

    suspend fun updateStabilization(option: StabilizationOption) {
        context.lucumSettingsDataStore.edit { it[Keys.STABILIZATION] = option.name }
    }

    suspend fun updatePerformance(autoOpt: Boolean, previewPref: PreviewQualityPreference) {
        context.lucumSettingsDataStore.edit {
            it[Keys.AUTO_PERF] = autoOpt
            it[Keys.PREVIEW_QUALITY] = previewPref.name
        }
    }

    suspend fun updateTelemetryVisible(visible: Boolean) {
        context.lucumSettingsDataStore.edit { it[Keys.SHOW_TELEMETRY] = visible }
    }

    suspend fun updateHapticFeedbackEnabled(enabled: Boolean) {
        context.lucumSettingsDataStore.edit { it[Keys.HAPTIC_FEEDBACK] = enabled }
    }

    suspend fun updateRememberFlags(camera: Boolean, color: Boolean, filter: Boolean) {
        context.lucumSettingsDataStore.edit {
            it[Keys.REMEMBER_CAMERA] = camera
            it[Keys.REMEMBER_COLOR_MODE] = color
            it[Keys.REMEMBER_FILTER] = filter
        }
    }

    suspend fun updateEnhancement(settings: ImageEnhancementSettings) {
        context.lucumSettingsDataStore.edit {
            it[Keys.NR_INTENSITY] = settings.noiseReductionIntensity
            it[Keys.DETAIL_ENH] = settings.detailEnhancement
            it[Keys.SHARPNESS] = settings.sharpness
            it[Keys.USE_HDR] = settings.useHdrWhenSupported
            it[Keys.PORTRAIT_BLUR] = settings.portraitBlurStrength
        }
    }

    suspend fun updateApertureSettings(mode: ApertureControlMode, fStop: Float) {
        val clamped = CameraLabConfig.Aperture.clampFStop(
            if (fStop.isFinite()) fStop else ApertureController.DEFAULT_PORTRAIT_FSTOP
        )
        context.lucumSettingsDataStore.edit {
            it[Keys.APERTURE_MODE] = mode.name
            it[Keys.APERTURE_FSTOP] = clamped
        }
    }
}
