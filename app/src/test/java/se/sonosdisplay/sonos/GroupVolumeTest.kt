package se.sonosdisplay.sonos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The expected volumes are those two real speakers in a group answered with. */
class GroupVolumeTest {
    private fun set(a: Int, b: Int, group: Int): Pair<Int, Int> =
        GroupVolume.rooms(mapOf("a" to a, "b" to b), group).let { it.getValue("a") to it.getValue("b") }

    @Test
    fun groupVolumeIsTheAverageRoundedDown() {
        assertEquals(22, GroupVolume.of(listOf(31, 14)))
        assertEquals(17, GroupVolume.of(listOf(5, 30)))
        assertEquals(0, GroupVolume.of(listOf(0, 0)))
        assertNull(GroupVolume.of(emptyList()))
    }

    @Test
    fun turnedDownTheRoomsKeepTheirProportion() {
        assertEquals(7 to 3, set(31, 14, 5))
        assertEquals(17 to 7, set(31, 14, 12))
        assertEquals(3 to 21, set(5, 30, 12))
        assertEquals(37 to 9, set(40, 10, 23))
        assertEquals(10 to 0, set(20, 0, 5))
        assertEquals(0 to 0, set(31, 14, 0))
    }

    @Test
    fun turnedUpTheRoomsShareWhatIsLeft() {
        assertEquals(31 to 15, set(31, 14, 23))
        assertEquals(51 to 39, set(31, 14, 45))
        assertEquals(56 to 34, set(40, 10, 45))
        assertEquals(37 to 53, set(5, 30, 45))
        assertEquals(22 to 2, set(20, 0, 12))
        assertEquals(20 to 20, set(15, 16, 20))
        assertEquals(30 to 30, set(0, 0, 30))
    }

    @Test
    fun theEndsOfTheScaleHold() {
        assertEquals(100 to 100, set(31, 14, 100))
        assertEquals(100 to 100, set(100, 100, 100))
        assertEquals(50 to 50, set(100, 100, 50))
        assertEquals(emptyMap<String, Int>(), GroupVolume.rooms(emptyMap<String, Int>(), 40))
    }
}
