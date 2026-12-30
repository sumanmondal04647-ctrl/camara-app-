package com.example.camera

import android.graphics.Bitmap
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.nio.FloatBuffer
import kotlin.coroutines.resume
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Applies single-frame Portrait bokeh using ML Kit Subject Segmentation foreground confidence
 * masks, smooth Gaussian-approximated background blur, and feathered soft-edge alpha compositing.
 */
class PortraitProcessor {

    companion object {
        private const val TAG = "PortraitProcessor"
        private const val BLUR_DOWNSAMPLE_FACTOR = 4
        private const val MASK_LOW_THRESHOLD = 0.25f
        private const val MASK_HIGH_THRESHOLD = 0.75f
    }

    suspend fun applyPortraitBokeh(source: Bitmap, blurRadius: Float = 18f): Bitmap =
        withContext(Dispatchers.Default) {
            if (source.isRecycled || blurRadius <= 0.5f) return@withContext source

            // 1. Generate subject foreground confidence mask using ML Kit Subject Segmentation
            val maskData = runSubjectSegmentation(source) ?: return@withContext source
            val (maskBuffer, maskW, maskH) = maskData
            if (maskW <= 0 || maskH <= 0) return@withContext source

            val width = source.width
            val height = source.height

            // 2. Generate smooth bokeh-blurred background via fast 3-pass separable box blur
            val blurredBg = createBokehBlurBitmap(source, blurRadius)

            // 3. Merge sharp foreground + blurred background using feathered soft-edge alpha mask
            return@withContext try {
                compositeWithSoftMask(source, blurredBg, maskBuffer, maskW, maskH, width, height)
            } finally {
                if (blurredBg !== source && !blurredBg.isRecycled) {
                    blurredBg.recycle()
                }
            }
        }

    private suspend fun runSubjectSegmentation(
        source: Bitmap
    ): Triple<FloatArray, Int, Int>? = suspendCancellableCoroutine { cont ->
        val options = SubjectSegmenterOptions.Builder()
            .enableForegroundConfidenceMask()
            .build()
        val segmenter = try {
            SubjectSegmentation.getClient(options)
        } catch (t: Throwable) {
            Log.w(TAG, "ML Kit SubjectSegmenter unavailable; returning original frame", t)
            cont.resume(null)
            return@suspendCancellableCoroutine
        }

        val inputImage = InputImage.fromBitmap(source, 0)
        segmenter.process(inputImage)
            .addOnSuccessListener { result ->
                val buffer: FloatBuffer? = result.foregroundConfidenceMask
                if (buffer == null) {
                    cont.resume(null)
                } else {
                    buffer.rewind()
                    val copy = FloatArray(buffer.remaining())
                    buffer.get(copy)
                    cont.resume(Triple(copy, source.width, source.height))
                }
            }
            .addOnFailureListener { err ->
                Log.w(TAG, "Subject segmentation failed; returning original frame", err)
                cont.resume(null)
            }
            .addOnCompleteListener {
                runCatching { segmenter.close() }
            }

        cont.invokeOnCancellation {
            runCatching { segmenter.close() }
        }
    }

    private fun createBokehBlurBitmap(source: Bitmap, blurRadius: Float): Bitmap {
        val origW = source.width
        val origH = source.height
        val dsW = (origW / BLUR_DOWNSAMPLE_FACTOR).coerceAtLeast(16)
        val dsH = (origH / BLUR_DOWNSAMPLE_FACTOR).coerceAtLeast(16)
        val scaledRadius = (blurRadius / BLUR_DOWNSAMPLE_FACTOR).roundToInt().coerceIn(1, 20)

        val small = Bitmap.createScaledBitmap(source, dsW, dsH, true)
        val count = dsW * dsH
        val pixels = IntArray(count)
        small.getPixels(pixels, 0, dsW, 0, 0, dsW, dsH)
        if (small !== source && !small.isRecycled) small.recycle()

        val temp = IntArray(count)
        // 3 separable box-blur passes closely approximate a smooth circular Gaussian bokeh kernel.
        repeat(3) {
            boxBlurHorizontal(pixels, temp, dsW, dsH, scaledRadius)
            boxBlurVertical(temp, pixels, dsW, dsH, scaledRadius)
        }

        val blurredSmall = Bitmap.createBitmap(dsW, dsH, Bitmap.Config.ARGB_8888)
        blurredSmall.setPixels(pixels, 0, dsW, 0, 0, dsW, dsH)
        return Bitmap.createScaledBitmap(blurredSmall, origW, origH, true).also {
            if (it !== blurredSmall && !blurredSmall.isRecycled) blurredSmall.recycle()
        }
    }

