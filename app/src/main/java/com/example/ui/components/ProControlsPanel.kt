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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.dp
import com.example.aperture.ApertureControlMode
import com.example.aperture.ApertureController
import com.example.aperture.ApertureUiState
import com.example.config.CameraLabConfig
import com.example.domain.model.CameraLensInfo
import com.example.domain.model.ManualCameraSettings
import com.example.domain.model.WhiteBalancePreset
import com.example.ui.theme.LucumBlue
import com.example.ui.theme.LucumGlassBorder
import com.example.ui.theme.LucumGlassDarkPill
import com.example.ui.theme.LucumGlassPill
import com.example.ui.theme.LucumGlassSpecular
import com.example.ui.theme.LucumGlassSurface
import com.example.ui.theme.LucumGlassTint
import com.example.ui.theme.LucumPrimaryText
import com.example.ui.theme.LucumSecondaryText
import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

private enum class ProControlTab(val shortLabel: String) {
    ISO("ISO"),
    SHUTTER("S"),
    EV("EV"),
    WB("WB"),
    FOCUS("MF"),
    APERTURE("\u0192")
}

@Composable
fun ProControlsPanel(
    lens: CameraLensInfo?,
    manual: ManualCameraSettings,
    liveIso: Int?,
    liveExposureNs: Long?,
    onUpdate: ((ManualCameraSettings) -> ManualCameraSettings) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
    apertureState: ApertureUiState = ApertureUiState(
        mode = ApertureControlMode.AUTO,
        selectedFStop = ApertureController.DEFAULT_PORTRAIT_FSTOP,
        effectiveFStop = ApertureController.DEFAULT_PORTRAIT_FSTOP,
        displayLabel = CameraLabConfig.Aperture.formatLabel(ApertureController.DEFAULT_PORTRAIT_FSTOP),
        isOpticalBokehActive = false
    ),
    onSelectManualAperture: (Float) -> Unit = {},
    onSetApertureAuto: () -> Unit = {}
) {
    var selectedTab by remember { mutableStateOf(ProControlTab.ISO) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .liquidGlass(shape = LiquidGlassDefaults.PanelShape)
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        // Parameter selector row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ProChip(
                label = "ISO",
                value = if (manual.isIsoAuto) "A(${liveIso ?: "--"})" else "${manual.isoValue}",
                selected = selectedTab == ProControlTab.ISO,
                enabled = lens?.supportsManualSensor == true,
                tag = "pro_tab_iso",
                onClick = { selectedTab = ProControlTab.ISO }
            )
            ProChip(
                label = "S",
                value = if (manual.isShutterAuto) "A(${formatExposureShort(liveExposureNs)})" else formatExposureShort(manual.exposureTimeNs),
                selected = selectedTab == ProControlTab.SHUTTER,
                enabled = lens?.supportsManualSensor == true,
                tag = "pro_tab_shutter",
                onClick = { selectedTab = ProControlTab.SHUTTER }
            )
            ProChip(
                label = "EV",
                value = formatEv(manual.exposureCompIndex, lens?.exposureCompStep?.toFloat() ?: 0.33f),
                selected = selectedTab == ProControlTab.EV,
                enabled = lens?.exposureCompRange != null,
                tag = "pro_tab_ev",
                onClick = { selectedTab = ProControlTab.EV }
            )
            ProChip(
                label = "WB",
                value = if (manual.whiteBalancePreset == WhiteBalancePreset.MANUAL_KELVIN) "${manual.kelvin}K" else manual.whiteBalancePreset.label,
                selected = selectedTab == ProControlTab.WB,
                enabled = true,
                tag = "pro_tab_wb",
                onClick = { selectedTab = ProControlTab.WB }
            )
            ProChip(
                label = "MF",
                value = if (manual.isFocusAuto) "Auto" else String.format(Locale.US, "%.1fD", manual.focusDistanceDiopters),
                selected = selectedTab == ProControlTab.FOCUS,
                enabled = lens?.supportsManualFocus == true,
                tag = "pro_tab_mf",
                onClick = { selectedTab = ProControlTab.FOCUS }
            )
            val apertureChipValue = if (apertureState.mode == ApertureControlMode.AUTO) {
                "\u0192/2.8"
            } else {
                "\u0192/" + CameraLabConfig.Aperture.formatLabel(apertureState.effectiveFStop).removePrefix("f/")
            }
            ProChip(
                label = "\u0192",
                value = apertureChipValue,
                selected = selectedTab == ProControlTab.APERTURE,
                enabled = true,
                tag = "pro_tab_aperture",
                onClick = { selectedTab = ProControlTab.APERTURE }
            )

            IconButton(
                onClick = onReset,
                modifier = Modifier
                    .liquidGlass(shape = CircleShape)
                    .testTag("pro_reset_button")
            ) {
                Icon(Icons.Default.Refresh, contentDescription = "Reset Pro Controls", tint = LucumPrimaryText)
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Active Control Editor
        when (selectedTab) {
            ProControlTab.ISO -> {
                val range = lens?.isoRange
                if (lens?.supportsManualSensor != true || range == null) {
                    UnsupportedNotice("Manual ISO is not exposed by this camera hardware.")
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        AutoTogglePill(
                            isAuto = manual.isIsoAuto,
                            tag = "pro_iso_auto_toggle",
                            onClick = { onUpdate { it.copy(isIsoAuto = !it.isIsoAuto) } }
                        )
                        Text(
                            text = if (manual.isIsoAuto) "Auto ISO (${liveIso ?: "--"})" else "ISO ${manual.isoValue}",
                            style = MaterialTheme.typography.labelMedium,
                            color = LucumPrimaryText
                        )
                    }
                    Slider(
                        value = manual.isoValue.toFloat().coerceIn(range.lower.toFloat(), range.upper.toFloat()),
                        onValueChange = { valInt ->
                            onUpdate { it.copy(isIsoAuto = false, isoValue = valInt.roundToInt()) }
                        },
                        valueRange = range.lower.toFloat()..range.upper.toFloat(),
                        colors = SliderDefaults.colors(thumbColor = LucumBlue, activeTrackColor = LucumBlue),
                        modifier = Modifier.testTag("pro_iso_slider")
                    )
                }
            }

            ProControlTab.SHUTTER -> {
                val range = lens?.exposureTimeRangeNs
                if (lens?.supportsManualSensor != true || range == null) {
                    UnsupportedNotice("Manual shutter speed is not supported by this sensor.")
                } else {
                    val minNs = range.lower.coerceAtLeast(100_000L).toDouble()
                    val maxNs = range.upper.coerceAtMost(15_000_000_000L).toDouble()
                    val logMin = kotlin.math.ln(minNs)
                    val logMax = kotlin.math.ln(maxNs)
                    val norm = ((kotlin.math.ln(manual.exposureTimeNs.toDouble().coerceIn(minNs, maxNs)) - logMin) / (logMax - logMin).coerceAtLeast(0.01)).toFloat()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        AutoTogglePill(
                            isAuto = manual.isShutterAuto,
                            tag = "pro_shutter_auto_toggle",
                            onClick = { onUpdate { it.copy(isShutterAuto = !it.isShutterAuto) } }
                        )
                        Text(
                            text = if (manual.isShutterAuto) "Auto (${formatExposureShort(liveExposureNs)})" else formatExposureShort(manual.exposureTimeNs),
                            style = MaterialTheme.typography.labelMedium,
                            color = LucumPrimaryText
                        )
                    }
                    Slider(
                        value = norm.coerceIn(0f, 1f),
                        onValueChange = { t ->
                            val expNs = kotlin.math.exp(logMin + t * (logMax - logMin)).toLong()
                            onUpdate { it.copy(isShutterAuto = false, exposureTimeNs = expNs) }
                        },
                        valueRange = 0f..1f,
                        colors = SliderDefaults.colors(thumbColor = LucumBlue, activeTrackColor = LucumBlue),
                        modifier = Modifier.testTag("pro_shutter_slider")
                    )
                }
            }

            ProControlTab.EV -> {
                val range = lens?.exposureCompRange
                if (range == null) {
                    UnsupportedNotice("Exposure compensation is unavailable on this camera.")
                } else {
                    val step = lens.exposureCompStep?.toFloat() ?: 0.33f
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        if (lens.supportsAeLock) {
                            Row(
                                modifier = Modifier
                                    .then(
                                        if (manual.aeLock) Modifier.liquidGlassActive(shape = LiquidGlassDefaults.PillShape)
                                        else Modifier.liquidGlass(shape = LiquidGlassDefaults.PillShape)
                                    )
                                    .clickable { onUpdate { it.copy(aeLock = !it.aeLock) } }
                                    .padding(horizontal = 14.dp, vertical = 8.dp)
                                    .testTag("pro_ae_lock_button"),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (manual.aeLock) Icons.Default.Lock else Icons.Default.LockOpen,
                                    contentDescription = "AE Lock",
                                    tint = LucumPrimaryText
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = if (manual.aeLock) "AE Locked" else "AE Lock",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = LucumPrimaryText
                                )
                            }
                        }
                        Text(
                            text = "EV ${formatEv(manual.exposureCompIndex, step)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = LucumPrimaryText
                        )
                    }
                    Slider(
                        value = manual.exposureCompIndex.toFloat().coerceIn(range.lower.toFloat(), range.upper.toFloat()),
                        onValueChange = { v -> onUpdate { it.copy(exposureCompIndex = v.roundToInt()) } },
                        valueRange = range.lower.toFloat()..range.upper.toFloat(),
                        colors = SliderDefaults.colors(thumbColor = LucumBlue, activeTrackColor = LucumBlue),
                        modifier = Modifier.testTag("pro_ev_slider")
                    )
                }
            }

            ProControlTab.WB -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    WhiteBalancePreset.entries.forEach { preset ->
                        val supported = when (preset) {
                            WhiteBalancePreset.MANUAL_KELVIN -> lens?.supportsManualKelvin == true
                            else -> lens?.supportedAwbModes?.contains(preset.awbMode) == true || preset == WhiteBalancePreset.AUTO
                        }
                        if (supported) {
                            val selected = manual.whiteBalancePreset == preset
                            Box(
                                modifier = Modifier
                                    .then(
                                        if (selected) Modifier.liquidGlassActive(shape = LiquidGlassDefaults.PillShape)
                                        else Modifier.liquidGlass(shape = LiquidGlassDefaults.PillShape)
                                    )
                                    .clickable {
                                        onUpdate {
                                            it.copy(
                                                whiteBalancePreset = preset,
                                                kelvin = if (preset == WhiteBalancePreset.MANUAL_KELVIN) it.kelvin else preset.approxKelvin
                                            )
                                        }
                                    }
                                    .padding(horizontal = 14.dp, vertical = 8.dp)
                                    .testTag("pro_wb_${preset.name.lowercase()}")
                            ) {
                                Text(preset.label, style = MaterialTheme.typography.labelLarge, color = LucumPrimaryText)
                            }
                        }
                    }
                }
                if (lens?.supportsManualKelvin == true) {
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Color Temperature", style = MaterialTheme.typography.bodyMedium, color = LucumSecondaryText)
                        Text("${manual.kelvin}K", style = MaterialTheme.typography.labelMedium, color = LucumPrimaryText)
                    }
                    Slider(
                        value = manual.kelvin.toFloat(),
                        onValueChange = { k ->
                            onUpdate {
                                it.copy(
                                    whiteBalancePreset = WhiteBalancePreset.MANUAL_KELVIN,
                                    kelvin = (k / 100f).roundToInt() * 100
                                )
                            }
                        },
                        valueRange = 2300f..8500f,
                        colors = SliderDefaults.colors(thumbColor = LucumBlue, activeTrackColor = LucumBlue),
                        modifier = Modifier.testTag("pro_kelvin_slider")
                    )
                } else {
                    Spacer(Modifier.height(6.dp))
                    UnsupportedNotice("Manual Kelvin color correction matrix is unavailable on this sensor; presets are active.")
                }
            }

            ProControlTab.FOCUS -> {
                if (lens?.supportsManualFocus != true) {
                    UnsupportedNotice("Manual focus distance is unavailable on this fixed-focus lens.")
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        AutoTogglePill(
                            isAuto = manual.isFocusAuto,
                            tag = "pro_mf_auto_toggle",
                            onClick = { onUpdate { it.copy(isFocusAuto = !it.isFocusAuto) } }
                        )
                        val distLabel = if (manual.isFocusAuto) {
                            "Continuous AF"
                        } else if (manual.focusDistanceDiopters < 0.2f) {
                            "Infinity (0.0 D)"
                        } else {
                            val meters = 1f / manual.focusDistanceDiopters
                            String.format(Locale.US, "%.2fm (%.1f D)", meters, manual.focusDistanceDiopters)
                        }
                        Text(distLabel, style = MaterialTheme.typography.labelMedium, color = LucumPrimaryText)
                    }
                    Slider(
                        value = manual.focusDistanceDiopters.coerceIn(0f, lens.minFocusDistanceDiopters),
                        onValueChange = { d -> onUpdate { it.copy(isFocusAuto = false, focusDistanceDiopters = d) } },
                        valueRange = 0f..lens.minFocusDistanceDiopters,
                        colors = SliderDefaults.colors(thumbColor = LucumBlue, activeTrackColor = LucumBlue),
                        modifier = Modifier.testTag("pro_mf_slider")
                    )
                }
            }

            ProControlTab.APERTURE -> {
                val stops = CameraLabConfig.Aperture.STANDARD_F_STOPS
                val isAuto = apertureState.mode == ApertureControlMode.AUTO
                val activeStopLabel = "\u0192/" + CameraLabConfig.Aperture
                    .formatLabel(apertureState.effectiveFStop)
                    .removePrefix("f/")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Box(
                        modifier = Modifier
                            .then(
                                if (isAuto) Modifier.liquidGlassActive(shape = LiquidGlassDefaults.PillShape)
                                else Modifier.liquidGlass(shape = LiquidGlassDefaults.PillShape)
                            )
                            .clickable(onClick = onSetApertureAuto)
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                            .testTag("pro_aperture_auto_chip")
                    ) {
                        Text(
                            text = "AUTO",
                            style = MaterialTheme.typography.labelLarge,
                            color = LucumPrimaryText
                        )
                    }
                    Text(
                        text = if (isAuto) "AUTO (\u0192/2.8)" else activeStopLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = LucumPrimaryText
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    stops.forEach { stop ->
                        val rawValue = CameraLabConfig.Aperture.formatLabel(stop).removePrefix("f/")
                        val selected = !isAuto && abs(apertureState.selectedFStop - stop) < 0.05f
                        val tagSuffix = rawValue.replace('.', '_')
                        Box(
                            modifier = Modifier
                                .then(
                                    if (selected) Modifier.liquidGlassActive(shape = LiquidGlassDefaults.PillShape)
                                    else Modifier.liquidGlass(shape = LiquidGlassDefaults.PillShape)
                                )
                                .clickable { onSelectManualAperture(stop) }
                                .padding(horizontal = 14.dp, vertical = 8.dp)
                                .testTag("pro_aperture_stop_$tagSuffix")
                        ) {
                            Text(
                                text = "\u0192/$rawValue",
                                style = MaterialTheme.typography.labelLarge,
                                color = LucumPrimaryText,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProChip(
    label: String,
    value: String,
    selected: Boolean,
    enabled: Boolean,
    tag: String,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .then(
                when {
                    selected -> Modifier.liquidGlassActive(shape = LiquidGlassDefaults.ChipShape)
                    enabled -> Modifier.liquidGlass(shape = LiquidGlassDefaults.ChipShape)
                    else -> Modifier
                        .clip(LiquidGlassDefaults.ChipShape)
                        .background(LucumGlassTint.copy(alpha = 0.08f))
                }
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = when {
                selected -> LucumPrimaryText.copy(alpha = 0.90f)
                enabled -> LucumPrimaryText.copy(alpha = 0.72f)
                else -> LucumSecondaryText.copy(alpha = 0.4f)
            }
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = if (enabled) LucumPrimaryText else LucumSecondaryText.copy(alpha = 0.4f)
        )
    }
}

@Composable
private fun AutoTogglePill(isAuto: Boolean, tag: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .then(
                if (isAuto) Modifier.liquidGlassActive(shape = LiquidGlassDefaults.PillShape)
                else Modifier.liquidGlass(shape = LiquidGlassDefaults.PillShape)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .testTag(tag)
    ) {
        Text(
            text = if (isAuto) "AUTO" else "MANUAL",
            style = MaterialTheme.typography.labelLarge,
            color = LucumPrimaryText
        )
    }
}

@Composable
private fun UnsupportedNotice(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = LucumSecondaryText,
        modifier = Modifier.padding(vertical = 8.dp)
    )
}

fun formatExposureShort(ns: Long?): String {
    if (ns == null || ns <= 0L) return "--"
    val sec = ns / 1_000_000_000.0
    return if (sec >= 0.5) {
        String.format(Locale.US, "%.1fs", sec)
    } else {
        "1/${(1.0 / sec).roundToInt().coerceAtLeast(1)}"
    }
}

private fun formatEv(index: Int, step: Float): String {
    val ev = index * step
    return if (ev >= 0f) String.format(Locale.US, "+%.1f", ev) else String.format(Locale.US, "%.1f", ev)
}
