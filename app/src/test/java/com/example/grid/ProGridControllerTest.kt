package com.example.grid

import com.example.config.CameraLabConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProGridControllerTest {

    @Test
    fun onSingleTapToggle_defaultsTo3x3AndRemembersLastActiveStyle() {
        val controller = ProGridController()
        assertEquals(CameraLabConfig.GridStyle.OFF, controller.currentState().activeStyle)

        val firstOn = controller.onSingleTapToggle()
        assertEquals(CameraLabConfig.GridStyle.GRID_3X3, firstOn.activeStyle)
        assertEquals(CameraLabConfig.GridStyle.GRID_3X3, firstOn.lastActiveStyle)

        val backOff = controller.onSingleTapToggle()
        assertEquals(CameraLabConfig.GridStyle.OFF, backOff.activeStyle)
        assertEquals(CameraLabConfig.GridStyle.GRID_3X3, backOff.lastActiveStyle)

        controller.selectGridStyle(CameraLabConfig.GridStyle.GRID_4X4)
        assertEquals(CameraLabConfig.GridStyle.OFF, controller.onSingleTapToggle().activeStyle)
        assertEquals(CameraLabConfig.GridStyle.GRID_4X4, controller.onSingleTapToggle().activeStyle)

        controller.selectGridStyle(CameraLabConfig.GridStyle.GOLDEN_RATIO_2)
        assertEquals(CameraLabConfig.GridStyle.OFF, controller.onSingleTapToggle().activeStyle)
        assertEquals(CameraLabConfig.GridStyle.GOLDEN_RATIO_2, controller.onSingleTapToggle().activeStyle)
    }

    @Test
    fun selectGridStyleOff_preservesLastActiveStyleAndNeverStoresOff() {
        val controller = ProGridController(
            CameraLabConfig.GridOverlayState(
                activeStyle = CameraLabConfig.GridStyle.OFF,
                lastActiveStyle = CameraLabConfig.GridStyle.OFF
            )
        )
        assertEquals(CameraLabConfig.GridStyle.GRID_3X3, controller.currentState().lastActiveStyle)

        controller.selectGridStyle(CameraLabConfig.GridStyle.GOLDEN_RATIO_1)
        val afterOff = controller.selectGridStyle(CameraLabConfig.GridStyle.OFF)
        assertEquals(CameraLabConfig.GridStyle.OFF, afterOff.activeStyle)
        assertEquals(CameraLabConfig.GridStyle.GOLDEN_RATIO_1, afterOff.lastActiveStyle)
    }

    @Test
    fun toggleHorizonAndCenterMark_areIndependentOfActiveStyle() {
        val controller = ProGridController()
        controller.selectGridStyle(CameraLabConfig.GridStyle.GRID_4X4)
        assertFalse(controller.currentState().horizonEnabled)
        assertFalse(controller.currentState().centerMarkEnabled)

        val withHorizon = controller.toggleHorizon()
        assertTrue(withHorizon.horizonEnabled)
        assertFalse(withHorizon.centerMarkEnabled)
        assertEquals(CameraLabConfig.GridStyle.GRID_4X4, withHorizon.activeStyle)

        val withCenter = controller.toggleCenterMark()
        assertTrue(withCenter.horizonEnabled)
        assertTrue(withCenter.centerMarkEnabled)
        assertEquals(CameraLabConfig.GridStyle.GRID_4X4, withCenter.activeStyle)

        val horizonOff = controller.toggleHorizon()
        assertFalse(horizonOff.horizonEnabled)
        assertTrue(horizonOff.centerMarkEnabled)
        assertEquals(CameraLabConfig.GridStyle.GRID_4X4, horizonOff.activeStyle)
    }

    @Test
    fun mapLegacyGridName_mapsKnownLegacyStringsAccurately() {
        assertEquals(CameraLabConfig.GridStyle.OFF, ProGridController.mapLegacyGridName("off"))
        assertEquals(CameraLabConfig.GridStyle.GRID_3X3, ProGridController.mapLegacyGridName("3x3"))
        assertEquals(CameraLabConfig.GridStyle.GRID_3X3, ProGridController.mapLegacyGridName("Rule of Thirds"))
        assertEquals(CameraLabConfig.GridStyle.GRID_4X4, ProGridController.mapLegacyGridName("4x4"))
        assertEquals(CameraLabConfig.GridStyle.GOLDEN_RATIO_1, ProGridController.mapLegacyGridName("Golden Ratio"))
        assertEquals(CameraLabConfig.GridStyle.GOLDEN_RATIO_2, ProGridController.mapLegacyGridName("golden_ratio_2"))
    }

    @Test
    fun computeGridLines_returnsExpectedCountsAndMirrorsGoldenRatio() {
        assertEquals(0, ProGridController.computeGridLines(CameraLabConfig.GridStyle.OFF).size)
        assertEquals(4, ProGridController.computeGridLines(CameraLabConfig.GridStyle.GRID_3X3).size)
        assertEquals(6, ProGridController.computeGridLines(CameraLabConfig.GridStyle.GRID_4X4).size)

        val golden1 = ProGridController.computeGridLines(CameraLabConfig.GridStyle.GOLDEN_RATIO_1)
        val golden2 = ProGridController.computeGridLines(CameraLabConfig.GridStyle.GOLDEN_RATIO_2)
        assertEquals(4, golden1.size)
        assertEquals(4, golden2.size)

        val eps = 1e-4f
        for (i in golden1.indices) {
            val l1 = golden1[i]
            val l2 = golden2[i]
            assertEquals(minOf(1f - l1.x1, 1f - l1.x2), minOf(l2.x1, l2.x2), eps)
            assertEquals(maxOf(1f - l1.x1, 1f - l1.x2), maxOf(l2.x1, l2.x2), eps)
            assertEquals(l1.y1, l2.y1, eps)
            assertEquals(l1.y2, l2.y2, eps)
        }
    }

    @Test
    fun computeGoldenSpiralArcs_returnsFourArcsOnlyForGoldenStyles() {
        assertTrue(ProGridController.computeGoldenSpiralArcs(CameraLabConfig.GridStyle.OFF).isEmpty())
        assertTrue(ProGridController.computeGoldenSpiralArcs(CameraLabConfig.GridStyle.GRID_3X3).isEmpty())
        assertTrue(ProGridController.computeGoldenSpiralArcs(CameraLabConfig.GridStyle.GRID_4X4).isEmpty())
        assertEquals(4, ProGridController.computeGoldenSpiralArcs(CameraLabConfig.GridStyle.GOLDEN_RATIO_1).size)
        assertEquals(4, ProGridController.computeGoldenSpiralArcs(CameraLabConfig.GridStyle.GOLDEN_RATIO_2).size)
    }
}
