package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.camera.LuminanceHistogramData
import kotlinx.coroutines.flow.StateFlow

/**
 * Compact, non-interactive Liquid Glass Live White-Curve (Luminance) Histogram for Photo Pro Mode.
 * - Matches Part 1 ultra-clear frosted glass styling
 * - Reuses cached Path instances for zero per-frame allocations
 * - Does not intercept touch events so tap-to-focus on the viewfinder passes straight through
 */
@Composable
fun LiveHistogramView(
    histogramFlow: StateFlow<LuminanceHistogramData>,
    modifier: Modifier = Modifier
) {
    val histogram by histogramFlow.collectAsStateWithLifecycle()
    val strokePath = remember { Path() }
    val fillPath = remember { Path() }

    LiquidGlassContainer(
        shape = LiquidGlassDefaults.HistogramShape,
        modifier = modifier
            .width(78.dp)
            .height(38.dp)
            .semantics { contentDescription = "Live luminance histogram" }
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 5.dp, vertical = 5.dp)
        ) {
            val bins = histogram.bins
            val count = bins.size
            if (count < 2 || size.width <= 1f || size.height <= 1f) return@Canvas

            val w = size.width
            val h = size.height
            val baselineY = h
            val maxPeakHeight = h * 0.92f
            val stepX = w / (count - 1).toFloat()

            strokePath.reset()
            fillPath.reset()

            var prevX = 0f
            var prevY = baselineY - (bins[0].coerceIn(0f, 1f) * maxPeakHeight)
            strokePath.moveTo(prevX, prevY)
            fillPath.moveTo(0f, baselineY)
            fillPath.lineTo(prevX, prevY)

            for (i in 1 until count) {
                val x = i * stepX
                val y = baselineY - (bins[i].coerceIn(0f, 1f) * maxPeakHeight)
                val midX = (prevX + x) * 0.5f
                val midY = (prevY + y) * 0.5f
                strokePath.quadraticTo(prevX, prevY, midX, midY)
                fillPath.quadraticTo(prevX, prevY, midX, midY)
                prevX = x
                prevY = y
            }
            strokePath.lineTo(w, prevY)
            fillPath.lineTo(w, prevY)
            fillPath.lineTo(w, baselineY)
            fillPath.close()

            // Subtle dark micro-scrim behind the white curve so it stays readable over bright skies
            drawPath(
                path = fillPath,
                color = Color.Black.copy(alpha = 0.16f)
            )
            drawPath(
                path = strokePath,
                color = Color.Black.copy(alpha = 0.30f),
                style = Stroke(
                    width = 3.2.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )

            // Soft vertical white-to-transparent fill underneath the curve
            drawPath(
                path = fillPath,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.34f),
                        Color.White.copy(alpha = 0.02f)
                    ),
                    startY = 0f,
                    endY = h
                )
            )

            // Crisp white luminance curve stroke
            drawPath(
                path = strokePath,
                color = Color.White.copy(alpha = 0.94f),
                style = Stroke(
                    width = 1.35.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )
        }
    }
}
