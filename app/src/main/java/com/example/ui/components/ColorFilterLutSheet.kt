package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.camera.FilterCatalog
import com.example.data.LucumPreferences
import com.example.domain.model.CameraLensInfo
import com.example.domain.model.CameraMode
import com.example.domain.model.ImageEnhancementSettings
import com.example.domain.model.LutMetadata
import com.example.domain.model.LutTargetScope
import com.example.domain.model.PhotoColorMode
import com.example.domain.model.PhotoFilterPreset
import com.example.domain.model.VideoColorProfile
import com.example.domain.model.VideoFilterPreset
import com.example.ui.theme.InterFontFamily
import com.example.ui.theme.LucumBlue
import com.example.ui.theme.LucumLiquidGlassBase
import com.example.ui.theme.LucumLiquidGlassSheen
import com.example.ui.theme.LucumPrimaryText
import com.example.ui.theme.LucumWarningAmber
import kotlin.math.roundToInt

private object StudioGlassTokens {
    val InnerGlassFill: Color = LucumLiquidGlassBase.copy(alpha = 0.16f)
    val InnerGlassBorder: Color = LucumLiquidGlassSheen.copy(alpha = 0.25f)
    val InnerGlassBorderWidth = 0.9.dp
    val ActiveRimWidth = 0.9.dp
    val ControlHeight = 34.dp
    val CloseVisualSize = 40.dp
    val TrackHeight = 6.dp
    val ThumbSize = 18.dp
    val TrackInactiveFill: Color = LucumLiquidGlassSheen.copy(alpha = 0.16f)
    val TrackInactiveBorder: Color = LucumLiquidGlassSheen.copy(alpha = 0.24f)
    val TrackActiveDisabled: Color = LucumLiquidGlassSheen.copy(alpha = 0.24f)
    val ThumbDisabled: Color = LucumLiquidGlassSheen.copy(alpha = 0.45f)
    val ThumbRingActive: Color = LucumBlue.copy(alpha = 0.85f)
    val ThumbRingDisabled: Color = LucumLiquidGlassBase.copy(alpha = 0.22f)
    val PillLabelStyle = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 12.5.sp,
        lineHeight = 16.sp,
        textAlign = TextAlign.Center,
        platformStyle = PlatformTextStyle(includeFontPadding = false)
    )
    val TabLabelStyle = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.5.sp,
        lineHeight = 16.sp,
        textAlign = TextAlign.Center,
        platformStyle = PlatformTextStyle(includeFontPadding = false)
    )
}

private object StudioSheetTypography {
    val SectionTitle = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.5.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.1.sp
    )
    val SecondaryLabel = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 11.5.sp,
        lineHeight = 15.sp,
        letterSpacing = 0.1.sp
    )
    val HelperText = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 11.5.sp,
        lineHeight = 16.sp
    )
    val PercentageReadout = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontFeatureSettings = "tnum",
        textAlign = TextAlign.End
    )
    val SectionTitleColor: Color = LucumPrimaryText.copy(alpha = 0.95f)
    val SecondaryLabelColor: Color = LucumPrimaryText.copy(alpha = 0.72f)
    val HelperTextColor: Color = LucumPrimaryText.copy(alpha = 0.70f)
}

private enum class StudioPanelTab(val label: String) {
    COLOR("Color"),
    FILTERS("Filter"),
    LUTS("Video LUT"),
    ENHANCE("Enhance")
}

