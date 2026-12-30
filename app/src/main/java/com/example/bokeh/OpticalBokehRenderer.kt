package com.example.bokeh

import android.graphics.Bitmap
import android.graphics.Color
import com.example.config.CameraLabConfig
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Low-RAM, edge-aware optical bokeh renderer that keeps foreground subjects 100% sharp
 * with feathered transitions and zero subject-color halo bleed into the blurred background.
 *
 * Uses three background-weighted downscaled blur tiers (light ~1/2x, medium ~1/4x,
 * deep ~1/8x) with linear-light specular highlight weighting and row-by-row compositing
 * to avoid full-resolution FloatArray allocations.
 */
object OpticalBokehRenderer {

    private const val MIN_VALID_EDGE_PX = 4
    private const val MIN_BLUR_FACTOR_THRESHOLD = 0.001f
    private const val SHARP_ALPHA_FAST_PATH = 0.995f
    private const val ZERO_WEIGHT_FAST_PATH = 0.005f

    private const val FG_SUPPRESS_START = 0.25f
    private const val FG_SUPPRESS_END = 0.65f
    private const val MIN_BG_POOL_WEIGHT = 0.015f

    private const val MAX_TIER1_LONG_EDGE = 960
    private const val MAX_TIER2_LONG_EDGE = 480
    private const val MAX_TIER3_LONG_EDGE = 240

    private const val TIER1_END_WEIGHT = 0.33f
    private const val TIER2_END_WEIGHT = 0.66f
    private const val BLUR_PASSES = 2
    private const val MAX_TIER_KERNEL_RADIUS = 10

    // Fast gamma-2.0 approximation tables for natural optical bokeh specular highlights
    private val TO_LINEAR: FloatArray = FloatArray(256) { i ->
        val n = i / 255f
        n * n
    }