    private fun boxBlurHorizontal(
        src: IntArray,
        dst: IntArray,
        width: Int,
        height: Int,
        radius: Int
    ) {
        val div = radius * 2 + 1
        for (y in 0 until height) {
            val row = y * width
            var sumR = 0
            var sumG = 0
            var sumB = 0
            for (k in -radius..radius) {
                val c = src[row + k.coerceIn(0, width - 1)]
                sumR += (c shr 16) and 0xFF
                sumG += (c shr 8) and 0xFF
                sumB += c and 0xFF
            }
            for (x in 0 until width) {
                dst[row + x] = (0xFF shl 24) or
                    ((sumR / div) shl 16) or
                    ((sumG / div) shl 8) or
                    (sumB / div)

                val outIdx = row + (x - radius).coerceIn(0, width - 1)
                val inIdx = row + (x + radius + 1).coerceIn(0, width - 1)
                val cOut = src[outIdx]
                val cIn = src[inIdx]
                sumR += ((cIn shr 16) and 0xFF) - ((cOut shr 16) and 0xFF)
                sumG += ((cIn shr 8) and 0xFF) - ((cOut shr 8) and 0xFF)
                sumB += (cIn and 0xFF) - (cOut and 0xFF)
            }
        }
    }

    private fun boxBlurVertical(
        src: IntArray,
        dst: IntArray,
        width: Int,
        height: Int,
        radius: Int
    ) {
        val div = radius * 2 + 1
        for (x in 0 until width) {
            var sumR = 0
            var sumG = 0
            var sumB = 0
            for (k in -radius..radius) {
                val c = src[k.coerceIn(0, height - 1) * width + x]
                sumR += (c shr 16) and 0xFF
                sumG += (c shr 8) and 0xFF
                sumB += c and 0xFF
            }
            for (y in 0 until height) {
                dst[y * width + x] = (0xFF shl 24) or
                    ((sumR / div) shl 16) or
                    ((sumG / div) shl 8) or
                    (sumB / div)

                val outY = (y - radius).coerceIn(0, height - 1)
                val inY = (y + radius + 1).coerceIn(0, height - 1)
                val cOut = src[outY * width + x]
                val cIn = src[inY * width + x]
                sumR += ((cIn shr 16) and 0xFF) - ((cOut shr 16) and 0xFF)
                sumG += ((cIn shr 8) and 0xFF) - ((cOut shr 8) and 0xFF)
                sumB += (cIn and 0xFF) - (cOut and 0xFF)
            }
        }
    }

