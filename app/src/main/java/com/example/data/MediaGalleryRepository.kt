package com.example.data

import android.content.ContentUris
import android.content.Context
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.example.domain.model.GalleryMediaItem
import com.example.domain.model.MediaExifDetails
import com.example.video.VideoPlaybackGuard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MediaGalleryRepository(private val context: Context) {

    suspend fun loadLucumMedia(): List<GalleryMediaItem> = withContext(Dispatchers.IO) {
        val items = mutableListOf<GalleryMediaItem>()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            queryMediaStoreImages(items)
            queryMediaStoreVideos(items)
        } else {
            queryLegacyLucumDirectory(items)
        }

        items.sortedByDescending { it.dateAddedSeconds }
    }

    private fun queryMediaStoreImages(out: MutableList<GalleryMediaItem>) {
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.MIME_TYPE,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.WIDTH,
            MediaStore.Images.Media.HEIGHT,
            MediaStore.Images.Media.RELATIVE_PATH
        )
        val selection = "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?"
        val args = arrayOf("%Lucum%")
        val sort = "${MediaStore.Images.Media.DATE_ADDED} DESC"

        try {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                args,
                sort
            )?.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val nameCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
                val mimeCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.MIME_TYPE)
                val dateCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
                val sizeCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
                val wCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.WIDTH)
                val hCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.HEIGHT)
                val pathCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.RELATIVE_PATH)

                while (c.moveToNext()) {
                    val id = c.getLong(idCol)
                    val name = c.getString(nameCol) ?: "Photo"
                    val mime = c.getString(mimeCol) ?: "image/jpeg"
                    val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                    out.add(
                        GalleryMediaItem(
                            id = id,
                            uri = uri,
                            displayName = name,
                            mimeType = mime,
                            isVideo = false,
                            dateAddedSeconds = c.getLong(dateCol),
                            sizeBytes = c.getLong(sizeCol),
                            width = c.getInt(wCol),
                            height = c.getInt(hCol),
                            relativePath = c.getString(pathCol) ?: "",
                            isRawDng = name.endsWith(".dng", ignoreCase = true) || mime.contains("dng", ignoreCase = true)
                        )
                    )
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun queryMediaStoreVideos(out: MutableList<GalleryMediaItem>) {
        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.MIME_TYPE,
            MediaStore.Video.Media.DATE_ADDED,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.RELATIVE_PATH
        )
        val selection = "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ?"
        val args = arrayOf("%Lucum%")
        val sort = "${MediaStore.Video.Media.DATE_ADDED} DESC"

        try {
            context.contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                args,
                sort
            )?.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val nameCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                val mimeCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.MIME_TYPE)
                val dateCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
                val sizeCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
                val wCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.WIDTH)
                val hCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.HEIGHT)
                val durCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
                val pathCol = c.getColumnIndexOrThrow(MediaStore.Video.Media.RELATIVE_PATH)

                while (c.moveToNext()) {
                    val id = c.getLong(idCol)
                    val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
                    val rawDurMs = c.getLong(durCol)
                    val safeDurMs = VideoPlaybackGuard.resolveSafeDurationMs(
                        context = context,
                        videoUri = uri,
                        playerReportedDurationMs = rawDurMs
                    )
                    out.add(
                        GalleryMediaItem(
                            id = id,
                            uri = uri,
                            displayName = c.getString(nameCol) ?: "Video",
                            mimeType = c.getString(mimeCol) ?: "video/mp4",
                            isVideo = true,
                            dateAddedSeconds = c.getLong(dateCol),
                            sizeBytes = c.getLong(sizeCol),
                            width = c.getInt(wCol),
                            height = c.getInt(hCol),
                            durationMs = safeDurMs,
                            relativePath = c.getString(pathCol) ?: ""
                        )
                    )
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun queryLegacyLucumDirectory(out: MutableList<GalleryMediaItem>) {
        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DCIM), "Lucum")
        if (!dir.exists()) return
        val files = dir.listFiles() ?: return
        files.forEachIndexed { index, file ->
            val name = file.name
            val isVid = name.endsWith(".mp4", ignoreCase = true)
            val isDng = name.endsWith(".dng", ignoreCase = true)
            out.add(
                GalleryMediaItem(
                    id = file.lastModified() + index,
                    uri = Uri.fromFile(file),
                    displayName = name,
                    mimeType = when {
                        isVid -> "video/mp4"
                        isDng -> "image/x-adobe-dng"
                        name.endsWith(".png", ignoreCase = true) -> "image/png"
                        else -> "image/jpeg"
                    },
                    isVideo = isVid,
                    dateAddedSeconds = file.lastModified() / 1000L,
                    sizeBytes = file.length(),
                    width = 0,
                    height = 0,
                    durationMs = if (isVid) VideoPlaybackGuard.extractDurationFromPathMs(file.absolutePath) else 0L,
                    isRawDng = isDng
                )
            )
        }
    }

    suspend fun readExifDetails(item: GalleryMediaItem): MediaExifDetails = withContext(Dispatchers.IO) {
        val sizeMb = String.format(Locale.US, "%.2f MB", item.sizeBytes / (1024.0 * 1024.0))
        val formattedDate = SimpleDateFormat("MMM d, yyyy · HH:mm:ss", Locale.getDefault())
            .format(Date(item.dateAddedSeconds * 1000L))

        var model: String? = null
        var aperture: String? = null
        var shutter: String? = null
        var iso: String? = null
        var focal: String? = null
        var desc: String? = null

        if (!item.isVideo) {
            try {
                context.contentResolver.openInputStream(item.uri)?.use { stream ->
                    val exif = ExifInterface(stream)
                    model = exif.getAttribute(ExifInterface.TAG_MODEL)
                    aperture = exif.getAttribute(ExifInterface.TAG_F_NUMBER)?.let { "f/$it" }
                    shutter = exif.getAttribute(ExifInterface.TAG_EXPOSURE_TIME)?.toDoubleOrNull()?.let { sec ->
                        if (sec >= 1.0) String.format(Locale.US, "%.1fs", sec)
                        else if (sec > 0.0) "1/${(1.0 / sec).toInt()}s" else null
                    }
                    iso = exif.getAttribute(ExifInterface.TAG_ISO_SPEED_RATINGS)?.let { "ISO $it" }
                    focal = exif.getAttribute(ExifInterface.TAG_FOCAL_LENGTH)?.let { raw ->
                        if (raw.contains("/")) {
                            val parts = raw.split("/")
                            val num = parts[0].toDoubleOrNull() ?: 0.0
                            val den = parts[1].toDoubleOrNull() ?: 1.0
                            String.format(Locale.US, "%.1fmm", num / den.coerceAtLeast(1.0))
                        } else "${raw}mm"
                    }
                    desc = exif.getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION)
                }
            } catch (_: Exception) {
            }
        }

        val dims = if (item.width > 0 && item.height > 0) "${item.width} x ${item.height}" else "Native"
        MediaExifDetails(
            fileName = item.displayName,
            dimensions = dims,
            fileSizeLabel = sizeMb,
            dateTaken = formattedDate,
            cameraModel = model,
            aperture = aperture,
            shutterSpeed = shutter,
            iso = iso,
            focalLength = focal,
            colorProfileUsed = desc
        )
    }

    suspend fun deleteMediaItem(item: GalleryMediaItem): Boolean = withContext(Dispatchers.IO) {
        try {
            if (item.uri.scheme == "file") {
                File(item.uri.path ?: return@withContext false).delete()
            } else {
                context.contentResolver.delete(item.uri, null, null) > 0
            }
        } catch (_: Exception) {
            false
        }
    }
}