    fun render(
        source: Bitmap,
        subjectMask: SubjectMaskResult,
        depthMap: DepthMapResult? = null,
        fStop: Float,
        subjectDistanceMeters: Float? = null
    ): Bitmap {
        if (source.isRecycled ||
            source.width < MIN_VALID_EDGE_PX ||
            source.height < MIN_VALID_EDGE_PX ||
            CameraLabConfig.Aperture.fStopToBlurFactor(fStop) <= MIN_BLUR_FACTOR_THRESHOLD
        ) {
            return source
        }

        if (subjectMask.width <= 0 ||
            subjectMask.height <= 0 ||
            subjectMask.alphaMask.size < subjectMask.width * subjectMask.height
        ) {
            return source
        }

        val validDepth = depthMap?.takeIf {
            it.width > 0 && it.height > 0 && it.depthMap.size >= it.width * it.height
        }

        var swSource: Bitmap? = null
        var ownsSwSource = false
        var tier1Bmp: Bitmap? = null
        var tier2Bmp: Bitmap? = null
        var tier3Bmp: Bitmap? = null
        var output: Bitmap? = null

        return try {
            val isHardware = source.config == null || source.config == Bitmap.Config.HARDWARE
            swSource = if (isHardware) {
                ownsSwSource = true
                source.copy(Bitmap.Config.ARGB_8888, false) ?: return source
            } else {
                source
            }

            val width = swSource.width
            val height = swSource.height
            val shortEdgePx = min(width, height)
            val longEdgePx = max(width, height)

            val (t1W, t1H) = computeTierSize(width, height, 2, MAX_TIER1_LONG_EDGE)
            val (t2W, t2H) = computeTierSize(width, height, 4, MAX_TIER2_LONG_EDGE)
            val (t3W, t3H) = computeTierSize(width, height, 8, MAX_TIER3_LONG_EDGE)

            val t1Raw = buildBackgroundWeightedTier(swSource, subjectMask, t1W, t1H)
            val t2Raw = downsampleTier(t1Raw, t1W, t1H, t2W, t2H)
            val t3Raw = downsampleTier(t2Raw, t2W, t2H, t3W, t3H)

            val r1 = computeTierRadius(0.35f, fStop, shortEdgePx, t1W, t1H, longEdgePx)
            val r2 = computeTierRadius(0.70f, fStop, shortEdgePx, t2W, t2H, longEdgePx)
            val r3 = computeTierRadius(1.00f, fStop, shortEdgePx, t3W, t3H, longEdgePx)

            val t1Pixels = applySeparableBoxBlur(t1Raw, t1W, t1H, r1, BLUR_PASSES)
            val t2Pixels = applySeparableBoxBlur(t2Raw, t2W, t2H, r2, BLUR_PASSES)
            val t3Pixels = applySeparableBoxBlur(t3Raw, t3W, t3H, r3, BLUR_PASSES)

            // Back tiers with Bitmaps so memory lifecycle is tracked and recycled cleanly
            tier1Bmp = Bitmap.createBitmap(t1Pixels, t1W, t1H, Bitmap.Config.ARGB_8888)
            tier2Bmp = Bitmap.createBitmap(t2Pixels, t2W, t2H, Bitmap.Config.ARGB_8888)
            tier3Bmp = Bitmap.createBitmap(t3Pixels, t3W, t3H, Bitmap.Config.ARGB_8888)

            output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val srcRow = IntArray(width)
            val outRow = IntArray(width)

            val mW = subjectMask.width
            val mH = subjectMask.height
            val mData = subjectMask.alphaMask
            val mXScale = if (width > 1) (mW - 1).toFloat() / (width - 1).toFloat() else 0f
            val mYScale = if (height > 1) (mH - 1).toFloat() / (height - 1).toFloat() else 0f

            val dW = validDepth?.width ?: 0
            val dH = validDepth?.height ?: 0
            val dData = validDepth?.depthMap
            val focalDepth = validDepth?.focalDepth ?: 0.75f
            val dXScale = if (validDepth != null && width > 1) (dW - 1).toFloat() / (width - 1).toFloat() else 0f
            val dYScale = if (validDepth != null && height > 1) (dH - 1).toFloat() / (height - 1).toFloat() else 0f

            val t1XScale = if (width > 1) (t1W - 1).toFloat() / (width - 1).toFloat() else 0f
            val t1YScale = if (height > 1) (t1H - 1).toFloat() / (height - 1).toFloat() else 0f
            val t2XScale = if (width > 1) (t2W - 1).toFloat() / (width - 1).toFloat() else 0f
            val t2YScale = if (height > 1) (t2H - 1).toFloat() / (height - 1).toFloat() else 0f
            val t3XScale = if (width > 1) (t3W - 1).toFloat() / (width - 1).toFloat() else 0f
            val t3YScale = if (height > 1) (t3H - 1).toFloat() / (height - 1).toFloat() else 0f

            for (y in 0 until height) {
                swSource.getPixels(srcRow, 0, width, 0, y, width, 1)
                val my = y * mYScale
                val dy = y * dYScale
                val y1 = y * t1YScale
                val y2 = y * t2YScale
                val y3 = y * t3YScale

                for (x in 0 until width) {
                    val srcPixel = srcRow[x]
                    val alpha = sampleFloatBilinear(mData, mW, mH, x * mXScale, my)
                    if (alpha >= SHARP_ALPHA_FAST_PATH) {
                        outRow[x] = srcPixel
                        continue
                    }

                    val depth = if (dData != null) {
                        sampleFloatBilinear(dData, dW, dH, x * dXScale, dy)
                    } else {
                        null
                    }
                    val weight = DepthBokehMath.computePixelBlurWeight(
                        alpha = alpha,
                        depth = depth,
                        focalDepth = focalDepth,
                        fStop = fStop,
                        distanceMeters = subjectDistanceMeters
                    )
                    if (weight <= ZERO_WEIGHT_FAST_PATH) {
                        outRow[x] = srcPixel
                        continue
                    }

                    val blurredPixel = when {
                        weight < TIER1_END_WEIGHT -> {
                            val t = (weight / TIER1_END_WEIGHT).coerceIn(0f, 1f)
                            val c1 = sampleArgbBilinear(t1Pixels, t1W, t1H, x * t1XScale, y1)
                            lerpRgb(srcPixel, c1, t)
                        }
                        weight < TIER2_END_WEIGHT -> {
                            val t = ((weight - TIER1_END_WEIGHT) / (TIER2_END_WEIGHT - TIER1_END_WEIGHT))
                                .coerceIn(0f, 1f)
                            val c1 = sampleArgbBilinear(t1Pixels, t1W, t1H, x * t1XScale, y1)
                            val c2 = sampleArgbBilinear(t2Pixels, t2W, t2H, x * t2XScale, y2)
                            lerpRgb(c1, c2, t)
                        }
                        else -> {
                            val t = ((weight - TIER2_END_WEIGHT) / (1f - TIER2_END_WEIGHT))
                                .coerceIn(0f, 1f)
                            val c2 = sampleArgbBilinear(t2Pixels, t2W, t2H, x * t2XScale, y2)
                            val c3 = sampleArgbBilinear(t3Pixels, t3W, t3H, x * t3XScale, y3)
                            lerpRgb(c2, c3, t)
                        }
                    }

                    outRow[x] = (srcPixel and 0xFF000000.toInt()) or (blurredPixel and 0x00FFFFFF)
                }
                output.setPixels(outRow, 0, width, 0, y, width, 1)
            }

            output
        } catch (_: Throwable) {
            if (output != null && output !== source && !output.isRecycled) {
                output.recycle()
            }
            source
        } finally {
            if (ownsSwSource && swSource != null && swSource !== source && !swSource.isRecycled) {
                swSource.recycle()
            }
            if (tier1Bmp != null && !tier1Bmp.isRecycled) {
                tier1Bmp.recycle()
            }
            if (tier2Bmp != null && !tier2Bmp.isRecycled) {
                tier2Bmp.recycle()
            }
            if (tier3Bmp != null && !tier3Bmp.isRecycled) {
                tier3Bmp.recycle()
            }
        }
    }

