package com.example.domain.model

enum class LutCategory(val displayName: String) {
    NATURAL("Natural"),
    CINEMATIC("Cinematic"),
    FILM("Film"),
    PORTRAIT("Portrait"),
    STUDIO("Studio"),
    WARM("Warm"),
    COOL("Cool"),
    VINTAGE("Vintage"),
    BLACK_AND_WHITE("B&W"),
    FLAT("Flat"),
    LOG_CONVERSION("Log Conversion"),
    CREATIVE("Creative")
}

enum class LutTargetScope {
    PHOTO,
    VIDEO
}

data class LutMetadata(
    val id: String,
    val name: String,
    val category: LutCategory,
    val targetScope: LutTargetScope,
    val isBuiltIn: Boolean,
    val inputProfileNote: String? = null,
    val localFilePath: String? = null,
    val size: Int = 17
)

/**
 * Parsed 3D LUT in RGB major order: index = (b * size * size + g * size + r) * 3
 */
data class CubeLut3D(
    val title: String,
    val size: Int,
    val domainMin: FloatArray = floatArrayOf(0f, 0f, 0f),
    val domainMax: FloatArray = floatArrayOf(1f, 1f, 1f),
    val data: FloatArray // length = size * size * size * 3
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CubeLut3D) return false
        return title == other.title && size == other.size && data.contentEquals(other.data)
    }

    override fun hashCode(): Int {
        var result = title.hashCode()
        result = 31 * result + size
        result = 31 * result + data.contentHashCode()
        return result
    }
}
