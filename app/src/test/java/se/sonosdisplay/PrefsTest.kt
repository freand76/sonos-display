package se.sonosdisplay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrefsTest {

    private fun hm(hour: Int, minute: Int = 0) = hour * 60 + minute

    @Test
    fun offHoursWithinADay() {
        assertTrue(Prefs.inOffHours(hm(13), hm(12), hm(14)))
        assertTrue(Prefs.inOffHours(hm(12), hm(12), hm(14)))
        assertFalse(Prefs.inOffHours(hm(14), hm(12), hm(14)))
        assertFalse(Prefs.inOffHours(hm(11, 59), hm(12), hm(14)))
    }

    @Test
    fun offHoursOverMidnight() {
        assertTrue(Prefs.inOffHours(hm(23), hm(22), hm(7)))
        assertTrue(Prefs.inOffHours(hm(3), hm(22), hm(7)))
        assertFalse(Prefs.inOffHours(hm(7), hm(22), hm(7)))
        assertFalse(Prefs.inOffHours(hm(12), hm(22), hm(7)))
    }

    @Test
    fun noOffHoursWhenStartIsEnd() {
        assertFalse(Prefs.inOffHours(hm(22), hm(22), hm(22)))
    }
}
