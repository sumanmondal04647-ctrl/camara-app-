package com.example.flash

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureResult
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.example.config.CameraLabConfig
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

class FlashLoopController(
    private val clockMsProvider: () -> Long = { SystemClock.elapsedRealtime() },
    private val scheduler: BlinkScheduler = MainHandlerBlinkScheduler()
) {
    interface BlinkScheduler {
        fun postDelayed(delayMs: Long, action: Runnable)
        fun removeCallbacks(action: Runnable)
    }

    private class MainHandlerBlinkScheduler : BlinkScheduler {
        private val handler = Handler(Looper.getMainLooper())
        override fun postDelayed(delayMs: Long, action: Runnable) { handler.postDelayed(action, delayMs) }
        override fun removeCallbacks(action: Runnable) { handler.removeCallbacks(action) }
    }

    enum class StillCaptureFlashDecision { OFF, ON, AUTO }

    data class FlashOutputTarget(
        val onTorchToggle: (Boolean) -> Unit,
        val onTorchStrengthLevel: ((Int) -> Boolean)? = null
    )

    data class FlashSnapshot(
        val loopState: CameraLabConfig.FlashLoopState,
        val hasFlashUnit: Boolean,
        val maxTorchStrengthLevel: Int,
        val supportsVariableTorchStrength: Boolean,
        val autoFlashRequired: Boolean,
        val isTorchCurrentlyLit: Boolean,
        val currentStrengthLevel: Int,
        val stillCaptureDecision: StillCaptureFlashDecision
    )

    private val stateRef = AtomicReference(CameraLabConfig.FlashLoopState.OFF)
    private val hasFlashUnitRef = AtomicBoolean(true)
    private val maxStrengthRef = AtomicInteger(1)
    private val autoLumaTriggeredRef = AtomicBoolean(false)
    private val autoAeFlashRequiredRef = AtomicBoolean(false)
    private val torchLitRef = AtomicBoolean(false)
    private val currentStrengthRef = AtomicInteger(0)

    @Volatile private var outputTarget: FlashOutputTarget? = null
    @Volatile private var blinkStartMs: Long = 0L
    @Volatile private var blinkRunning: Boolean = false
    @Volatile private var lastAppliedBlinkBool: Boolean? = null
    @Volatile private var lastAppliedBlinkLevel: Int = -1

    private val blinkTickRunnable = object : Runnable {
        override fun run() {
            if (!blinkRunning || stateRef.get() != CameraLabConfig.FlashLoopState.SMOOTH_BLINK) return
            applySmoothBlinkStep((clockMsProvider() - blinkStartMs).coerceAtLeast(0L))
            scheduler.postDelayed(CameraLabConfig.Flash.SMOOTH_BLINK_STEP_MS, this)
        }
    }

    fun currentState(): CameraLabConfig.FlashLoopState = stateRef.get()

    fun setOutputTarget(target: FlashOutputTarget?) {
        outputTarget = target
        applyHardwareForCurrentState()
    }

    fun updateHardwareCapabilities(characteristics: CameraCharacteristics?) {
        if (characteristics == null) {
            updateHardwareCapabilities(false, 1)
            return
        }
        val hasFlash = characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        val maxLevel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            characteristics.get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL) ?: 1
        } else 1
        updateHardwareCapabilities(hasFlash, maxLevel)
    }

    fun updateHardwareCapabilities(hasFlashUnit: Boolean, maxTorchStrengthLevel: Int) {
        hasFlashUnitRef.set(hasFlashUnit)
        maxStrengthRef.set(maxTorchStrengthLevel.coerceAtLeast(1))
        if (!hasFlashUnit) {
            stopBlinkLoop()
            turnTorchOffInternal()
        } else {
            applyHardwareForCurrentState()
        }
    }

    fun cycleState(): FlashSnapshot = setState(CameraLabConfig.Flash.nextState(stateRef.get()))

    fun setState(newState: CameraLabConfig.FlashLoopState): FlashSnapshot {
        stateRef.set(newState)
        applyHardwareForCurrentState()
        return snapshot()
    }

    fun updateAmbientLuma(avgLuma: Float): Boolean {
        if (!avgLuma.isFinite()) return isAutoFlashRequired()
        val clamped = avgLuma.coerceIn(0f, 255f)
        val next = CameraLabConfig.Flash.shouldEnableAutoFlash(clamped, autoLumaTriggeredRef.get())
        autoLumaTriggeredRef.set(next)
        return isAutoFlashRequired()
    }

    fun updateFromAeState(aeState: Int?): Boolean {
        if (aeState != null) {
            autoAeFlashRequiredRef.set(aeState == CaptureResult.CONTROL_AE_STATE_FLASH_REQUIRED)
        }
        return isAutoFlashRequired()
    }

    fun isAutoFlashRequired(): Boolean = autoAeFlashRequiredRef.get() || autoLumaTriggeredRef.get()

    fun resolveStillCaptureDecision(): StillCaptureFlashDecision {
        if (!hasFlashUnitRef.get()) return StillCaptureFlashDecision.OFF
        return when (stateRef.get()) {
            CameraLabConfig.FlashLoopState.OFF -> StillCaptureFlashDecision.OFF
            CameraLabConfig.FlashLoopState.ON -> StillCaptureFlashDecision.ON
            CameraLabConfig.FlashLoopState.AUTO_DETECT ->
                if (isAutoFlashRequired()) StillCaptureFlashDecision.ON else StillCaptureFlashDecision.AUTO
            CameraLabConfig.FlashLoopState.SMOOTH_BLINK -> StillCaptureFlashDecision.OFF
        }
    }

    fun pauseSmoothBlinkIfActive() {
        if (blinkRunning) {
            stopBlinkLoop()
            turnTorchOffInternal()
        }
    }

    fun resumeIfNeeded() {
        if (stateRef.get() == CameraLabConfig.FlashLoopState.SMOOTH_BLINK && hasFlashUnitRef.get()) {
            startBlinkLoop()
        } else {
            applyHardwareForCurrentState()
        }
    }

    fun release() {
        stopBlinkLoop()
        turnTorchOffInternal()
        outputTarget = null
    }

    fun snapshot(): FlashSnapshot {
        val maxLevel = maxStrengthRef.get()
        return FlashSnapshot(
            loopState = stateRef.get(),
            hasFlashUnit = hasFlashUnitRef.get(),
            maxTorchStrengthLevel = maxLevel,
            supportsVariableTorchStrength = maxLevel > 1,
            autoFlashRequired = isAutoFlashRequired(),
            isTorchCurrentlyLit = torchLitRef.get(),
            currentStrengthLevel = currentStrengthRef.get(),
            stillCaptureDecision = resolveStillCaptureDecision()
        )
    }

    private fun applyHardwareForCurrentState() {
        if (!hasFlashUnitRef.get()) {
            stopBlinkLoop()
            turnTorchOffInternal()
            return
        }
        when (stateRef.get()) {
            CameraLabConfig.FlashLoopState.OFF,
            CameraLabConfig.FlashLoopState.AUTO_DETECT -> {
                stopBlinkLoop()
                turnTorchOffInternal()
            }
            CameraLabConfig.FlashLoopState.ON -> {
                stopBlinkLoop()
                turnTorchOnInternal()
            }
            CameraLabConfig.FlashLoopState.SMOOTH_BLINK -> startBlinkLoop()
        }
    }

    private fun startBlinkLoop() {
        stopBlinkLoop()
        blinkStartMs = clockMsProvider()
        blinkRunning = true
        applySmoothBlinkStep(0L)
        scheduler.postDelayed(CameraLabConfig.Flash.SMOOTH_BLINK_STEP_MS, blinkTickRunnable)
    }

    private fun stopBlinkLoop() {
        blinkRunning = false
        scheduler.removeCallbacks(blinkTickRunnable)
        lastAppliedBlinkBool = null
        lastAppliedBlinkLevel = -1
    }

    internal fun applySmoothBlinkStep(elapsedMs: Long) {
        val target = outputTarget ?: return
        val intensity = CameraLabConfig.Flash.smoothBlinkIntensity(elapsedMs)
        val maxLevel = maxStrengthRef.get()

        if (maxLevel > 1 && target.onTorchStrengthLevel != null) {
            val targetLevel = (intensity * maxLevel.toFloat()).roundToInt().coerceIn(1, maxLevel)
            if (targetLevel == lastAppliedBlinkLevel) return
            if (runCatching { target.onTorchStrengthLevel.invoke(targetLevel) }.getOrDefault(false)) {
                lastAppliedBlinkLevel = targetLevel
                torchLitRef.set(true)
                currentStrengthRef.set(targetLevel)
                return
            }
        }

        val shouldBeLit = intensity >= BLINK_PULSE_THRESHOLD
        if (lastAppliedBlinkBool != shouldBeLit) {
            lastAppliedBlinkBool = shouldBeLit
            torchLitRef.set(shouldBeLit)
            currentStrengthRef.set(if (shouldBeLit) 1 else 0)
            runCatching { target.onTorchToggle.invoke(shouldBeLit) }
        }
    }

    private fun turnTorchOnInternal() {
        torchLitRef.set(true)
        currentStrengthRef.set(maxStrengthRef.get().coerceAtLeast(1))
        outputTarget?.let { runCatching { it.onTorchToggle.invoke(true) } }
    }

    private fun turnTorchOffInternal() {
        torchLitRef.set(false)
        currentStrengthRef.set(0)
        outputTarget?.let { runCatching { it.onTorchToggle.invoke(false) } }
    }

    companion object {
        const val BLINK_PULSE_THRESHOLD: Float = 0.45f

        fun computeAverageLumaFromYPlane(yBuffer: ByteBuffer, sampleStep: Int = 16): Float {
            val step = sampleStep.coerceAtLeast(1)
            val dup = yBuffer.duplicate().apply { rewind() }
            val limit = dup.limit()
            if (limit <= 0) return 128f
            var sum = 0L
            var count = 0L
            var i = 0
            while (i < limit) {
                sum += (dup.get(i).toInt() and 0xFF)
                count++
                i += step
            }
            return if (count > 0L) (sum.toDouble() / count.toDouble()).toFloat() else 128f
        }
    }
}
