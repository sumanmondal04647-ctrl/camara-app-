package com.example

import com.example.camera.ColorMath
import com.example.camera.FilterCatalog
import com.example.camera.LutParseResult
import com.example.camera.LutParser
import com.example.camera.PortraitBlurSafetyGate
import com.example.camera.PortraitMaskMetrics
import com.example.domain.model.PhotoColorMode
import com.example.domain.model.VideoColorProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class ExampleUnitTest {

    @Test
    fun parseValidCube3DLut_andEvaluateTrilinear() {
        val cube = """
            TITLE "Test Identity"
            LUT_3D_SIZE 2
            0.0 0.0 0.0
            1.0 0.0 0.0
            0.0 1.0 0.0
            1.0 1.0 0.0
            0.0 0.0 1.0
            1.0 0.0 1.0
            0.0 1.0 1.0
            1.0 1.0 1.0
        """.trimIndent()

        val result = LutParser.parseCubeStream(ByteArrayInputStream(cube.toByteArray()))
        assertTrue(result is LutParseResult.Success)
        val lut = (result as LutParseResult.Success).lut
        assertEquals("Test Identity", lut.title)
        assertEquals(2, lut.size)

        val out = LutParser.applyTrilinear(lut, 0.35f, 0.60f, 0.80f, 1.0f)
        assertEquals(0.35f, out[0], 0.01f)
        assertEquals(0.60f, out[1], 0.01f)
        assertEquals(0.80f, out[2], 0.01f)
    }

    @Test
    fun parseInvalid1DLut_returnsError() {
        val cube1d = """
            LUT_1D_SIZE 4
            0.0 0.0 0.0
            0.3 0.3 0.3
            0.6 0.6 0.6
            1.0 1.0 1.0
        """.trimIndent()
        val result = LutParser.parseCubeStream(ByteArrayInputStream(cube1d.toByteArray()))
        assertTrue(result is LutParseResult.Error)
    }

    @Test
    fun photoBlackAndWhiteColorMode_producesGenuineMonochrome() {
        val params = ColorMath.buildPhotoParams(
            colorMode = PhotoColorMode.BLACK_AND_WHITE,
            filter = FilterCatalog.photoFilters.first(),
            filterIntensity = 1.0f,
            lut = null,
            lutIntensity = 1.0f
        )
        val out = ColorMath.processPixel(0.8f, 0.4f, 0.2f, params)
        assertEquals(out[0], out[1], 0.001f)
        assertEquals(out[1], out[2], 0.001f)
    }

    @Test
    fun videoLogInspiredProfile_liftsShadowsAndPreservesBuiltInConversionLut() {
        val params = ColorMath.buildVideoParams(
            profile = VideoColorProfile.LOG_INSPIRED,
            filter = FilterCatalog.videoFilters.first(),
            filterIntensity = 1.0f,
            lut = null,
            lutIntensity = 1.0f
        )
        val shadowOut = ColorMath.processPixel(0.0f, 0.0f, 0.0f, params)
        assertTrue("Log Inspired should lift pure black shadows", shadowOut[0] > 0.05f)
        assertNotNull(FilterCatalog.buildBuiltInLutData("lut_video_log_inspired_to_rec709"))
    }

    @Test
    fun photoAndVideoFilterLibraries_areSeparateAndComplete() {
        assertEquals(15, FilterCatalog.photoFilters.size)
        assertEquals(15, FilterCatalog.videoFilters.size)
        val photoIds = FilterCatalog.photoFilters.map { it.id }.toSet()
        val videoIds = FilterCatalog.videoFilters.map { it.id }.toSet()
        assertTrue(photoIds.intersect(videoIds).isEmpty())
    }

    @Test
    fun photoColorModeIntensity_scalesParamsFromIdentityToFull() {
        val zeroParams = ColorMath.buildPhotoParams(
            colorMode = PhotoColorMode.VIVID,
            filter = FilterCatalog.photoFilters.first(),
            filterIntensity = 1.0f,
            lut = null,
            lutIntensity = 1.0f,
            colorIntensity = 0.0f
        )
        assertTrue(zeroParams.isIdentity)

        val halfParams = ColorMath.buildPhotoParams(
            colorMode = PhotoColorMode.VIVID,
            filter = FilterCatalog.photoFilters.first(),
            filterIntensity = 1.0f,
            lut = null,
            lutIntensity = 1.0f,
            colorIntensity = 0.5f
        )
        val fullParams = ColorMath.buildPhotoParams(
            colorMode = PhotoColorMode.VIVID,
            filter = FilterCatalog.photoFilters.first(),
            filterIntensity = 1.0f,
            lut = null,
            lutIntensity = 1.0f,
            colorIntensity = 1.0f
        )
        val expectedHalfSat = (1.0f + fullParams.saturation) * 0.5f
        assertEquals(expectedHalfSat, halfParams.saturation, 0.001f)
    }

    @Test
    fun portraitBlurSafetyGate_enforcesPortraitModeFocusLockAndStableSubject() {
        val gate = PortraitBlurSafetyGate()
        val validSubject = PortraitMaskMetrics(
            foregroundCoverage = 0.28f,
            centroidX = 0.50f,
            centroidY = 0.48f,
            meanSubjectConfidence = 0.88f
        )

        // 1. Non-Portrait mode -> blur never activates
        gate.setPortraitMode(false)
        gate.onFocusLockChanged(true)
        assertFalse(gate.onSegmentationFrame(validSubject, hasMaskData = true).isBlurActive)

        // 2. Portrait mode + AF unlocked -> blur stays disabled
        gate.setPortraitMode(true)
        gate.onFocusLockChanged(false)
        gate.onSegmentationFrame(validSubject, hasMaskData = true)
        val unlockedSecond = gate.onSegmentationFrame(validSubject, hasMaskData = true)
        assertTrue(unlockedSecond.isDetectionStable)
        assertFalse(unlockedSecond.isBlurActive)

        // 3. Normal AF lock + stable subject -> blur activates
        assertTrue(gate.onFocusLockChanged(true).isBlurActive)

        // 4. Focus loss -> blur immediately disables
        assertFalse(gate.onFocusLockChanged(false).isBlurActive)
        assertTrue(gate.onFocusLockChanged(true).isBlurActive)

        // 5. Unstable detection (sudden subject jump) -> disables until stable again
        val jumpedSubject = validSubject.copy(centroidX = 0.85f, centroidY = 0.20f)
        val unstableState = gate.onSegmentationFrame(jumpedSubject, hasMaskData = true)
        assertFalse(unstableState.isDetectionStable)
        assertFalse(unstableState.isBlurActive)
        // Stabilizes on next consistent frame
        assertTrue(gate.onSegmentationFrame(jumpedSubject, hasMaskData = true).isBlurActive)

        // 6. Subject detection failure -> disables blur
        val noSubject = PortraitMaskMetrics(0.01f, 0.5f, 0.5f, 0.2f)
        val failedState = gate.onSegmentationFrame(noSubject, hasMaskData = false)
        assertFalse(failedState.isSubjectDetected)
        assertFalse(failedState.isBlurActive)
    }

    @Test
    fun exifOrientationMapping_handlesAllRotationsAndMirror() {
        assertEquals(
            android.media.ExifInterface.ORIENTATION_NORMAL,
            com.example.camera.PhotoProcessingPipeline.computeExifOrientationTag(0, false)
        )
        assertEquals(
            android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL,
            com.example.camera.PhotoProcessingPipeline.computeExifOrientationTag(0, true)
        )
        assertEquals(
            android.media.ExifInterface.ORIENTATION_ROTATE_90,
            com.example.camera.PhotoProcessingPipeline.computeExifOrientationTag(90, false)
        )
        assertEquals(
            android.media.ExifInterface.ORIENTATION_TRANSPOSE,
            com.example.camera.PhotoProcessingPipeline.computeExifOrientationTag(90, true)
        )
        assertEquals(
            android.media.ExifInterface.ORIENTATION_ROTATE_180,
            com.example.camera.PhotoProcessingPipeline.computeExifOrientationTag(180, false)
        )
        assertEquals(
            android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL,
            com.example.camera.PhotoProcessingPipeline.computeExifOrientationTag(180, true)
        )
        assertEquals(
            android.media.ExifInterface.ORIENTATION_ROTATE_270,
            com.example.camera.PhotoProcessingPipeline.computeExifOrientationTag(270, false)
        )
        assertEquals(
            android.media.ExifInterface.ORIENTATION_TRANSVERSE,
            com.example.camera.PhotoProcessingPipeline.computeExifOrientationTag(270, true)
        )
    }

    @Test
    fun hardwareCapabilityManager_mapsSupportedExtensionsAndFallsBackSafely() {
        val fullSupport = com.example.camera.CameraExtensionSupport(
            hdr = true,
            night = true,
            bokeh = true,
            auto = true
        )
        assertEquals(
            androidx.camera.extensions.ExtensionMode.HDR,
            com.example.camera.HardwareCapabilityManager.resolveDesiredExtensionMode(
                com.example.domain.model.CameraMode.PHOTO, true, fullSupport
            )
        )
        assertEquals(
            androidx.camera.extensions.ExtensionMode.AUTO,
            com.example.camera.HardwareCapabilityManager.resolveDesiredExtensionMode(
                com.example.domain.model.CameraMode.PHOTO, false, fullSupport
            )
        )
        assertEquals(
            androidx.camera.extensions.ExtensionMode.NIGHT,
            com.example.camera.HardwareCapabilityManager.resolveDesiredExtensionMode(
                com.example.domain.model.CameraMode.NIGHT, true, fullSupport
            )
        )
        assertEquals(
            androidx.camera.extensions.ExtensionMode.BOKEH,
            com.example.camera.HardwareCapabilityManager.resolveDesiredExtensionMode(
                com.example.domain.model.CameraMode.PORTRAIT, true, fullSupport
            )
        )
        // Video, Slow-Mo, Pro, Astro, Panorama always stay off Extensions
        assertEquals(
            androidx.camera.extensions.ExtensionMode.NONE,
            com.example.camera.HardwareCapabilityManager.resolveDesiredExtensionMode(
                com.example.domain.model.CameraMode.VIDEO, true, fullSupport
            )
        )
        assertEquals(
            androidx.camera.extensions.ExtensionMode.NONE,
            com.example.camera.HardwareCapabilityManager.resolveDesiredExtensionMode(
                com.example.domain.model.CameraMode.PRO, true, fullSupport
            )
        )

        // Unsupported device seamlessly falls back to ExtensionMode.NONE
        val noSupport = com.example.camera.CameraExtensionSupport()
        assertEquals(
            androidx.camera.extensions.ExtensionMode.NONE,
            com.example.camera.HardwareCapabilityManager.resolveDesiredExtensionMode(
                com.example.domain.model.CameraMode.PHOTO, true, noSupport
            )
        )
        assertEquals(
            androidx.camera.extensions.ExtensionMode.NONE,
            com.example.camera.HardwareCapabilityManager.resolveDesiredExtensionMode(
                com.example.domain.model.CameraMode.NIGHT, true, noSupport
            )
        )
        assertEquals(
            androidx.camera.extensions.ExtensionMode.NONE,
            com.example.camera.HardwareCapabilityManager.resolveDesiredExtensionMode(
                com.example.domain.model.CameraMode.PORTRAIT, true, noSupport
            )
        )
    }

    @Test
    fun filmicToneCurve_liftsShadowsRollsOffHighlightsAndIsMonotonic() {
        // Strength 0 -> exact identity
        assertEquals(0.0f, ColorMath.applyFilmicToneCurve(0.0f, 0.0f), 0.0001f)
        assertEquals(0.5f, ColorMath.applyFilmicToneCurve(0.5f, 0.0f), 0.0001f)
        assertEquals(1.0f, ColorMath.applyFilmicToneCurve(1.0f, 0.0f), 0.0001f)

        val strength = 0.65f
        val blackOut = ColorMath.applyFilmicToneCurve(0.0f, strength)
        val deepShadowOut = ColorMath.applyFilmicToneCurve(0.10f, strength)
        val midOut = ColorMath.applyFilmicToneCurve(0.50f, strength)
        val highlightOut = ColorMath.applyFilmicToneCurve(0.90f, strength)
        val whiteOut = ColorMath.applyFilmicToneCurve(1.0f, strength)

        // Subtle lifted shadows, neutral midtone, gentle highlight roll-off
        assertTrue("Pure black should be subtly lifted", blackOut in 0.01f..0.05f)
        assertTrue("Deep shadow detail should be lifted", deepShadowOut > 0.10f)
        assertEquals("Midtone should stay near neutral", 0.50f, midOut, 0.015f)
        assertTrue("Bright highlights should roll off gently", highlightOut < 0.90f)
        assertTrue("White should roll off softly without clipping", whiteOut in 0.96f..0.995f)

        // Strictly monotonic across [0, 1] with zero out-of-bounds values
        var prev = -1f
        for (i in 0..100) {
            val x = i / 100f
            val y = ColorMath.applyFilmicToneCurve(x, strength)
            assertTrue("Output must stay in [0,1]", y in 0f..1f)
            assertTrue("Curve must be strictly monotonic at x=$x", y > prev)
            prev = y
        }
    }

    @Test
    fun rawCaptureCapabilityCheck_requiresCapabilityFormatAndOutputSize() {
        val rawCap = intArrayOf(android.hardware.camera2.CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW)
        val noRawCap = intArrayOf(android.hardware.camera2.CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_BACKWARD_COMPATIBLE)
        val rawFormat = intArrayOf(android.graphics.ImageFormat.JPEG, android.graphics.ImageFormat.RAW_SENSOR)
        val jpegOnlyFormat = intArrayOf(android.graphics.ImageFormat.JPEG)

        assertTrue(com.example.camera.DeviceCapabilityDetector.isRawCaptureSupported(rawCap, rawFormat, 2))
        assertFalse(com.example.camera.DeviceCapabilityDetector.isRawCaptureSupported(noRawCap, rawFormat, 2))
        assertFalse(com.example.camera.DeviceCapabilityDetector.isRawCaptureSupported(rawCap, jpegOnlyFormat, 2))
        assertFalse(com.example.camera.DeviceCapabilityDetector.isRawCaptureSupported(rawCap, rawFormat, 0))
        assertFalse(com.example.camera.DeviceCapabilityDetector.isRawCaptureSupported(null, rawFormat, 2))
        assertFalse(com.example.camera.DeviceCapabilityDetector.isRawCaptureSupported(rawCap, null, 2))
    }

    @Test
    fun sensorAndDisplayRotationMapping_handlesBackAndFrontLenses() {
        assertEquals(0, com.example.camera.PhotoProcessingPipeline.surfaceRotationToDegrees(android.view.Surface.ROTATION_0))
        assertEquals(90, com.example.camera.PhotoProcessingPipeline.surfaceRotationToDegrees(android.view.Surface.ROTATION_90))
        assertEquals(180, com.example.camera.PhotoProcessingPipeline.surfaceRotationToDegrees(android.view.Surface.ROTATION_180))
        assertEquals(270, com.example.camera.PhotoProcessingPipeline.surfaceRotationToDegrees(android.view.Surface.ROTATION_270))

        // Back camera (sensorOrientation = 90)
        assertEquals(90, com.example.camera.PhotoProcessingPipeline.computeSensorOrientationDegrees(90, 0, false))
        assertEquals(0, com.example.camera.PhotoProcessingPipeline.computeSensorOrientationDegrees(90, 90, false))
        assertEquals(270, com.example.camera.PhotoProcessingPipeline.computeSensorOrientationDegrees(90, 180, false))
        assertEquals(180, com.example.camera.PhotoProcessingPipeline.computeSensorOrientationDegrees(90, 270, false))

        // Front camera (sensorOrientation = 270)
        assertEquals(270, com.example.camera.PhotoProcessingPipeline.computeSensorOrientationDegrees(270, 0, true))
        assertEquals(0, com.example.camera.PhotoProcessingPipeline.computeSensorOrientationDegrees(270, 90, true))
        assertEquals(90, com.example.camera.PhotoProcessingPipeline.computeSensorOrientationDegrees(270, 180, true))
        assertEquals(180, com.example.camera.PhotoProcessingPipeline.computeSensorOrientationDegrees(270, 270, true))
    }

    @Test
    fun videoEncodingOptimizer_scalesAdaptiveBitrateAndSavesWithHevc() {
        val avc1080p30 = com.example.camera.VideoEncodingOptimizer.computeOptimalBitrate(1920, 1080, 30, isHevc = false)
        val hevc1080p30 = com.example.camera.VideoEncodingOptimizer.computeOptimalBitrate(1920, 1080, 30, isHevc = true)
        val avc1080p60 = com.example.camera.VideoEncodingOptimizer.computeOptimalBitrate(1920, 1080, 60, isHevc = false)
        val avc4k30 = com.example.camera.VideoEncodingOptimizer.computeOptimalBitrate(3840, 2160, 30, isHevc = false)
        val hevc4k60 = com.example.camera.VideoEncodingOptimizer.computeOptimalBitrate(3840, 2160, 60, isHevc = true)

        assertEquals(10_000_000, avc1080p30)
        assertEquals(5_500_000, hevc1080p30)
        assertEquals(15_000_000, avc1080p60)
        assertEquals(28_000_000, avc4k30)
        assertTrue("HEVC should cut bitrate ~45% vs H.264", hevc1080p30 < avc1080p30 * 0.6)
        assertTrue("4K 60fps HEVC should exceed 1080p 30fps HEVC", hevc4k60 > hevc1080p30)

        // Hardware vs software codec classification (pre-API 29 fallback)
        assertTrue(com.example.camera.VideoEncodingOptimizer.isHardwareCodecNameLegacy("OMX.qcom.video.encoder.hevc"))
        assertTrue(com.example.camera.VideoEncodingOptimizer.isHardwareCodecNameLegacy("c2.exynos.hevc.encoder"))
        assertFalse(com.example.camera.VideoEncodingOptimizer.isHardwareCodecNameLegacy("OMX.google.hevc.encoder"))
        assertFalse(com.example.camera.VideoEncodingOptimizer.isHardwareCodecNameLegacy("c2.android.hevc.encoder"))
        assertFalse(com.example.camera.VideoEncodingOptimizer.isHardwareCodecNameLegacy("OMX.vendor.hevc.sw.encoder"))

        // JPEG quality sweet spot (90..92)
        assertTrue(com.example.camera.PhotoProcessingPipeline.OPTIMAL_JPEG_QUALITY in 90..92)
    }

    @Test
    fun staleTempCleanup_deletesOnlyOldLucumTempFiles() {
        val tempDir = java.nio.file.Files.createTempDirectory("lucum_cache_test").toFile()
        try {
            val staleSrc = java.io.File(tempDir, "lucum_src_12345.jpg").apply { writeText("old") }
            val stalePano = java.io.File(tempDir, "pano_tmp.jpg").apply { writeText("old") }
            val freshImg = java.io.File(tempDir, "LUCUM_IMG_fresh.jpg").apply { writeText("new") }
            val unrelated = java.io.File(tempDir, "lut_preset.cube").apply { writeText("keep") }

            val oldTime = System.currentTimeMillis() - (10L * 60L * 1000L)
            staleSrc.setLastModified(oldTime)
            stalePano.setLastModified(oldTime)
            unrelated.setLastModified(oldTime)

            com.example.camera.PhotoProcessingPipeline.cleanupStaleTempFiles(tempDir)

            assertFalse("Stale source temp file should be deleted", staleSrc.exists())
            assertFalse("Stale panorama temp file should be deleted", stalePano.exists())
            assertTrue("Fresh active temp file must be preserved", freshImg.exists())
            assertTrue("Unrelated cache file must be preserved", unrelated.exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun liquidGlassDefaults_matchUltraClearLightweightRecipe() {
        val d = com.example.ui.components.LiquidGlassDefaults
        assertTrue(d.DARK_TINT_ALPHA in 0.22f..0.28f)
        assertTrue(d.SHEEN_TOP_ALPHA in 0.08f..0.12f)
        assertTrue(d.SHEEN_BOTTOM_ALPHA in 0.01f..0.03f)
        assertTrue(d.RIM_TOP_LEFT_ALPHA in 0.45f..0.58f)
        assertTrue(d.RIM_BOTTOM_RIGHT_ALPHA in 0.45f..0.55f)
        assertTrue(d.RIM_MID_HIGH_ALPHA in 0.10f..0.16f)
        assertTrue(d.RIM_MID_LOW_ALPHA in 0.10f..0.15f)
        assertEquals(1f, d.BorderWidth.value, 0.001f)
    }

    @Test
    fun luminanceHistogram_binsYPlaneAndRgbaAndHandlesRowPadding() {
        val bins = IntArray(64)
        val width = 16
        val height = 8
        val rowStride = 20 // padded row stride > width
        val yData = ByteArray(rowStride * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                // Left half dark (0), right half bright (255)
                yData[y * rowStride + x] = if (x < width / 2) 0.toByte() else 255.toByte()
            }
        }
        com.example.camera.LuminanceHistogramEngine.computeHistogramFromYPlane(
            yBuffer = java.nio.ByteBuffer.wrap(yData),
            width = width,
            height = height,
            rowStride = rowStride,
            pixelStride = 1,
            outBins = bins
        )
        assertTrue("Shadows bin 0 should have samples", bins[0] > 0)
        assertTrue("Highlights bin 63 should have samples", bins[63] > 0)
        assertEquals("Dark and bright halves should sample evenly", bins[0], bins[63])
        assertEquals("Midtone bin should remain empty", 0, bins[32])

        // RGBA BT.709 luminance sampling
        val rgba = java.nio.ByteBuffer.allocate(4 * 2)
        // Pure white pixel
        rgba.put(byteArrayOf(255.toByte(), 255.toByte(), 255.toByte(), 255.toByte()))
        // Pure black pixel
        rgba.put(byteArrayOf(0, 0, 0, 255.toByte()))
        rgba.position(0)
        com.example.camera.LuminanceHistogramEngine.computeHistogramFromRgba(
            rgbaBuffer = rgba,
            width = 2,
            height = 1,
            outBins = bins,
            sampleStep = 1
        )
        assertEquals(1, bins[0])
        assertEquals(1, bins[63])
    }

    @Test
    fun luminanceHistogram_smooths3TapAndInterpolatesAndThrottles() {
        val raw = IntArray(8)
        raw[4] = 100 // sharp single spike
        val norm = FloatArray(8)
        val smooth = FloatArray(8)
        com.example.camera.LuminanceHistogramEngine.normalizeAndSmooth3Tap(raw, norm, smooth)

        assertEquals("Peak stays normalized to 1.0", 1.0f, smooth[4], 0.001f)
        assertTrue("3-tap smoothing should spread energy to neighbor bins", smooth[3] > 0.4f)
        assertEquals("Smoothing should be symmetric around spike", smooth[3], smooth[5], 0.001f)
        assertEquals("Distant bin should stay zero", 0.0f, smooth[0], 0.001f)

        // Frame-to-frame interpolation
        val prev = FloatArray(8) { 0f }
        val out = FloatArray(8)
        com.example.camera.LuminanceHistogramEngine.interpolateFrame(prev, smooth, alpha = 0.5f, out = out)
        assertEquals(0.5f, out[4], 0.001f)

        // Engine gating & throttling
        val engine = com.example.camera.LuminanceHistogramEngine(binCount = 64, minIntervalMs = 85L)
        val buf = java.nio.ByteBuffer.wrap(ByteArray(4 * 4) { 128.toByte() })

        // Disabled -> never emits
        assertEquals(null, engine.processYPlane(buf, 4, 4, 4, 1, nowMs = 1000L))

        // Enabled -> first frame emits, frame inside throttle window is skipped, frame after emits
        engine.setEnabled(true)
        assertNotNull(engine.processYPlane(buf, 4, 4, 4, 1, nowMs = 1000L))
        assertEquals(null, engine.processYPlane(buf, 4, 4, 4, 1, nowMs = 1040L))
        assertNotNull(engine.processYPlane(buf, 4, 4, 4, 1, nowMs = 1100L))

        // Disabling resets cleanly
        engine.setEnabled(false)
        assertEquals(null, engine.processYPlane(buf, 4, 4, 4, 1, nowMs = 2000L))
    }

    @Test
    fun lensControlDefaults_enforceCompactToggleAndUniformChipTypography() {
        val d = com.example.ui.components.LensControlDefaults
        assertEquals(42f, d.ToggleVisualSize.value, 0.001f)
        assertEquals(48f, d.ToggleTouchSize.value, 0.001f)
        assertEquals(d.ToggleVisualSize, d.ExpandedPillHeight)
        assertTrue(d.ChipTextSize.value in 11f..12f)
        assertEquals(androidx.compose.ui.text.font.FontWeight.Medium, d.ChipFontWeight)
        assertTrue(d.ChipHorizontalPadding.value >= 10f)
        assertTrue(d.ChipMinWidth.value >= 38f)
    }

    private fun testLens(
        idKey: String,
        cameraId: String,
        lensType: com.example.domain.model.LensType,
        eq35mm: Float,
        minZoom: Float = 1.0f,
        maxZoom: Float = 8.0f,
        isFront: Boolean = false
    ) = com.example.domain.model.CameraLensInfo(
        idKey = idKey,
        cameraId = cameraId,
        physicalCameraId = null,
        isFrontFacing = isFront,
        lensType = lensType,
        displayLabel = lensType.shortLabel,
        zoomLabel = lensType.shortLabel,
        relativeZoomToMain = 1.0f,
        focalLengthMm = 4.5f,
        equivalent35mmMm = eq35mm,
        availableApertures = listOf(1.8f),
        hardwareLevel = 1,
        hardwareLevelName = "FULL",
        sensorOrientation = 90,
        activeArrayWidth = 4000,
        activeArrayHeight = 3000,
        minZoom = minZoom,
        maxZoom = maxZoom,
        usesZoomRatioApi = true,
        hasFlash = !isFront,
        supportsManualSensor = true,
        isoRange = null,
        exposureTimeRangeNs = null,
        exposureCompRange = null,
        exposureCompStep = null,
        supportsAeLock = true,
        supportsManualFocus = true,
        minFocusDistanceDiopters = 10f,
        supportedAwbModes = emptyList(),
        supportsManualKelvin = false,
        supportsRawDng = false,
        supportedJpegSizes = emptyList(),
        supportedVideoQualities = emptyList(),
        supportedHighSpeedQualities = emptyList(),
        supportsOis = true,
        supportsEis = true,
        supportsHdrScene = true,
        maxExposureTimeMs = 1000L
    )

    @Test
    fun photoFocalPresets_map24To85mmWithoutCropAndClampSafely() {
        val wide = testLens("0", "0", com.example.domain.model.LensType.WIDE, eq35mm = 24f, minZoom = 1.0f, maxZoom = 8.0f)
        val presets = com.example.camera.ZoomPresetHelper.buildPhotoFocalPresets(listOf(wide), wide)

        assertEquals(listOf("24mm", "35mm", "50mm", "75mm", "85mm"), presets.map { it.label })
        assertTrue(presets.none { it.label.contains("Crop", ignoreCase = true) })
        assertEquals(1.0f, presets[0].requiredZoomRatio, 0.01f)
        assertEquals(35f / 24f, presets[1].requiredZoomRatio, 0.01f)
        assertEquals(50f / 24f, presets[2].requiredZoomRatio, 0.01f)
        assertEquals(75f / 24f, presets[3].requiredZoomRatio, 0.01f)
        assertEquals(85f / 24f, presets[4].requiredZoomRatio, 0.01f)

        // Low hardware maxZoom clamps safely
        val limitedWide = testLens("0", "0", com.example.domain.model.LensType.WIDE, eq35mm = 24f, minZoom = 1.0f, maxZoom = 2.0f)
        val clamped = com.example.camera.ZoomPresetHelper.buildPhotoFocalPresets(listOf(limitedWide), limitedWide)
        assertEquals(2.0f, clamped[2].requiredZoomRatio, 0.001f)
        assertEquals(2.0f, clamped[3].requiredZoomRatio, 0.001f)
        assertEquals(2.0f, clamped[4].requiredZoomRatio, 0.001f)

        // Direct ratio helper clamps bounds
        assertEquals(
            1.5f,
            com.example.camera.ZoomPresetHelper.computePhotoFocalZoomRatio(85, 24f, minZoom = 1.0f, maxZoom = 1.5f),
            0.001f
        )

        // Optical telephoto lens is preferred for 75mm/85mm when available
        val tele = testLens("2", "2", com.example.domain.model.LensType.TELEPHOTO, eq35mm = 72f, minZoom = 1.0f, maxZoom = 5.0f)
        val withTele = com.example.camera.ZoomPresetHelper.buildPhotoFocalPresets(listOf(wide, tele), wide)
        assertEquals("2", withTele[3].preferredCameraId)
        assertEquals(75f / 72f, withTele[3].requiredZoomRatio, 0.01f)
        assertEquals("2", withTele[4].preferredCameraId)
    }

    @Test
    fun videoZoomPresets_cover1xTo10xAndClampAgainstHardwareMax() {
        val steps = com.example.camera.ZoomPresetHelper.buildVideoZoomPresets(minZoom = 1.0f, maxZoom = 4.0f)
        assertEquals((1..10).map { "${it}x" }, steps.map { it.label })

        // Steps 1x..4x are within hardware max; 5x..10x clamp to 4.0f and flag unsupported
        assertTrue(steps.take(4).all { it.isWithinHardwareMax })
        assertTrue(steps.drop(4).all { !it.isWithinHardwareMax })
        assertEquals(4.0f, steps[3].clampedZoomRatio, 0.001f)
        assertEquals(4.0f, steps[4].clampedZoomRatio, 0.001f)
        assertEquals(4.0f, steps[9].clampedZoomRatio, 0.001f)

        // Active chip matching selects at most one supported step and stays null when Macro is active
        assertEquals(
            2,
            com.example.camera.ZoomPresetHelper.findActiveVideoZoomMultiplier(steps, activeZoomRatio = 2.2f, isMacroActive = false)
        )
        assertEquals(
            3,
            com.example.camera.ZoomPresetHelper.findActiveVideoZoomMultiplier(steps, activeZoomRatio = 2.8f, isMacroActive = false)
        )
        assertEquals(
            null,
            com.example.camera.ZoomPresetHelper.findActiveVideoZoomMultiplier(steps, activeZoomRatio = 2.0f, isMacroActive = true)
        )
    }

    @Test
    fun modeSwitch_selectsMatchingPresetSetAndSyncsZoomCleanly() {
        val wide = testLens("0", "0", com.example.domain.model.LensType.WIDE, eq35mm = 24f, minZoom = 1.0f, maxZoom = 8.0f)

        val photoModes = listOf(
            com.example.domain.model.CameraMode.PHOTO,
            com.example.domain.model.CameraMode.PRO,
            com.example.domain.model.CameraMode.PORTRAIT,
            com.example.domain.model.CameraMode.NIGHT
        )
        photoModes.forEach { mode ->
            val set = com.example.camera.ZoomPresetHelper.resolvePresetsForMode(mode, listOf(wide), wide)
            assertTrue(set is com.example.camera.ZoomPresetHelper.ModeZoomPresetSet.Photo)
            assertEquals(5, (set as com.example.camera.ZoomPresetHelper.ModeZoomPresetSet.Photo).presets.size)
        }

        val videoModes = listOf(
            com.example.domain.model.CameraMode.VIDEO,
            com.example.domain.model.CameraMode.SLOW_MOTION
        )
        videoModes.forEach { mode ->
            val set = com.example.camera.ZoomPresetHelper.resolvePresetsForMode(mode, listOf(wide), wide)
            assertTrue(set is com.example.camera.ZoomPresetHelper.ModeZoomPresetSet.Video)
            assertEquals(10, (set as com.example.camera.ZoomPresetHelper.ModeZoomPresetSet.Video).steps.size)
        }

        // Photo <-> Video boundary resets zoom to 1.0x
        assertEquals(
            1.0f,
            com.example.camera.ZoomPresetHelper.resolveModeSwitchZoomRatio(
                prevMode = com.example.domain.model.CameraMode.PHOTO,
                nextMode = com.example.domain.model.CameraMode.VIDEO,
                currentZoomRatio = 3.54f,
                minZoom = 1.0f,
                maxZoom = 8.0f
            ),
            0.001f
        )
        // Staying within Photo modes preserves active zoom ratio
        assertEquals(
            2.08f,
            com.example.camera.ZoomPresetHelper.resolveModeSwitchZoomRatio(
                prevMode = com.example.domain.model.CameraMode.PHOTO,
                nextMode = com.example.domain.model.CameraMode.PRO,
                currentZoomRatio = 2.08f,
                minZoom = 1.0f,
                maxZoom = 8.0f
            ),
            0.001f
        )
        // Staying within Video modes preserves zoom ratio
        assertEquals(
            5.0f,
            com.example.camera.ZoomPresetHelper.resolveModeSwitchZoomRatio(
                prevMode = com.example.domain.model.CameraMode.VIDEO,
                nextMode = com.example.domain.model.CameraMode.SLOW_MOTION,
                currentZoomRatio = 5.0f,
                minZoom = 1.0f,
                maxZoom = 8.0f
            ),
            0.001f
        )
    }

    @Test
    fun focusOverlayPlacement_flipsLeftNearRightEdgeAndMapsEvAccurately() {
        // Center tap keeps EV slider on the right
        assertFalse(
            com.example.ui.components.FocusOverlayPlacement.shouldPlaceEvOnLeft(
                tapXPx = 540f,
                viewWidthPx = 1080f,
                ringDiameterPx = 192f,
                spacingPx = 36f,
                sliderTouchWidthPx = 132f,
                edgeMarginPx = 48f
            )
        )
        // Right-edge tap flips EV slider to the left so it never clips
        assertTrue(
            com.example.ui.components.FocusOverlayPlacement.shouldPlaceEvOnLeft(
                tapXPx = 940f,
                viewWidthPx = 1080f,
                ringDiameterPx = 192f,
                spacingPx = 36f,
                sliderTouchWidthPx = 132f,
                edgeMarginPx = 48f
            )
        )

        // Progress <-> EV index mapping round-trip
        assertEquals(
            0.5f,
            com.example.ui.components.FocusOverlayPlacement.computeNormalizedProgress(0, -6, 6),
            0.001f
        )
        assertEquals(
            1.0f,
            com.example.ui.components.FocusOverlayPlacement.computeNormalizedProgress(6, -6, 6),
            0.001f
        )
        assertEquals(
            0.0f,
            com.example.ui.components.FocusOverlayPlacement.computeNormalizedProgress(-6, -6, 6),
            0.001f
        )
        assertEquals(
            2,
            com.example.ui.components.FocusOverlayPlacement.computeEvIndexFromProgress(2f / 3f, -6, 6)
        )
        assertEquals(
            -6,
            com.example.ui.components.FocusOverlayPlacement.computeEvIndexFromProgress(-0.5f, -6, 6)
        )
        assertEquals(
            6,
            com.example.ui.components.FocusOverlayPlacement.computeEvIndexFromProgress(1.5f, -6, 6)
        )

        // EV readout formatting
        assertEquals("+0.7", com.example.ui.components.FocusOverlayPlacement.formatEvReadout(2, 1f / 3f))
        assertEquals("-1.0", com.example.ui.components.FocusOverlayPlacement.formatEvReadout(-3, 1f / 3f))
        assertEquals("0.0", com.example.ui.components.FocusOverlayPlacement.formatEvReadout(0, 1f / 3f))

        // Viewport clamping keeps ring + slider safely inside bounds
        assertEquals(
            300f,
            com.example.ui.components.FocusOverlayPlacement.clampCenterPosition(
                rawCenterPx = 40f,
                halfExtentPx = 100f,
                containerExtentPx = 2000f,
                minInsetPx = 200f,
                maxInsetPx = 300f
            ),
            0.001f
        )
        assertEquals(
            1600f,
            com.example.ui.components.FocusOverlayPlacement.clampCenterPosition(
                rawCenterPx = 1980f,
                halfExtentPx = 100f,
                containerExtentPx = 2000f,
                minInsetPx = 200f,
                maxInsetPx = 300f
            ),
            0.001f
        )
    }

    @Test
    fun aeAfLockController_managesLockAndAllUnlockTransitions() {
        val controller = com.example.ui.components.AeAfLockController

        // Long-press engages indefinite AE/AF lock at target coordinates
        val locked = controller.lock(0.42f, 0.58f, timestampMs = 1000L)
        assertTrue(locked.visible)
        assertTrue(locked.isAeAfLocked)
        assertEquals(com.example.domain.model.FocusFeedbackState.LOCKED, locked.state)
        assertEquals(0.42f, locked.normalizedX, 0.001f)
        assertEquals(0.58f, locked.normalizedY, 0.001f)
        assertEquals(1000L, locked.timestampMs)

        // Tapping viewfinder elsewhere unlocks and focuses on new point
        val afterTap = controller.unlockOnTap(0.70f, 0.30f, timestampMs = 2000L)
        assertTrue(afterTap.visible)
        assertFalse(afterTap.isAeAfLocked)
        assertEquals(com.example.domain.model.FocusFeedbackState.FOCUSING, afterTap.state)
        assertEquals(0.70f, afterTap.normalizedX, 0.001f)
        assertEquals(0.30f, afterTap.normalizedY, 0.001f)
        assertEquals(2000L, afterTap.timestampMs)

        // Tapping AE/AF LOCK pill unlocks and hides reticle
        val afterPill = controller.unlockOnPillClick(locked)
        assertFalse(afterPill.isAeAfLocked)
        assertFalse(afterPill.visible)
        assertEquals(com.example.domain.model.FocusFeedbackState.IDLE, afterPill.state)

        // Switching mode unlocks and hides reticle
        val afterMode = controller.unlockOnModeSwitch(locked)
        assertFalse(afterMode.isAeAfLocked)
        assertFalse(afterMode.visible)
        assertEquals(com.example.domain.model.FocusFeedbackState.IDLE, afterMode.state)

        // Flipping camera lens unlocks and hides reticle
        val afterLens = controller.unlockOnLensFlip(locked)
        assertFalse(afterLens.isAeAfLocked)
        assertFalse(afterLens.visible)
        assertEquals(com.example.domain.model.FocusFeedbackState.IDLE, afterLens.state)
    }

    @Test
    fun videoQualityHelper_clampsUnsupportedResolutionsAndFpsSafely() {
        val helper = com.example.domain.model.VideoQualityHelper
        val fhdOnly30 = listOf(
            com.example.domain.model.VideoQualityProfile(1920, 1080, listOf(24, 30))
        )
        val uhd30AndFhd60 = listOf(
            com.example.domain.model.VideoQualityProfile(3840, 2160, listOf(24, 30)),
            com.example.domain.model.VideoQualityProfile(1920, 1080, listOf(24, 30, 60))
        )

        // Older device without 4K or 60fps clamps safely to 1080p 30fps
        assertTrue(helper.isResolutionSupported(fhdOnly30, com.example.domain.model.VideoResolutionOption.FHD_1080P))
        assertFalse(helper.isResolutionSupported(fhdOnly30, com.example.domain.model.VideoResolutionOption.UHD_4K))
        assertFalse(helper.isFpsSupported(fhdOnly30, com.example.domain.model.VideoResolutionOption.FHD_1080P, 60))
        val clampedOld = helper.resolveSafeVideoSelection(fhdOnly30, 3840, 2160, 60)
        assertEquals(com.example.domain.model.VideoResolutionOption.FHD_1080P, clampedOld.resolution)
        assertEquals(30, clampedOld.fps)
        assertFalse(clampedOld.isExactMatch)

        // Device supporting 4K@30 and 1080p@60 disables 4K@60 and clamps cleanly to 4K@30
        assertTrue(helper.isResolutionSupported(uhd30AndFhd60, com.example.domain.model.VideoResolutionOption.UHD_4K))
        assertFalse(helper.isFpsSupported(uhd30AndFhd60, com.example.domain.model.VideoResolutionOption.UHD_4K, 60))
        assertTrue(helper.isFpsSupported(uhd30AndFhd60, com.example.domain.model.VideoResolutionOption.FHD_1080P, 60))
        val clamped4k = helper.resolveSafeVideoSelection(uhd30AndFhd60, 3840, 2160, 60)
        assertEquals(com.example.domain.model.VideoResolutionOption.UHD_4K, clamped4k.resolution)
        assertEquals(30, clamped4k.fps)
        assertFalse(clamped4k.isExactMatch)

        // Exact match preserved when supported
        val exact = helper.resolveSafeVideoSelection(uhd30AndFhd60, 1920, 1080, 60)
        assertEquals(com.example.domain.model.VideoResolutionOption.FHD_1080P, exact.resolution)
        assertEquals(60, exact.fps)
        assertTrue(exact.isExactMatch)

        // Empty capability list never crashes and falls back to 1080p@30
        val emptyFallback = helper.resolveSafeVideoSelection(emptyList(), 3840, 2160, 60)
        assertEquals(com.example.domain.model.VideoResolutionOption.FHD_1080P, emptyFallback.resolution)
        assertEquals(30, emptyFallback.fps)
        assertEquals(null, emptyFallback.profile)

        // Clear user-facing hint when higher tiers are unavailable
        assertEquals(
            "60 fps unavailable at 4K on this camera",
            helper.buildUnavailableHint(uhd30AndFhd60, com.example.domain.model.VideoResolutionOption.UHD_4K)
        )
        assertEquals(
            "4K and 60 fps unavailable on this camera",
            helper.buildUnavailableHint(fhdOnly30, com.example.domain.model.VideoResolutionOption.FHD_1080P)
        )
    }

    @Test
    fun settingsPersistence_mapsDefaultsAndPersistedValuesCleanly() {
        val defaults = com.example.data.SettingsRepository.mapPreferences(
            androidx.datastore.preferences.core.emptyPreferences()
        )
        assertEquals(com.example.domain.model.CaptureAspectRatio.FULL, defaults.captureAspectRatio)
        assertEquals(1920, defaults.selectedVideoWidth)
        assertEquals(1080, defaults.selectedVideoHeight)
        assertEquals(30, defaults.selectedVideoFps)
        assertTrue(defaults.hapticFeedbackEnabled)
        assertFalse(defaults.rawDngEnabled)
        assertTrue(defaults.mirrorFrontSelfie)

        val stored = androidx.datastore.preferences.core.mutablePreferencesOf(
            com.example.data.SettingsRepository.KEY_CAPTURE_ASPECT to com.example.domain.model.CaptureAspectRatio.RATIO_16_9.name,
            com.example.data.SettingsRepository.KEY_VIDEO_W to 3840,
            com.example.data.SettingsRepository.KEY_VIDEO_H to 2160,
            com.example.data.SettingsRepository.KEY_VIDEO_FPS to 24,
            com.example.data.SettingsRepository.KEY_HAPTIC_FEEDBACK to false,
            com.example.data.SettingsRepository.KEY_RAW_DNG to true,
            com.example.data.SettingsRepository.KEY_MIRROR_FRONT to false
        )
        val restored = com.example.data.SettingsRepository.mapPreferences(stored)
        assertEquals(com.example.domain.model.CaptureAspectRatio.RATIO_16_9, restored.captureAspectRatio)
        assertEquals(3840, restored.selectedVideoWidth)
        assertEquals(2160, restored.selectedVideoHeight)
        assertEquals(24, restored.selectedVideoFps)
        assertFalse(restored.hapticFeedbackEnabled)
        assertTrue(restored.rawDngEnabled)
        assertFalse(restored.mirrorFrontSelfie)
    }

    @Test
    fun gridGeometryHelper_computesCoordinatesCrosshairAndFrames() {
        val helper = com.example.domain.model.GridGeometryHelper

        // Rule of Thirds: exact 1/3 and 2/3
        val thirds = helper.verticalFractions(com.example.domain.model.GridStyle.RULE_OF_THIRDS)
        assertEquals(2, thirds.size)
        assertEquals(1f / 3f, thirds[0], 0.001f)
        assertEquals(2f / 3f, thirds[1], 0.001f)
        assertEquals(thirds, helper.horizontalFractions(com.example.domain.model.GridStyle.RULE_OF_THIRDS))

        // Golden Ratio (Phi Grid): 0.382 / 0.618
        val golden = helper.verticalFractions(com.example.domain.model.GridStyle.GOLDEN_RATIO)
        assertEquals(2, golden.size)
        assertEquals(0.382f, golden[0], 0.001f)
        assertEquals(0.618f, golden[1], 0.001f)

        // 4x4 symmetrical grid: 0.25, 0.50, 0.75
        val fourByFour = helper.verticalFractions(com.example.domain.model.GridStyle.FOUR_BY_FOUR)
        assertEquals(listOf(0.25f, 0.50f, 0.75f), fourByFour)

        // OFF and CENTER_CROSS produce no full-frame grid fractions
        assertTrue(helper.verticalFractions(com.example.domain.model.GridStyle.OFF).isEmpty())
        assertTrue(helper.verticalFractions(com.example.domain.model.GridStyle.CENTER_CROSS).isEmpty())

        // Center crosshair: 4 symmetric arms with exact gap and arm length
        val arms = helper.computeCenterCrossArms(
            centerX = 500f,
            centerY = 1000f,
            armLengthPx = 60f,
            centerGapPx = 8f
        )
        assertEquals(4, arms.size)
        assertEquals(436f, arms[0].startX, 0.001f) // left start
        assertEquals(496f, arms[0].endX, 0.001f)   // left end (4px half gap)
        assertEquals(504f, arms[1].startX, 0.001f) // right start
        assertEquals(564f, arms[1].endX, 0.001f)   // right end
        assertEquals(936f, arms[2].startY, 0.001f) // top start
        assertEquals(996f, arms[2].endY, 0.001f)   // top end
        assertEquals(1004f, arms[3].startY, 0.001f) // bottom start
        assertEquals(1064f, arms[3].endY, 0.001f)   // bottom end

        // Aspect-ratio aware frame bounds inside a portrait 1080x2400 viewfinder
        val full = helper.computeActiveFrameRect(1080f, 2400f, com.example.domain.model.CaptureAspectRatio.FULL, isVideoMode = false)
        assertEquals(0f, full.left, 0.001f)
        assertEquals(0f, full.top, 0.001f)
        assertEquals(1080f, full.width, 0.001f)
        assertEquals(2400f, full.height, 0.001f)

        val r34 = helper.computeActiveFrameRect(1080f, 2400f, com.example.domain.model.CaptureAspectRatio.RATIO_3_4, isVideoMode = false)
        assertEquals(1080f, r34.width, 0.01f)
        assertEquals(1440f, r34.height, 0.01f)
        assertEquals(480f, r34.top, 0.01f)

        val r43 = helper.computeActiveFrameRect(1080f, 2400f, com.example.domain.model.CaptureAspectRatio.RATIO_4_3, isVideoMode = false)
        assertEquals(1080f, r43.width, 0.01f)
        assertEquals(810f, r43.height, 0.01f)
        assertEquals(795f, r43.top, 0.01f)

        val r23 = helper.computeActiveFrameRect(1080f, 2400f, com.example.domain.model.CaptureAspectRatio.RATIO_2_3, isVideoMode = false)
        assertEquals(1080f, r23.width, 0.01f)
        assertEquals(1620f, r23.height, 0.01f)
        assertEquals(390f, r23.top, 0.01f)

        val square = helper.computeActiveFrameRect(1080f, 2400f, com.example.domain.model.CaptureAspectRatio.RATIO_1_1, isVideoMode = false)
        assertEquals(1080f, square.width, 0.01f)
        assertEquals(1080f, square.height, 0.01f)
        assertEquals(660f, square.top, 0.01f)

        val r916 = helper.computeActiveFrameRect(1080f, 2400f, com.example.domain.model.CaptureAspectRatio.RATIO_9_16, isVideoMode = false)
        assertEquals(1080f, r916.width, 0.01f)
        assertEquals(1920f, r916.height, 0.01f)
        assertEquals(240f, r916.top, 0.01f)

        val r169 = helper.computeActiveFrameRect(1080f, 2400f, com.example.domain.model.CaptureAspectRatio.RATIO_16_9, isVideoMode = false)
        assertEquals(1080f, r169.width, 0.01f)
        assertEquals(607.5f, r169.height, 0.05f)
        assertEquals(896.25f, r169.top, 0.05f)

        val videoPortrait = helper.computeActiveFrameRect(1080f, 2400f, com.example.domain.model.CaptureAspectRatio.RATIO_1_1, isVideoMode = true)
        assertEquals(1080f, videoPortrait.width, 0.01f)
        assertEquals(1920f, videoPortrait.height, 0.01f)
        assertEquals(240f, videoPortrait.top, 0.01f)
    }

    @Test
    fun gridStyle_quickToggleSyncAndPersistence() {
        val helper = com.example.domain.model.GridGeometryHelper

        // Toggle OFF remembers active GOLDEN_RATIO
        val (afterOff, rememberedAfterOff) = helper.toggleQuickGrid(
            current = com.example.domain.model.GridStyle.GOLDEN_RATIO,
            lastActive = com.example.domain.model.GridStyle.RULE_OF_THIRDS
        )
        assertEquals(com.example.domain.model.GridStyle.OFF, afterOff)
        assertEquals(com.example.domain.model.GridStyle.GOLDEN_RATIO, rememberedAfterOff)

        // Toggle back ON restores remembered GOLDEN_RATIO
        val (restoredStyle, restoredLast) = helper.toggleQuickGrid(
            current = afterOff,
            lastActive = rememberedAfterOff
        )
        assertEquals(com.example.domain.model.GridStyle.GOLDEN_RATIO, restoredStyle)
        assertEquals(com.example.domain.model.GridStyle.GOLDEN_RATIO, restoredLast)

        // If lastActive was OFF, toggling ON safely defaults to RULE_OF_THIRDS
        val (fallbackOn, _) = helper.toggleQuickGrid(
            current = com.example.domain.model.GridStyle.OFF,
            lastActive = com.example.domain.model.GridStyle.OFF
        )
        assertEquals(com.example.domain.model.GridStyle.RULE_OF_THIRDS, fallbackOn)

        // Persistence round-trip + horizonEnabled + legacy OFF migration
        val stored = androidx.datastore.preferences.core.mutablePreferencesOf(
            com.example.data.SettingsRepository.KEY_GRID_STYLE to com.example.domain.model.GridStyle.CENTER_CROSS.name,
            com.example.data.SettingsRepository.KEY_LAST_ACTIVE_GRID_STYLE to com.example.domain.model.GridStyle.CENTER_CROSS.name,
            com.example.data.SettingsRepository.KEY_HORIZON_ENABLED to true,
            com.example.data.SettingsRepository.KEY_CAPTURE_ASPECT to com.example.domain.model.CaptureAspectRatio.RATIO_2_3.name
        )
        val mapped = com.example.data.SettingsRepository.mapPreferences(stored)
        assertEquals(com.example.domain.model.GridStyle.CENTER_CROSS, mapped.gridStyle)
        assertEquals(com.example.domain.model.GridStyle.CENTER_CROSS, mapped.lastActiveGridStyle)
        assertTrue(mapped.horizonEnabled)
        assertEquals(com.example.domain.model.CaptureAspectRatio.RATIO_2_3, mapped.captureAspectRatio)

        val legacyOff = androidx.datastore.preferences.core.mutablePreferencesOf(
            com.example.data.SettingsRepository.KEY_GRID_OVERLAY to com.example.domain.model.GridOverlayOption.OFF.name
        )
        val mappedLegacy = com.example.data.SettingsRepository.mapPreferences(legacyOff)
        assertEquals(com.example.domain.model.GridStyle.OFF, mappedLegacy.gridStyle)
        assertEquals(com.example.domain.model.GridStyle.RULE_OF_THIRDS, mappedLegacy.lastActiveGridStyle)
        assertFalse(mappedLegacy.horizonEnabled)
    }

    @Test
    fun horizonLevelHelper_detectsLevelWithinOneDegreeAndSmoothsTransitions() {
        val h = com.example.domain.model.HorizonLevelHelper

        // ±1° level threshold
        assertTrue(h.isLevel(0f))
        assertTrue(h.isLevel(0.8f))
        assertTrue(h.isLevel(-1.0f))
        assertTrue(h.isLevel(1.0f))
        assertFalse(h.isLevel(1.05f))
        assertFalse(h.isLevel(-1.2f))
        assertFalse(h.isLevel(12f))

        // Normalization wraps smoothly into [-180, 180]
        assertEquals(0f, h.normalizeRollDegrees(360f), 0.001f)
        assertEquals(-10f, h.normalizeRollDegrees(350f), 0.001f)
        assertEquals(10f, h.normalizeRollDegrees(-350f), 0.001f)

        // Low-pass smoothing handles wrap-around across ±180° without snapping the long way
        val smoothedWrap = h.smoothRollDegrees(previousDegrees = 179f, targetDegrees = -179f, alpha = 0.5f)
        assertEquals(180f, kotlin.math.abs(smoothedWrap), 0.01f)

        val smoothedTilt = h.smoothRollDegrees(previousDegrees = 0f, targetDegrees = 10f, alpha = 0.2f)
        assertEquals(2f, smoothedTilt, 0.001f)
    }
}
