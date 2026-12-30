package com.example.camera

import com.example.domain.model.CubeLut3D
import com.example.domain.model.LutCategory
import com.example.domain.model.LutMetadata
import com.example.domain.model.LutTargetScope
import com.example.domain.model.PhotoFilterCategory
import com.example.domain.model.PhotoFilterPreset
import com.example.domain.model.VideoFilterCategory
import com.example.domain.model.VideoFilterPreset
import kotlin.math.pow

object FilterCatalog {

    val photoFilters: List<PhotoFilterPreset> = listOf(
        PhotoFilterPreset("photo_none", "Original", PhotoFilterCategory.NONE),
        PhotoFilterPreset(
            id = "photo_natural_true",
            name = "True Natural",
            category = PhotoFilterCategory.NATURAL,
            saturation = 1.03f,
            contrast = 1.02f,
            warmth = 0.01f
        ),
        PhotoFilterPreset(
            id = "photo_detail_crisp",
            name = "Micro Detail",
            category = PhotoFilterCategory.DETAIL_ENHANCEMENT,
            saturation = 1.04f,
            contrast = 1.12f,
            detailBoost = 0.35f
        ),
        PhotoFilterPreset(
            id = "photo_cinematic_teal",
            name = "Cinema Amber",
            category = PhotoFilterCategory.CINEMATIC,
            saturation = 0.96f,
            contrast = 1.14f,
            warmth = 0.05f,
            shadowTone = -0.10f,
            highlightTone = 0.08f
        ),
        PhotoFilterPreset(
            id = "photo_portrait_skin",
            name = "True Skin",
            category = PhotoFilterCategory.PORTRAIT,
            saturation = 0.95f,
            contrast = 0.97f,
            warmth = 0.05f,
            tint = 0.02f,
            exposureOffset = 0.04f
        ),
        PhotoFilterPreset(
            id = "photo_studio_clean",
            name = "Studio Neutral",
            category = PhotoFilterCategory.STUDIO,
            saturation = 0.92f,
            contrast = 1.10f,
            exposureOffset = 0.03f
        ),
        PhotoFilterPreset(
            id = "photo_glow_golden",
            name = "Subtle Glow",
            category = PhotoFilterCategory.GLOW,
            saturation = 1.04f,
            contrast = 0.95f,
            warmth = 0.06f,
            glowAmount = 0.25f
        ),
        PhotoFilterPreset(
            id = "photo_soft_light",
            name = "Soft Daylight",
            category = PhotoFilterCategory.SOFT_LIGHT,
            saturation = 0.96f,
            contrast = 0.90f,
            exposureOffset = 0.06f,
            glowAmount = 0.14f
        ),
        PhotoFilterPreset(
            id = "photo_warm_gold",
            name = "Golden Hour",
            category = PhotoFilterCategory.WARM,
            saturation = 1.08f,
            contrast = 1.04f,
            warmth = 0.14f,
            highlightTone = 0.08f
        ),
        PhotoFilterPreset(
            id = "photo_cool_arctic",
            name = "Nordic Cool",
            category = PhotoFilterCategory.COOL,
            saturation = 0.94f,
            contrast = 1.05f,
            warmth = -0.14f,
            shadowTone = -0.06f
        ),
        PhotoFilterPreset(
            id = "photo_vintage_78",
            name = "Analog 78",
            category = PhotoFilterCategory.VINTAGE,
            saturation = 0.82f,
            contrast = 0.92f,
            warmth = 0.08f,
            shadowTone = 0.06f,
            exposureOffset = 0.02f
        ),
        PhotoFilterPreset(
            id = "photo_bw_silver",
            name = "Silver Halide",
            category = PhotoFilterCategory.BLACK_AND_WHITE,
            saturation = 0.0f,
            contrast = 1.22f,
            isMonochrome = true
        ),
        PhotoFilterPreset(
            id = "photo_dramatic_slate",
            name = "Dramatic Slate",
            category = PhotoFilterCategory.DRAMATIC,
            saturation = 0.85f,
            contrast = 1.28f,
            exposureOffset = -0.04f,
            shadowTone = -0.08f
        ),
        PhotoFilterPreset(
            id = "photo_landscape_vista",
            name = "Alpine Vista",
            category = PhotoFilterCategory.LANDSCAPE,
            saturation = 1.16f,
            contrast = 1.09f,
            warmth = -0.03f,
            detailBoost = 0.18f
        ),
        PhotoFilterPreset(
            id = "photo_creative_chrome",
            name = "Modern Chrome",
            category = PhotoFilterCategory.CREATIVE,
            saturation = 1.12f,
            contrast = 1.18f,
            tint = -0.05f,
            shadowTone = -0.10f,
            highlightTone = 0.05f
        )
    )

