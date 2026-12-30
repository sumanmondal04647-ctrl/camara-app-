package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.performClick
import com.example.camera.CameraManager
import com.example.camera.PortraitBlurEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun appName_isLucum() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("Lucum", appName)
    }

    @Test
    fun mainScreen_rendersPrimaryCameraControls() {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("shutter_button").assertIsDisplayed()
        composeRule.onNodeWithTag("gallery_shortcut_button").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_button").assertIsDisplayed()
        composeRule.onNodeWithTag("switch_camera_button").assertIsDisplayed()
    }

    @Test
    fun studioSheet_displaysColorFilterAndVideoLutTabs() {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("studio_sheet_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("studio_tab_color").assertIsDisplayed().assertTextEquals("Color")
        composeRule.onNodeWithTag("studio_tab_filters").assertIsDisplayed().assertTextEquals("Filter")
        composeRule.onNodeWithTag("studio_tab_luts").assertIsDisplayed().assertTextEquals("Video LUT")
        composeRule.onNodeWithTag("color_intensity_slider").assertIsDisplayed()

        composeRule.onNodeWithTag("studio_tab_filters").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("filter_intensity_slider").assertIsDisplayed()

        composeRule.onNodeWithTag("studio_tab_luts").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("import_cube_lut_button").assertIsDisplayed()
        composeRule.onNodeWithTag("lut_none_option").assertIsDisplayed()
        composeRule.onNodeWithTag("lut_intensity_slider").assertIsDisplayed()
    }

    @Test
    fun portraitBlurEngine_keepsSubjectSharpAndSoftensBackgroundOnly() {
        val w = 64
        val h = 64
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val subjectColor = Color.rgb(220, 40, 40)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val inSubject = x in 20 until 44 && y in 20 until 44
                val c = if (inSubject) {
                    subjectColor
                } else {
                    if ((x / 4) % 2 == 0) Color.BLACK else Color.WHITE
                }
                bmp.setPixel(x, y, c)
            }
        }

        val mw = 16
        val mh = 16
        val maskGrid = FloatArray(mw * mh)
        for (my in 0 until mh) {
            for (mx in 0 until mw) {
                maskGrid[my * mw + mx] = if (mx in 5..10 && my in 5..10) 1.0f else 0.0f
            }
        }

        val out = PortraitBlurEngine.compositeSegmentedBokeh(
            sharpSource = bmp,
            maskGrid = maskGrid,
            maskW = mw,
            maskH = mh,
            subtleStrength = 0.55f
        )

        // Subject center remains sharp & color-exact
        val centerPixel = out.getPixel(32, 32)
        assertEquals(subjectColor, centerPixel)

        // Background stripe boundary is softly blended (neither pure black nor pure white)
        val bgSample = out.getPixel(8, 8)
        val bgRed = Color.red(bgSample)
        assertTrue("Expected softened background transition, got red=$bgRed", bgRed in 15..240)
    }

    @Test
    fun cameraManager_lifecycleAndRelease_areSafe() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val manager = CameraManager(context)
        assertFalse(manager.hasActiveCamera())
        manager.unbind()
        manager.release()
        assertFalse(manager.hasActiveCamera())
    }

    @Test
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun mirrorFrontSelfie_rotatesUprightAndFlipsHorizontallyWithoutSidewaysRotation() {
        // 4x2 landscape sensor buffer where top-left=(RED), top-right=(GREEN), bottom-left=(BLUE), bottom-right=(YELLOW)
        fun makeSensorBitmap(): Bitmap = Bitmap.createBitmap(4, 2, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.WHITE)
            setPixel(0, 0, Color.RED)
            setPixel(3, 0, Color.GREEN)
            setPixel(0, 1, Color.BLUE)
            setPixel(3, 1, Color.YELLOW)
        }

        // Rotate 90 CW -> 2x4 upright: top-left becomes BLUE (0,1), top-right becomes RED (0,0)
        val unmirrored = com.example.camera.PhotoProcessingPipeline.applyOrientationAndMirror(
            src = makeSensorBitmap(),
            exifOrientation = android.media.ExifInterface.ORIENTATION_ROTATE_90,
            mirror = false
        )
        assertEquals(2, unmirrored.width)
        assertEquals(4, unmirrored.height)
        assertEquals(Color.BLUE, unmirrored.getPixel(0, 0))
        assertEquals(Color.RED, unmirrored.getPixel(1, 0))

        // Rotate 90 CW + mirror -> still 2x4 upright (NOT sideways!), left & right swapped
        val mirrored = com.example.camera.PhotoProcessingPipeline.applyOrientationAndMirror(
            src = makeSensorBitmap(),
            exifOrientation = android.media.ExifInterface.ORIENTATION_ROTATE_90,
            mirror = true
        )
        assertEquals(2, mirrored.width)
        assertEquals(4, mirrored.height)
        assertEquals(Color.RED, mirrored.getPixel(0, 0))
        assertEquals(Color.BLUE, mirrored.getPixel(1, 0))

        // Undefined EXIF orientation falls back to ImageProxy rotationDegrees
        val fallback = com.example.camera.PhotoProcessingPipeline.applyOrientationAndMirror(
            src = makeSensorBitmap(),
            exifOrientation = android.media.ExifInterface.ORIENTATION_UNDEFINED,
            mirror = true,
            fallbackRotationDegrees = 270
        )
        assertEquals(2, fallback.width)
        assertEquals(4, fallback.height)
        assertEquals(Color.YELLOW, fallback.getPixel(0, 0))
        assertEquals(Color.GREEN, fallback.getPixel(1, 0))
    }
}
