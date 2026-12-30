package com.example.domain.model

import kotlin.math.abs

/**
 * Clean resolution tiers exposed in the Liquid Glass Settings sheet.
 */
enum class VideoResolutionOption(
    val label: String,
    val width: Int,
    val height: Int
) {
    FHD_1080P("1080p", 1920, 1080),
    UHD_4K("4K", 3840, 2160)
}

/**
 * Hardware-safe resolved video configuration guaranteed to match the active camera's capabilities
 * (or gracefully fall back to a safe baseline when capability data is unavailable).
 */
data class SafeVideoSelection(
    val profile: VideoQualityProfile?,
    val resolution: VideoResolutionOption,
    val fps: Int,
    val isExactMatch: Boolean
)

/**
 * Pure, unit-testable helper for mapping user video resolution/FPS preferences against a camera's
 * actual supported [VideoQualityProfile] list so unsupported combos (like 4K 60fps on older hardware)
 * are cleanly disabled and clamped before starting a recording session.
 */
object VideoQualityHelper {

    val fpsOptions: List<Int> = listOf(24, 30, 60)

    fun resolveResolutionOption(width: Int, height: Int): VideoResolutionOption =
        if (width >= 3840 || height >= 2160) {
            VideoResolutionOption.UHD_4K
        } else {
            VideoResolutionOption.FHD_1080P
        }

    fun findProfileForResolution(
        supportedQualities: List<VideoQualityProfile>,
        option: VideoResolutionOption
    ): VideoQualityProfile? {
        val standard = supportedQualities.filter { !it.isHighSpeed }
        val exact = standard.firstOrNull { it.width == option.width && it.height == option.height }
        if (exact != null) return exact
        return when (option) {
            VideoResolutionOption.UHD_4K ->
                standard.firstOrNull { it.width >= 3840 || it.height >= 2160 }
            VideoResolutionOption.FHD_1080P ->
                standard.firstOrNull { it.width in 1900..2000 && it.height in 1060..1100 }
        }
    }

    fun isResolutionSupported(
        supportedQualities: List<VideoQualityProfile>,
        option: VideoResolutionOption
    ): Boolean {
        if (supportedQualities.isEmpty()) {
            // Without capability data, keep only safe 1080p available.
            return option == VideoResolutionOption.FHD_1080P
        }
        return findProfileForResolution(supportedQualities, option) != null
    }

    fun supportedFpsForResolution(
        supportedQualities: List<VideoQualityProfile>,
        option: VideoResolutionOption
    ): Set<Int> {
        val profile = findProfileForResolution(supportedQualities, option) ?: return emptySet()
        return profile.supportedFps.filter { it in fpsOptions }.toSet()
    }

    fun isFpsSupported(
        supportedQualities: List<VideoQualityProfile>,
        option: VideoResolutionOption,
        fps: Int
    ): Boolean {
        if (supportedQualities.isEmpty()) {
            return option == VideoResolutionOption.FHD_1080P && fps == 30
        }
        return fps in supportedFpsForResolution(supportedQualities, option)
    }

    fun clampFps(desiredFps: Int, supportedFps: Collection<Int>): Int {
        val clean = supportedFps.filter { it > 0 }.distinct().sorted()
        if (clean.isEmpty()) return 30
        if (desiredFps in clean) return desiredFps
        if (desiredFps > 30 && 30 in clean) return 30
        return clean.minByOrNull { abs(it - desiredFps) } ?: 30
    }

    fun resolveSafeVideoSelection(
        supportedQualities: List<VideoQualityProfile>,
        desiredWidth: Int,
        desiredHeight: Int,
        desiredFps: Int
    ): SafeVideoSelection {
        val desiredRes = resolveResolutionOption(desiredWidth, desiredHeight)
        val standard = supportedQualities.filter { !it.isHighSpeed }
        if (standard.isEmpty()) {
            val safeFps = 30
            return SafeVideoSelection(
                profile = null,
                resolution = VideoResolutionOption.FHD_1080P,
                fps = safeFps,
                isExactMatch = desiredRes == VideoResolutionOption.FHD_1080P && desiredFps == safeFps
            )
        }

        val desiredProfile = findProfileForResolution(standard, desiredRes)
        val fallbackProfile = desiredProfile
            ?: findProfileForResolution(standard, VideoResolutionOption.FHD_1080P)
            ?: standard.maxByOrNull { it.width * it.height }!!

        val resolvedRes = resolveResolutionOption(fallbackProfile.width, fallbackProfile.height)
        val allowedFps = fallbackProfile.supportedFps.filter { it in fpsOptions }.ifEmpty {
            fallbackProfile.supportedFps
        }
        val resolvedFps = clampFps(desiredFps, allowedFps)
        val exactMatch = desiredProfile != null && resolvedFps == desiredFps

        return SafeVideoSelection(
            profile = fallbackProfile,
            resolution = resolvedRes,
            fps = resolvedFps,
            isExactMatch = exactMatch
        )
    }

    fun buildUnavailableHint(
        supportedQualities: List<VideoQualityProfile>,
        activeResolution: VideoResolutionOption
    ): String? {
        if (supportedQualities.isEmpty()) {
            return "4K and 60 fps depend on active camera support"
        }
        val has4k = isResolutionSupported(supportedQualities, VideoResolutionOption.UHD_4K)
        val supportedFps = supportedFpsForResolution(supportedQualities, activeResolution)
        return when {
            !has4k && 60 !in supportedFps -> "4K and 60 fps unavailable on this camera"
            !has4k -> "4K unavailable on this camera"
            activeResolution == VideoResolutionOption.UHD_4K && 60 !in supportedFps ->
                "60 fps unavailable at 4K on this camera"
            60 !in supportedFps -> "60 fps unavailable at ${activeResolution.label}"
            else -> null
        }
    }
}
