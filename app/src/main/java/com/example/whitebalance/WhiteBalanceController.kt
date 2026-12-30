package com.example.whitebalance

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.ColorSpaceTransform
import android.hardware.camera2.params.RggbChannelVector
import android.util.Log
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.ExtendableBuilder
import com.example.config.CameraLabConfig
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Calibrated Camera2 + fallback White Balance engine backed by CameraLabConfig.WhiteBalance.
 * Warm (+shift) -> Golden-hour amber (strong Red, anchored Green, reduced Blue).
 * Cool (-shift) -> Crisp sky blue (strong Blue, reduced Red, trimmed G_even/G_odd to prevent green cast).
 */
class WhiteBalanceController(
    private val logTag: String = "WhiteBalanceController"
) {
    data class GainTuple(
        val red: Float,
        val greenEven: Float,
        val greenOdd: Float,
        val blue: Float
    )

    data class AppliedState(
        val warmCoolShift: Float,
        val isNeutralAuto: Boolean,
        val hardwareManualSupported: Boolean,
        val usesSoftwareFallback: Boolean,
        val effectiveGains: GainTuple,
        val displayKelvin: Int
    )

    private val baselineGainsRef = AtomicReference(GainTuple(1f, 1f, 1f, 1f))
    private val baselineTransformRef = AtomicReference<ColorSpaceTransform?>(null)
    private val currentShiftRef = AtomicReference(CameraLabConfig.WhiteBalance.NEUTRAL_SHIFT)
    private val hardwareManualSupportedRef = AtomicBoolean(true)

    fun currentShift(): Float = currentShiftRef.get()
    fun isHardwareManualSupported(): Boolean = hardwareManualSupportedRef.get()
    fun getBaselineGains(): GainTuple = baselineGainsRef.get()

    fun resetBaseline() {
        baselineGainsRef.set(GainTuple(1f, 1f, 1f, 1f))
        baselineTransformRef.set(null)
    }

    fun updateHardwareSupport(characteristics: CameraCharacteristics?): Boolean {
        if (characteristics == null) {
            hardwareManualSupportedRef.set(false)
            return false
        }
        val hwLevel = characteristics.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)
        val awbModes = characteristics.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES)
        val supported = awbModes?.contains(CaptureRequest.CONTROL_AWB_MODE_OFF) == true &&
            hwLevel != null &&
            hwLevel != CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY
        hardwareManualSupportedRef.set(supported)
        return supported
    }

    @OptIn(ExperimentalCamera2Interop::class)
    fun updateHardwareSupport(camera: Camera?): Boolean {
        if (camera == null) {
            hardwareManualSupportedRef.set(false)
            return false
        }
        return try {
            val info = Camera2CameraInfo.from(camera.cameraInfo)
            val hwLevel = info.getCameraCharacteristic(
                CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL
            )
            val awbModes = info.getCameraCharacteristic(
                CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES
            )
            val supported = awbModes?.contains(CaptureRequest.CONTROL_AWB_MODE_OFF) == true &&
                hwLevel != null &&
                hwLevel != CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY
            hardwareManualSupportedRef.set(supported)
            supported
        } catch (t: Throwable) {
            Log.w(logTag, "Unable to query Camera2 WB capabilities: ${t.message}")
            hardwareManualSupportedRef.set(false)
            false
        }
    }

    fun onCaptureResult(result: CaptureResult) {
        if (result.get(CaptureResult.CONTROL_AWB_MODE) == CaptureRequest.CONTROL_AWB_MODE_OFF) {
            return
        }
        result.get(CaptureResult.COLOR_CORRECTION_GAINS)?.let { g ->
            updateBaselineIfValid(false, g.red, g.greenEven, g.greenOdd, g.blue)
        }
        result.get(CaptureResult.COLOR_CORRECTION_TRANSFORM)?.let { t ->
            baselineTransformRef.set(t)
        }
    }

    fun updateBaselineIfValid(
        awbModeIsOff: Boolean,
        red: Float,
        greenEven: Float,
        greenOdd: Float,
        blue: Float
    ): Boolean {
        if (awbModeIsOff) return false
        if (!red.isFinite() || !greenEven.isFinite() || !greenOdd.isFinite() || !blue.isFinite()) {
            return false
        }
        if (red <= 0.1f || greenEven <= 0.1f || greenOdd <= 0.1f || blue <= 0.1f) {
            return false
        }
        val minG = CameraLabConfig.WhiteBalance.MIN_CHANNEL_GAIN
        val maxG = CameraLabConfig.WhiteBalance.MAX_CHANNEL_GAIN
        baselineGainsRef.set(
            GainTuple(
                red = red.coerceIn(minG, maxG),
                greenEven = greenEven.coerceIn(minG, maxG),
                greenOdd = greenOdd.coerceIn(minG, maxG),
                blue = blue.coerceIn(minG, maxG)
            )
        )
        return true
    }

    fun createBaselineCaptureCallback(): CameraCaptureSession.CaptureCallback {
        return object : CameraCaptureSession.CaptureCallback() {
            override fun onCaptureCompleted(
                session: CameraCaptureSession,
                request: CaptureRequest,
                result: TotalCaptureResult
            ) {
                onCaptureResult(result)
            }
        }
    }

    @OptIn(ExperimentalCamera2Interop::class)
    fun <T> attachBaselineObserver(useCaseBuilder: ExtendableBuilder<T>) {
        Camera2Interop.Extender(useCaseBuilder)
            .setSessionCaptureCallback(createBaselineCaptureCallback())
    }

    fun computeEffectiveGains(warmCoolShift: Float): GainTuple {
        val base = baselineGainsRef.get()
        val m = CameraLabConfig.WhiteBalance.applyToBaselineGains(
            base.red, base.greenEven, base.greenOdd, base.blue, warmCoolShift
        )
        return GainTuple(m.red, m.greenEven, m.greenOdd, m.blue)
    }

    @OptIn(ExperimentalCamera2Interop::class)
    fun buildCaptureRequestOptions(warmCoolShift: Float): CaptureRequestOptions {
        val shift = warmCoolShift.coerceIn(
            CameraLabConfig.WhiteBalance.MIN_SHIFT,
            CameraLabConfig.WhiteBalance.MAX_SHIFT
        )
        val builder = CaptureRequestOptions.Builder()
        if (CameraLabConfig.WhiteBalance.isNeutral(shift) || !hardwareManualSupportedRef.get()) {
            builder.setCaptureRequestOption(
                CaptureRequest.CONTROL_AWB_MODE,
                CaptureRequest.CONTROL_AWB_MODE_AUTO
            )
            builder.setCaptureRequestOption(
                CaptureRequest.COLOR_CORRECTION_MODE,
                CameraMetadata.COLOR_CORRECTION_MODE_FAST
            )
            return builder.build()
        }
        val g = computeEffectiveGains(shift)
        val transform = baselineTransformRef.get() ?: createIdentityColorSpaceTransform()
        builder.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_OFF)
        builder.setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, false)
        builder.setCaptureRequestOption(
            CaptureRequest.COLOR_CORRECTION_MODE,
            CameraMetadata.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX
        )
        builder.setCaptureRequestOption(
            CaptureRequest.COLOR_CORRECTION_GAINS,
            RggbChannelVector(g.red, g.greenEven, g.greenOdd, g.blue)
        )
        builder.setCaptureRequestOption(CaptureRequest.COLOR_CORRECTION_TRANSFORM, transform)
        return builder.build()
    }

    @OptIn(ExperimentalCamera2Interop::class)
    fun applyToCameraX(camera: Camera?, warmCoolShift: Float): AppliedState {
        val shift = warmCoolShift.coerceIn(
            CameraLabConfig.WhiteBalance.MIN_SHIFT,
            CameraLabConfig.WhiteBalance.MAX_SHIFT
        )
        currentShiftRef.set(shift)
        val isNeutral = CameraLabConfig.WhiteBalance.isNeutral(shift)
        val hwSupported = camera != null && hardwareManualSupportedRef.get()
        if (camera != null) {
            runCatching {
                Camera2CameraControl.from(camera.cameraControl)
                    .setCaptureRequestOptions(buildCaptureRequestOptions(shift))
            }.onFailure { err ->
                Log.w(logTag, "Camera2CameraControl WB update failed: ${err.message}")
            }
        }
        return AppliedState(
            warmCoolShift = shift,
            isNeutralAuto = isNeutral,
            hardwareManualSupported = hwSupported,
            usesSoftwareFallback = !isNeutral && !hwSupported,
            effectiveGains = computeEffectiveGains(shift),
            displayKelvin = CameraLabConfig.WhiteBalance.shiftToDisplayKelvin(shift)
        )
    }

    fun applyToCaptureRequestBuilder(
        requestBuilder: CaptureRequest.Builder,
        warmCoolShift: Float
    ): AppliedState {
        val shift = warmCoolShift.coerceIn(
            CameraLabConfig.WhiteBalance.MIN_SHIFT,
            CameraLabConfig.WhiteBalance.MAX_SHIFT
        )
        currentShiftRef.set(shift)
        val isNeutral = CameraLabConfig.WhiteBalance.isNeutral(shift)
        val hwSupported = hardwareManualSupportedRef.get()
        val g = computeEffectiveGains(shift)

        if (isNeutral || !hwSupported) {
            requestBuilder.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
            requestBuilder.set(CaptureRequest.COLOR_CORRECTION_MODE, CameraMetadata.COLOR_CORRECTION_MODE_FAST)
        } else {
            val transform = baselineTransformRef.get() ?: createIdentityColorSpaceTransform()
            requestBuilder.set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_OFF)
            requestBuilder.set(CaptureRequest.CONTROL_AWB_LOCK, false)
            requestBuilder.set(
                CaptureRequest.COLOR_CORRECTION_MODE,
                CameraMetadata.COLOR_CORRECTION_MODE_TRANSFORM_MATRIX
            )
            requestBuilder.set(
                CaptureRequest.COLOR_CORRECTION_GAINS,
                RggbChannelVector(g.red, g.greenEven, g.greenOdd, g.blue)
            )
            requestBuilder.set(CaptureRequest.COLOR_CORRECTION_TRANSFORM, transform)
        }

        return AppliedState(
            warmCoolShift = shift,
            isNeutralAuto = isNeutral,
            hardwareManualSupported = hwSupported,
            usesSoftwareFallback = !isNeutral && !hwSupported,
            effectiveGains = g,
            displayKelvin = CameraLabConfig.WhiteBalance.shiftToDisplayKelvin(shift)
        )
    }

    fun shouldUseSoftwareFallback(warmCoolShift: Float = currentShiftRef.get()): Boolean {
        return !CameraLabConfig.WhiteBalance.isNeutral(warmCoolShift) &&
            !hardwareManualSupportedRef.get()
    }

    fun normalizedRgbScales(warmCoolShift: Float): Triple<Float, Float, Float> {
        val m = CameraLabConfig.WhiteBalance.computeMultipliers(warmCoolShift)
        val luma = (0.299f * m.red) + (0.587f * m.greenEven) + (0.114f * m.blue)
        val norm = if (luma > 0.01f) 1.0f / luma else 1.0f
        return Triple(
            (m.red * norm).coerceIn(0.55f, 1.45f),
            (m.greenEven * norm).coerceIn(0.65f, 1.15f),
            (m.blue * norm).coerceIn(0.55f, 1.45f)
        )
    }

    fun buildFallbackColorMatrix(warmCoolShift: Float): ColorMatrix {
        val (r, g, b) = normalizedRgbScales(warmCoolShift)
        return ColorMatrix(
            floatArrayOf(
                r, 0f, 0f, 0f, 0f,
                0f, g, 0f, 0f, 0f,
                0f, 0f, b, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            )
        )
    }

    fun applySoftwareFallbackIfNeeded(
        source: Bitmap,
        warmCoolShift: Float = currentShiftRef.get()
    ): Bitmap {
        if (!shouldUseSoftwareFallback(warmCoolShift)) return source
        val output = Bitmap.createBitmap(
            source.width,
            source.height,
            source.config ?: Bitmap.Config.ARGB_8888
        )
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(buildFallbackColorMatrix(warmCoolShift))
        }
        Canvas(output).drawBitmap(source, 0f, 0f, paint)
        return output
    }

    companion object {
        fun kelvinToWarmCoolShift(kelvin: Int): Float {
            val coolK = CameraLabConfig.WhiteBalance.CAMERA_WB_KELVIN_COOL.toFloat()
            val neutralK = CameraLabConfig.WhiteBalance.CAMERA_WB_KELVIN_NEUTRAL.toFloat()
            val warmK = CameraLabConfig.WhiteBalance.CAMERA_WB_KELVIN_WARM.toFloat()
            val c = kelvin.toFloat().coerceIn(coolK, warmK)
            return if (c < neutralK) {
                -((neutralK - c) / (neutralK - coolK))
            } else {
                (c - neutralK) / (warmK - neutralK)
            }.coerceIn(CameraLabConfig.WhiteBalance.MIN_SHIFT, CameraLabConfig.WhiteBalance.MAX_SHIFT)
        }

        fun sliderToWarmCoolShift(value: Float, minValue: Float, maxValue: Float): Float {
            if (maxValue <= minValue) return 0f
            val norm = ((value - minValue) / (maxValue - minValue)).coerceIn(0f, 1f)
            return (norm * 2f - 1f).coerceIn(
                CameraLabConfig.WhiteBalance.MIN_SHIFT,
                CameraLabConfig.WhiteBalance.MAX_SHIFT
            )
        }

        fun presetNameToWarmCoolShift(presetName: String?): Float {
            return when (presetName?.trim()?.lowercase()) {
                "auto", "neutral", "daylight", "standard", "none" -> 0.0f
                "cool", "cold", "blue", "tungsten", "incandescent" -> -0.75f
                "cloudy", "shade", "warm", "golden", "sunset" -> 0.75f
                "fluorescent" -> -0.35f
                else -> 0.0f
            }
        }

        fun shiftToDisplayKelvin(warmCoolShift: Float): Int =
            CameraLabConfig.WhiteBalance.shiftToDisplayKelvin(warmCoolShift)

        fun formatKelvinLabel(warmCoolShift: Float): String {
            if (CameraLabConfig.WhiteBalance.isNeutral(warmCoolShift)) return "Auto"
            val rounded = ((shiftToDisplayKelvin(warmCoolShift) + 50) / 100) * 100
            return "${rounded}K"
        }

        private fun createIdentityColorSpaceTransform(): ColorSpaceTransform {
            return ColorSpaceTransform(
                intArrayOf(
                    1, 1, 0, 1, 0, 1,
                    0, 1, 1, 1, 0, 1,
                    0, 1, 0, 1, 1, 1
                )
            )
        }
    }
}
