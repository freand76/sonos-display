package se.sonosdisplay.sonos

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import se.sonosdisplay.Prefs
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/** Polls the selected room's group coordinator and reports on the main thread. */
class PlaybackMonitor(
    private val context: Context,
    private val prefs: Prefs,
    private val listener: Listener,
) {
    fun interface Listener {
        fun onPlaybackUpdate(update: Update)
    }

    data class Update(
        val roomName: String?,
        val state: TransportState,
        val track: Track?,
        val reachable: Boolean,
    )

    /** Visible speakers from the latest group state; used for library browsing too. */
    @Volatile
    var knownSpeakerIps: List<String> = emptyList()
        private set

    private val main = Handler(Looper.getMainLooper())
    private var executor: ScheduledExecutorService? = null
    private var groups: List<ZoneGroup> = emptyList()
    private var groupsFetchedAt = 0L
    private var failures = 0
    private var stationUri: String? = null
    private var station: MediaInfo? = null
    private var stationFetchedAt = 0L

    fun start() {
        if (executor != null) return
        executor = Executors.newSingleThreadScheduledExecutor().also {
            it.scheduleWithFixedDelay({ safeTick() }, 0, POLL_SEC, TimeUnit.SECONDS)
        }
    }

    fun stop() {
        executor?.shutdownNow()
        executor = null
    }

    private fun safeTick() {
        // An exception escaping a scheduled task would cancel all future runs.
        try {
            tick()
        } catch (t: Throwable) {
            Log.w(TAG, "poll failed", t)
        }
    }

    private fun tick() {
        val uuid = prefs.roomUuid
        try {
            if (groups.isEmpty() || SystemClock.elapsedRealtime() - groupsFetchedAt > GROUPS_MAX_AGE_MS) {
                refreshGroups()
            }
            if (uuid == null) {
                post(Update(null, TransportState.UNKNOWN, null, reachable = true))
                return
            }
            val result = try {
                poll(uuid)
            } catch (e: StaleGroups) {
                // The room joined or left a group since the last refresh.
                refreshGroups()
                poll(uuid)
            }
            val (roomName, track, state) = result
            failures = 0
            post(Update(roomName, state, track, reachable = true))
        } catch (e: IOException) {
            failures++
            Log.i(TAG, "Sonos unreachable ($failures): ${e.message}")
            if (failures >= 3) groups = emptyList() // re-resolve, the IP may have changed
            post(Update(prefs.roomName, TransportState.UNKNOWN, null, reachable = failures < 3))
        }
    }

    /**
     * Room name, track (null when stopped) and state, read from the room's
     * group coordinator. Throws [StaleGroups] when the cached groups no longer
     * match what the speakers report.
     */
    private fun poll(uuid: String): Triple<String, Track?, TransportState> {
        val group = groups.firstOrNull { g -> g.members.any { it.uuid == uuid } }
            ?: throw StaleGroups()
        val coordinator = group.coordinator ?: throw StaleGroups()
        val member = group.members.first { it.uuid == uuid }
        if (coordinator.uuid != uuid) {
            // Grouped: check the room still follows this coordinator.
            val memberUri = SonosApi.positionInfo(member.ip).trackUri
            if (!memberUri.startsWith(GROUP_MEMBER_URI + coordinator.uuid)) throw StaleGroups()
        }
        val state = SonosApi.transportState(coordinator.ip)
        var track: Track? = null
        if (state != TransportState.STOPPED && state != TransportState.UNKNOWN) {
            val raw = SonosApi.positionInfo(coordinator.ip)
            // A coordinator that itself points elsewhere means the room joined another group.
            if (raw.trackUri.startsWith(GROUP_MEMBER_URI)) throw StaleGroups()
            track = if (raw.isStream) withStation(raw, coordinator.ip) else raw
        }
        return Triple(member.name, track, state)
    }

    private class StaleGroups : IOException("cached zone groups are out of date")

    /**
     * Adds the station name and logo to a stream. Re-read now and then, since
     * right after a source change the media info can still describe the old one.
     */
    private fun withStation(track: Track, ip: String): Track {
        val now = SystemClock.elapsedRealtime()
        if (stationUri != track.trackUri || now - stationFetchedAt > STATION_MAX_AGE_MS) {
            stationUri = track.trackUri
            stationFetchedAt = now
            station = runCatching { SonosApi.mediaInfo(ip) }.getOrNull()
        }
        val name = station?.title
        return track.copy(
            // Without "now playing" text the station name is the title.
            title = track.title ?: name,
            album = listOfNotNull(name?.takeIf { it != track.title }, track.album)
                .joinToString(" · ").ifEmpty { null },
            artUrl = station?.artUrl,
        )
    }

    private fun refreshGroups() {
        val candidates = LinkedHashSet<String>()
        prefs.lastSpeakerIp?.let { candidates += it }
        candidates += knownSpeakerIps
        if (candidates.any { tryGroups(it) }) return
        if (SonosDiscovery.discover(context).any { tryGroups(it) }) return
        throw IOException("no Sonos speakers found")
    }

    private fun tryGroups(ip: String): Boolean = try {
        groups = SonosApi.zoneGroups(ip)
        groupsFetchedAt = SystemClock.elapsedRealtime()
        knownSpeakerIps = groups.flatMap { it.members }.filterNot { it.invisible }.map { it.ip }
        prefs.lastSpeakerIp = ip
        true
    } catch (e: IOException) {
        false
    }

    private fun post(update: Update) {
        main.post { if (executor != null) listener.onPlaybackUpdate(update) }
    }

    companion object {
        private const val TAG = "PlaybackMonitor"
        private const val POLL_SEC = 2L
        private const val GROUPS_MAX_AGE_MS = 30_000L
        private const val STATION_MAX_AGE_MS = 20_000L

        /** Track URI of a group member: "x-rincon:<coordinator UUID>". */
        private const val GROUP_MEMBER_URI = "x-rincon:"
    }
}
