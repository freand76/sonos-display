package se.sonosdisplay.sonos

/**
 * A room as the rooms panel shows it.
 *
 * @property uuid id of the room's visible speaker.
 * @property ip that speaker's IP address; for a stereo pair, its main speaker.
 * @property inGroup true when it plays in the followed room's group.
 * @property followed true for the room the frame follows.
 * @property leads true when it is its group's coordinator.
 */
data class PanelRoom(
    val uuid: String,
    val name: String,
    val ip: String,
    val inGroup: Boolean,
    val followed: Boolean,
    val leads: Boolean,
)

/**
 * The followed room's group and the household's other rooms.
 *
 * @property coordinatorUuid the followed room's group coordinator; null when the room is not found.
 * @property rooms the followed room first, then the others by name.
 */
data class RoomsState(
    val coordinatorUuid: String?,
    val coordinatorIp: String?,
    val rooms: List<PanelRoom>,
) {
    /** The rooms that play in the followed room's group. */
    val members: List<PanelRoom> get() = rooms.filter { it.inGroup }
}

/** A change to the followed room's group. */
sealed class GroupChange {
    /** The room at [ip] joins the group led by [coordinatorUuid]. */
    data class Join(val ip: String, val coordinatorUuid: String) : GroupChange()

    /** The room at [ip] leaves its group. */
    data class Leave(val ip: String) : GroupChange()
}

/** Which rooms play with the followed room, and how to bring rooms in or out of its group. */
object RoomGroups {
    /**
     * The rooms of [groups], seen from the room [followedUuid]. A stereo pair
     * or home theatre is one room, its visible speaker; bridges are left out.
     */
    fun state(groups: List<ZoneGroup>, followedUuid: String?): RoomsState {
        val followedGroup = groups.firstOrNull { g -> g.members.any { it.uuid == followedUuid } }
        val rooms = groups.flatMap { group ->
            group.members.filterNot { it.invisible || it.bridge }.distinctBy { it.name }.map { member ->
                PanelRoom(
                    uuid = member.uuid,
                    name = member.name,
                    ip = member.ip,
                    inGroup = group === followedGroup,
                    followed = member.uuid == followedUuid,
                    leads = member.uuid == group.coordinatorUuid,
                )
            }
        }.distinctBy { it.uuid }
        return RoomsState(
            coordinatorUuid = followedGroup?.coordinator?.uuid,
            coordinatorIp = followedGroup?.coordinator?.ip,
            rooms = rooms.sortedWith(compareBy({ !it.followed }, { it.name.lowercase() })),
        )
    }

    /**
     * What brings room [uuid] into the followed room's group when [join], or
     * takes it out; null when it already is where asked, when it is the
     * followed room itself, or when the group is not known.
     */
    fun change(state: RoomsState, uuid: String, join: Boolean): GroupChange? {
        val room = state.rooms.firstOrNull { it.uuid == uuid } ?: return null
        if (room.followed || room.inGroup == join) return null
        if (!join) return GroupChange.Leave(room.ip)
        val coordinator = state.coordinatorUuid ?: return null
        return GroupChange.Join(room.ip, coordinator)
    }

    /** [state] as it will be once room [uuid] has joined, or left, the group: shown before the speakers confirm it. */
    fun expected(state: RoomsState, uuid: String, join: Boolean): RoomsState = state.copy(
        rooms = state.rooms.map { if (it.uuid == uuid && !it.followed) it.copy(inGroup = join) else it },
    )
}
