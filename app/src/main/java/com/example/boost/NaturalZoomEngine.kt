package com.example.boost

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.roundToInt

enum class ZoomTier {
    NATIVE_1X,
    SWEET_SPOT_2X_3X,
    RESTRAINED_4X
}

data class ZoomConfig(
    val maxSupportedZoom: Float = 4.0f,
    val sweetSpotMin: Float = 1.8f,
    val sweetSpotMax: Float = 3.1f
)

data class ZoomPlan(
    val clampedZoom: Float,
    val tier: ZoomTier,
    val cropLeft: Int,
    val cropTop: Int,
    val cropWidth: Int,
    val cropHeight: Int,
    val detailRecoveryStrength: Float
)

/**
 * Natural digital zoom planner and Catmull-Rom bicubic resampler tuned for the
 * 2x-3x sweet spot and restrained 4x detail recovery without halos or plastic smoothing.
 */
object NaturalZoomEngine {

    private const val MIN_SOURCE_EDGE_PX = 8
    private const val NATIVE_ZOOM_THRESHOLD = 1.05f
    private const val MAX_BICUBIC_PIXELS = 4_000_000L
    private const val SWEET_SPOT_MIN_DETAIL = 0.18f
    private const val SWEET_SPOT_MAX_DETAIL = 0.28f
    private const val RESTRAINED_4X_DETAIL = 0.14f
    private const val ANTI_RINGING_SLACK = 8
    private const val FLAT_GRADIENT_THRESHOLD = 10f
    private const val MAX_LUMA_DELTA = 14f

    fun computeZoomPlan(
        width: Int,
        height: Int,
        zoomRatio: Float,
        config: ZoomConfig = ZoomConfig()
    ): ZoomPlan {
        val safeW = width.coerceAtLeast(2)
        val safeH = height.coerceAtLeast(2)
        val maxZoom = config.maxSupportedZoom.coerceAtLeast(1.0f)
        val safeZoom = if (zoomRatio.isFinite()) zoomRatio.coerceIn(1.0f, maxZoom) else 1.0f

        val cropW = (safeW / safeZoom).roundToInt().coerceIn(2, safeW)
        val cropH = (safeH / safeZoom).roundToInt().coerceIn(2, safeH)
        val cropLeft = ((safeW - cropW) / 2).coerceIn(0, safeW - cropW)
        val cropTop = ((safeH - cropH) / 2).coerceIn(0, safeH - cropH)

        val tier = when {
            safeZoom <= NATIVE_ZOOM_THRESHOLD -> ZoomTier.NATIVE_1X
            safeZoom <= config.sweetSpotMax -> ZoomTier.SWEET_SPOT_2X_3X
            else -> ZoomTier.RESTRAINED_4X
        }

        val detailStrength = when (tier) {
            ZoomTier.NATIVE_1X -> 0f
            ZoomTier.SWEET_SPOT_2X_3X -> {
                val span = (config.sweetSpotMax - config.sweetSpotMin).coerceAtLeast(0.1f)
                val t = ((safeZoom - config.sweetSpotMin) / span).coerceIn(0f, 1f)
                SWEET_SPOT_MIN_DETAIL + (SWEET_SPOT_MAX_DETAIL - SWEET_SPOT_MIN_DETAIL) * t
            }
            ZoomTier.RESTRAINED_4X -> RESTRAINED_4X_DETAIL
        }

        return ZoomPlan(
            clampedZoom = safeZoom,
            tier = tier,
            cropLeft = cropLeft,
            cropTop = cropTop,
            cropWidth = cropW,
            cropHeight = cropH,
            detailRecoveryStrength = detailStrength
        )
    }

