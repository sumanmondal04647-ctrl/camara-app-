package com.example.camera

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.DngCreator
import android.hardware.camera2.TotalCaptureResult
import android.hardware.display.DisplayManager
import android.location.Location
import android.media.ExifInterface
import android.media.Image
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import android.view.Display
import android.view.Surface
import com.example.bokeh.DepthMapEngine
import com.example.bokeh.OpticalBokehRenderer
import com.example.bokeh.SubjectMaskEngine
import com.example.boost.ColorGradeConfig
import com.example.boost.EdgeAwareSharpenEngine
import com.example.boost.MultiFrameHdrStacker
import com.example.boost.NaturalColorProfile
import com.example.boost.NaturalLutColorEngine
import com.example.boost.NaturalZoomEngine
import com.example.boost.PipelinePerformanceGuard
import com.example.boost.SharpenConfig
import com.example.config.CameraLabConfig
import com.example.domain.model.CaptureAspectRatio
import com.example.domain.model.ImageEnhancementSettings
import com.example.whitebalance.WhiteBalanceController
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class PhotoOutputFormat(val label: String, val extension: String, val mimeType: String) {
    JPEG("JPEG (100% Quality)", "jpg", "image/jpeg"),
    PNG("PNG (Lossless)", "png", "image/png")
}

object PhotoProcessingPipeline {

    private const val TAG = "LucumPhotoPipeline"
    internal const val OPTIMAL_JPEG_QUALITY = 91
    private const val STALE_TEMP_AGE_MS = 5L * 60L * 1000L

    /**
     * Removes any leftover Lucum temporary capture/processing files from app cache
     * (e.g. from an interrupted capture or process death) without touching saved media.
     */
    fun cleanupStaleTempFiles(cacheDir: File, maxAgeMs: Long = STALE_TEMP_AGE_MS) {
        val now = System.currentTimeMillis()
        runCatching {
            cacheDir.listFiles()?.forEach { file ->
                val name = file.name
                val isLucumTemp = name.startsWith("lucum_src_") ||
                    name.startsWith("LUCUM_IMG_") ||
                    name == "pano_tmp.jpg"
                if (file.isFile && isLucumTemp && (now - file.lastModified()) >= maxAgeMs) {
                    runCatching { file.delete() }
                }
            }
        }
    }

