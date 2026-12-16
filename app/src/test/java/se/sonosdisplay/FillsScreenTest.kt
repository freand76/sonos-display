package se.sonosdisplay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which images fill the screen, cropped, and which are shown whole. */
class FillsScreenTest {

    @Test
    fun landscapePhotosFillALandscapeScreen() {
        assertTrue(Bitmaps.fillsScreen(1280, 800, 1280, 800))
        assertTrue(Bitmaps.fillsScreen(4000, 3000, 1280, 800)) // 4:3
        assertTrue(Bitmaps.fillsScreen(6000, 4000, 1280, 800)) // 3:2
        assertTrue(Bitmaps.fillsScreen(1920, 1080, 1280, 800)) // 16:9
    }

    @Test
    fun portraitAndSquarePhotosAreShownWhole() {
        assertFalse(Bitmaps.fillsScreen(3000, 4000, 1280, 800))
        assertFalse(Bitmaps.fillsScreen(1080, 1920, 1280, 800))
        assertFalse(Bitmaps.fillsScreen(1000, 1000, 1280, 800))
    }

    @Test
    fun aPortraitScreenTurnsItAround() {
        assertTrue(Bitmaps.fillsScreen(3000, 4000, 800, 1280))
        assertFalse(Bitmaps.fillsScreen(4000, 3000, 800, 1280))
    }

    @Test
    fun panoramasAreShownWhole() {
        assertFalse(Bitmaps.fillsScreen(6000, 2000, 1280, 800))
    }
}