    /**
     * Pure-Kotlin Catmull-Rom bicubic ARGB resampler with clamped edge sampling and mild
     * anti-ringing bounds to preserve crisp micro-contrast without edge halos.
     */
    fun resampleBicubicArgb(
        src: IntArray,
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int
    ): IntArray {
        if (srcW <= 0 || srcH <= 0 || dstW <= 0 || dstH <= 0 || src.size < srcW * srcH) {
            return IntArray(0)
        }
        if (srcW == dstW && srcH == dstH) {
            return src.copyOf()
        }

        val out = IntArray(dstW * dstH)
        val xScale = if (dstW > 1) (srcW - 1).toFloat() / (dstW - 1).toFloat() else 0f
        val yScale = if (dstH > 1) (srcH - 1).toFloat() / (dstH - 1).toFloat() else 0f

        val wx = FloatArray(4)
        val wy = FloatArray(4)

        for (dy in 0 until dstH) {
            val sy = dy * yScale
            val yInt = sy.toInt()
            val ty = sy - yInt
            computeCatmullRomWeights(ty, wy)

            val y0 = (yInt - 1).coerceIn(0, srcH - 1)
            val y1 = yInt.coerceIn(0, srcH - 1)
            val y2 = (yInt + 1).coerceIn(0, srcH - 1)
            val y3 = (yInt + 2).coerceIn(0, srcH - 1)

            val dstRow = dy * dstW
            for (dx in 0 until dstW) {
                val sx = dx * xScale
                val xInt = sx.toInt()
                val tx = sx - xInt
                computeCatmullRomWeights(tx, wx)

                val x0 = (xInt - 1).coerceIn(0, srcW - 1)
                val x1 = xInt.coerceIn(0, srcW - 1)
                val x2 = (xInt + 1).coerceIn(0, srcW - 1)
                val x3 = (xInt + 2).coerceIn(0, srcW - 1)

                var sumA = 0f
                var sumR = 0f
                var sumG = 0f
                var sumB = 0f

                // Track core 2x2 sample bounds to suppress bicubic overshoot halos
                var minR = 255
                var maxR = 0
                var minG = 255
                var maxG = 0
                var minB = 255
                var maxB = 0

                for (j in 0..3) {
                    val py = when (j) {
                        0 -> y0
                        1 -> y1
                        2 -> y2
                        else -> y3
                    }
                    val rowOff = py * srcW
                    val wj = wy[j]
                    val isCoreY = j == 1 || j == 2

                    for (i in 0..3) {
                        val px = when (i) {
                            0 -> x0
                            1 -> x1
                            2 -> x2
                            else -> x3
                        }
                        val p = src[rowOff + px]
                        val a = (p ushr 24) and 0xFF
                        val r = (p shr 16) and 0xFF
                        val g = (p shr 8) and 0xFF
                        val b = p and 0xFF

                        val w = wj * wx[i]
                        sumA += a * w
                        sumR += r * w
                        sumG += g * w
                        sumB += b * w

                        if (isCoreY && (i == 1 || i == 2)) {
                            if (r < minR) minR = r
                            if (r > maxR) maxR = r
                            if (g < minG) minG = g
                            if (g > maxG) maxG = g
                            if (b < minB) minB = b
                            if (b > maxB) maxB = b
                        }
                    }
                }

                val loR = (minR - ANTI_RINGING_SLACK).coerceAtLeast(0)
                val hiR = (maxR + ANTI_RINGING_SLACK).coerceAtMost(255)
                val loG = (minG - ANTI_RINGING_SLACK).coerceAtLeast(0)
                val hiG = (maxG + ANTI_RINGING_SLACK).coerceAtMost(255)
                val loB = (minB - ANTI_RINGING_SLACK).coerceAtLeast(0)
                val hiB = (maxB + ANTI_RINGING_SLACK).coerceAtMost(255)

                val outA = sumA.roundToInt().coerceIn(0, 255)
                val outR = sumR.roundToInt().coerceIn(loR, hiR)
                val outG = sumG.roundToInt().coerceIn(loG, hiG)
                val outB = sumB.roundToInt().coerceIn(loB, hiB)

                out[dstRow + dx] = (outA shl 24) or (outR shl 16) or (outG shl 8) or outB
            }
        }
        return out
    }

    /**
     * Crops the centered ROI for [zoomRatio], upscales smoothly back to the original
     * dimensions, and applies subtle edge-gated luma micro-contrast recovery.
     * Never recycles the caller's [source] bitmap.
     */
    fun applyDigitalZoom(
        source: Bitmap,
        zoomRatio: Float,
        config: ZoomConfig = ZoomConfig()
    ): Bitmap {
        if (source.isRecycled ||
            source.width < MIN_SOURCE_EDGE_PX ||
            source.height < MIN_SOURCE_EDGE_PX ||
            !zoomRatio.isFinite() ||
            zoomRatio <= NATIVE_ZOOM_THRESHOLD
        ) {
            return source
        }

        val plan = computeZoomPlan(source.width, source.height, zoomRatio, config)
        if (plan.tier == ZoomTier.NATIVE_1X) {
            return source
        }

        var swSource: Bitmap? = null
        var ownsSwSource = false
        var cropped: Bitmap? = null
        var upscaled: Bitmap? = null

        return try {
            val isHardware = source.config == null || source.config == Bitmap.Config.HARDWARE
            swSource = if (isHardware) {
                ownsSwSource = true
                source.copy(Bitmap.Config.ARGB_8888, false) ?: return source
            } else {
                source
            }

            val dstW = swSource.width
            val dstH = swSource.height
            cropped = Bitmap.createBitmap(
                swSource,
                plan.cropLeft,
                plan.cropTop,
                plan.cropWidth,
                plan.cropHeight
            )

            val totalPixels = dstW.toLong() * dstH.toLong()
            upscaled = if (totalPixels <= MAX_BICUBIC_PIXELS) {
                val cropPixels = IntArray(plan.cropWidth * plan.cropHeight)
                cropped.getPixels(
                    cropPixels, 0, plan.cropWidth,
                    0, 0, plan.cropWidth, plan.cropHeight
                )
                val resampled = resampleBicubicArgb(
                    cropPixels,
                    plan.cropWidth,
                    plan.cropHeight,
                    dstW,
                    dstH
                )
                Bitmap.createBitmap(resampled, dstW, dstH, Bitmap.Config.ARGB_8888)
            } else {
                val scaled = Bitmap.createScaledBitmap(cropped, dstW, dstH, true)
                if (!scaled.isMutable) {
                    val mutable = scaled.copy(Bitmap.Config.ARGB_8888, true)
                    if (scaled !== cropped && !scaled.isRecycled) scaled.recycle()
                    mutable ?: return source
                } else {
                    scaled
                }
            }

            val finalBitmap = if (plan.detailRecoveryStrength > 0.01f) {
                val target = if (upscaled.isMutable) {
                    upscaled
                } else {
                    val copy = upscaled.copy(Bitmap.Config.ARGB_8888, true) ?: upscaled
                    if (copy !== upscaled && !upscaled.isRecycled) upscaled.recycle()
                    copy
                }
                applyEdgeGatedLumaMicroContrast(target, plan.detailRecoveryStrength)
                target
            } else {
                upscaled
            }

            upscaled = null // Ownership transferred to caller
            finalBitmap
        } catch (_: Throwable) {
            if (upscaled != null && upscaled !== source && !upscaled.isRecycled) {
                upscaled.recycle()
            }
            source
        } finally {
            if (cropped != null && cropped !== swSource && cropped !== source && !cropped.isRecycled) {
                cropped.recycle()
            }
            if (ownsSwSource && swSource != null && swSource !== source && !swSource.isRecycled) {
                swSource.recycle()
            }
        }
    }

