package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.camera.PhotoOutputFormat
import com.example.domain.model.CameraResolutionOption
import com.example.domain.model.CaptureAspectRatio
import com.example.domain.model.LutTargetScope
import com.example.domain.model.PreviewQualityPreference
import com.example.domain.model.StabilizationOption
import com.example.domain.model.VideoQualityProfile
import com.example.ui.theme.LucumBackground
import com.example.ui.theme.LucumBlue
import com.example.ui.theme.LucumErrorText
import com.example.ui.theme.LucumGlassBorder
import com.example.ui.theme.LucumGlassPill
import com.example.ui.theme.LucumGlassSpecular
import com.example.ui.theme.LucumGlassSurface
import com.example.ui.theme.LucumPrimaryText
import com.example.ui.theme.LucumPrivacyGreen
import com.example.ui.theme.LucumSecondaryBackground
import com.example.ui.theme.LucumSecondaryText
import com.example.ui.theme.LucumWarningAmber
import java.util.Locale

@Composable
fun SettingsScreen(
    uiState: CameraUiState,
    onBack: () -> Unit,
    onUpdatePhotoResolution: (CameraResolutionOption) -> Unit,
    onUpdatePhotoFormat: (PhotoOutputFormat) -> Unit,
    onUpdateCaptureAspectRatio: (CaptureAspectRatio) -> Unit,
    onUpdateRawDng: (Boolean) -> Unit,
    onUpdateMirrorFront: (Boolean) -> Unit,
    onToggleLocationTagging: (Boolean) -> Unit,
    onUpdateVideoQuality: (VideoQualityProfile, Int) -> Unit,
    onUpdateStabilization: (StabilizationOption) -> Unit,
    onUpdateRememberFlags: (Boolean, Boolean, Boolean) -> Unit,
    onToggleTelemetry: () -> Unit,
    onRequestImportCube: (LutTargetScope) -> Unit,
    onDeleteCustomLut: (String) -> Unit,
    onUpdatePerformance: (Boolean, PreviewQualityPreference) -> Unit,
    onRequestPermissions: () -> Unit
) {
    BackHandler { onBack() }

    val lens = uiState.activeLens
    val prefs = uiState.prefs
    val profile = uiState.deviceProfile

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(LucumBackground)
            .statusBarsPadding()
            .navigationBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Liquid Glass Header Pill
        Row(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(LucumGlassSurface)
                    .border(1.dp, LucumGlassBorder, RoundedCornerShape(50))
                    .padding(start = 4.dp, end = 18.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(LucumGlassPill)
                        .testTag("settings_back_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to Camera", tint = LucumPrimaryText)
                }
                Spacer(Modifier.width(10.dp))
                Text("Lucum Settings", style = MaterialTheme.typography.titleMedium, color = LucumPrimaryText)
            }
        }

        LazyColumn(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .fillMaxSize()
                .padding(horizontal = 14.dp)
                .testTag("settings_list"),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Photo Settings
            item {
                SettingsSectionCard(title = "1. Photo Settings") {
                    if (lens != null && lens.supportedJpegSizes.isNotEmpty()) {
                        var resMenu by remember { mutableStateOf(false) }
                        val currentRes = lens.supportedJpegSizes.firstOrNull {
                            it.width == prefs.selectedJpegWidth && it.height == prefs.selectedJpegHeight
                        } ?: lens.supportedJpegSizes.first()

                        Box {
                            SettingsClickableRow(
                                title = "Photo Resolution (${lens.zoomLabel})",
                                subtitle = currentRes.label,
                                onClick = { resMenu = true },
                                tag = "setting_photo_resolution"
                            )
                            DropdownMenu(
                                expanded = resMenu,
                                onDismissRequest = { resMenu = false },
                                containerColor = LucumSecondaryBackground
                            ) {
                                lens.supportedJpegSizes.take(10).forEach { opt ->
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                opt.label,
                                                color = if (opt.width == currentRes.width && opt.height == currentRes.height) LucumBlue else LucumPrimaryText
                                            )
                                        },
                                        onClick = {
                                            resMenu = false
                                            onUpdatePhotoResolution(opt)
                                        }
                                    )
                                }
                            }
                        }
                    }

                    var fmtMenu by remember { mutableStateOf(false) }
                    Box {
                        SettingsClickableRow(
                            title = "Photo Output Format",
                            subtitle = prefs.photoOutputFormat.label,
                            onClick = { fmtMenu = true },
                            tag = "setting_photo_format"
                        )
                        DropdownMenu(expanded = fmtMenu, onDismissRequest = { fmtMenu = false }, containerColor = LucumSecondaryBackground) {
                            PhotoOutputFormat.entries.forEach { fmt ->
                                DropdownMenuItem(
                                    text = { Text(fmt.label, color = if (fmt == prefs.photoOutputFormat) LucumBlue else LucumPrimaryText) },
                                    onClick = { fmtMenu = false; onUpdatePhotoFormat(fmt) }
                                )
                            }
                        }
                    }

                    var aspectMenu by remember { mutableStateOf(false) }
                    Box {
                        SettingsClickableRow(
                            title = "Capture Aspect Ratio",
                            subtitle = "${prefs.captureAspectRatio.label} (Grid overlays do not crop captures)",
                            onClick = { aspectMenu = true },
                            tag = "setting_capture_aspect"
                        )
                        DropdownMenu(expanded = aspectMenu, onDismissRequest = { aspectMenu = false }, containerColor = LucumSecondaryBackground) {
                            CaptureAspectRatio.entries.forEach { ratio ->
                                DropdownMenuItem(
                                    text = { Text(ratio.label, color = if (ratio == prefs.captureAspectRatio) LucumBlue else LucumPrimaryText) },
                                    onClick = { aspectMenu = false; onUpdateCaptureAspectRatio(ratio) }
                                )
                            }
                        }
                    }

                    SettingsSwitchRow(
                        title = "Capture RAW (.DNG)",
                        subtitle = if (lens?.supportsRawDng == true) {
                            "Save genuine uncompressed DNG alongside JPEG"
                        } else {
                            "Unavailable: active sensor does not expose RAW_SENSOR output"
                        },
                        checked = prefs.rawDngEnabled && lens?.supportsRawDng == true,
                        enabled = lens?.supportsRawDng == true,
                        onCheckedChange = onUpdateRawDng,
                        tag = "setting_raw_dng"
                    )

                    SettingsSwitchRow(
                        title = "Mirror Front Selfie Photos",
                        subtitle = "Flip front-facing captures to match preview",
                        checked = prefs.mirrorFrontSelfie,
                        enabled = true,
                        onCheckedChange = onUpdateMirrorFront,
                        tag = "setting_mirror_front"
                    )

                    SettingsSwitchRow(
                        title = "Photo Location Tagging",
                        subtitle = "Embed coarse city-level EXIF coordinates when enabled",
                        checked = prefs.locationTaggingEnabled,
                        enabled = true,
                        onCheckedChange = onToggleLocationTagging,
                        tag = "setting_location_tagging"
                    )
                }
            }

            // 2. Video Settings
            item {
                SettingsSectionCard(title = "2. Video Settings") {
                    if (lens != null && lens.supportedVideoQualities.isNotEmpty()) {
                        var vidMenu by remember { mutableStateOf(false) }
                        val currentVid = lens.supportedVideoQualities.firstOrNull {
                            it.width == prefs.selectedVideoWidth && it.height == prefs.selectedVideoHeight
                        } ?: lens.supportedVideoQualities.first()
                        val currentFps = if (currentVid.supportedFps.contains(prefs.selectedVideoFps)) {
                            prefs.selectedVideoFps
                        } else currentVid.supportedFps.firstOrNull() ?: 30

                        Box {
                            SettingsClickableRow(
                                title = "Video Resolution & Frame Rate",
                                subtitle = "${currentVid.label} @ ${currentFps}fps",
                                onClick = { vidMenu = true },
                                tag = "setting_video_quality"
                            )
                            DropdownMenu(expanded = vidMenu, onDismissRequest = { vidMenu = false }, containerColor = LucumSecondaryBackground) {
                                lens.supportedVideoQualities.forEach { vq ->
                                    vq.supportedFps.forEach { fps ->
                                        val isSel = vq.width == currentVid.width && vq.height == currentVid.height && fps == currentFps
                                        DropdownMenuItem(
                                            text = {
                                                Text("${vq.label} (${vq.width}x${vq.height}) · ${fps}fps", color = if (isSel) LucumBlue else LucumPrimaryText)
                                            },
                                            onClick = { vidMenu = false; onUpdateVideoQuality(vq, fps) }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Stabilization options (only genuinely supported hardware/EIS modes)
                    var stabMenu by remember { mutableStateOf(false) }
                    val supportedStab = buildList {
                        add(StabilizationOption.OFF)
                        if (lens?.supportsOis == true) add(StabilizationOption.OIS)
                        if (lens?.supportsEis == true) add(StabilizationOption.EIS)
                        if (lens?.supportsOis == true && lens.supportsEis) add(StabilizationOption.HYBRID)
                    }
                    Box {
                        SettingsClickableRow(
                            title = "Video Stabilization",
                            subtitle = if (supportedStab.size <= 1) {
                                "Off (No hardware OIS/EIS detected on this lens)"
                            } else {
                                "Active: ${prefs.stabilizationOption.label}"
                            },
                            onClick = { if (supportedStab.size > 1) stabMenu = true },
                            tag = "setting_video_stabilization"
                        )
                        DropdownMenu(expanded = stabMenu, onDismissRequest = { stabMenu = false }, containerColor = LucumSecondaryBackground) {
                            supportedStab.forEach { opt ->
                                DropdownMenuItem(
                                    text = { Text(opt.label, color = if (opt == prefs.stabilizationOption) LucumBlue else LucumPrimaryText) },
                                    onClick = { stabMenu = false; onUpdateStabilization(opt) }
                                )
                            }
                        }
                    }
                }
            }

            // 3. Camera Controls
            item {
                SettingsSectionCard(title = "3. Camera Controls") {
                    SettingsSwitchRow(
                        title = "Remember Last Selected Camera",
                        subtitle = "Restore previous physical lens on launch",
                        checked = prefs.rememberLastCamera,
                        enabled = true,
                        onCheckedChange = { onUpdateRememberFlags(it, prefs.rememberColorMode, prefs.rememberFilter) },
                        tag = "setting_remember_camera"
                    )
                    SettingsSwitchRow(
                        title = "Remember Color Mode / Video Profile",
                        subtitle = "Keep last chosen color profile between sessions",
                        checked = prefs.rememberColorMode,
                        enabled = true,
                        onCheckedChange = { onUpdateRememberFlags(prefs.rememberLastCamera, it, prefs.rememberFilter) },
                        tag = "setting_remember_color"
                    )
                    SettingsSwitchRow(
                        title = "Remember Active Filter",
                        subtitle = "Keep separate photo and video filter choices",
                        checked = prefs.rememberFilter,
                        enabled = true,
                        onCheckedChange = { onUpdateRememberFlags(prefs.rememberLastCamera, prefs.rememberColorMode, it) },
                        tag = "setting_remember_filter"
                    )
                    SettingsSwitchRow(
                        title = "Live Exposure & Telemetry Strip",
                        subtitle = "Display live ISO, shutter speed, aperture, and FPS",
                        checked = prefs.showLiveHistogramStrip,
                        enabled = true,
                        onCheckedChange = { onToggleTelemetry() },
                        tag = "setting_live_telemetry"
                    )
                }
            }

            // 4. Color and Filters
            item {
                SettingsSectionCard(title = "4. Color and Filters") {
                    SettingsInfoRow("Active Photo Color Mode", prefs.photoColorMode.displayName)
                    SettingsInfoRow("Active Video Profile", prefs.videoProfile.displayName)
                    val activeLutName = uiState.allLuts.firstOrNull { it.id == prefs.videoLutId }?.name ?: "Off"
                    SettingsInfoRow("Active Video LUT", activeLutName)
                    SettingsInfoRow("Noise Reduction", "${(prefs.enhancement.noiseReductionIntensity * 100).toInt()}%")
                    SettingsInfoRow("Detail / Sharpness", "${(prefs.enhancement.detailEnhancement * 100).toInt()}% / ${(prefs.enhancement.sharpness * 100).toInt()}%")
                }
            }

            // 5. Video LUT Management
            item {
                SettingsSectionCard(title = "5. Video LUT Management (.cube)") {
                    ImportLutPill(
                        label = "Import Video .cube",
                        scope = LutTargetScope.VIDEO,
                        onClick = onRequestImportCube,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    val videoLutsCount = uiState.allLuts.count { it.targetScope == LutTargetScope.VIDEO }
                    val customLuts = uiState.allLuts.filter { !it.isBuiltIn && it.targetScope == LutTargetScope.VIDEO }
                    if (customLuts.isEmpty()) {
                        Text(
                            "No custom .cube Video LUTs imported yet. $videoLutsCount built-in Video & Log conversion LUTs are ready in the Studio sheet for all modes.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = LucumSecondaryText
                        )
                    } else {
                        customLuts.forEach { lut ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(lut.name, style = MaterialTheme.typography.bodyLarge, color = LucumPrimaryText)
                                    Text("VIDEO LUT · ${lut.size}x${lut.size}x${lut.size}", style = MaterialTheme.typography.bodyMedium, color = LucumSecondaryText)
                                }
                                IconButton(onClick = { onDeleteCustomLut(lut.id) }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete LUT", tint = LucumErrorText)
                                }
                            }
                        }
                    }
                }
            }

            // 6. Storage
            item {
                SettingsSectionCard(title = "6. Storage") {
                    val availGb = (profile?.availableStorageBytes ?: 0L) / (1024.0 * 1024.0 * 1024.0)
                    val totalGb = (profile?.totalStorageBytes ?: 0L) / (1024.0 * 1024.0 * 1024.0)
                    SettingsInfoRow(
                        "Available Internal Storage",
                        String.format(Locale.US, "%.2f GB / %.1f GB free", availGb, totalGb)
                    )
                    SettingsInfoRow("Save Location", "DCIM/Lucum (Android MediaStore)")
                    if (profile?.isLowStorage == true) {
                        Text(
                            "Warning: Less than 500 MB free. Captures are blocked to prevent incomplete files.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = LucumWarningAmber
                        )
                    }
                }
            }

            // 7. Performance
            item {
                SettingsSectionCard(title = "7. Performance & Thermal Optimization") {
                    SettingsSwitchRow(
                        title = "Automatic Device Optimization",
                        subtitle = "Adapts preview buffers and multi-frame burst depth to RAM & SoC tier",
                        checked = prefs.autoPerformanceOptimization,
                        enabled = true,
                        onCheckedChange = { onUpdatePerformance(it, prefs.previewQualityPreference) },
                        tag = "setting_auto_performance"
                    )
                    var pqMenu by remember { mutableStateOf(false) }
                    Box {
                        SettingsClickableRow(
                            title = "Preview Resolution Mode",
                            subtitle = prefs.previewQualityPreference.label,
                            onClick = { pqMenu = true },
                            tag = "setting_preview_quality"
                        )
                        DropdownMenu(expanded = pqMenu, onDismissRequest = { pqMenu = false }, containerColor = LucumSecondaryBackground) {
                            PreviewQualityPreference.entries.forEach { pq ->
                                DropdownMenuItem(
                                    text = { Text(pq.label, color = if (pq == prefs.previewQualityPreference) LucumBlue else LucumPrimaryText) },
                                    onClick = { pqMenu = false; onUpdatePerformance(prefs.autoPerformanceOptimization, pq) }
                                )
                            }
                        }
                    }
                    if (profile != null) {
                        SettingsInfoRow("Device Performance Tier", profile.performanceTier.label)
                        SettingsInfoRow("RAM (Available / Total)", "${profile.availableRamMb} MB / ${profile.totalRamMb} MB")
                        SettingsInfoRow("Thermal Status", profile.thermalState.label)
                    }
                }
            }

            // 8. Permissions
            item {
                SettingsSectionCard(title = "8. Permissions & Privacy") {
                    SettingsInfoRow("Camera", if (uiState.hasCameraPermission) "Granted" else "Denied (Required for viewfinder)")
                    SettingsInfoRow("Microphone", if (uiState.hasAudioPermission) "Granted" else "Denied (Video records without audio)")
                    SettingsInfoRow("Coarse Location", if (uiState.hasLocationPermission) "Granted" else "Not Requested / Denied")
                    if (!uiState.hasCameraPermission || !uiState.hasAudioPermission) {
                        Spacer(Modifier.height(6.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(LucumBlue)
                                .border(1.dp, LucumGlassSpecular, RoundedCornerShape(50))
                                .clickable { onRequestPermissions() }
                                .padding(horizontal = 16.dp, vertical = 11.dp)
                                .testTag("settings_grant_permissions_button")
                        ) {
                            Text("Grant Camera & Mic Permissions", style = MaterialTheme.typography.labelLarge, color = LucumPrimaryText)
                        }
                    }
                }
            }

            // 9. About Lucum & Hardware Inspector
            item {
                SettingsSectionCard(title = "9. About Lucum & Hardware Inspector") {
                    SettingsInfoRow("Application", "Lucum Camera 1.0")
                    if (profile != null) {
                        SettingsInfoRow("Device", "${profile.manufacturer} ${profile.model} (${profile.deviceCode})")
                        SettingsInfoRow("Android Version", "Android ${profile.androidVersion} (API ${profile.sdkInt})")
                        SettingsInfoRow("Chipset / Hardware", profile.socInfo)
                        SettingsInfoRow("Logical Multi-Camera", if (profile.supportsLogicalMultiCamera) "Supported" else "Not Exposed")
                        Spacer(Modifier.height(6.dp))
                        Text("Detected Physical & Logical Camera Lenses", style = MaterialTheme.typography.labelLarge, color = LucumBlue)
                        profile.detectedLenses.forEach { dLens ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 6.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(LucumBackground)
                                    .padding(10.dp)
                            ) {
                                Text(
                                    "${dLens.displayLabel} · ID ${dLens.idKey}",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = LucumPrimaryText
                                )
                                Text(
                                    "Level: ${dLens.hardwareLevelName} · ${dLens.primaryApertureLabel} · Eq ${dLens.equivalent35mmMm.toInt()}mm",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = LucumSecondaryText
                                )
                                Text(
                                    "Manual: ${if (dLens.supportsManualSensor) "Yes" else "No"} · MF: ${if (dLens.supportsManualFocus) "Yes" else "No"} · RAW: ${if (dLens.supportsRawDng) "DNG" else "No"} · OIS: ${if (dLens.supportsOis) "Yes" else "No"} · EIS: ${if (dLens.supportsEis) "Yes" else "No"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = LucumPrivacyGreen
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(LucumGlassSurface)
            .border(1.dp, LucumGlassBorder, RoundedCornerShape(24.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = LucumBlue)
        content()
    }
}

@Composable
private fun SettingsClickableRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    tag: String
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp)
            .testTag(tag)
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge, color = LucumPrimaryText)
        Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = LucumSecondaryText)
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    tag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) LucumPrimaryText else LucumSecondaryText.copy(alpha = 0.5f)
            )
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = LucumSecondaryText)
        }
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedThumbColor = LucumPrimaryText, checkedTrackColor = LucumBlue),
            modifier = Modifier.testTag(tag)
        )
    }
}

@Composable
private fun SettingsInfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = LucumSecondaryText)
        Spacer(Modifier.width(12.dp))
        Text(value, style = MaterialTheme.typography.labelMedium, color = LucumPrimaryText)
    }
}

@Composable
private fun ImportLutPill(
    label: String,
    scope: LutTargetScope,
    onClick: (LutTargetScope) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(LucumGlassPill)
            .border(1.dp, LucumGlassBorder, RoundedCornerShape(50))
            .clickable { onClick(scope) }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(Icons.Default.Add, contentDescription = label, tint = LucumBlue)
        Spacer(Modifier.width(4.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, color = LucumPrimaryText)
    }
}
