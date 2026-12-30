package com.example.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayCircleFilled
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.domain.model.GalleryMediaItem
import com.example.video.VideoPlaybackGuard
import com.example.ui.theme.LucumBackground
import com.example.ui.theme.LucumBlue
import com.example.ui.theme.LucumGlassBorder
import com.example.ui.theme.LucumGlassDarkPill
import com.example.ui.theme.LucumGlassPill
import com.example.ui.theme.LucumGlassSpecular
import com.example.ui.theme.LucumGlassSurface
import com.example.ui.theme.LucumPrimaryText
import com.example.ui.theme.LucumSecondaryBackground
import com.example.ui.theme.LucumSecondaryText

@Composable
fun GalleryScreen(
    items: List<GalleryMediaItem>,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onOpenItem: (GalleryMediaItem) -> Unit,
    onOpenExternalUri: (Uri, Boolean) -> Unit
) {
    BackHandler { onBack() }
    val context = LocalContext.current

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            val mime = context.contentResolver.getType(uri) ?: ""
            onOpenExternalUri(uri, mime.startsWith("video/"))
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LucumBackground)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Top Liquid Glass Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(LucumGlassSurface)
                    .border(1.dp, LucumGlassBorder, RoundedCornerShape(50))
                    .padding(start = 4.dp, end = 14.dp, top = 4.dp, bottom = 4.dp)
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(LucumGlassPill)
                        .testTag("gallery_back_button")
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back to Camera",
                        tint = LucumPrimaryText
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column {
                    Text("Lucum Gallery", style = MaterialTheme.typography.titleMedium, color = LucumPrimaryText)
                    Text("${items.size} items", style = MaterialTheme.typography.labelSmall, color = LucumSecondaryText)
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(LucumGlassSurface)
                        .border(1.dp, LucumGlassBorder, RoundedCornerShape(50))
                        .clickable {
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                            )
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                        .testTag("browse_device_media_button")
                ) {
                    Text("Device Media", style = MaterialTheme.typography.labelLarge, color = LucumPrimaryText)
                }
                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(LucumGlassSurface)
                        .border(1.dp, LucumGlassBorder, CircleShape)
                        .testTag("gallery_refresh_button")
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh Gallery", tint = LucumPrimaryText)
                }
            }
        }

        if (items.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier
                        .clip(RoundedCornerShape(28.dp))
                        .background(LucumGlassDarkPill)
                        .border(1.dp, LucumGlassBorder, RoundedCornerShape(28.dp))
                        .padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(LucumGlassPill)
                            .border(1.dp, LucumGlassBorder, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.PhotoLibrary,
                            contentDescription = null,
                            tint = LucumBlue,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    Text("No Lucum captures yet", style = MaterialTheme.typography.headlineSmall, color = LucumPrimaryText)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Capture photos or videos with Lucum to inspect EXIF metadata, zoom full resolution, or play back footage here.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = LucumSecondaryText
                    )
                    Spacer(Modifier.height(22.dp))
                    Button(
                        onClick = onBack,
                        shape = RoundedCornerShape(50),
                        colors = ButtonDefaults.buttonColors(containerColor = LucumBlue),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("empty_gallery_camera_button")
                    ) {
                        Icon(Icons.Default.CameraAlt, contentDescription = null, tint = LucumPrimaryText)
                        Spacer(Modifier.width(8.dp))
                        Text("Open Viewfinder", color = LucumPrimaryText)
                    }
                }
            }
        } else {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val columns = if (maxWidth >= 700.dp) 5 else 3
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    contentPadding = PaddingValues(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("gallery_grid")
                ) {
                    items(items, key = { "${it.id}_${it.displayName}" }) { item ->
                        Box(
                            modifier = Modifier
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(16.dp))
                                .background(LucumSecondaryBackground)
                                .border(1.dp, LucumGlassBorder, RoundedCornerShape(16.dp))
                                .clickable { onOpenItem(item) }
                                .testTag("gallery_item_${item.id}")
                        ) {
                            AsyncImage(
                                model = ImageRequest.Builder(context)
                                    .data(item.uri)
                                    .size(360)
                                    .crossfade(true)
                                    .build(),
                                contentDescription = item.displayName,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )

                            if (item.isVideo) {
                                Icon(
                                    Icons.Default.PlayCircleFilled,
                                    contentDescription = "Video",
                                    tint = LucumPrimaryText,
                                    modifier = Modifier
                                        .align(Alignment.Center)
                                        .size(34.dp)
                                )
                                val safeDurMs = VideoPlaybackGuard.sanitizeDurationMs(item.durationMs)
                                if (safeDurMs > 0L) {
                                    val durLabel = VideoPlaybackGuard.formatTimeMs(safeDurMs)
                                    Text(
                                        text = durLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = LucumPrimaryText,
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(6.dp)
                                            .clip(RoundedCornerShape(50))
                                            .background(LucumGlassDarkPill)
                                            .border(0.8.dp, LucumGlassBorder, RoundedCornerShape(50))
                                            .padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
                            } else if (item.isRawDng) {
                                Text(
                                    text = "RAW",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = LucumPrimaryText,
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(6.dp)
                                        .clip(RoundedCornerShape(50))
                                        .background(LucumBlue)
                                        .border(0.8.dp, LucumGlassSpecular, RoundedCornerShape(50))
                                        .padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
