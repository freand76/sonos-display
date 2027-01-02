package se.sonosdisplay.sonos

/**
 * How a group's volume and its rooms' follow each other, as the speakers
 * work it out. Measured on speakers, so the sliders can show it at once.
 */
object GroupVolume {
    /** The volume of a group whose rooms play at [rooms]: their average, rounded down; null for no rooms. */
    fun of(rooms: Collection<Int>): Int? = if (rooms.isEmpty()) null else rooms.sum() / rooms.size

    /**
     * The rooms' volumes once a group whose rooms played at [start] is set
     * to [group]: down, each keeps its share of the group's volume; up, its
     * share of what is left to 100.
     */
    fun <K> rooms(start: Map<K, Int>, group: Int): Map<K, Int> {
        if (start.isEmpty()) return start
        val from = start.values.average()
        return start.mapValues { (_, volume) ->
            val to = if (group < from) volume * group / from else 100 - (100 - volume) * (100.0 - group) / (100 - from)
            // A group already at 100 has nothing left to share.
            if (to.isNaN()) volume else Math.round(to).toInt().coerceIn(0, 100)
        }
    }
}
