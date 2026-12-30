package com.example.whitebalance

import com.example.config.CameraLabConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WhiteBalanceControllerTest {

    @Test
    fun coolShift_boostsBlueDropsRedAndTrimsBothGreensBelowBaseline() {
        val controller = WhiteBalanceController()
        val baseR = 1.6f
        val baseGe = 1.0f
        val baseGo = 1.0f
        val baseB = 1.4f
        assertTrue(controller.updateBaselineIfValid(false, baseR, baseGe, baseGo, baseB))

        val cool = controller.computeEffectiveGains(-1.0f)
        assertTrue("Blue must rise strongly on cool shift", cool.blue > baseB * 1.3f)
        assertTrue("Red must drop on cool shift", cool.red < baseR * 0.8f)
        assertTrue("greenEven must stay below baseline to avoid green cast", cool.greenEven < baseGe)
        assertTrue("greenOdd must stay below baseline to avoid green cast", cool.greenOdd < baseGo)
    }

    @Test
    fun warmShift_boostsRedAnchorsGreenNearBaselineAndDropsBlue() {
        val controller = WhiteBalanceController()
        val baseR = 1.5f
        val baseGe = 1.0f
        val baseGo = 1.0f
        val baseB = 1.5f
        assertTrue(controller.updateBaselineIfValid(false, baseR, baseGe, baseGo, baseB))

        val warm = controller.computeEffectiveGains(1.0f)
        assertTrue("Red must rise strongly on warm shift", warm.red > baseR * 1.3f)
        assertEquals(baseGe * CameraLabConfig.WhiteBalance.WARM_GREEN_MULT, warm.greenEven, 0.001f)
        assertEquals(baseGo * CameraLabConfig.WhiteBalance.WARM_GREEN_MULT, warm.greenOdd, 0.001f)
        assertTrue("Blue must drop on warm shift", warm.blue < baseB * 0.7f)
    }

    @Test
    fun neutralAndDeadZone_keepMultipliersAtIdentity() {
        val controller = WhiteBalanceController()
        assertTrue(controller.updateBaselineIfValid(false, 1.8f, 1.0f, 1.05f, 1.3f))

        val zero = controller.computeEffectiveGains(0.0f)
        assertEquals(1.8f, zero.red, 0.001f)
        assertEquals(1.0f, zero.greenEven, 0.001f)
        assertEquals(1.05f, zero.greenOdd, 0.001f)
        assertEquals(1.3f, zero.blue, 0.001f)

        val posDeadZone = controller.computeEffectiveGains(CameraLabConfig.WhiteBalance.NEUTRAL_DEAD_ZONE)
        assertEquals(1.8f, posDeadZone.red, 0.001f)
        assertEquals(1.0f, posDeadZone.greenEven, 0.001f)
        assertEquals(1.05f, posDeadZone.greenOdd, 0.001f)
        assertEquals(1.3f, posDeadZone.blue, 0.001f)

        val negDeadZone = controller.computeEffectiveGains(-CameraLabConfig.WhiteBalance.NEUTRAL_DEAD_ZONE)
        assertEquals(1.8f, negDeadZone.red, 0.001f)
        assertEquals(1.0f, negDeadZone.greenEven, 0.001f)
        assertEquals(1.05f, negDeadZone.greenOdd, 0.001f)
        assertEquals(1.3f, negDeadZone.blue, 0.001f)
    }

    @Test
    fun updateBaselineIfValid_ignoresAwbOffAndInvalidInputs() {
        val controller = WhiteBalanceController()
        assertTrue(controller.updateBaselineIfValid(false, 1.7f, 1.0f, 1.02f, 1.4f))

        // Must reject when AWB mode is already OFF
        assertFalse(controller.updateBaselineIfValid(true, 2.5f, 1.5f, 1.5f, 0.9f))
        val afterAwbOff = controller.getBaselineGains()
        assertEquals(1.7f, afterAwbOff.red, 0.001f)
        assertEquals(1.0f, afterAwbOff.greenEven, 0.001f)
        assertEquals(1.02f, afterAwbOff.greenOdd, 0.001f)
        assertEquals(1.4f, afterAwbOff.blue, 0.001f)

        // Must also reject non-finite or too-small values
        assertFalse(controller.updateBaselineIfValid(false, Float.NaN, 1.0f, 1.0f, 1.0f))
        assertFalse(controller.updateBaselineIfValid(false, 0.05f, 1.0f, 1.0f, 1.0f))
        assertEquals(1.7f, controller.getBaselineGains().red, 0.001f)
    }

    @Test
    fun kelvinAndSliderConversions_mapEndpointsAndMidpointAccurately() {
        assertEquals(-1.0f, WhiteBalanceController.kelvinToWarmCoolShift(3200), 0.001f)
        assertEquals(0.0f, WhiteBalanceController.kelvinToWarmCoolShift(5500), 0.001f)
        assertEquals(1.0f, WhiteBalanceController.kelvinToWarmCoolShift(7800), 0.001f)

        assertEquals(-1.0f, WhiteBalanceController.sliderToWarmCoolShift(0f, 0f, 100f), 0.001f)
        assertEquals(0.0f, WhiteBalanceController.sliderToWarmCoolShift(50f, 0f, 100f), 0.001f)
        assertEquals(1.0f, WhiteBalanceController.sliderToWarmCoolShift(100f, 0f, 100f), 0.001f)
        assertEquals(0.0f, WhiteBalanceController.sliderToWarmCoolShift(10f, 10f, 10f), 0.001f)
    }
}