    private fun computeTierSize(
        srcW: Int,
        srcH: Int,
        divisor: Int,
        maxLongEdge: Int
    ): Pair<Int, Int> {
        var dstW = max(2, srcW / divisor)
        var dstH = max(2, srcH / divisor)
        val longEdge = max(dstW, dstH)
        if (longEdge > maxLongEdge) {
            val scale = maxLongEdge.toFloat() / longEdge.toFloat()
            dstW = max(2, (dstW * scale).roundToInt())
            dstH = max(2, (dstH * scale).roundToInt())
        }
        return dstW to dstH
    }

    private fun computeTierRadius(
        tierWeight: Float,
        fStop: Float,
        shortEdgePx: Int,
        tierW: Int,
        tierH: Int,
        srcLongEdgePx: Int
    ): Int {
        val fullRadiusPx = DepthBokehMath.computeBlurRadiusPx(tierWeight, fStop, shortEdgePx)
        val tierScale = max(tierW, tierH).toFloat() / max(1, srcLongEdgePx).toFloat()
        return (fullRadiusPx * tierScale).roundToInt().coerceIn(1, MAX_TIER_KERNEL_RADIUS)
    }

    /**
     * Pools the source bitmap into a compact background-weighted buffer where foreground
     * pixels (alpha > 0.65) are strongly suppressed via alpha-normalized pooling so subject
     * colors do not bleed halos into the blurred background.
     */
    private fun buildBackgroundWeightedTier(
        src: Bitmap,
        mask: SubjectMaskResult,
        dstW: Int,
        dstH: Int
    ): IntArray {
        val srcW = src.width
        val srcH = src.height
        val mW = mask.width
        val mH = mask.height
        val mData = mask.alphaMask

        val result = IntArray(dstW * dstH)
        val rowCache = IntArray(srcW)
        val blockX = max(1, srcW / dstW)
        val blockY = max(1, srcH / dstH)
        val stepX = max(1, blockX / 2)
        val stepY = max(1, blockY / 2)

        val sumR = FloatArray(dstW)
        val sumG = FloatArray(dstW)
        val sumB = FloatArray(dstW)
        val sumW = FloatArray(dstW)

        for (dy in 0 until dstH) {
            sumR.fill(0f)
            sumG.fill(0f)
            sumB.fill(0f)
            sumW.fill(0f)

            val syStart = (dy * srcH) / dstH
            val syEnd = min(srcH, max(syStart + 1, ((dy + 1) * srcH) / dstH))
            var sy = syStart
            while (sy < syEnd) {
                src.getPixels(rowCache, 0, srcW, 0, sy, srcW, 1)
                val my = if (srcH > 1) sy.toFloat() * (mH - 1).toFloat() / (srcH - 1).toFloat() else 0f

                for (dx in 0 until dstW) {
                    val sxStart = (dx * srcW) / dstW
                    val sxEnd = min(srcW, max(sxStart + 1, ((dx + 1) * srcW) / dstW))
                    var sx = sxStart
                    while (sx < sxEnd) {
                        val pixel = rowCache[sx]
                        val r = Color.red(pixel)
                        val g = Color.green(pixel)
                        val b = Color.blue(pixel)

                        val mx = if (srcW > 1) sx.toFloat() * (mW - 1).toFloat() / (srcW - 1).toFloat() else 0f
                        val alpha = sampleFloatBilinear(mData, mW, mH, mx, my)
                        val bgFactor = 1f - DepthBokehMath.smoothstep(FG_SUPPRESS_START, FG_SUPPRESS_END, alpha)
                        val baseWeight = if (alpha > FG_SUPPRESS_END) {
                            MIN_BG_POOL_WEIGHT
                        } else {
                            max(MIN_BG_POOL_WEIGHT, bgFactor)
                        }

                        // Subtle optical specular boost in linear space for bright background highlights
                        val luma = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
                        val specBoost = if (luma > 0.72f) {
                            val h = (luma - 0.72f) / 0.28f
                            1f + 1.5f * h * h
                        } else {
                            1f
                        }
                        val w = baseWeight * specBoost

                        sumR[dx] += TO_LINEAR[r] * w
                        sumG[dx] += TO_LINEAR[g] * w
                        sumB[dx] += TO_LINEAR[b] * w
                        sumW[dx] += w
                        sx += stepX
                    }
                }
                sy += stepY
            }

            val dstRow = dy * dstW
            for (dx in 0 until dstW) {
                val invW = if (sumW[dx] > 1e-6f) 1f / sumW[dx] else 0f
                val r = (sqrt((sumR[dx] * invW).coerceIn(0f, 1f)) * 255f).roundToInt().coerceIn(0, 255)
                val g = (sqrt((sumG[dx] * invW).coerceIn(0f, 1f)) * 255f).roundToInt().coerceIn(0, 255)
                val b = (sqrt((sumB[dx] * invW).coerceIn(0f, 1f)) * 255f).roundToInt().coerceIn(0, 255)
                result[dstRow + dx] = Color.rgb(r, g, b)
            }
        }
        return result
    }

