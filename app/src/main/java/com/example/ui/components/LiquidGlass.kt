package com.example.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.LucumBlue
import com.example.ui.theme.LucumLiquidGlassBase
import com.example.ui.theme.LucumLiquidGlassScrim
import com.example.ui.theme.LucumLiquidGlassSheen

/**
 * Lightweight iOS-inspired Liquid Glass styling tokens tuned for tactile frosted depth
 * and instant rendering over live camera surfaces with zero real-time backdrop blur overhead.
 */
object LiquidGlassDefaults {
    const val DARK_TINT_ALPHA = 0.25f
    const val ACTIVE_TINT_ALPHA = 0.90f
    const val SHEEN_TOP_ALPHA = 0.105f
    const val SHEEN_BOTTOM_ALPHA = 0.02f
    const val ACTIVE_SHEEN_TOP_ALPHA = 0.18f
    const val RIM_TOP_LEFT_ALPHA = 0.54f
    const val RIM_MID_HIGH_ALPHA = 0.15f
    const val RIM_MID_LOW_ALPHA = 0.11f
    const val RIM_BOTTOM_RIGHT_ALPHA = 0.50f
    const val READABILITY_SCRIM_CENTER_ALPHA = 0.14f
    const val READABILITY_SCRIM_EDGE_ALPHA = 0.04f
    val BorderWidth: Dp = 1.dp
    val PillShape: Shape = RoundedCornerShape(percent = 50)
    val HistogramShape: Shape = RoundedCornerShape(14.dp)
    val PanelShape: Shape = RoundedCornerShape(26.dp)
    val ChipShape: Shape = RoundedCornerShape(18.dp)
}

/**
 * Applies a refined frosted Liquid Glass surface using cached gradient brushes
 * (zero per-frame allocations, no RenderEffect/backdrop blur):
 * - Balanced neutral charcoal-glass translucent fill (~22%-28%)
 * - Subtle top-to-bottom white inner glass sheen (~8%-12% top fading to ~2% bottom)
 * - Subtle inner readability scrim so white icons and text stay crisp on bright or dark scenes
 * - Crisp 1.dp diagonal specular rim border (soft bright highlights at top-left & bottom-right)
 */
fun Modifier.liquidGlass(
    shape: Shape = LiquidGlassDefaults.PillShape,
    darkTintAlpha: Float = LiquidGlassDefaults.DARK_TINT_ALPHA,
    sheenTopAlpha: Float = LiquidGlassDefaults.SHEEN_TOP_ALPHA,
    sheenBottomAlpha: Float = LiquidGlassDefaults.SHEEN_BOTTOM_ALPHA,
    borderWidth: Dp = LiquidGlassDefaults.BorderWidth,
    includeReadabilityScrim: Boolean = true,
    baseColor: Color = LucumLiquidGlassBase,
    sheenColor: Color = LucumLiquidGlassSheen,
    scrimColor: Color = LucumLiquidGlassScrim
): Modifier = this
    .clip(shape)
    .drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val borderPx = borderWidth.toPx()
        val fillColor = baseColor.copy(alpha = darkTintAlpha)
        val sheenBrush = Brush.verticalGradient(
            colors = listOf(
                sheenColor.copy(alpha = sheenTopAlpha),
                sheenColor.copy(alpha = sheenBottomAlpha)
            ),
            startY = 0f,
            endY = size.height.coerceAtLeast(1f)
        )
        val scrimBrush = Brush.radialGradient(
            colors = listOf(
                scrimColor.copy(alpha = LiquidGlassDefaults.READABILITY_SCRIM_CENTER_ALPHA),
                scrimColor.copy(alpha = LiquidGlassDefaults.READABILITY_SCRIM_EDGE_ALPHA)
            ),
            center = Offset(size.width * 0.5f, size.height * 0.5f),
            radius = (maxOf(size.width, size.height) * 0.65f).coerceAtLeast(1f)
        )
        val rimBrush = Brush.linearGradient(
            colorStops = arrayOf(
                0.00f to sheenColor.copy(alpha = LiquidGlassDefaults.RIM_TOP_LEFT_ALPHA),
                0.28f to sheenColor.copy(alpha = LiquidGlassDefaults.RIM_MID_HIGH_ALPHA),
                0.52f to sheenColor.copy(alpha = LiquidGlassDefaults.RIM_MID_LOW_ALPHA),
                0.74f to sheenColor.copy(alpha = LiquidGlassDefaults.RIM_MID_HIGH_ALPHA),
                1.00f to sheenColor.copy(alpha = LiquidGlassDefaults.RIM_BOTTOM_RIGHT_ALPHA)
            ),
            start = Offset.Zero,
            end = Offset(size.width.coerceAtLeast(1f), size.height.coerceAtLeast(1f))
        )
        // Double stroke width inside clip(shape) keeps the visible rim strictly 1.dp inside bounds.
        val rimStroke = Stroke(width = borderPx * 2f)

        onDrawWithContent {
            drawOutline(outline = outline, color = fillColor)
            drawOutline(outline = outline, brush = sheenBrush)
            if (includeReadabilityScrim) {
                drawOutline(outline = outline, brush = scrimBrush)
            }
            drawContent()
            drawOutline(outline = outline, brush = rimBrush, style = rimStroke)
        }
    }

/**
 * Convenience Liquid Glass modifier for active/selected pills and buttons so highlights
 * share the exact same specular rim and top-to-bottom sheen as inactive glass controls.
 */
fun Modifier.liquidGlassActive(
    shape: Shape = LiquidGlassDefaults.PillShape,
    accentColor: Color = LucumBlue,
    borderWidth: Dp = LiquidGlassDefaults.BorderWidth
): Modifier = liquidGlass(
    shape = shape,
    darkTintAlpha = LiquidGlassDefaults.ACTIVE_TINT_ALPHA,
    sheenTopAlpha = LiquidGlassDefaults.ACTIVE_SHEEN_TOP_ALPHA,
    sheenBottomAlpha = LiquidGlassDefaults.SHEEN_BOTTOM_ALPHA,
    borderWidth = borderWidth,
    includeReadabilityScrim = false,
    baseColor = accentColor
)

/**
 * Reusable container with lightweight Liquid Glass styling for floating camera controls.
 */
@Composable
fun LiquidGlassContainer(
    modifier: Modifier = Modifier,
    shape: Shape = LiquidGlassDefaults.PillShape,
    contentAlignment: Alignment = Alignment.Center,
    darkTintAlpha: Float = LiquidGlassDefaults.DARK_TINT_ALPHA,
    sheenTopAlpha: Float = LiquidGlassDefaults.SHEEN_TOP_ALPHA,
    sheenBottomAlpha: Float = LiquidGlassDefaults.SHEEN_BOTTOM_ALPHA,
    borderWidth: Dp = LiquidGlassDefaults.BorderWidth,
    includeReadabilityScrim: Boolean = true,
    baseColor: Color = LucumLiquidGlassBase,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier.liquidGlass(
            shape = shape,
            darkTintAlpha = darkTintAlpha,
            sheenTopAlpha = sheenTopAlpha,
            sheenBottomAlpha = sheenBottomAlpha,
            borderWidth = borderWidth,
            includeReadabilityScrim = includeReadabilityScrim,
            baseColor = baseColor
        ),
        contentAlignment = contentAlignment,
        content = content
    )
}
