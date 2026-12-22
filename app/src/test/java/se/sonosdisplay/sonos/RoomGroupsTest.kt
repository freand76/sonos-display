package se.sonosdisplay.sonos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomGroupsTest {

    private fun member(uuid: String, name: String, invisible: Boolean = false, bridge: Boolean = false) =
        Member(uuid, name, "10.0.0.${uuid.last().code}", invisible, bridge)

    /** Kitchen leads Living room; the stereo pair Basement and a bridge are alone. */
    private val groups = listOf(
        ZoneGroup("K", listOf(member("K", "Kitchen"), member("L", "Living room"))),
        ZoneGroup("B", listOf(member("B", "Basement"), member("C", "Basement", invisible = true))),
        ZoneGroup("X", listOf(member("X", "Bridge", bridge = true))),
    )

    @Test
    fun listsTheFollowedRoomFirstThenTheOthersByName() {
        val state = RoomGroups.state(groups, followedUuid = "L")
        assertEquals(listOf("Living room", "Basement", "Kitchen"), state.rooms.map { it.name })
        assertTrue(state.rooms.first().followed)
    }

    @Test
    fun marksTheFollowedRoomsGroupAndItsLeader() {
        val state = RoomGroups.state(groups, followedUuid = "L")
        assertEquals("K", state.coordinatorUuid)
        assertEquals("10.0.0.${'K'.code}", state.coordinatorIp)
        assertEquals(listOf("Living room", "Kitchen"), state.members.map { it.name })
        assertTrue(state.rooms.single { it.uuid == "K" }.leads)
        assertFalse(state.rooms.single { it.uuid == "L" }.leads)
    }

    @Test
    fun showsAStereoPairAsOneRoomAndLeavesBridgesOut() {
        val state = RoomGroups.state(groups, followedUuid = "K")
        assertEquals(listOf("B"), state.rooms.filter { it.name == "Basement" }.map { it.uuid })
        assertTrue(state.rooms.none { it.name == "Bridge" })
    }

    @Test
    fun withoutAFollowedRoomNothingIsInTheGroup() {
        val state = RoomGroups.state(groups, followedUuid = null)
        assertNull(state.coordinatorUuid)
        assertTrue(state.members.isEmpty())
        assertNull(RoomGroups.change(state, "B", join = true))
    }

    @Test
    fun joiningSendsTheRoomToTheGroupsLeader() {
        val state = RoomGroups.state(groups, followedUuid = "L")
        assertEquals(GroupChange.Join("10.0.0.${'B'.code}", "K"), RoomGroups.change(state, "B", join = true))
    }

    @Test
    fun leavingTakesOutTheRoomEvenWhenItLeads() {
        val state = RoomGroups.state(groups, followedUuid = "L")
        assertEquals(GroupChange.Leave("10.0.0.${'K'.code}"), RoomGroups.change(state, "K", join = false))
    }

    @Test
    fun nothingChangesForTheFollowedRoomOrARoomAlreadyThere() {
        val state = RoomGroups.state(groups, followedUuid = "L")
        assertNull(RoomGroups.change(state, "L", join = false))
        assertNull(RoomGroups.change(state, "K", join = true))
        assertNull(RoomGroups.change(state, "B", join = false))
        assertNull(RoomGroups.change(state, "nobody", join = true))
    }

    @Test
    fun expectedStateShowsTheChangeButNeverDropsTheFollowedRoom() {
        val state = RoomGroups.state(groups, followedUuid = "L")
        val joined = RoomGroups.expected(state, "B", join = true)
        assertEquals(setOf("L", "K", "B"), joined.members.map { it.uuid }.toSet())
        val kept = RoomGroups.expected(state, "L", join = false)
        assertTrue(kept.rooms.single { it.uuid == "L" }.inGroup)
    }

    @Test
    fun readsBridgesFromTheZoneGroupState() {
        val xml = "<ZoneGroupState><ZoneGroups><ZoneGroup Coordinator=\"RINCON_X\" ID=\"g\">" +
            "<ZoneGroupMember UUID=\"RINCON_X\" Location=\"http://10.0.0.9:1400/xml/device_description.xml\" " +
            "ZoneName=\"Boost\" IsZoneBridge=\"1\"/></ZoneGroup></ZoneGroups></ZoneGroupState>"
        assertTrue(SonosApi.parseZoneGroups(xml).single().members.single().bridge)
    }
}
