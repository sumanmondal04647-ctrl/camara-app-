package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val LucumDarkColorScheme = darkColorScheme(
    primary = LucumBlue,
    onPrimary = LucumPrimaryText,
    primaryContainer = LucumBluePressed,
    onPrimaryContainer = LucumPrimaryText,
    secondary = LucumGlassTint,
    onSecondary = LucumBackground,
    secondaryContainer = LucumElevatedSurface,
    onSecondaryContainer = LucumPrimaryText,
    tertiary = LucumPrivacyGreen,
    onTertiary = LucumBackground,
    background = LucumBackground,
    onBackground = LucumPrimaryText,
    surface = LucumBackground,
    onSurface = LucumPrimaryText,
    surfaceVariant = LucumSecondaryBackground,
    onSurfaceVariant = LucumSecondaryText,
    outline = LucumBorderSubtle,
    error = LucumErrorText
)

private val LucumShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

@Composable
fun LucumTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = LucumDarkColorScheme,
        typography = LucumTypography,
        shapes = LucumShapes,
        content = content
    )
}