    val videoFilters: List<VideoFilterPreset> = listOf(
        VideoFilterPreset("video_none", "Original", VideoFilterCategory.NONE),
        VideoFilterPreset(
            id = "video_natural_rec",
            name = "Rec.709 Clean",
            category = VideoFilterCategory.NATURAL,
            saturation = 1.02f,
            contrast = 1.03f
        ),
        VideoFilterPreset(
            id = "video_cinema_24",
            name = "Cinema 24",
            category = VideoFilterCategory.CINEMATIC,
            saturation = 0.96f,
            contrast = 1.15f,
            warmth = 0.04f,
            shadowTone = -0.11f,
            highlightTone = 0.07f
        ),
        VideoFilterPreset(
            id = "video_film_stock",
            name = "Motion Film",
            category = VideoFilterCategory.FILM,
            saturation = 0.90f,
            contrast = 1.08f,
            warmth = 0.06f,
            shadowTone = 0.04f
        ),
        VideoFilterPreset(
            id = "video_portrait_doc",
            name = "Interview Skin",
            category = VideoFilterCategory.PORTRAIT,
            saturation = 0.95f,
            contrast = 0.97f,
            warmth = 0.04f,
            tint = 0.02f
        ),
        VideoFilterPreset(
            id = "video_studio_broadcast",
            name = "Studio Broadcast",
            category = VideoFilterCategory.STUDIO,
            saturation = 0.98f,
            contrast = 1.06f,
            exposureOffset = 0.02f
        ),
        VideoFilterPreset(
            id = "video_glow_halation",
            name = "Soft Halation",
            category = VideoFilterCategory.GLOW,
            saturation = 1.02f,
            contrast = 0.95f,
            warmth = 0.05f,
            glowAmount = 0.22f
        ),
        VideoFilterPreset(
            id = "video_soft_light",
            name = "Diffused Light",
            category = VideoFilterCategory.SOFT_LIGHT,
            saturation = 0.94f,
            contrast = 0.90f,
            exposureOffset = 0.05f,
            glowAmount = 0.14f
        ),
        VideoFilterPreset(
            id = "video_warm_sunset",
            name = "Tungsten Warm",
            category = VideoFilterCategory.WARM,
            saturation = 1.06f,
            contrast = 1.03f,
            warmth = 0.14f
        ),
        VideoFilterPreset(
            id = "video_cool_midnight",
            name = "Midnight Blue",
            category = VideoFilterCategory.COOL,
            saturation = 0.92f,
            contrast = 1.07f,
            warmth = -0.14f,
            shadowTone = -0.08f
        ),
        VideoFilterPreset(
            id = "video_vintage_super8",
            name = "Super 8",
            category = VideoFilterCategory.VINTAGE,
            saturation = 0.80f,
            contrast = 0.94f,
            warmth = 0.09f,
            shadowTone = 0.07f
        ),
        VideoFilterPreset(
            id = "video_bw_noir",
            name = "Cinema Noir",
            category = VideoFilterCategory.BLACK_AND_WHITE,
            saturation = 0.0f,
            contrast = 1.24f,
            isMonochrome = true
        ),
        VideoFilterPreset(
            id = "video_dramatic_steel",
            name = "Steel Contrast",
            category = VideoFilterCategory.DRAMATIC,
            saturation = 0.82f,
            contrast = 1.25f,
            shadowTone = -0.09f
        ),
        VideoFilterPreset(
            id = "video_flat_grade",
            name = "Grade Ready",
            category = VideoFilterCategory.FLAT,
            saturation = 0.72f,
            contrast = 0.80f
        ),
        VideoFilterPreset(
            id = "video_creative_neon",
            name = "Urban Cyan",
            category = VideoFilterCategory.CREATIVE,
            saturation = 1.12f,
            contrast = 1.14f,
            tint = -0.06f,
            shadowTone = -0.12f
        )
    )

