package com.example.ui

import android.content.Intent
import android.media.MediaPlayer
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.domain.model.GalleryMediaItem
import com.example.domain.model.MediaExifDetails
import com.example.ui.theme.LucumBackground
import com.example.ui.theme.LucumBlue
import com.example.ui.theme.LucumErrorText
import com.example.ui.theme.LucumGlassBorder
import com.example.ui.theme.LucumGlassDarkPill
import com.example.ui.theme.LucumGlassPill
import com.example.ui.theme.LucumGlassSurface
import com.example.ui.theme.LucumPrimaryText
import com.example.ui.theme.LucumSecondaryBackground
import com.example.ui.theme.LucumSecondaryText
import com.example.config.CameraLabConfig
import com.example.video.VideoPlaybackGuard
import kotlinx.coroutines.delay

@Composable
fun MediaViewerScreen(
    item: GalleryMediaItem,
    exifDetails: MediaExifDetails?,
    onBack: () -> Unit,
    onDelete: (GalleryMediaItem) -> Unit
) {
    BackHandler { onBack() }

    val context = LocalContext.current
    var showDetailsDialog by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        // Full-bleed Media Content
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            if (item.isVideo) {
                VideoPlaybackView(item = item)
            } else {
                ZoomablePhotoView(item = item)
            }
        }

        // Floating Liquid Glass Top Pill
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .clip(RoundedCornerShape(50))
                .background(LucumGlassDarkPill)
                .border(1.dp, LucumGlassBorder, RoundedCornerShape(50))
                .padding(start = 4.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(LucumGlassPill)
                    .testTag("viewer_back_button")
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to Gallery", tint = LucumPrimaryText)
            }
            Spacer(Modifier.width(10.dp))
            Text(
                text = item.displayName,
                style = MaterialTheme.typography.titleMedium,
                color = LucumPrimaryText,
                maxLines = 1
            )
        }

        // Floating Liquid Glass Bottom Action Capsule
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 14.dp)
                .clip(RoundedCornerShape(50))
                .background(LucumGlassDarkPill)
                .border(1.dp, LucumGlassBorder, RoundedCornerShape(50))
                .padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = {
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = item.mimeType
                        putExtra(Intent.EXTRA_STREAM, item.uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(shareIntent, "Share via"))
                },
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(LucumGlassSurface)
                    .testTag("viewer_share_button")
            ) {
                Icon(Icons.Default.Share, contentDescription = "Share Media", tint = LucumPrimaryText)
            }

            IconButton(
                onClick = { showDetailsDialog = true },
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(LucumGlassSurface)
                    .testTag("viewer_details_button")
            ) {
                Icon(Icons.Default.Info, contentDescription = "View Media Details", tint = LucumPrimaryText)
            }

            IconButton(
                onClick = { showDeleteConfirm = true },
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(LucumGlassSurface)
                    .testTag("viewer_delete_button")
            ) {
                Icon(Icons.Default.Delete, contentDescription = "Delete Media", tint = LucumErrorText)
            }
        }
    }

    if (showDetailsDialog) {
        AlertDialog(
            onDismissRequest = { showDetailsDialog = false },
            containerColor = LucumSecondaryBackground,
            title = { Text("Media Details", color = LucumPrimaryText) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    DetailRow("File", exifDetails?.fileName ?: item.displayName)
                    DetailRow("Dimensions", exifDetails?.dimensions ?: "${item.width} x ${item.height}")
                    DetailRow("Size", exifDetails?.fileSizeLabel ?: "${item.sizeBytes / 1024} KB")
                    exifDetails?.dateTaken?.let { DetailRow("Captured", it) }
                    exifDetails?.cameraModel?.let { DetailRow("Device", it) }
                    exifDetails?.aperture?.let { DetailRow("Aperture", it) }
                    exifDetails?.shutterSpeed?.let { DetailRow("Shutter", it) }
                    exifDetails?.iso?.let { DetailRow("ISO", it) }
                    exifDetails?.focalLength?.let { DetailRow("Focal Length", it) }
                    exifDetails?.colorProfileUsed?.let { DetailRow("Mode / Profile", it) }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDetailsDialog = false }) {
                    Text("Close", color = LucumBlue)
                }
            }
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            containerColor = LucumSecondaryBackground,
            title = { Text("Delete permanently?", color = LucumPrimaryText) },
            text = {
                Text(
                    "Remove ${item.displayName} from device storage?",
                    color = LucumSecondaryText
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        onDelete(item)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = LucumErrorText)
                ) {
                    Text("Delete", color = LucumBackground)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("Cancel", color = LucumPrimaryText)
                }
            }
        )
    }
}

@Composable
private fun ZoomablePhotoView(item: GalleryMediaItem) {
    val context = LocalContext.current
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }

    AsyncImage(
        model = ImageRequest.Builder(context)
            .data(item.uri)
            .crossfade(true)
            .build(),
        contentDescription = item.displayName,
        contentScale = ContentScale.Fit,
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(item.uri) {
                detectTapGestures(
                    onDoubleTap = {
                        if (scale > 1.1f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            scale = 2.5f
                        }
                    }
                )
            }
            .pointerInput(item.uri) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val newScale = (scale * zoom).coerceIn(1f, 6f)
                    scale = newScale
                    offset = if (newScale > 1.02f) offset + pan else Offset.Zero
                }
            }
            .graphicsLayer(
                scaleX = scale,
                scaleY = scale,
                translationX = offset.x,
                translationY = offset.y
            )
            .testTag("zoomable_photo_view")
    )
}

