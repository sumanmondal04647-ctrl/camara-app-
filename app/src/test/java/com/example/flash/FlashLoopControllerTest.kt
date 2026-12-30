package com.example.flash

import com.example.config.CameraLabConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class FlashLoopControllerTest {

    private class FakeBlinkScheduler : FlashLoopController.BlinkScheduler {
        var scheduledAction: Runnable? = null
        var scheduledDelayMs: Long = -1L
        var removedCount: Int = 0

        override fun postDelayed(delayMs: Long, action: Runnable) {
            scheduledDelayMs = delayMs
            scheduledAction = action
        }

        override fun removeCallbacks(action: Runnable) {
            if (scheduledAction === action) {
                scheduledAction = null
            }
            removedCount++
        }

        fun runNextTick() {
            val action = scheduledAction
            scheduledAction = null
            action?.run()
        }
    }

    @Test
    fun cycleState_followsFourStateLoop() {
        val controller = FlashLoopController(clockMsProvider = { 0L }, scheduler = FakeBlinkScheduler())
        assertEquals(CameraLabConfig.FlashLoopState.OFF, controller.currentState())
        assertEquals(CameraLabConfig.FlashLoopState.ON, controller.cycleState().loopState)
        assertEquals(CameraLabConfig.FlashLoopState.AUTO_DETECT, controller.cycleState().loopState)
        assertEquals(CameraLabConfig.FlashLoopState.SMOOTH_BLINK, controller.cycleState().loopState)
        assertEquals(CameraLabConfig.FlashLoopState.OFF, controller.cycleState().loopState)
    }

    @Test
    fun torchOutputs_followStateAndRespectNoFlashUnit() {
        val toggles = mutableListOf<Boolean>()
        val controller = FlashLoopController(scheduler = FakeBlinkScheduler())
        controller.setOutputTarget(FlashLoopController.FlashOutputTarget(onTorchToggle = { toggles.add(it) }))
        toggles.clear()

        val onSnap = controller.setState(CameraLabConfig.FlashLoopState.ON)
        assertTrue(onSnap.isTorchCurrentlyLit)
        assertEquals(listOf(true), toggles)

        val autoSnap = controller.setState(CameraLabConfig.FlashLoopState.AUTO_DETECT)
        assertFalse(autoSnap.isTorchCurrentlyLit)
        assertEquals(listOf(true, false), toggles)

        val offSnap = controller.setState(CameraLabConfig.FlashLoopState.OFF)
        assertFalse(offSnap.isTorchCurrentlyLit)
        assertEquals(listOf(true, false, false), toggles)

        // When hardware reports no flash unit, ON must still force torch OFF and decision OFF
        controller.updateHardwareCapabilities(hasFlashUnit = false, maxTorchStrengthLevel = 1)
        val noFlashOn = controller.setState(CameraLabConfig.FlashLoopState.ON)
        assertFalse(noFlashOn.hasFlashUnit)
        assertFalse(noFlashOn.isTorchCurrentlyLit)
        assertEquals(FlashLoopController.StillCaptureFlashDecision.OFF, noFlashOn.stillCaptureDecision)
    }

    @Test
    fun autoDetect_appliesHysteresisCorrectly() {
        val controller = FlashLoopController(scheduler = FakeBlinkScheduler())
        controller.setState(CameraLabConfig.FlashLoopState.AUTO_DETECT)

        // Below 48 triggers flash required
        assertTrue(controller.updateAmbientLuma(40f))
        assertEquals(FlashLoopController.StillCaptureFlashDecision.ON, controller.resolveStillCaptureDecision())

        // 54 lies inside hysteresis margin [48, 58) so stays true
        assertTrue(controller.updateAmbientLuma(54f))
        assertEquals(FlashLoopController.StillCaptureFlashDecision.ON, controller.resolveStillCaptureDecision())

        // >= 58 clears flash required back to AUTO
        assertFalse(controller.updateAmbientLuma(58f))
        assertEquals(FlashLoopController.StillCaptureFlashDecision.AUTO, controller.resolveStillCaptureDecision())
    }

    @Test
    fun smoothBlink_usesStrengthLevelWhenSupportedAndPulsesWithoutDuplicatesOtherwise() {
        var nowMs = 0L
        val scheduler = FakeBlinkScheduler()
        val strengthLevels = mutableListOf<Int>()
        val toggles = mutableListOf<Boolean>()

        val controller = FlashLoopController(clockMsProvider = { nowMs }, scheduler = scheduler)
        controller.updateHardwareCapabilities(hasFlashUnit = true, maxTorchStrengthLevel = 5)
        controller.setOutputTarget(
            FlashLoopController.FlashOutputTarget(
                onTorchToggle = { toggles.add(it) },
                onTorchStrengthLevel = { lvl ->
                    strengthLevels.add(lvl)
                    true
                }
            )
        )

        toggles.clear()
        controller.setState(CameraLabConfig.FlashLoopState.SMOOTH_BLINK)
        nowMs = CameraLabConfig.Flash.SMOOTH_BLINK_CYCLE_MS / 2L
        scheduler.runNextTick()
        assertTrue("Expected variable torch strength levels to be used", strengthLevels.isNotEmpty())
        assertTrue("Expected peak strength near max level", strengthLevels.maxOrNull() == 5)
        assertTrue("Binary fallback toggle should not fire when strength succeeds", toggles.isEmpty())

        // Fallback to binary pulse when maxLevel == 1 (no duplicate toggles on repeated identical ticks)
        strengthLevels.clear()
        controller.updateHardwareCapabilities(hasFlashUnit = true, maxTorchStrengthLevel = 1)
        controller.applySmoothBlinkStep(0L) // low -> false
        controller.applySmoothBlinkStep(10L) // still low -> suppressed duplicate
        controller.applySmoothBlinkStep(CameraLabConfig.Flash.SMOOTH_BLINK_CYCLE_MS / 2L) // peak -> true
        controller.applySmoothBlinkStep(CameraLabConfig.Flash.SMOOTH_BLINK_CYCLE_MS / 2L + 10L) // still peak -> suppressed
        assertTrue(toggles.size >= 2)
        for (i in 1 until toggles.size) {
            assertTrue("Consecutive blink toggles must alternate without duplicates", toggles[i] != toggles[i - 1])
        }

        // Also falls back to binary pulse when strength callback returns false
        val fallbackToggles = mutableListOf<Boolean>()
        val fallbackController = FlashLoopController(clockMsProvider = { nowMs }, scheduler = FakeBlinkScheduler())
        fallbackController.updateHardwareCapabilities(hasFlashUnit = true, maxTorchStrengthLevel = 5)
        fallbackController.setOutputTarget(
            FlashLoopController.FlashOutputTarget(
                onTorchToggle = { fallbackToggles.add(it) },
                onTorchStrengthLevel = { false }
            )
        )
        fallbackToggles.clear()
        fallbackController.applySmoothBlinkStep(0L)
        fallbackController.applySmoothBlinkStep(CameraLabConfig.Flash.SMOOTH_BLINK_CYCLE_MS / 2L)
        assertEquals(listOf(false, true), fallbackToggles)
    }

    @Test
    fun release_stopsBlinkAndTurnsTorchOff_andAverageLumaIsAccurate() {
        val nowMs = 0L
        val scheduler = FakeBlinkScheduler()
        val toggles = mutableListOf<Boolean>()
        val controller = FlashLoopController(clockMsProvider = { nowMs }, scheduler = scheduler)
        controller.setOutputTarget(FlashLoopController.FlashOutputTarget(onTorchToggle = { toggles.add(it) }))

        controller.setState(CameraLabConfig.FlashLoopState.SMOOTH_BLINK)
        assertTrue(scheduler.scheduledAction != null)

        controller.release()
        assertEquals(null, scheduler.scheduledAction)
        assertTrue("Expected release() to turn torch off", toggles.last() == false)
        assertFalse(controller.snapshot().isTorchCurrentlyLit)

        val buf = ByteBuffer.wrap(ByteArray(64) { if (it < 32) 40.toByte() else 200.toByte() })
        assertEquals(120f, FlashLoopController.computeAverageLumaFromYPlane(buf, sampleStep = 1), 0.01f)
    }
}
