package se.sonosdisplay.sonos

import android.content.Context

/**
 * A visible room and the group it plays in.
 *
 * @property uuid id of the room's visible speaker.
 * @property ip the speaker's IP address.
 * @property groupedWith names of the other rooms in its group.
 * @property state the group's playback state.
 */
data class Room(
    val uuid: String,
    val name: String,
    val ip: String,
    val groupedWith: List<String>,
    val state: TransportState,
)

/** Lists the rooms of the Sonos household. */
object RoomFinder {
    /**
     * Blocking: asks [lastSpeakerIp], then the speakers found by discovery,
     * for the zone groups, and returns the visible rooms sorted by name.
     * Empty when no speaker answers.
     */
    fun find(context: Context, lastSpeakerIp: String?): List<Room> {
        val ips = LinkedHashSet<String>()
        lastSpeakerIp?.let { ips += it }
        ips += SonosDiscovery.discover(context)
        val groups = ips.firstNotNullOfOrNull { ip -> runCatching { SonosApi.zoneGroups(ip) }.getOrNull() }
            ?: return emptyList()
        val result = ArrayList<Room>()
        for (group in groups) {
            val coordinator = group.coordinator ?: continue
            val state = runCatching { SonosApi.transportState(coordinator.ip) }.getOrDefault(TransportState.UNKNOWN)
            val visible = group.members.filterNot { it.invisible || it.bridge }.distinctBy { it.name }
            for (member in visible) {
                val others = visible.filter { it.name != member.name }.map { it.name }
                result += Room(member.uuid, member.name, member.ip, others, state)
            }
        }
        return result.sortedBy { it.name }
    }
}