    private fun computeCatmullRomWeights(t: Float, out: FloatArray) {
        val t2 = t * t
        val t3 = t2 * t
        out[0] = -0.5f * t + t2 - 0.5f * t3
        out[1] = 1.0f - 2.5f * t2 + 1.5f * t3
        out[2] = 0.5f * t + 2.0f * t2 - 1.5f * t3
        out[3] = -0.5f * t2 + 0.5f * t3
    }

    /**
     * Subtle row-by-row edge-gated luma micro-contrast pass that skips flat low-gradient
     * regions so sky and skin stay clean while genuine edges regain natural crispness.
     */
    private fun applyEdgeGatedLumaMicroContrast(bitmap: Bitmap, strength: Float) {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 3 || h < 3) return

        val prevRow = IntArray(w)
        val currRow = IntArray(w)
        val nextRow = IntArray(w)
        val outRow = IntArray(w)

        bitmap.getPixels(prevRow, 0, w, 0, 0, w, 1)
        bitmap.getPixels(currRow, 0, w, 0, 0, w, 1)

        for (y in 1 until h - 1) {
            bitmap.getPixels(nextRow, 0, w, 0, y + 1, w, 1)
            outRow[0] = currRow[0]
            outRow[w - 1] = currRow[w - 1]

            for (x in 1 until w - 1) {
                val c = currRow[x]
                val l = currRow[x - 1]
                val r = currRow[x + 1]
                val u = prevRow[x]
                val d = nextRow[x]

                val lumaC = lumaOf(c)
                val lumaL = lumaOf(l)
                val lumaR = lumaOf(r)
                val lumaU = lumaOf(u)
                val lumaD = lumaOf(d)

                val gradient = abs(lumaR - lumaL) + abs(lumaD - lumaU)
                if (gradient < FLAT_GRADIENT_THRESHOLD) {
                    outRow[x] = c
                    continue
                }

                val avgLuma = 0.25f * (lumaL + lumaR + lumaU + lumaD)
                val rawDelta = (lumaC - avgLuma) * strength
                val clampedDelta = rawDelta.coerceIn(-MAX_LUMA_DELTA, MAX_LUMA_DELTA)

                val a = (c ushr 24) and 0xFF
                val cr = ((c shr 16) and 0xFF) + clampedDelta
                val cg = ((c shr 8) and 0xFF) + clampedDelta
                val cb = (c and 0xFF) + clampedDelta

                outRow[x] = (a shl 24) or
                    (cr.roundToInt().coerceIn(0, 255) shl 16) or
                    (cg.roundToInt().coerceIn(0, 255) shl 8) or
                    cb.roundToInt().coerceIn(0, 255)
            }

            System.arraycopy(currRow, 0, prevRow, 0, w)
            System.arraycopy(nextRow, 0, currRow, 0, w)
            bitmap.setPixels(outRow, 0, w, 0, y, w, 1)
        }
    }

    private fun lumaOf(p: Int): Float {
        val r = (p shr 16) and 0xFF
        val g = (p shr 8) and 0xFF
        val b = p and 0xFF
        return 0.299f * r + 0.587f * g + 0.114f * b
    }
}