@Composable
private fun VideoPlaybackView(item: GalleryMediaItem) {
    var mediaPlayer by remember(item.uri) { mutableStateOf<MediaPlayer?>(null) }
    var isPrepared by remember(item.uri) { mutableStateOf(false) }
    var isPlaying by remember(item.uri) { mutableStateOf(false) }
    var durationMs by remember(item.uri) { mutableLongStateOf(0L) }
    var positionMs by remember(item.uri) { mutableLongStateOf(0L) }

    LaunchedEffect(item.uri, isPlaying, isPrepared, mediaPlayer) {
        while (isPlaying && isPrepared && mediaPlayer != null) {
            val rawPos = runCatching { mediaPlayer?.currentPosition ?: 0 }.getOrDefault(0)
            positionMs = VideoPlaybackGuard.sanitizePositionMs(rawPos, durationMs)
            delay(CameraLabConfig.VideoPlayback.PROGRESS_UPDATE_INTERVAL_MS)
        }
    }

    DisposableEffect(item.uri) {
        onDispose {
            isPlaying = false
            isPrepared = false
            positionMs = 0L
            runCatching {
                mediaPlayer?.stop()
                mediaPlayer?.release()
            }
            mediaPlayer = null
        }
    }

    val snapshot = VideoPlaybackGuard.buildSnapshot(positionMs, durationMs)

    Box(modifier = Modifier.fillMaxSize()) {
        key(item.uri) {
            AndroidView(
                factory = { ctx ->
                    SurfaceView(ctx).apply {
                        holder.addCallback(object : SurfaceHolder.Callback {
                            override fun surfaceCreated(holder: SurfaceHolder) {
                                runCatching {
                                    mediaPlayer?.release()
                                }
                                isPrepared = false
                                isPlaying = false
                                positionMs = 0L
                                val mp = MediaPlayer().apply {
                                    setDataSource(ctx, item.uri)
                                    setDisplay(holder)
                                    setOnPreparedListener { player ->
                                        isPrepared = true
                                        durationMs = VideoPlaybackGuard.resolveSafeDurationMs(
                                            context = ctx,
                                            videoUri = item.uri,
                                            playerReportedDurationMs = player.duration.toLong(),
                                            fallbackDurationMs = item.durationMs
                                        )
                                        runCatching { player.seekTo(0) }
                                        positionMs = 0L
                                        player.start()
                                        isPlaying = true
                                    }
                                    setOnCompletionListener { player ->
                                        isPlaying = false
                                        positionMs = 0L
                                        runCatching { player.seekTo(0) }
                                    }
                                    setOnErrorListener { _, _, _ ->
                                        isPlaying = false
                                        isPrepared = false
                                        positionMs = 0L
                                        true
                                    }
                                    prepareAsync()
                                }
                                mediaPlayer = mp
                            }
                            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}
                            override fun surfaceDestroyed(holder: SurfaceHolder) {
                                isPlaying = false
                                isPrepared = false
                                positionMs = 0L
                                runCatching {
                                    mediaPlayer?.release()
                                }
                                mediaPlayer = null
                            }
                        })
                    }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("video_player_surface")
            )
        }

        // Playback controls Liquid Glass bar (positioned above bottom action capsule)
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, bottom = 84.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(LucumGlassDarkPill)
                .border(1.dp, LucumGlassBorder, RoundedCornerShape(26.dp))
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = {
                        val mp = mediaPlayer ?: return@IconButton
                        if (!isPrepared) return@IconButton
                        val currentlyPlaying = runCatching { mp.isPlaying }.getOrDefault(false)
                        if (currentlyPlaying) {
                            runCatching { mp.pause() }
                            isPlaying = false
                        } else {
                            if (VideoPlaybackGuard.shouldResetToStart(positionMs, durationMs)) {
                                runCatching { mp.seekTo(0) }
                                positionMs = 0L
                            }
                            runCatching { mp.start() }
                            isPlaying = true
                        }
                    },
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(LucumBlue)
                        .testTag("video_play_pause_button")
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (isPlaying) "Pause Video" else "Play Video",
                        tint = LucumPrimaryText
                    )
                }

                Spacer(Modifier.width(10.dp))

                Slider(
                    value = snapshot.progress,
                    onValueChange = { progress ->
                        val targetMs = VideoPlaybackGuard.progressToSeekTargetMs(progress, durationMs)
                        positionMs = targetMs
                        if (isPrepared) {
                            val safeSeekInt = VideoPlaybackGuard.toSafeLegacySeekInt(targetMs, durationMs)
                            runCatching { mediaPlayer?.seekTo(safeSeekInt) }
                        }
                    },
                    valueRange = 0f..1f,
                    colors = SliderDefaults.colors(thumbColor = LucumBlue, activeTrackColor = LucumBlue),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("video_seek_slider")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(snapshot.formattedPosition, style = MaterialTheme.typography.labelSmall, color = LucumSecondaryText)
                Text(snapshot.formattedDuration, style = MaterialTheme.typography.labelSmall, color = LucumSecondaryText)
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = LucumSecondaryText)
        Spacer(Modifier.width(12.dp))
        Text(value, style = MaterialTheme.typography.labelMedium, color = LucumPrimaryText)
    }
}