    fun saveProcessedPhoto(
        context: Context,
        jpegFrames: List<ByteArray>,
        colorParams: ColorPipelineParams,
        enhancement: ImageEnhancementSettings,
        aspectRatio: CaptureAspectRatio,
        outputFormat: PhotoOutputFormat,
        isPortraitMode: Boolean,
        isFrontCamera: Boolean,
        mirrorFrontSelfie: Boolean,
        location: Location?,
        captureTagLabel: String,
        portraitBlurEngine: PortraitBlurEngine? = null,
        portraitBlurAllowed: Boolean = false,
        fallbackRotationDegrees: Int = 0,
        skipSoftwareEnhancement: Boolean = false,
        whiteBalanceController: WhiteBalanceController? = null,
        whiteBalanceShift: Float = 0.0f,
        subjectMaskEngine: SubjectMaskEngine? = null,
        depthMapEngine: DepthMapEngine? = null,
        apertureFStop: Float? = null,
        focusPointNorm: Pair<Float, Float>? = null,
        subjectDistanceMeters: Float? = null,
        applyOpticalBokeh: Boolean? = null,
        burstFrames: List<Bitmap> = emptyList(),
        softwareZoomRatio: Float = 1.0f,
        captureZoomRatio: Float = 1.0f,
        naturalColorConfig: ColorGradeConfig? = null
    ): Uri? {
        val primaryBytes = jpegFrames.firstOrNull() ?: return null

        val shouldMirrorFront = isFrontCamera && mirrorFrontSelfie
        val needsWbFallback = whiteBalanceController?.shouldUseSoftwareFallback(whiteBalanceShift) == true
        val needsEnhancementPass = !skipSoftwareEnhancement && (
            enhancement.detailEnhancement > 0.35f ||
                enhancement.sharpness > 0.45f ||
                enhancement.noiseReductionIntensity > 0.65f
            )
        val shouldRunOpticalBokeh = applyOpticalBokeh
            ?: (isPortraitMode && portraitBlurAllowed && enhancement.portraitBlurStrength > 0.05f)
        val shouldApplyNaturalColor = isNaturalColorActive(naturalColorConfig)
        val needsBoostPass = burstFrames.size > 1 ||
            softwareZoomRatio > 1.05f ||
            captureZoomRatio > 1.05f ||
            shouldApplyNaturalColor
        val needsBitmapProcessing = jpegFrames.size > 1 ||
            needsBoostPass ||
            !colorParams.isIdentity ||
            needsWbFallback ||
            aspectRatio != CaptureAspectRatio.FULL ||
            shouldRunOpticalBokeh ||
            outputFormat == PhotoOutputFormat.PNG ||
            shouldMirrorFront ||
            needsEnhancementPass

        val tempSourceFile = File(context.cacheDir, "lucum_src_${System.currentTimeMillis()}.jpg")
        return try {
            tempSourceFile.writeBytes(primaryBytes)

            val processedBytes: ByteArray? = if (!needsBitmapProcessing) {
                null
            } else {
                try {
                    processBitmapPipeline(
                        frames = jpegFrames,
                        sourceFile = tempSourceFile,
                        colorParams = colorParams,
                        enhancement = enhancement,
                        aspectRatio = aspectRatio,
                        outputFormat = outputFormat,
                        isPortraitMode = isPortraitMode,
                        isFrontCamera = isFrontCamera,
                        mirrorFrontSelfie = mirrorFrontSelfie,
                        portraitBlurEngine = portraitBlurEngine,
                        portraitBlurAllowed = portraitBlurAllowed,
                        fallbackRotationDegrees = fallbackRotationDegrees,
                        skipSoftwareEnhancement = skipSoftwareEnhancement,
                        whiteBalanceController = whiteBalanceController,
                        whiteBalanceShift = whiteBalanceShift,
                        subjectMaskEngine = subjectMaskEngine,
                        depthMapEngine = depthMapEngine,
                        apertureFStop = apertureFStop,
                        focusPointNorm = focusPointNorm,
                        subjectDistanceMeters = subjectDistanceMeters,
                        applyOpticalBokeh = shouldRunOpticalBokeh,
                        burstFrames = burstFrames,
                        softwareZoomRatio = softwareZoomRatio,
                        captureZoomRatio = captureZoomRatio,
                        naturalColorConfig = naturalColorConfig
                    )
                } catch (e: Exception) {
                    Log.e(TAG, "Processing failed; saving original capture", e)
                    null
                } catch (oom: OutOfMemoryError) {
                    Log.e(TAG, "OOM in processing; saving original capture", oom)
                    null
                }
            }
            val didProcessPixels = processedBytes != null
            val finalBytes = processedBytes ?: primaryBytes

            savePhotoBytesToMediaStore(
                context = context,
                bytes = finalBytes,
                sourceExifFile = tempSourceFile,
                outputFormat = if (!didProcessPixels) PhotoOutputFormat.JPEG else outputFormat,
                location = location,
                captureTagLabel = captureTagLabel,
                pixelsAlreadyUpright = didProcessPixels
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to process/save photo", e)
            null
        } finally {
            tempSourceFile.delete()
        }
    }

    fun readDeviceRotationDegrees(context: Context): Int {
        val displayManager = context.getSystemService(DisplayManager::class.java)
        val rotation = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
        return surfaceRotationToDegrees(rotation)
    }

    internal fun surfaceRotationToDegrees(surfaceRotation: Int): Int = when (surfaceRotation) {
        Surface.ROTATION_90 -> 90
        Surface.ROTATION_180 -> 180
        Surface.ROTATION_270 -> 270
        else -> 0
    }

    internal fun computeSensorOrientationDegrees(
        sensorOrientation: Int,
        deviceRotationDegrees: Int,
        isFrontCamera: Boolean
    ): Int = if (isFrontCamera) {
        (sensorOrientation + deviceRotationDegrees) % 360
    } else {
        (sensorOrientation - deviceRotationDegrees + 360) % 360
    }

    fun saveRawDng(
        context: Context,
        rawImage: Image,
        characteristics: CameraCharacteristics,
        captureResult: TotalCaptureResult,
        isFrontCamera: Boolean = false,
        mirrorFrontSelfie: Boolean = false,
        deviceRotationDegrees: Int = readDeviceRotationDegrees(context),
        location: Location? = null,
        captureTagLabel: String = ""
    ): Uri? {
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val name = "LUCUM_RAW_$ts.dng"
        val effectiveFront = isFrontCamera ||
            characteristics.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
        val sensorOrientation = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val orientationDeg = computeSensorOrientationDegrees(
            sensorOrientation = sensorOrientation,
            deviceRotationDegrees = deviceRotationDegrees,
            isFrontCamera = effectiveFront
        )
        val dngOrientation = computeExifOrientationTag(
            rotationDegrees = orientationDeg,
            mirrorHorizontal = effectiveFront && mirrorFrontSelfie
        )
        val unmirroredOrientation = computeExifOrientationTag(
            rotationDegrees = orientationDeg,
            mirrorHorizontal = false
        )

        var insertedUri: Uri? = null
        var createdFile: File? = null
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/x-adobe-dng")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_DCIM}/Lucum")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return null
                insertedUri = uri
                val outStream = context.contentResolver.openOutputStream(uri)
                    ?: throw IOException("Unable to open MediaStore output stream for $name")
                outStream.use { out ->
                    DngCreator(characteristics, captureResult).use { dng ->
                        configureDngMetadata(dng, dngOrientation, unmirroredOrientation, location, captureTagLabel)
                        dng.writeImage(out, rawImage)
                    }
                }
                val cv = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                val updated = context.contentResolver.update(uri, cv, null, null)
                if (updated <= 0) {
                    Log.e(TAG, "Failed to publish pending DNG MediaStore entry (rows=$updated): $uri")
                    runCatching { context.contentResolver.delete(uri, null, null) }
                    insertedUri = null
                    return null
                }
                insertedUri = null
                uri
            } else {
                val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DCIM), "Lucum").apply { mkdirs() }
                val file = File(dir, name)
                createdFile = file
                FileOutputStream(file).use { out ->
                    DngCreator(characteristics, captureResult).use { dng ->
                        configureDngMetadata(dng, dngOrientation, unmirroredOrientation, location, captureTagLabel)
                        dng.writeImage(out, rawImage)
                    }
                }
                createdFile = null
                Uri.fromFile(file)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to write DNG RAW file", e)
            insertedUri?.let { orphanUri ->
                runCatching { context.contentResolver.delete(orphanUri, null, null) }
            }
            createdFile?.let { partialFile ->
                if (partialFile.exists()) runCatching { partialFile.delete() }
            }
            null
        }
    }

    private fun configureDngMetadata(
        dng: DngCreator,
        preferredOrientation: Int,
        fallbackOrientation: Int,
        location: Location?,
        captureTagLabel: String
    ) {
        applyDngOrientationSafely(dng, preferredOrientation, fallbackOrientation)
        if (location != null) {
            runCatching { dng.setLocation(location) }
        }
        if (captureTagLabel.isNotBlank()) {
            runCatching { dng.setDescription(captureTagLabel) }
        }
    }

    private fun applyDngOrientationSafely(
        dng: DngCreator,
        preferredOrientation: Int,
        fallbackOrientation: Int
    ) {
        try {
            dng.setOrientation(preferredOrientation)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "DNG orientation $preferredOrientation rejected by sensor; falling back to $fallbackOrientation", e)
            runCatching { dng.setOrientation(fallbackOrientation) }
        }
    }

    /**
     * Maps upright clockwise rotation degrees and optional horizontal mirror into the matching
     * EXIF orientation constant (used for DNG metadata and unit verification).
     */
    internal fun computeExifOrientationTag(rotationDegrees: Int, mirrorHorizontal: Boolean): Int {
        val norm = ((rotationDegrees % 360) + 360) % 360
        return when (norm) {
            90 -> if (mirrorHorizontal) ExifInterface.ORIENTATION_TRANSPOSE else ExifInterface.ORIENTATION_ROTATE_90
            180 -> if (mirrorHorizontal) ExifInterface.ORIENTATION_FLIP_VERTICAL else ExifInterface.ORIENTATION_ROTATE_180
            270 -> if (mirrorHorizontal) ExifInterface.ORIENTATION_TRANSVERSE else ExifInterface.ORIENTATION_ROTATE_270
            else -> if (mirrorHorizontal) ExifInterface.ORIENTATION_FLIP_HORIZONTAL else ExifInterface.ORIENTATION_NORMAL
        }
    }

    private fun processBitmapPipeline(
        frames: List<ByteArray>,
        sourceFile: File,
        colorParams: ColorPipelineParams,
        enhancement: ImageEnhancementSettings,
        aspectRatio: CaptureAspectRatio,
        outputFormat: PhotoOutputFormat,
        isPortraitMode: Boolean,
        isFrontCamera: Boolean,
        mirrorFrontSelfie: Boolean,
        portraitBlurEngine: PortraitBlurEngine?,
        portraitBlurAllowed: Boolean,
        fallbackRotationDegrees: Int,
        skipSoftwareEnhancement: Boolean,
        whiteBalanceController: WhiteBalanceController?,
        whiteBalanceShift: Float,
        subjectMaskEngine: SubjectMaskEngine?,
        depthMapEngine: DepthMapEngine?,
        apertureFStop: Float?,
        focusPointNorm: Pair<Float, Float>?,
        subjectDistanceMeters: Float?,
        applyOpticalBokeh: Boolean,
        burstFrames: List<Bitmap> = emptyList(),
        softwareZoomRatio: Float = 1.0f,
        captureZoomRatio: Float = 1.0f,
        naturalColorConfig: ColorGradeConfig? = null
    ): ByteArray? {
        val opts = BitmapFactory.Options().apply {
            inMutable = true
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inSampleSize = workingSampleSize(frames[0])
        }
        var bitmap = BitmapFactory.decodeByteArray(frames[0], 0, frames[0].size, opts) ?: return null

        // Apply EXIF rotation upright first, then centered horizontal mirror for front selfie
        val exif = ExifInterface(sourceFile.absolutePath)
        val orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_UNDEFINED)
        val shouldMirror = isFrontCamera && mirrorFrontSelfie
        bitmap = applyOrientationAndMirror(bitmap, orientation, shouldMirror, fallbackRotationDegrees)

        // Multi-frame Night / Astro burst averaging for real noise reduction
        if (frames.size > 1) {
            bitmap = averageBurstFrames(bitmap, frames.drop(1), orientation, shouldMirror, fallbackRotationDegrees)
        }

        // Explicit capture aspect ratio crop ONLY if user selected one (never crop for grid overlays)
        if (aspectRatio != CaptureAspectRatio.FULL) {
            bitmap = cropToAspectRatio(bitmap, aspectRatio.ratioWidth, aspectRatio.ratioHeight)
        }

        // Part 9 natural computational boost before optical bokeh
        if (burstFrames.size > 1) {
            val stacked = runCatching {
                MultiFrameHdrStacker.stackBitmaps(burstFrames)
            }.onFailure { t ->
                Log.w(TAG, "Multi-frame HDR stack failed; preserving primary frame", t)
            }.getOrNull()
            if (stacked != null && stacked !== bitmap && burstFrames.none { it === stacked }) {
                if (!bitmap.isRecycled) bitmap.recycle()
                bitmap = stacked
            }
        }

        // Part 10 memory guard before heavy zoom/sharpen/bokeh/LUT stages
        try {
            val safeBitmap = runCatching {
                PipelinePerformanceGuard.ensureSafeWorkingBitmap(bitmap)
            }.onFailure { t ->
                Log.w(TAG, "Memory guard skipped; continuing with current bitmap", t)
            }.getOrNull()
            if (safeBitmap != null && safeBitmap !== bitmap && burstFrames.none { it === safeBitmap }) {
                if (!bitmap.isRecycled) bitmap.recycle()
                bitmap = safeBitmap
            }

            if (softwareZoomRatio > 1.05f) {
                val zoomed = runCatching {
                    NaturalZoomEngine.applyDigitalZoom(bitmap, softwareZoomRatio)
                }.onFailure { t ->
                    Log.w(TAG, "Natural digital zoom failed; preserving unzoomed photo", t)
                }.getOrNull()
                if (zoomed != null && zoomed !== bitmap) {
                    if (!bitmap.isRecycled) bitmap.recycle()
                    bitmap = zoomed
                }
            }

            val sharpenStrength = runCatching {
                NaturalZoomEngine.computeZoomPlan(bitmap.width, bitmap.height, captureZoomRatio)
                    .detailRecoveryStrength
            }.getOrDefault(0f)
            if (!skipSoftwareEnhancement && sharpenStrength > 0.001f) {
                val sharpened = runCatching {
                    EdgeAwareSharpenEngine.sharpenBitmap(
                        source = bitmap,
                        config = SharpenConfig(strength = sharpenStrength)
                    )
                }.onFailure { t ->
                    Log.w(TAG, "Edge-aware sharpening failed; preserving photo", t)
                }.getOrNull()
                if (sharpened != null && sharpened !== bitmap) {
                    if (!bitmap.isRecycled) bitmap.recycle()
                    bitmap = sharpened
                }
            }

            // Depth-aware optical bokeh (Portrait mode or Pro mode in MANUAL aperture with blur > 0)
            if (applyOpticalBokeh) {
                val fStop = CameraLabConfig.Aperture.clampFStop(
                    apertureFStop ?: blurStrengthToFStop(enhancement.portraitBlurStrength)
                )
                bitmap = applyOpticalDepthBokeh(
                    source = bitmap,
                    subjectMaskEngine = subjectMaskEngine,
                    depthMapEngine = depthMapEngine,
                    fStop = fStop,
                    focusPointNorm = focusPointNorm,
                    subjectDistanceMeters = subjectDistanceMeters,
                    legacyPortraitBlurEngine = portraitBlurEngine,
                    legacyBlurStrength = enhancement.portraitBlurStrength
                )
            }

            // Part 9 natural 3D LUT / photographic profile grading right after optical bokeh
            var appliedNaturalColor = false
            if (isNaturalColorActive(naturalColorConfig)) {
                val cfg = naturalColorConfig!!
                val graded = runCatching {
                    NaturalLutColorEngine.applyColorGradeBitmap(bitmap, cfg)
                }.onFailure { t ->
                    Log.w(TAG, "Natural LUT color grading failed; preserving photo", t)
                }.getOrNull()
                if (graded != null) {
                    appliedNaturalColor = true
                    if (graded !== bitmap && !bitmap.isRecycled) {
                        bitmap.recycle()
                    }
                    bitmap = graded
                }
            }

            // Software WB fallback ONLY when hardware manual AWB is unsupported (never double-apply)
            if (whiteBalanceController != null && whiteBalanceController.shouldUseSoftwareFallback(whiteBalanceShift)) {
                val wbAdjusted = whiteBalanceController.applySoftwareFallbackIfNeeded(bitmap, whiteBalanceShift)
                if (wbAdjusted !== bitmap) {
                    bitmap.recycle()
                    bitmap = wbAdjusted
                }
            }

            val needsInPlace =
                (!appliedNaturalColor && !colorParams.isIdentity) ||
                !skipSoftwareEnhancement
            if (needsInPlace && !bitmap.isMutable) {
                val writable = bitmap.copy(Bitmap.Config.ARGB_8888, true) ?: run {
                    bitmap.recycle()
                    return null
                }
                bitmap.recycle()
                bitmap = writable
            }

            // Row-by-row in-place pixel processing to keep peak memory lean on 6GB devices
            val w = bitmap.width
            val h = bitmap.height
            val rowPixels = IntArray(w)

            // Build fast 256-entry tone curve or evaluate per pixel when LUT is present
            val hasLut = colorParams.lut != null && colorParams.lutIntensity > 0f
            if (!appliedNaturalColor && !colorParams.isIdentity) {
                for (y in 0 until h) {
                    bitmap.getPixels(rowPixels, 0, w, 0, y, w, 1)
                    for (x in 0 until w) {
                        val p = rowPixels[x]
                        val r = ((p shr 16) and 0xFF) / 255f
                        val g = ((p shr 8) and 0xFF) / 255f
                        val b = (p and 0xFF) / 255f
                        val out = ColorMath.processPixel(r, g, b, colorParams)
                        val ri = (out[0] * 255f + 0.5f).toInt().coerceIn(0, 255)
                        val gi = (out[1] * 255f + 0.5f).toInt().coerceIn(0, 255)
                        val bi = (out[2] * 255f + 0.5f).toInt().coerceIn(0, 255)
                        rowPixels[x] = (0xFF shl 24) or (ri shl 16) or (gi shl 8) or bi
                    }
                    bitmap.setPixels(rowPixels, 0, w, 0, y, w, 1)
                }
            }

            // Controlled detail enhancement / sharpness (skipped when hardware extension already tuned the JPEG)
            if (!skipSoftwareEnhancement) {
                val sharpWeight = ((enhancement.sharpness - 0.25f) * 0.45f + enhancement.detailEnhancement * 0.25f)
                    .coerceIn(0f, 0.35f)
                if (sharpWeight > 0.05f && !hasLut && sharpenStrength <= 0.001f) {
                    bitmap = applyGentleUnsharpMask(bitmap, sharpWeight)
                }
            }
        } catch (oom: OutOfMemoryError) {
            Log.w(TAG, "OOM during photo processing; falling back to last valid bitmap", oom)
        }

        val baos = ByteArrayOutputStream(frames[0].size.coerceAtLeast(64 * 1024))
        val compressFmt = if (outputFormat == PhotoOutputFormat.PNG) {
            Bitmap.CompressFormat.PNG
        } else {
            Bitmap.CompressFormat.JPEG
        }
        return try {
            if (!bitmap.compress(compressFmt, OPTIMAL_JPEG_QUALITY, baos)) {
                throw IOException("Bitmap encode failed")
            }
            baos.toByteArray()
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    private fun isNaturalColorActive(config: ColorGradeConfig?): Boolean {
        if (config == null || config.intensity <= 0.001f) return false
        return config.profile != NaturalColorProfile.STANDARD ||
            config.customLut?.isValid() == true
    }

    internal fun blurStrengthToFStop(blurStrength: Float): Float {
        val s = blurStrength.coerceIn(0f, 1f)
        val minInv = 1f / CameraLabConfig.Aperture.MAX_F_STOP
        val maxInv = 1f / CameraLabConfig.Aperture.MIN_F_STOP
        val inv = minInv + (maxInv - minInv) * s
        return CameraLabConfig.Aperture.clampFStop(1f / inv)
    }

    private fun applyOpticalDepthBokeh(
        source: Bitmap,
        subjectMaskEngine: SubjectMaskEngine?,
        depthMapEngine: DepthMapEngine?,
        fStop: Float,
        focusPointNorm: Pair<Float, Float>?,
        subjectDistanceMeters: Float?,
        legacyPortraitBlurEngine: PortraitBlurEngine?,
        legacyBlurStrength: Float
    ): Bitmap {
        if (subjectMaskEngine != null && depthMapEngine != null) {
            val rendered = runCatching {
                val mask = runBlocking {
                    subjectMaskEngine.extractMask(source, focusPointNorm)
                }
                val depth = runBlocking {
                    depthMapEngine.estimateDepth(source, mask, focusPointNorm)
                }
                OpticalBokehRenderer.render(
                    source = source,
                    subjectMask = mask,
                    depthMap = depth,
                    fStop = fStop,
                    subjectDistanceMeters = subjectDistanceMeters
                )
            }.onFailure { t ->
                Log.w(TAG, "Optical depth bokeh failed; preserving original photo", t)
            }.getOrNull()

            if (rendered != null) {
                if (rendered !== source && !source.isRecycled) {
                    source.recycle()
                }
                return rendered
            }
            return source
        }

        return runCatching {
            val fallback = legacyPortraitBlurEngine?.processCapturedPortraitPhoto(
                sharpSource = source,
                focusLockedAtCapture = true,
                blurStrength = legacyBlurStrength
            )
            if (fallback != null && fallback !== source && !source.isRecycled) {
                source.recycle()
            }
            fallback ?: source
        }.onFailure { t ->
            Log.w(TAG, "Portrait bokeh fallback failed; preserving original photo", t)
        }.getOrDefault(source)
    }

    /**
     * Rotates the decoded bitmap upright according to EXIF orientation (falling back to
     * ImageProxy rotationDegrees only when EXIF orientation is undefined), and then applies
     * a centered horizontal flip when [mirror] is true so selfies never rotate sideways.
     */
    internal fun applyOrientationAndMirror(
        src: Bitmap,
        exifOrientation: Int,
        mirror: Boolean,
        fallbackRotationDegrees: Int = 0
    ): Bitmap {
        val orientMatrix = Matrix()
        when (exifOrientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> orientMatrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> orientMatrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> orientMatrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> orientMatrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> orientMatrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                orientMatrix.postRotate(90f)
                orientMatrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                orientMatrix.postRotate(270f)
                orientMatrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_UNDEFINED -> {
                val normDeg = ((fallbackRotationDegrees % 360) + 360) % 360
                if (normDeg != 0) {
                    orientMatrix.postRotate(normDeg.toFloat())
                }
            }
        }

        var oriented = if (!orientMatrix.isIdentity) {
            Bitmap.createBitmap(src, 0, 0, src.width, src.height, orientMatrix, true).also {
                if (it !== src) src.recycle()
            }
        } else {
            src
        }

        if (mirror) {
            val flipMatrix = Matrix().apply {
                postScale(-1f, 1f, oriented.width / 2f, oriented.height / 2f)
            }
            val flipped = Bitmap.createBitmap(
                oriented,
                0,
                0,
                oriented.width,
                oriented.height,
                flipMatrix,
                true
            )
            if (flipped !== oriented) oriented.recycle()
            oriented = flipped
        }
        return oriented
    }

    private fun workingSampleSize(bytes: ByteArray): Int {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val longEdge = maxOf(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (longEdge / sample > 4700) sample *= 2
        return sample
    }

    private fun averageBurstFrames(
        base: Bitmap,
        extraFrames: List<ByteArray>,
        orientation: Int,
        mirror: Boolean,
        fallbackRotationDegrees: Int
    ): Bitmap {
        if (!base.isMutable) return base
        val w = base.width
        val h = base.height
        val accumR = IntArray(w)
        val accumG = IntArray(w)
        val accumB = IntArray(w)
        val baseRow = IntArray(w)
        val extraRow = IntArray(w)

        val decodedExtras = extraFrames.mapNotNull { bytes ->
            try {
                val raw = BitmapFactory.decodeByteArray(
                    bytes,
                    0,
                    bytes.size,
                    BitmapFactory.Options().apply { inSampleSize = workingSampleSize(bytes) }
                ) ?: return@mapNotNull null
                val oriented = applyOrientationAndMirror(raw, orientation, mirror, fallbackRotationDegrees)
                if (oriented.width == w && oriented.height == h) oriented else {
                    oriented.recycle()
                    null
                }
            } catch (_: OutOfMemoryError) {
                null
            }
        }
        if (decodedExtras.isEmpty()) return base

        val totalFrames = 1 + decodedExtras.size
        for (y in 0 until h) {
            base.getPixels(baseRow, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                val p = baseRow[x]
                accumR[x] = (p shr 16) and 0xFF
                accumG[x] = (p shr 8) and 0xFF
                accumB[x] = p and 0xFF
            }
            for (extra in decodedExtras) {
                extra.getPixels(extraRow, 0, w, 0, y, w, 1)
                for (x in 0 until w) {
                    val bp = baseRow[x]
                    val ep = extraRow[x]
                    // Ghosting guard: blend only if pixel delta is within handheld alignment tolerance
                    val dr = abs(((ep shr 16) and 0xFF) - ((bp shr 16) and 0xFF))
                    val dg = abs(((ep shr 8) and 0xFF) - ((bp shr 8) and 0xFF))
                    val db = abs((ep and 0xFF) - (bp and 0xFF))
                    if (dr + dg + db < 72) {
                        accumR[x] += (ep shr 16) and 0xFF
                        accumG[x] += (ep shr 8) and 0xFF
                        accumB[x] += ep and 0xFF
                    } else {
                        accumR[x] += (bp shr 16) and 0xFF
                        accumG[x] += (bp shr 8) and 0xFF
                        accumB[x] += bp and 0xFF
                    }
                }
            }
            for (x in 0 until w) {
                val r = (accumR[x] / totalFrames).coerceIn(0, 255)
                val g = (accumG[x] / totalFrames).coerceIn(0, 255)
                val b = (accumB[x] / totalFrames).coerceIn(0, 255)
                baseRow[x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
            base.setPixels(baseRow, 0, w, 0, y, w, 1)
        }
        decodedExtras.forEach { it.recycle() }
        return base
    }

    private fun cropToAspectRatio(src: Bitmap, ratioW: Int, ratioH: Int): Bitmap {
        if (ratioW <= 0 || ratioH <= 0) return src
        val w = src.width
        val h = src.height
        val targetRatio = ratioW.toFloat() / ratioH.toFloat()
        val currentRatio = w.toFloat() / h.toFloat()
        if (abs(currentRatio - targetRatio) < 0.01f) return src

        val cropW: Int
        val cropH: Int
        if (currentRatio > targetRatio) {
            cropH = h
            cropW = (h * targetRatio).roundToInt().coerceAtMost(w)
        } else {
            cropW = w
            cropH = (w / targetRatio).roundToInt().coerceAtMost(h)
        }
        val x = ((w - cropW) / 2).coerceAtLeast(0)
        val y = ((h - cropH) / 2).coerceAtLeast(0)
        val cropped = Bitmap.createBitmap(src, x, y, cropW, cropH)
        if (cropped !== src) src.recycle()
        return cropped
    }

    private fun applyGentleUnsharpMask(src: Bitmap, weight: Float): Bitmap {
        val w = src.width
        val h = src.height
        if (w < 3 || h < 3) return src
        val prevRow = IntArray(w)
        val currRow = IntArray(w)
        val nextRow = IntArray(w)
        val outRow = IntArray(w)

        // Read initial rows
        src.getPixels(prevRow, 0, w, 0, 0, w, 1)
        src.getPixels(currRow, 0, w, 0, 1, w, 1)
        for (y in 1 until h - 1) {
            src.getPixels(nextRow, 0, w, 0, y + 1, w, 1)
            outRow[0] = currRow[0]
            outRow[w - 1] = currRow[w - 1]
            for (x in 1 until w - 1) {
                val c = currRow[x]
                val l = currRow[x - 1]
                val r = currRow[x + 1]
                val u = prevRow[x]
                val d = nextRow[x]

                val cr = (c shr 16) and 0xFF
                val cg = (c shr 8) and 0xFF
                val cb = c and 0xFF

                val avgR = (((l shr 16) and 0xFF) + ((r shr 16) and 0xFF) + ((u shr 16) and 0xFF) + ((d shr 16) and 0xFF)) shr 2
                val avgG = (((l shr 8) and 0xFF) + ((r shr 8) and 0xFF) + ((u shr 8) and 0xFF) + ((d shr 8) and 0xFF)) shr 2
                val avgB = ((l and 0xFF) + (r and 0xFF) + (u and 0xFF) + (d and 0xFF)) shr 2

                val nr = (cr + ((cr - avgR) * weight)).roundToInt().coerceIn(0, 255)
                val ng = (cg + ((cg - avgG) * weight)).roundToInt().coerceIn(0, 255)
                val nb = (cb + ((cb - avgB) * weight)).roundToInt().coerceIn(0, 255)
                outRow[x] = (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
            }
            System.arraycopy(currRow, 0, prevRow, 0, w)
            System.arraycopy(nextRow, 0, currRow, 0, w)
            src.setPixels(outRow, 0, w, 0, y, w, 1)
        }
        return src
    }

    /**
     * Stitches sequentially captured panorama frames horizontally with feathered overlap blending.
     */
    fun stitchPanorama(context: Context, frames: List<ByteArray>, location: Location?): Uri? {
        if (frames.size < 2) return null
        val bitmaps = mutableListOf<Bitmap>()
        var result: Bitmap? = null
        try {
            val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
            for (bytes in frames) {
                val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: continue
                val ori = runCatching {
                    ByteArrayInputStream(bytes).use { stream ->
                        ExifInterface(stream).getAttributeInt(
                            ExifInterface.TAG_ORIENTATION,
                            ExifInterface.ORIENTATION_NORMAL
                        )
                    }
                }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
                bitmaps.add(applyOrientationAndMirror(raw, ori, mirror = false))
            }
            if (bitmaps.size < 2) return null

            val frameW = bitmaps[0].width
            val frameH = bitmaps[0].height
            val overlap = (frameW * 0.28f).toInt().coerceAtLeast(32)
            val step = frameW - overlap
            val totalW = frameW + step * (bitmaps.size - 1)

            val stitched = Bitmap.createBitmap(totalW, frameH, Bitmap.Config.ARGB_8888)
            result = stitched
            val canvas = Canvas(stitched)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            canvas.drawBitmap(bitmaps[0], 0f, 0f, paint)

            for (i in 1 until bitmaps.size) {
                val bmp = bitmaps[i]
                val xOffset = i * step
                val feathered = bmp.copy(Bitmap.Config.ARGB_8888, true)
                feathered.setHasAlpha(true)
                try {
                    val row = IntArray(overlap)
                    for (y in 0 until min(frameH, feathered.height)) {
                        feathered.getPixels(row, 0, overlap, 0, y, overlap, 1)
                        for (x in 0 until overlap) {
                            val alpha = ((x.toFloat() / overlap.toFloat()) * 255f).toInt().coerceIn(0, 255)
                            row[x] = (row[x] and 0x00FFFFFF) or (alpha shl 24)
                        }
                        feathered.setPixels(row, 0, overlap, 0, y, overlap, 1)
                    }
                    canvas.drawBitmap(feathered, xOffset.toFloat(), 0f, paint)
                } finally {
                    if (!feathered.isRecycled) feathered.recycle()
                }
            }

            val baos = ByteArrayOutputStream()
            val compressed = stitched.compress(Bitmap.CompressFormat.JPEG, OPTIMAL_JPEG_QUALITY, baos)
            if (!compressed) {
                Log.e(TAG, "Panorama JPEG compression failed; aborting save")
                return null
            }
            return savePhotoBytesToMediaStore(
                context = context,
                bytes = baos.toByteArray(),
                sourceExifFile = null,
                outputFormat = PhotoOutputFormat.JPEG,
                location = location,
                captureTagLabel = "Panorama",
                pixelsAlreadyUpright = true
            )
        } catch (e: Exception) {
            Log.e(TAG, "Panorama stitching failed", e)
            return null
        } finally {
            if (result != null && !result.isRecycled) result.recycle()
            bitmaps.forEach { if (!it.isRecycled) it.recycle() }
        }
    }

    private fun savePhotoBytesToMediaStore(
        context: Context,
        bytes: ByteArray,
        sourceExifFile: File?,
        outputFormat: PhotoOutputFormat,
        location: Location?,
        captureTagLabel: String,
        pixelsAlreadyUpright: Boolean
    ): Uri? {
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val name = "LUCUM_IMG_$ts.${outputFormat.extension}"

        val finalTemp = File(context.cacheDir, name)
        var insertedUri: Uri? = null
        var createdFile: File? = null
        return try {
            finalTemp.writeBytes(bytes)

            if (outputFormat == PhotoOutputFormat.JPEG) {
                try {
                    val outExif = ExifInterface(finalTemp.absolutePath)
                    if (sourceExifFile != null && sourceExifFile.exists()) {
                        val srcExif = ExifInterface(sourceExifFile.absolutePath)
                        copyExifTags(srcExif, outExif)
                        if (pixelsAlreadyUpright) {
                            // Bitmap pipeline already rotated pixels upright (and mirrored if requested)
                            outExif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
                        }
                    }
                    outExif.setAttribute(ExifInterface.TAG_SOFTWARE, "Lucum")
                    outExif.setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, captureTagLabel)
                    if (location != null) {
                        writeGpsExif(outExif, location)
                    }
                    outExif.saveAttributes()
                } catch (e: Exception) {
                    Log.w(TAG, "EXIF update skipped", e)
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, outputFormat.mimeType)
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_DCIM}/Lucum")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return null
                insertedUri = uri
                val outStream = context.contentResolver.openOutputStream(uri)
                    ?: throw IOException("Unable to open MediaStore output stream for $name")
                outStream.use { out ->
                    finalTemp.inputStream().use { it.copyTo(out) }
                }
                val cv = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                val updated = context.contentResolver.update(uri, cv, null, null)
                if (updated <= 0) {
                    Log.e(TAG, "Failed to publish pending photo MediaStore entry (rows=$updated): $uri")
                    runCatching { context.contentResolver.delete(uri, null, null) }
                    insertedUri = null
                    return null
                }
                insertedUri = null
                uri
            } else {
                val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DCIM), "Lucum").apply { mkdirs() }
                val dest = File(dir, name)
                createdFile = dest
                finalTemp.copyTo(dest, overwrite = true)
                createdFile = null
                Uri.fromFile(dest)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to save photo to MediaStore", e)
            insertedUri?.let { orphanUri ->
                runCatching { context.contentResolver.delete(orphanUri, null, null) }
            }
            createdFile?.let { partialFile ->
                if (partialFile.exists()) runCatching { partialFile.delete() }
            }
            null
        } finally {
            if (finalTemp.exists()) runCatching { finalTemp.delete() }
        }
    }

    private fun copyExifTags(src: ExifInterface, dst: ExifInterface) {
        val tags = listOf(
            ExifInterface.TAG_MAKE,
            ExifInterface.TAG_MODEL,
            ExifInterface.TAG_DATETIME,
            ExifInterface.TAG_DATETIME_ORIGINAL,
            ExifInterface.TAG_EXPOSURE_TIME,
            ExifInterface.TAG_F_NUMBER,
            ExifInterface.TAG_FOCAL_LENGTH,
            ExifInterface.TAG_ISO_SPEED_RATINGS,
            ExifInterface.TAG_WHITE_BALANCE,
            ExifInterface.TAG_FLASH,
            ExifInterface.TAG_ORIENTATION
        )
        for (tag in tags) {
            src.getAttribute(tag)?.let { dst.setAttribute(tag, it) }
        }
    }

    private fun writeGpsExif(exif: ExifInterface, loc: Location) {
        val lat = loc.latitude
        val lon = loc.longitude
        exif.setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, if (lat >= 0) "N" else "S")
        exif.setAttribute(ExifInterface.TAG_GPS_LATITUDE, toDmsString(abs(lat)))
        exif.setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, if (lon >= 0) "E" else "W")
        exif.setAttribute(ExifInterface.TAG_GPS_LONGITUDE, toDmsString(abs(lon)))
    }

    private fun toDmsString(coord: Double): String {
        val deg = coord.toInt()
        val minFloat = (coord - deg) * 60.0
        val min = minFloat.toInt()
        val sec = ((minFloat - min) * 60000.0).toInt()
        return "$deg/1,$min/1,$sec/1000"
    }
}
