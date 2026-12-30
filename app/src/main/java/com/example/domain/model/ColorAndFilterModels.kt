package com.example.domain.model

enum class PhotoColorMode(
    val displayName: String,
    val description: String,
    val saturation: Float,
    val contrast: Float,
    val warmth: Float,
    val tint: Float,
    val vibrance: Float,
    val isMonochrome: Boolean = false
) {
    STANDARD(
        displayName = "Standard",
        description = "Balanced natural colors true to scene.",
        saturation = 1.0f,
        contrast = 1.0f,
        warmth = 0.0f,
        tint = 0.0f,
        vibrance = 0.0f
    ),
    VIVID(
        displayName = "Vivid",
        description = "Controlled punchy color intensity and crisp contrast.",
        saturation = 1.24f,
        contrast = 1.08f,
        warmth = 0.02f,
        tint = 0.0f,
        vibrance = 0.14f
    ),
    NEUTRAL(
        displayName = "Neutral",
        description = "Restrained contrast and faithful tonal gradation.",
        saturation = 0.88f,
        contrast = 0.94f,
        warmth = 0.0f,
        tint = 0.0f,
        vibrance = -0.05f
    ),
    PORTRAIT(
        displayName = "Portrait",
        description = "Natural skin-tone preservation with gentle midtone warmth.",
        saturation = 0.96f,
        contrast = 0.98f,
        warmth = 0.04f,
        tint = 0.02f,
        vibrance = 0.06f
    ),
    LANDSCAPE(
        displayName = "Landscape",
        description = "Richer blues and greens with clean micro-contrast.",
        saturation = 1.15f,
        contrast = 1.07f,
        warmth = -0.02f,
        tint = -0.02f,
        vibrance = 0.12f
    ),
    BLACK_AND_WHITE(
        displayName = "B&W",
        description = "Genuine luminance monochrome with crisp tonal separation.",
        saturation = 0.0f,
        contrast = 1.14f,
        warmth = 0.0f,
        tint = 0.0f,
        vibrance = 0.0f,
        isMonochrome = true
    )
}

enum class VideoColorProfile(
    val displayName: String,
    val description: String,
    val saturation: Float,
    val contrast: Float,
    val logStrength: Float,
    val shadowLift: Float,
    val highlightRollOff: Float,
    val warmth: Float,
    val warningNote: String? = null
) {
    STANDARD(
        displayName = "Standard",
        description = "Natural video color with balanced contrast and saturation.",
        saturation = 1.0f,
        contrast = 1.0f,
        logStrength = 0.0f,
        shadowLift = 0.0f,
        highlightRollOff = 0.0f,
        warmth = 0.0f
    ),
    NEUTRAL(
        displayName = "Neutral",
        description = "Balanced colors and restrained contrast for flexible editing.",
        saturation = 0.86f,
        contrast = 0.92f,
        logStrength = 0.0f,
        shadowLift = 0.03f,
        highlightRollOff = 0.05f,
        warmth = 0.0f
    ),
    FLAT(
        displayName = "Flat",
        description = "Reduced contrast and saturation to preserve a flexible starting image.",
        saturation = 0.68f,
        contrast = 0.78f,
        logStrength = 0.25f,
        shadowLift = 0.08f,
        highlightRollOff = 0.12f,
        warmth = 0.0f
    ),
    LOG_INSPIRED(
        displayName = "Log Inspired",
        description = "Flat low-contrast tone curve inspired by professional log workflows.",
        saturation = 0.56f,
        contrast = 0.72f,
        logStrength = 0.65f,
        shadowLift = 0.12f,
        highlightRollOff = 0.22f,
        warmth = 0.0f,
        warningNote = "Log Inspired applies a software tone curve to standard 8-bit camera output; dynamic range remains bounded by the device sensor."
    ),
    CINEMATIC(
        displayName = "Cinematic",
        description = "Controlled teal-amber separation and smooth highlight roll-off.",
        saturation = 1.06f,
        contrast = 1.12f,
        logStrength = 0.10f,
        shadowLift = -0.02f,
        highlightRollOff = 0.14f,
        warmth = 0.04f
    )
}

enum class PhotoFilterCategory(val displayName: String) {
    NONE("Off"),
    NATURAL("Natural"),
    DETAIL_ENHANCEMENT("Detail"),
    CINEMATIC("Cinematic"),
    PORTRAIT("Portrait"),
    STUDIO("Studio"),
    GLOW("Glow"),
    SOFT_LIGHT("Soft Light"),
    WARM("Warm"),
    COOL("Cool"),
    VINTAGE("Vintage"),
    BLACK_AND_WHITE("B&W"),
    DRAMATIC("Dramatic"),
    LANDSCAPE("Landscape"),
    CREATIVE("Creative")
}

data class PhotoFilterPreset(
    val id: String,
    val name: String,
    val category: PhotoFilterCategory,
    val saturation: Float = 1.0f,
    val contrast: Float = 1.0f,
    val warmth: Float = 0.0f,
    val tint: Float = 0.0f,
    val exposureOffset: Float = 0.0f,
    val shadowTone: Float = 0.0f, // - cool shadows, + warm shadows
    val highlightTone: Float = 0.0f,
    val glowAmount: Float = 0.0f,
    val detailBoost: Float = 0.0f,
    val isMonochrome: Boolean = false
)

enum class VideoFilterCategory(val displayName: String) {
    NONE("Off"),
    NATURAL("Natural"),
    CINEMATIC("Cinematic"),
    FILM("Film"),
    PORTRAIT("Portrait"),
    STUDIO("Studio"),
    GLOW("Glow"),
    SOFT_LIGHT("Soft Light"),
    WARM("Warm"),
    COOL("Cool"),
    VINTAGE("Vintage"),
    BLACK_AND_WHITE("B&W"),
    DRAMATIC("Dramatic"),
    FLAT("Flat"),
    CREATIVE("Creative")
}

data class VideoFilterPreset(
    val id: String,
    val name: String,
    val category: VideoFilterCategory,
    val saturation: Float = 1.0f,
    val contrast: Float = 1.0f,
    val warmth: Float = 0.0f,
    val tint: Float = 0.0f,
    val exposureOffset: Float = 0.0f,
    val shadowTone: Float = 0.0f,
    val highlightTone: Float = 0.0f,
    val glowAmount: Float = 0.0f,
    val isMonochrome: Boolean = false
)

data class ImageEnhancementSettings(
    val noiseReductionIntensity: Float = 0.35f, // 0..1
    val detailEnhancement: Float = 0.20f, // 0..1
    val sharpness: Float = 0.25f, // 0..1
    val useHdrWhenSupported: Boolean = true,
    val portraitBlurStrength: Float = 0.55f // 0..1 (software segmentation/edge blur)
)