    val builtInLuts: List<LutMetadata> = listOf(
        // Photo LUTs
        LutMetadata(
            id = "lut_photo_natural_rec709",
            name = "Lucum True Rec.709",
            category = LutCategory.NATURAL,
            targetScope = LutTargetScope.PHOTO,
            isBuiltIn = true,
            inputProfileNote = "Input: Standard / Neutral Photo"
        ),
        LutMetadata(
            id = "lut_photo_kodak_warm",
            name = "Portra Warmth",
            category = LutCategory.PORTRAIT,
            targetScope = LutTargetScope.PHOTO,
            isBuiltIn = true,
            inputProfileNote = "Input: Standard / Portrait Photo"
        ),
        LutMetadata(
            id = "lut_photo_cinematic_teal_amber",
            name = "Teal & Amber Cinema",
            category = LutCategory.CINEMATIC,
            targetScope = LutTargetScope.PHOTO,
            isBuiltIn = true,
            inputProfileNote = "Input: Standard / Neutral Photo"
        ),
        LutMetadata(
            id = "lut_photo_vintage_matte",
            name = "Matte Archive",
            category = LutCategory.VINTAGE,
            targetScope = LutTargetScope.PHOTO,
            isBuiltIn = true,
            inputProfileNote = "Input: Standard Photo"
        ),
        LutMetadata(
            id = "lut_photo_bw_high_contrast",
            name = "Leica-Style Mono",
            category = LutCategory.BLACK_AND_WHITE,
            targetScope = LutTargetScope.PHOTO,
            isBuiltIn = true,
            inputProfileNote = "Input: Any Photo Mode"
        ),
        // Video & Log Conversion LUTs
        LutMetadata(
            id = "lut_video_log_inspired_to_rec709",
            name = "Log Inspired -> Rec.709",
            category = LutCategory.LOG_CONVERSION,
            targetScope = LutTargetScope.VIDEO,
            isBuiltIn = true,
            inputProfileNote = "Input: Lucum Log Inspired or Flat profile"
        ),
        LutMetadata(
            id = "lut_video_log_inspired_cinema",
            name = "Log Inspired -> Cinema",
            category = LutCategory.LOG_CONVERSION,
            targetScope = LutTargetScope.VIDEO,
            isBuiltIn = true,
            inputProfileNote = "Input: Lucum Log Inspired profile"
        ),
        LutMetadata(
            id = "lut_video_flat_to_natural",
            name = "Flat -> Natural Contrast",
            category = LutCategory.FLAT,
            targetScope = LutTargetScope.VIDEO,
            isBuiltIn = true,
            inputProfileNote = "Input: Lucum Flat or Neutral video"
        ),
        LutMetadata(
            id = "lut_video_film_2383",
            name = "Print Film 2383-Inspired",
            category = LutCategory.FILM,
            targetScope = LutTargetScope.VIDEO,
            isBuiltIn = true,
            inputProfileNote = "Input: Standard / Neutral Video"
        ),
        LutMetadata(
            id = "lut_video_cool_urban",
            name = "Arctic Studio",
            category = LutCategory.COOL,
            targetScope = LutTargetScope.VIDEO,
            isBuiltIn = true,
            inputProfileNote = "Input: Standard Video"
        ),
        LutMetadata(
            id = "lut_video_warm_golden",
            name = "Amber Studio",
            category = LutCategory.WARM,
            targetScope = LutTargetScope.VIDEO,
            isBuiltIn = true,
            inputProfileNote = "Input: Standard Video"
        )
    )

    fun buildBuiltInLutData(id: String): CubeLut3D? {
        val meta = builtInLuts.find { it.id == id } ?: return null
        val size = 17
        val data = FloatArray(size * size * size * 3)
        var idx = 0
        for (b in 0 until size) {
            val bf = b / (size - 1f)
            for (g in 0 until size) {
                val gf = g / (size - 1f)
                for (r in 0 until size) {
                    val rf = r / (size - 1f)
                    val out = transformBuiltInRgb(id, rf, gf, bf)
                    data[idx++] = out[0].coerceIn(0f, 1f)
                    data[idx++] = out[1].coerceIn(0f, 1f)
                    data[idx++] = out[2].coerceIn(0f, 1f)
                }
            }
        }
        return CubeLut3D(title = meta.name, size = size, data = data)
    }