    private fun compositeWithSoftMask(
        fg: Bitmap,
        bg: Bitmap,
        mask: FloatArray,
        maskW: Int,
        maskH: Int,
        width: Int,
        height: Int
    ): Bitmap {
        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val fgRow = IntArray(width)
        val bgRow = IntArray(width)
        val outRow = IntArray(width)
        val maskSpan = max(0.001f, MASK_HIGH_THRESHOLD - MASK_LOW_THRESHOLD)

        for (y in 0 until height) {
            fg.getPixels(fgRow, 0, width, 0, y, width, 1)
            bg.getPixels(bgRow, 0, width, 0, y, width, 1)
            val my = ((y.toLong() * maskH) / height).toInt().coerceIn(0, maskH - 1)
            val maskRowOffset = my * maskW

            for (x in 0 until width) {
                val mx = ((x.toLong() * maskW) / width).toInt().coerceIn(0, maskW - 1)
                val rawAlpha = mask[maskRowOffset + mx].coerceIn(0f, 1f)
                // Smoothstep feathering for natural hair/shoulder edge transitions
                val t = ((rawAlpha - MASK_LOW_THRESHOLD) / maskSpan).coerceIn(0f, 1f)
                val alpha = t * t * (3f - 2f * t)
                val invAlpha = 1f - alpha

                val fc = fgRow[x]
                val bc = bgRow[x]
                val r = (((fc shr 16) and 0xFF) * alpha + ((bc shr 16) and 0xFF) * invAlpha)
                    .roundToInt().coerceIn(0, 255)
                val g = (((fc shr 8) and 0xFF) * alpha + ((bc shr 8) and 0xFF) * invAlpha)
                    .roundToInt().coerceIn(0, 255)
                val b = ((fc and 0xFF) * alpha + (bc and 0xFF) * invAlpha)
                    .roundToInt().coerceIn(0, 255)
                outRow[x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
            output.setPixels(outRow, 0, width, 0, y, width, 1)
        }
        return output
    }
}

/**
 * Multi-frame Night Sight computational photography pipeline:
 * 1. Alignment & exposure merging via [ExposureFusionProcessor].
 * 2. Shadow/high-ISO denoising via [AiNoiseReducer].
 * 3. Low-light shadow-lifting, highlight-protecting tone mapping & gentle contrast recovery.
 */
class NightSightProcessor(
    private val exposureFusion: ExposureFusionProcessor,
    private val aiNoiseReducer: AiNoiseReducer
) {

    companion object {
        // Precomputed luminance curve: lifts shadows smoothly with filmic highlight rolloff.
        private val TONE_CURVE_LUT = FloatArray(256) { i ->
            val x = i / 255f
            val lifted = x.pow(0.76f)
            // Soft shoulder keeps highlights below clipping while preserving mid-tone punch.
            val shoulder = (1f - exp(-2.2f * lifted)) / (1f - exp(-2.2f))
            (0.45f * lifted + 0.55f * shoulder).coerceIn(0f, 1f)
        }
    }

    suspend fun processNightSight(burstFrames: List<ExposureFrame>, iso: Int): Bitmap =
        withContext(Dispatchers.Default) {
            // 1. Multi-frame alignment and temporal merging
            val merged = exposureFusion.fuseFrames(burstFrames)
            // 2. AI denoising (shadow noise removal)
            val denoised = aiNoiseReducer.denoise(merged, isoLevel = iso)
            // 3. Low-light tone mapping and contrast recovery
            val result = applyLowLightToneMapping(denoised)

            val inputBitmaps = burstFrames.map { it.bitmap }
            if (merged !== result && merged !== denoised && inputBitmaps.none { it === merged } && !merged.isRecycled) {
                merged.recycle()
            }
            if (denoised !== result && inputBitmaps.none { it === denoised } && !denoised.isRecycled) {
                denoised.recycle()
            }
            result
        }

    private fun applyLowLightToneMapping(bitmap: Bitmap): Bitmap {
        if (bitmap.isRecycled) return bitmap
        val width = bitmap.width
        val height = bitmap.height
        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val row = IntArray(width)

        for (y in 0 until height) {
            bitmap.getPixels(row, 0, width, 0, y, width, 1)
            for (x in 0 until width) {
                val c = row[x]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF

                val lum = (0.299f * r + 0.587f * g + 0.114f * b).coerceIn(0f, 255f)
                val lumIdx = lum.roundToInt().coerceIn(0, 255)
                val targetLum = TONE_CURVE_LUT[lumIdx] * 255f
                val gain = if (lum > 1f) (targetLum / lum).coerceIn(0.6f, 2.2f) else 1f

                // Scale RGB proportionally by luminance gain to preserve natural color ratios.
                val mappedR = (r * gain).coerceIn(0f, 255f)
                val mappedG = (g * gain).coerceIn(0f, 255f)
                val mappedB = (b * gain).coerceIn(0f, 255f)

                // Mild contrast-adaptive saturation boost (suppressed in deep noisy shadows).
                val satBoost = 1f + 0.10f * (lum / 255f)
                val finalR = (targetLum + (mappedR - targetLum) * satBoost).roundToInt().coerceIn(0, 255)
                val finalG = (targetLum + (mappedG - targetLum) * satBoost).roundToInt().coerceIn(0, 255)
                val finalB = (targetLum + (mappedB - targetLum) * satBoost).roundToInt().coerceIn(0, 255)

                row[x] = (0xFF shl 24) or (finalR shl 16) or (finalG shl 8) or finalB
            }
            output.setPixels(row, 0, width, 0, y, width, 1)
        }
        return output
    }
}
