package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.ui.theme.LucumPrimaryText

/**
 * Sizing tokens for the bottom-center shutter button matching the adjacent bottom-dock
 * circular buttons via the shared [liquidGlass] surface modifier (zero shadows, zero animations).
 */
object ShutterButtonDefaults {
    val ButtonDiameter = 70.dp
    val CameraIconSize = 25.dp
    val RecordIndicatorSize = 18.dp
    val StopSquareSize = 18.dp
    val StopSquareCornerRadius = 5.dp
}

/**
 * Clean, static circular shutter button matching the exact frosted glass color, translucency,
 * sheen, and 1.dp specular border of the adjacent bottom-dock buttons (`studio_sheet_button`,
 * `quick_pro_button`, and `switch_camera_button`) via [liquidGlass]:
 * - Zero shadows, glows, ripples, sweeps, scaling, or loading animations.
 * - Soft-rounded white `Icons.Rounded.PhotoCamera` icon in photo modes.
 * - Soft-rounded white recording dot (idle) / rounded square (recording) in Video & Panorama modes.
 */
@Composable
fun LiquidGlassShutterButton(
    isVideoMode: Boolean,
    isRecordingVideo: Boolean,
    isPanoramaCapturing: Boolean,
    isCapturing: Boolean,
    modeKey: Any = isVideoMode,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    @Suppress("UNUSED_VARIABLE")
    val ignoredModeKey = modeKey
    val isStopState = (isVideoMode && isRecordingVideo) || isPanoramaCapturing
    val interactionSource = remember { MutableInteractionSource() }

    val a11yLabel = when {
        isRecordingVideo -> "Stop video recording"
        isPanoramaCapturing -> "Finish panorama capture"
        isVideoMode -> "Start video recording"
        else -> "Take photo"
    }

    Box(
        modifier = modifier
            .size(ShutterButtonDefaults.ButtonDiameter)
            .liquidGlass(shape = CircleShape)
            .semantics {
                role = Role.Button
                contentDescription = a11yLabel
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = !isCapturing,
                onClick = onClick
            )
            .testTag("shutter_button"),
        contentAlignment = Alignment.Center
    ) {
        when {
            isStopState -> {
                Box(
                    modifier = Modifier
                        .size(ShutterButtonDefaults.StopSquareSize)
                        .clip(RoundedCornerShape(ShutterButtonDefaults.StopSquareCornerRadius))
                        .background(LucumPrimaryText)
                )
            }
            isVideoMode -> {
                Box(
                    modifier = Modifier
                        .size(ShutterButtonDefaults.RecordIndicatorSize)
                        .clip(CircleShape)
                        .background(LucumPrimaryText)
                )
            }
            else -> {
                Icon(
                    imageVector = Icons.Rounded.PhotoCamera,
                    contentDescription = null,
                    tint = LucumPrimaryText,
                    modifier = Modifier.size(ShutterButtonDefaults.CameraIconSize)
                )
            }
        }
    }
}
