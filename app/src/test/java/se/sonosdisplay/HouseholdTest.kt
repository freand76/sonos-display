package se.sonosdisplay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HouseholdTest {
    @Test
    fun `the first system seen is no move`() = assertFalse(Household.moved(null, "Sonos_a"))

    @Test
    fun `the same system is no move`() = assertFalse(Household.moved("Sonos_a", "Sonos_a"))

    @Test
    fun `another system is a move`() = assertTrue(Household.moved("Sonos_a", "Sonos_b"))
}