    private fun downsampleTier(
        src: IntArray,
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int
    ): IntArray {
        val dst = IntArray(dstW * dstH)
        for (dy in 0 until dstH) {
            val sy0 = (dy * srcH) / dstH
            val sy1 = min(srcH, max(sy0 + 1, ((dy + 1) * srcH) / dstH))
            val dstRow = dy * dstW
            for (dx in 0 until dstW) {
                val sx0 = (dx * srcW) / dstW
                val sx1 = min(srcW, max(sx0 + 1, ((dx + 1) * srcW) / dstW))
                var sr = 0f
                var sg = 0f
                var sb = 0f
                var count = 0f
                for (sy in sy0 until sy1) {
                    val sRow = sy * srcW
                    for (sx in sx0 until sx1) {
                        val c = src[sRow + sx]
                        sr += TO_LINEAR[Color.red(c)]
                        sg += TO_LINEAR[Color.green(c)]
                        sb += TO_LINEAR[Color.blue(c)]
                        count += 1f
                    }
                }
                val inv = if (count > 0f) 1f / count else 0f
                val r = (sqrt((sr * inv).coerceIn(0f, 1f)) * 255f).roundToInt().coerceIn(0, 255)
                val g = (sqrt((sg * inv).coerceIn(0f, 1f)) * 255f).roundToInt().coerceIn(0, 255)
                val b = (sqrt((sb * inv).coerceIn(0f, 1f)) * 255f).roundToInt().coerceIn(0, 255)
                dst[dstRow + dx] = Color.rgb(r, g, b)
            }
        }
        return dst
    }

