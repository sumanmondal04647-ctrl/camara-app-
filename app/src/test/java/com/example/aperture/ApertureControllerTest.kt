package com.example.aperture

import com.example.config.CameraLabConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ApertureControllerTest {

    @Test
    fun defaultState_startsInAutoWithValidStopAndLabel() {
        val controller = ApertureController()
        val state = controller.currentState()

        assertEquals(ApertureControlMode.AUTO, state.mode)
        assertEquals(ApertureController.DEFAULT_PORTRAIT_FSTOP, state.effectiveFStop, 1e-4f)
        assertEquals(CameraLabConfig.Aperture.formatLabel(state.effectiveFStop), state.displayLabel)
        assertTrue(state.isOpticalBokehActive)
    }

    @Test
    fun setManualFStop_switchesToManualClampsRangeAndUpdatesLabel() {
        val controller = ApertureController()

        val tooWide = controller.setManualFStop(0.5f)
        assertEquals(ApertureControlMode.MANUAL, tooWide.mode)
        assertEquals(CameraLabConfig.Aperture.MIN_F_STOP, tooWide.selectedFStop, 1e-4f)
        assertEquals(CameraLabConfig.Aperture.MIN_F_STOP, tooWide.effectiveFStop, 1e-4f)
        assertEquals("f/1.4", tooWide.displayLabel)
        assertTrue(tooWide.isOpticalBokehActive)

        val tooNarrow = controller.setManualFStop(32f)
        assertEquals(ApertureControlMode.MANUAL, tooNarrow.mode)
        assertEquals(CameraLabConfig.Aperture.MAX_F_STOP, tooNarrow.selectedFStop, 1e-4f)
        assertEquals(CameraLabConfig.Aperture.MAX_F_STOP, tooNarrow.effectiveFStop, 1e-4f)
        assertEquals("f/16", tooNarrow.displayLabel)
        assertFalse(tooNarrow.isOpticalBokehActive)
    }

    @Test
    fun setAutoMode_andUpdateAutoEffectiveFStop_respectManualOverride() {
        val controller = ApertureController()
        controller.setManualFStop(5.6f)

        val unchangedManual = controller.updateAutoEffectiveFStop(sceneLuma = 30f, isPortraitMode = true)
        assertEquals(ApertureControlMode.MANUAL, unchangedManual.mode)
        assertEquals(5.6f, unchangedManual.effectiveFStop, 1e-4f)

        val backToAuto = controller.setAutoMode(recommendedFStop = 2.8f)
        assertEquals(ApertureControlMode.AUTO, backToAuto.mode)
        assertEquals(2.8f, backToAuto.effectiveFStop, 1e-4f)

        val autoLowLightPortrait = controller.updateAutoEffectiveFStop(sceneLuma = 40f, isPortraitMode = true)
        assertEquals(ApertureControlMode.AUTO, autoLowLightPortrait.mode)
        assertEquals(2.0f, autoLowLightPortrait.effectiveFStop, 1e-4f)

        val autoNonPortrait = controller.updateAutoEffectiveFStop(sceneLuma = 40f, isPortraitMode = false)
        assertEquals(ApertureControlMode.AUTO, autoNonPortrait.mode)
        assertEquals(2.8f, autoNonPortrait.effectiveFStop, 1e-4f)
    }

    @Test
    fun restore_restoresModeAndClampedFStop() {
        val controller = ApertureController()

        val restoredManual = controller.restore(ApertureControlMode.MANUAL, 0.2f)
        assertEquals(ApertureControlMode.MANUAL, restoredManual.mode)
        assertEquals(1.4f, restoredManual.selectedFStop, 1e-4f)
        assertEquals(1.4f, restoredManual.effectiveFStop, 1e-4f)
        assertEquals("f/1.4", restoredManual.displayLabel)

        val restoredAuto = controller.restore(ApertureControlMode.AUTO, 25f)
        assertEquals(ApertureControlMode.AUTO, restoredAuto.mode)
        assertEquals(16.0f, restoredAuto.selectedFStop, 1e-4f)
        assertEquals(16.0f, restoredAuto.effectiveFStop, 1e-4f)
        assertEquals("f/16", restoredAuto.displayLabel)
    }

    @Test
    fun shouldApplySoftwareBokeh_matchesPortraitAndProRules() {
        val controller = ApertureController()

        assertTrue(controller.shouldApplySoftwareBokeh("Portrait"))
        assertFalse(controller.shouldApplySoftwareBokeh("Pro"))

        controller.setManualFStop(1.4f)
        assertTrue(controller.shouldApplySoftwareBokeh("Pro"))
        assertTrue(controller.shouldApplySoftwareBokeh("Portrait"))

        controller.setManualFStop(16.0f)
        assertFalse(controller.shouldApplySoftwareBokeh("Pro"))
        assertFalse(controller.shouldApplySoftwareBokeh("Portrait"))
    }

    @Test
    fun availableStopsAndLabels_areAscendingAndPureAscii() {
        val controller = ApertureController()
        val stops = controller.availableStops()

        assertTrue(stops.isNotEmpty())
        for (i in 1 until stops.size) {
            assertTrue(stops[i] > stops[i - 1])
        }

        val label28 = controller.formatFStopLabel(2.8f)
        val label16 = controller.formatFStopLabel(16.0f)
        assertEquals("f/2.8", label28)
        assertEquals("f/16", label16)
        assertTrue(label28.all { it.code < 128 })
        assertTrue(label16.all { it.code < 128 })
    }
}