@Composable
fun ColorFilterLutSheet(
    mode: CameraMode,
    lens: CameraLensInfo?,
    prefs: LucumPreferences,
    allLuts: List<LutMetadata>,
    onSelectPhotoColorMode: (PhotoColorMode, Float) -> Unit,
    onSelectPhotoFilter: (PhotoFilterPreset, Float) -> Unit,
    onSelectVideoProfile: (VideoColorProfile, Float) -> Unit,
    onSelectVideoFilter: (VideoFilterPreset, Float) -> Unit,
    onSelectVideoLut: (String?, Float) -> Unit,
    onRequestImportCube: (LutTargetScope) -> Unit,
    onUpdateEnhancement: ((ImageEnhancementSettings) -> ImageEnhancementSettings) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    var activeTab by remember { mutableStateOf(StudioPanelTab.COLOR) }
    val isVideo = mode.isVideoMode

    LiquidGlassContainer(
        shape = LiquidGlassDefaults.PanelShape,
        contentAlignment = Alignment.TopStart,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .testTag("studio_effects_panel")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
        // Liquid Glass segmented header tabs
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState())
                    .clip(LiquidGlassDefaults.PillShape)
                    .background(StudioGlassTokens.InnerGlassFill)
                    .border(
                        StudioGlassTokens.InnerGlassBorderWidth,
                        StudioGlassTokens.InnerGlassBorder,
                        LiquidGlassDefaults.PillShape
                    )
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                StudioPanelTab.entries.forEach { tab ->
                    val selected = activeTab == tab
                    Box(
                        modifier = Modifier
                            .height(StudioGlassTokens.ControlHeight)
                            .then(
                                if (selected) {
                                    Modifier.liquidGlassActive(
                                        shape = LiquidGlassDefaults.PillShape,
                                        borderWidth = StudioGlassTokens.ActiveRimWidth
                                    )
                                } else {
                                    Modifier.clip(LiquidGlassDefaults.PillShape)
                                }
                            )
                            .clickable { activeTab = tab }
                            .padding(horizontal = 12.dp)
                            .testTag("studio_tab_${tab.name.lowercase()}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = tab.label,
                            style = StudioGlassTokens.TabLabelStyle,
                            color = if (selected) LucumPrimaryText else StudioSheetTypography.SecondaryLabelColor,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Clip,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .size(48.dp)
                    .clip(CircleShape)
                    .semantics { contentDescription = "Close Studio Panel" }
                    .clickable(onClick = onClose)
                    .testTag("studio_close_button"),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(StudioGlassTokens.CloseVisualSize)
                        .clip(CircleShape)
                        .background(StudioGlassTokens.InnerGlassFill)
                        .border(
                            StudioGlassTokens.InnerGlassBorderWidth,
                            StudioGlassTokens.InnerGlassBorder,
                            CircleShape
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = null,
                        tint = LucumPrimaryText,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        when (activeTab) {
            StudioPanelTab.COLOR -> {
                if (isVideo) {
                    val activeIntensity = prefs.videoProfileIntensity
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Video Color Profile",
                            style = StudioSheetTypography.SectionTitle,
                            color = StudioSheetTypography.SectionTitleColor,
                            modifier = Modifier.alignByBaseline()
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = "Preview Only",
                            style = StudioSheetTypography.SecondaryLabel,
                            color = StudioSheetTypography.SecondaryLabelColor,
                            modifier = Modifier.alignByBaseline()
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        VideoColorProfile.entries.forEach { profile ->
                            val selected = prefs.videoProfile == profile
                            GlassPresetPill(
                                label = profile.displayName,
                                selected = selected,
                                onClick = {
                                    val nextIntensity = if (activeIntensity < 0.05f && profile != VideoColorProfile.STANDARD) 1.0f else activeIntensity
                                    onSelectVideoProfile(profile, nextIntensity)
                                },
                                tag = "video_profile_${profile.name.lowercase()}"
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = prefs.videoProfile.description,
                        style = StudioSheetTypography.HelperText,
                        color = StudioSheetTypography.HelperTextColor
                    )
                    prefs.videoProfile.warningNote?.let { warn ->
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = warn,
                            style = StudioSheetTypography.HelperText,
                            color = LucumWarningAmber
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    GlassIntensitySlider(
                        label = "Color Intensity",
                        value = activeIntensity,
                        enabled = prefs.videoProfile != VideoColorProfile.STANDARD,
                        onValueChange = { onSelectVideoProfile(prefs.videoProfile, it) },
                        sliderTag = "color_intensity_slider"
                    )
                } else {
                    val activeIntensity = prefs.photoColorIntensity
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Color Mode",
                            style = StudioSheetTypography.SectionTitle,
                            color = StudioSheetTypography.SectionTitleColor,
                            modifier = Modifier.alignByBaseline()
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = "Live Preview",
                            style = StudioSheetTypography.SecondaryLabel,
                            color = StudioSheetTypography.SecondaryLabelColor,
                            modifier = Modifier.alignByBaseline()
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PhotoColorMode.entries.forEach { cm ->
                            val selected = prefs.photoColorMode == cm
                            GlassPresetPill(
                                label = cm.displayName,
                                selected = selected,
                                onClick = {
                                    val nextIntensity = if (activeIntensity < 0.05f && cm != PhotoColorMode.STANDARD) 1.0f else activeIntensity
                                    onSelectPhotoColorMode(cm, nextIntensity)
                                },
                                tag = "photo_color_${cm.name.lowercase()}"
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = prefs.photoColorMode.description,
                        style = StudioSheetTypography.HelperText,
                        color = StudioSheetTypography.HelperTextColor
                    )
                    Spacer(Modifier.height(6.dp))
                    GlassIntensitySlider(
                        label = "Color Intensity",
                        value = activeIntensity,
                        enabled = prefs.photoColorMode != PhotoColorMode.STANDARD,
                        onValueChange = { onSelectPhotoColorMode(prefs.photoColorMode, it) },
                        sliderTag = "color_intensity_slider"
                    )
                }
            }

            StudioPanelTab.FILTERS -> {
                if (isVideo) {
                    val activeFilter = FilterCatalog.videoFilters.firstOrNull { it.id == prefs.videoFilterId }
                        ?: FilterCatalog.videoFilters.first()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Video Filters",
                            style = StudioSheetTypography.SectionTitle,
                            color = StudioSheetTypography.SectionTitleColor,
                            modifier = Modifier.alignByBaseline()
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = "Live Preview",
                            style = StudioSheetTypography.SecondaryLabel,
                            color = StudioSheetTypography.SecondaryLabelColor,
                            modifier = Modifier.alignByBaseline()
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterCatalog.videoFilters.forEach { preset ->
                            val selected = preset.id == activeFilter.id
                            GlassPresetPill(
                                label = preset.name,
                                selected = selected,
                                onClick = {
                                    val nextIntensity = if (prefs.videoFilterIntensity < 0.05f && preset.id != "video_none") 1.0f else prefs.videoFilterIntensity
                                    onSelectVideoFilter(preset, nextIntensity)
                                },
                                tag = "video_filter_${preset.id}"
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "${activeFilter.category.displayName} · ${activeFilter.name}",
                        style = StudioSheetTypography.HelperText,
                        color = StudioSheetTypography.HelperTextColor
                    )
                    Spacer(Modifier.height(6.dp))
                    GlassIntensitySlider(
                        label = "Filter Intensity",
                        value = prefs.videoFilterIntensity,
                        enabled = activeFilter.id != "video_none",
                        onValueChange = { onSelectVideoFilter(activeFilter, it) },
                        sliderTag = "filter_intensity_slider"
                    )
                } else {
                    val activeFilter = FilterCatalog.photoFilters.firstOrNull { it.id == prefs.photoFilterId }
                        ?: FilterCatalog.photoFilters.first()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Photo Filters",
                            style = StudioSheetTypography.SectionTitle,
                            color = StudioSheetTypography.SectionTitleColor,
                            modifier = Modifier.alignByBaseline()
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = "Live Preview",
                            style = StudioSheetTypography.SecondaryLabel,
                            color = StudioSheetTypography.SecondaryLabelColor,
                            modifier = Modifier.alignByBaseline()
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterCatalog.photoFilters.forEach { preset ->
                            val selected = preset.id == activeFilter.id
                            GlassPresetPill(
                                label = preset.name,
                                selected = selected,
                                onClick = {
                                    val nextIntensity = if (prefs.photoFilterIntensity < 0.05f && preset.id != "photo_none") 1.0f else prefs.photoFilterIntensity
                                    onSelectPhotoFilter(preset, nextIntensity)
                                },
                                tag = "photo_filter_${preset.id}"
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "${activeFilter.category.displayName} · ${activeFilter.name}",
                        style = StudioSheetTypography.HelperText,
                        color = StudioSheetTypography.HelperTextColor
                    )
                    Spacer(Modifier.height(6.dp))
                    GlassIntensitySlider(
                        label = "Filter Intensity",
                        value = prefs.photoFilterIntensity,
                        enabled = activeFilter.id != "photo_none",
                        onValueChange = { onSelectPhotoFilter(activeFilter, it) },
                        sliderTag = "filter_intensity_slider"
                    )
                }
            }

            StudioPanelTab.LUTS -> {
                // Unified Video LUT library across ALL photo & video modes
                val videoLuts = allLuts.filter { it.targetScope == LutTargetScope.VIDEO }
                val activeLutId = prefs.videoLutId
                val activeIntensity = prefs.videoLutIntensity
                val selectedLut = videoLuts.firstOrNull { it.id == activeLutId }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Video LUT",
                        style = StudioSheetTypography.SectionTitle,
                        color = StudioSheetTypography.SectionTitleColor
                    )
                    Row(
                        modifier = Modifier
                            .height(StudioGlassTokens.ControlHeight)
                            .liquidGlassActive(
                                shape = LiquidGlassDefaults.PillShape,
                                borderWidth = StudioGlassTokens.ActiveRimWidth
                            )
                            .clickable { onRequestImportCube(LutTargetScope.VIDEO) }
                            .padding(horizontal = 12.dp)
                            .testTag("import_cube_lut_button"),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.Add,
                            contentDescription = "Import Video .cube LUT",
                            tint = LucumPrimaryText,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Import .cube",
                            style = StudioGlassTokens.TabLabelStyle,
                            color = LucumPrimaryText,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Clip,
                            textAlign = TextAlign.Center
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    GlassPresetPill(
                        label = "LUT Off",
                        selected = activeLutId == null,
                        onClick = { onSelectVideoLut(null, activeIntensity) },
                        tag = "lut_none_option"
                    )

                    videoLuts.forEach { lut ->
                        GlassPresetPill(
                            label = lut.name,
                            selected = lut.id == activeLutId,
                            onClick = {
                                val nextIntensity = if (activeIntensity < 0.05f) 1.0f else activeIntensity
                                onSelectVideoLut(lut.id, nextIntensity)
                            },
                            tag = "lut_item_${lut.id}"
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))
                Text(
                    text = selectedLut?.inputProfileNote
                        ?: "Select a built-in Video / Log LUT or import a .cube file for live preview.",
                    style = StudioSheetTypography.HelperText,
                    color = StudioSheetTypography.HelperTextColor
                )
                Spacer(Modifier.height(6.dp))
                GlassIntensitySlider(
                    label = "Video LUT Intensity",
                    value = activeIntensity,
                    enabled = selectedLut != null,
                    onValueChange = { v ->
                        selectedLut?.let { onSelectVideoLut(it.id, v) }
                    },
                    sliderTag = "lut_intensity_slider"
                )
            }

            StudioPanelTab.ENHANCE -> {
                val enh = prefs.enhancement
                GlassIntensitySlider(
                    label = "Noise Reduction",
                    value = enh.noiseReductionIntensity,
                    enabled = true,
                    onValueChange = { v -> onUpdateEnhancement { it.copy(noiseReductionIntensity = v) } },
                    sliderTag = "enhance_nr_slider",
                    isPrimaryTitle = true
                )
                Spacer(Modifier.height(6.dp))
                GlassIntensitySlider(
                    label = "Detail Enhancement",
                    value = enh.detailEnhancement,
                    enabled = true,
                    onValueChange = { v -> onUpdateEnhancement { it.copy(detailEnhancement = v) } },
                    sliderTag = "enhance_detail_slider",
                    isPrimaryTitle = true
                )
                Spacer(Modifier.height(6.dp))
                GlassIntensitySlider(
                    label = "Sharpness (Controlled)",
                    value = enh.sharpness,
                    enabled = true,
                    onValueChange = { v -> onUpdateEnhancement { it.copy(sharpness = v) } },
                    sliderTag = "enhance_sharpness_slider",
                    isPrimaryTitle = true
                )
                if (mode == CameraMode.PORTRAIT) {
                    Spacer(Modifier.height(6.dp))
                    GlassIntensitySlider(
                        label = "Portrait Blur (Software)",
                        value = enh.portraitBlurStrength,
                        enabled = true,
                        onValueChange = { v -> onUpdateEnhancement { it.copy(portraitBlurStrength = v) } },
                        sliderTag = "enhance_portrait_blur_slider",
                        isPrimaryTitle = true
                    )
                }
                if (lens?.supportsHdrScene == true) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Hardware HDR Scene",
                            style = StudioSheetTypography.SectionTitle,
                            color = StudioSheetTypography.SectionTitleColor
                        )
                        Switch(
                            checked = enh.useHdrWhenSupported,
                            onCheckedChange = { checked -> onUpdateEnhancement { it.copy(useHdrWhenSupported = checked) } },
                            colors = SwitchDefaults.colors(checkedThumbColor = LucumPrimaryText, checkedTrackColor = LucumBlue)
                        )
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun GlassPresetPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    tag: String
) {
    Box(
        modifier = Modifier
            .height(StudioGlassTokens.ControlHeight)
            .then(
                if (selected) {
                    Modifier.liquidGlassActive(
                        shape = LiquidGlassDefaults.PillShape,
                        borderWidth = StudioGlassTokens.ActiveRimWidth
                    )
                } else {
                    Modifier
                        .clip(LiquidGlassDefaults.PillShape)
                        .background(StudioGlassTokens.InnerGlassFill)
                        .border(
                            StudioGlassTokens.InnerGlassBorderWidth,
                            StudioGlassTokens.InnerGlassBorder,
                            LiquidGlassDefaults.PillShape
                        )
                }
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp)
            .testTag(tag),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = StudioGlassTokens.PillLabelStyle,
            color = if (selected) LucumPrimaryText else LucumPrimaryText.copy(alpha = 0.88f),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip,
            textAlign = TextAlign.Center
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GlassIntensitySlider(
    label: String,
    value: Float,
    enabled: Boolean,
    onValueChange: (Float) -> Unit,
    sliderTag: String,
    isPrimaryTitle: Boolean = false
) {
    val clamped = value.coerceIn(0f, 1f)
    val pct = (clamped * 100f).roundToInt()
    val labelStyle = if (isPrimaryTitle) StudioSheetTypography.SectionTitle else StudioSheetTypography.SecondaryLabel
    val enabledLabelColor = if (isPrimaryTitle) StudioSheetTypography.SectionTitleColor else StudioSheetTypography.SecondaryLabelColor
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                style = labelStyle,
                color = if (enabled) enabledLabelColor else enabledLabelColor.copy(alpha = 0.45f),
                modifier = Modifier.alignByBaseline()
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = "$pct%",
                style = StudioSheetTypography.PercentageReadout,
                color = if (enabled) StudioSheetTypography.SectionTitleColor else StudioSheetTypography.SecondaryLabelColor.copy(alpha = 0.45f),
                modifier = Modifier
                    .widthIn(min = 38.dp)
                    .alignByBaseline()
            )
        }
        Spacer(Modifier.height(2.dp))
        Slider(
            value = clamped,
            onValueChange = onValueChange,
            enabled = enabled,
            thumb = {
                Box(
                    modifier = Modifier
                        .size(StudioGlassTokens.ThumbSize)
                        .clip(CircleShape)
                        .background(if (enabled) LucumPrimaryText else StudioGlassTokens.ThumbDisabled)
                        .border(
                            width = 1.5.dp,
                            color = if (enabled) StudioGlassTokens.ThumbRingActive else StudioGlassTokens.ThumbRingDisabled,
                            shape = CircleShape
                        )
                )
            },
            track = { sliderState ->
                val span = (sliderState.valueRange.endInclusive - sliderState.valueRange.start).coerceAtLeast(0.0001f)
                val fraction = ((sliderState.value - sliderState.valueRange.start) / span).coerceIn(0f, 1f)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(StudioGlassTokens.TrackHeight)
                        .clip(RoundedCornerShape(percent = 50))
                        .background(StudioGlassTokens.TrackInactiveFill)
                        .border(
                            width = 0.75.dp,
                            color = StudioGlassTokens.TrackInactiveBorder,
                            shape = RoundedCornerShape(percent = 50)
                        )
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fraction)
                            .fillMaxHeight()
                            .background(if (enabled) LucumBlue else StudioGlassTokens.TrackActiveDisabled)
                    )
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .testTag(sliderTag)
        )
    }
}