    private fun applySeparableBoxBlur(
        src: IntArray,
        width: Int,
        height: Int,
        radius: Int,
        passes: Int
    ): IntArray {
        if (radius <= 0 || passes <= 0 || width < 2 || height < 2) return src
        var current = src.copyOf()
        val temp = IntArray(src.size)
        val window = radius * 2 + 1
        val invWindow = 1f / window.toFloat()

        repeat(passes) {
            // Horizontal pass in linear light with highlight-preserving square-root reconstruction
            for (y in 0 until height) {
                val row = y * width
                var sr = 0f
                var sg = 0f
                var sb = 0f
                for (k in -radius..radius) {
                    val x = k.coerceIn(0, width - 1)
                    val c = current[row + x]
                    sr += TO_LINEAR[Color.red(c)]
                    sg += TO_LINEAR[Color.green(c)]
                    sb += TO_LINEAR[Color.blue(c)]
                }
                for (x in 0 until width) {
                    val r = (sqrt((sr * invWindow).coerceIn(0f, 1f)) * 255f).roundToInt().coerceIn(0, 255)
                    val g = (sqrt((sg * invWindow).coerceIn(0f, 1f)) * 255f).roundToInt().coerceIn(0, 255)
                    val b = (sqrt((sb * invWindow).coerceIn(0f, 1f)) * 255f).roundToInt().coerceIn(0, 255)
                    temp[row + x] = Color.rgb(r, g, b)

                    val removeIdx = row + (x - radius).coerceIn(0, width - 1)
                    val addIdx = row + (x + radius + 1).coerceIn(0, width - 1)
                    val rem = current[removeIdx]
                    val add = current[addIdx]
                    sr += TO_LINEAR[Color.red(add)] - TO_LINEAR[Color.red(rem)]
                    sg += TO_LINEAR[Color.green(add)] - TO_LINEAR[Color.green(rem)]
                    sb += TO_LINEAR[Color.blue(add)] - TO_LINEAR[Color.blue(rem)]
                }
            }

            // Vertical pass
            for (x in 0 until width) {
                var sr = 0f
                var sg = 0f
                var sb = 0f
                for (k in -radius..radius) {
                    val y = k.coerceIn(0, height - 1)
                    val c = temp[y * width + x]
                    sr += TO_LINEAR[Color.red(c)]
                    sg += TO_LINEAR[Color.green(c)]
                    sb += TO_LINEAR[Color.blue(c)]
                }
                for (y in 0 until height) {
                    val r = (sqrt((sr * invWindow).coerceIn(0f, 1f)) * 255f).roundToInt().coerceIn(0, 255)
                    val g = (sqrt((sg * invWindow).coerceIn(0f, 1f)) * 255f).roundToInt().coerceIn(0, 255)
                    val b = (sqrt((sb * invWindow).coerceIn(0f, 1f)) * 255f).roundToInt().coerceIn(0, 255)
                    current[y * width + x] = Color.rgb(r, g, b)

                    val remY = (y - radius).coerceIn(0, height - 1)
                    val addY = (y + radius + 1).coerceIn(0, height - 1)
                    val rem = temp[remY * width + x]
                    val add = temp[addY * width + x]
                    sr += TO_LINEAR[Color.red(add)] - TO_LINEAR[Color.red(rem)]
                    sg += TO_LINEAR[Color.green(add)] - TO_LINEAR[Color.green(rem)]
                    sb += TO_LINEAR[Color.blue(add)] - TO_LINEAR[Color.blue(rem)]
                }
            }
        }
        return current
    }