    private fun transformBuiltInRgb(id: String, rIn: Float, gIn: Float, bIn: Float): FloatArray {
        var r = rIn
        var g = gIn
        var b = bIn
        val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b

        when (id) {
            "lut_photo_natural_rec709" -> {
                r = sCurve(r, 1.12f)
                g = sCurve(g, 1.12f)
                b = sCurve(b, 1.12f)
            }
            "lut_photo_kodak_warm" -> {
                r = sCurve(r * 1.03f, 1.08f) + 0.015f * (1f - luma)
                g = sCurve(g * 1.00f, 1.06f)
                b = sCurve(b * 0.94f, 1.05f) + 0.01f * luma
            }
            "lut_photo_cinematic_teal_amber" -> {
                r = sCurve(r, 1.20f) + 0.04f * luma - 0.04f * (1f - luma)
                g = sCurve(g, 1.18f) + 0.01f * (1f - luma)
                b = sCurve(b, 1.18f) - 0.04f * luma + 0.06f * (1f - luma)
            }
            "lut_photo_vintage_matte" -> {
                r = (sCurve(r, 0.92f) * 0.88f + 0.06f) + 0.02f
                g = (sCurve(g, 0.92f) * 0.88f + 0.055f)
                b = (sCurve(b, 0.90f) * 0.84f + 0.06f)
            }
            "lut_photo_bw_high_contrast" -> {
                val mono = sCurve(0.299f * r + 0.587f * g + 0.114f * b, 1.38f)
                r = mono; g = mono; b = mono
            }
            "lut_video_log_inspired_to_rec709" -> {
                // Inverse of Lucum's Log Inspired curve + natural Rec.709 saturation recovery
                r = inverseLogCurve(r)
                g = inverseLogCurve(g)
                b = inverseLogCurve(b)
                val lum = 0.2126f * r + 0.7152f * g + 0.0722f * b
                val sat = 1.32f
                r = lum + (r - lum) * sat
                g = lum + (g - lum) * sat
                b = lum + (b - lum) * sat
            }
            "lut_video_log_inspired_cinema" -> {
                r = inverseLogCurve(r)
                g = inverseLogCurve(g)
                b = inverseLogCurve(b)
                val lum = 0.2126f * r + 0.7152f * g + 0.0722f * b
                val sat = 1.24f
                r = sCurve(lum + (r - lum) * sat, 1.15f) + 0.03f * lum - 0.03f * (1f - lum)
                g = sCurve(lum + (g - lum) * sat, 1.15f)
                b = sCurve(lum + (b - lum) * sat, 1.15f) - 0.04f * lum + 0.05f * (1f - lum)
            }
            "lut_video_flat_to_natural" -> {
                r = sCurve((r - 0.06f) / 0.88f, 1.26f)
                g = sCurve((g - 0.06f) / 0.88f, 1.26f)
                b = sCurve((b - 0.06f) / 0.88f, 1.26f)
                val lum = 0.2126f * r + 0.7152f * g + 0.0722f * b
                r = lum + (r - lum) * 1.18f
                g = lum + (g - lum) * 1.18f
                b = lum + (b - lum) * 1.18f
            }
            "lut_video_film_2383" -> {
                r = sCurve(r, 1.26f) + 0.02f * luma
                g = sCurve(g, 1.24f)
                b = sCurve(b * 0.96f, 1.22f) + 0.025f * (1f - luma)
            }
            "lut_video_cool_urban" -> {
                r = sCurve(r * 0.93f, 1.14f)
                g = sCurve(g * 0.99f, 1.14f)
                b = sCurve(b * 1.07f, 1.14f) + 0.02f * (1f - luma)
            }
            "lut_video_warm_golden" -> {
                r = sCurve(r * 1.07f, 1.12f) + 0.02f * luma
                g = sCurve(g * 1.01f, 1.12f)
                b = sCurve(b * 0.90f, 1.10f)
            }
        }
        return floatArrayOf(r.coerceIn(0f, 1f), g.coerceIn(0f, 1f), b.coerceIn(0f, 1f))
    }

    private fun sCurve(xIn: Float, strength: Float): Float {
        val x = xIn.coerceIn(0f, 1f)
        if (strength == 1f) return x
        val p = strength.coerceIn(0.4f, 2.5f)
        return if (x < 0.5f) {
            0.5f * (2f * x).pow(p)
        } else {
            1f - 0.5f * (2f * (1f - x)).pow(p)
        }
    }

    private fun inverseLogCurve(yIn: Float): Float {
        val y = ((yIn - 0.07f) / 0.86f).coerceIn(0f, 1f)
        // Inverse of log-like compression: expand midtones and blacks naturally
        return sCurve(y.pow(1.22f), 1.18f)
    }
}
