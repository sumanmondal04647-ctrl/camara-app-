package com.example.camera

import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class CaptureMode { PHOTO, HDR, PORTRAIT, NIGHT }

/**
 * Orchestrates the computational photography capture pipeline across the Zero Shutter Lag buffer,
 * multi-frame exposure fusion, AI noise reduction, portrait bokeh, and Night Sight processing.
 */
class ComputationalCapturePipeline(
    private val zslBuffer: ZslFrameBuffer,
    private val fusionProcessor: ExposureFusionProcessor,
    private val aiNoiseReducer: AiNoiseReducer,
    private val portraitProcessor: PortraitProcessor,
    private val nightSightProcessor: NightSightProcessor
) {
    suspend fun captureAndProcess(mode: CaptureMode, currentIso: Int): Bitmap =
        withContext(Dispatchers.Default) {
            val requestedCount = when (mode) {
                CaptureMode.NIGHT -> 8
                CaptureMode.HDR -> 3
                CaptureMode.PHOTO, CaptureMode.PORTRAIT -> 1
            }

            val frames = zslBuffer.snapshotFrames(count = requestedCount)
            check(frames.isNotEmpty()) {
                "No frames available in ZSL buffer for capture mode $mode"
            }

            val exposureFrames = ArrayList<ExposureFrame>(frames.size)
            try {
                frames.forEachIndexed { index, proxy ->
                    var ts = 0L
                    val bmp = try {
                        ts = proxy.imageInfo.timestamp
                        proxy.toBitmap()
                    } finally {
                        // Free camera buffer immediately after conversion (even on failure)
                        proxy.close()
                    }
                    val resolvedTs = ts.takeIf { it > 0L } ?: System.nanoTime()
                    val ev = when (mode) {
                        CaptureMode.HDR -> (index - 1) * 1.5f
                        else -> 0f
                    }
                    exposureFrames.add(
                        ExposureFrame(
                            bitmap = bmp,
                            evCompensation = ev,
                            timestampNs = resolvedTs
                        )
                    )
                }

                val result = when (mode) {
                    CaptureMode.PHOTO -> {
                        aiNoiseReducer.denoise(exposureFrames.first().bitmap, currentIso)
                    }

                    CaptureMode.HDR -> {
                        val hdr = fusionProcessor.fuseFrames(exposureFrames)
                        val denoised = aiNoiseReducer.denoise(hdr, currentIso)
                        if (hdr !== denoised &&
                            exposureFrames.none { it.bitmap === hdr } &&
                            !hdr.isRecycled
                        ) {
                            hdr.recycle()
                        }
                        denoised
                    }

                    CaptureMode.PORTRAIT -> {
                        val clean = aiNoiseReducer.denoise(exposureFrames.first().bitmap, currentIso)
                        val bokeh = portraitProcessor.applyPortraitBokeh(clean)
                        if (clean !== bokeh &&
                            exposureFrames.none { it.bitmap === clean } &&
                            !clean.isRecycled
                        ) {
                            clean.recycle()
                        }
                        bokeh
                    }

                    CaptureMode.NIGHT -> {
                        nightSightProcessor.processNightSight(exposureFrames, currentIso)
                    }
                }

                exposureFrames.forEach { frame ->
                    if (frame.bitmap !== result && !frame.bitmap.isRecycled) {
                        frame.bitmap.recycle()
                    }
                }
                result
            } catch (t: Throwable) {
                frames.forEach { proxy -> runCatching { proxy.close() } }
                exposureFrames.forEach { frame ->
                    if (!frame.bitmap.isRecycled) {
                        frame.bitmap.recycle()
                    }
                }
                throw t
            }
        }
}