    private fun sampleFloatBilinear(
        data: FloatArray,
        width: Int,
        height: Int,
        x: Float,
        y: Float
    ): Float {
        val cx = x.coerceIn(0f, (width - 1).toFloat())
        val cy = y.coerceIn(0f, (height - 1).toFloat())
        val x0 = cx.toInt()
        val y0 = cy.toInt()
        val x1 = min(width - 1, x0 + 1)
        val y1 = min(height - 1, y0 + 1)
        val fx = cx - x0
        val fy = cy - y0

        val row0 = y0 * width
        val row1 = y1 * width
        val v00 = data[row0 + x0]
        val v10 = data[row0 + x1]
        val v01 = data[row1 + x0]
        val v11 = data[row1 + x1]

        val top = v00 + (v10 - v00) * fx
        val bot = v01 + (v11 - v01) * fx
        return (top + (bot - top) * fy).coerceIn(0f, 1f)
    }

    private fun sampleArgbBilinear(
        pixels: IntArray,
        width: Int,
        height: Int,
        x: Float,
        y: Float
    ): Int {
        val cx = x.coerceIn(0f, (width - 1).toFloat())
        val cy = y.coerceIn(0f, (height - 1).toFloat())
        val x0 = cx.toInt()
        val y0 = cy.toInt()
        val x1 = min(width - 1, x0 + 1)
        val y1 = min(height - 1, y0 + 1)
        val fx = cx - x0
        val fy = cy - y0

        val row0 = y0 * width
        val row1 = y1 * width
        val c00 = pixels[row0 + x0]
        val c10 = pixels[row0 + x1]
        val c01 = pixels[row1 + x0]
        val c11 = pixels[row1 + x1]

        val topR = Color.red(c00) + (Color.red(c10) - Color.red(c00)) * fx
        val botR = Color.red(c01) + (Color.red(c11) - Color.red(c01)) * fx
        val r = (topR + (botR - topR) * fy).roundToInt().coerceIn(0, 255)

        val topG = Color.green(c00) + (Color.green(c10) - Color.green(c00)) * fx
        val botG = Color.green(c01) + (Color.green(c11) - Color.green(c01)) * fx
        val g = (topG + (botG - topG) * fy).roundToInt().coerceIn(0, 255)

        val topB = Color.blue(c00) + (Color.blue(c10) - Color.blue(c00)) * fx
        val botB = Color.blue(c01) + (Color.blue(c11) - Color.blue(c01)) * fx
        val b = (topB + (botB - topB) * fy).roundToInt().coerceIn(0, 255)

        return Color.rgb(r, g, b)
    }

    private fun lerpRgb(c1: Int, c2: Int, t: Float): Int {
        val inv = 1f - t
        val r = (Color.red(c1) * inv + Color.red(c2) * t).roundToInt().coerceIn(0, 255)
        val g = (Color.green(c1) * inv + Color.green(c2) * t).roundToInt().coerceIn(0, 255)
        val b = (Color.blue(c1) * inv + Color.blue(c2) * t).roundToInt().coerceIn(0, 255)
        return Color.rgb(r, g, b)
    }
}
