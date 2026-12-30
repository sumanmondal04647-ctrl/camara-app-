package com.example.domain.model

import android.net.Uri

data class GalleryMediaItem(
    val id: Long,
    val uri: Uri,
    val displayName: String,
    val mimeType: String,
    val isVideo: Boolean,
    val dateAddedSeconds: Long,
    val sizeBytes: Long,
    val width: Int,
    val height: Int,
    val durationMs: Long = 0L,
    val relativePath: String = "",
    val isRawDng: Boolean = false
)

data class MediaExifDetails(
    val fileName: String,
    val dimensions: String,
    val fileSizeLabel: String,
    val dateTaken: String,
    val cameraModel: String?,
    val aperture: String?,
    val shutterSpeed: String?,
    val iso: String?,
    val focalLength: String?,
    val colorProfileUsed: String?
)
