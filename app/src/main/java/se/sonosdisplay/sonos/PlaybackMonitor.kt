package se.sonosdisplay.sonos

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import se.sonosdisplay.Household
import se.sonosdisplay.Prefs
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * Polls the selected room's group coordinator every few seconds and reports
 * the playback state to [listener] on the main thread.
 */
class PlaybackMonitor(
    private val context: Context,
    private val prefs: Prefs,
    private val listener: Listener,
) {
    /** Receives playback updates on the main thread. */
    fun interface Listener {
        /** Called after every poll. */
        fun onPlaybackUpdate(update: Update)
    }

    /**
     * One poll result.
     *
     * @property roomName the selected room.
     * @property track the playing track; null when stopped or unknown.
     * @property reachable false after repeated failures to reach the speakers.
     */
    data class Update(
        val roomName: String?,
        val state: TransportState,
        val track: Track?,
        val reachable: Boolean,
    )

    /** IP addresses of the visible speakers in the latest group state. */
    @Volatile
    var knownSpeakerIps: List<String> = emptyList()
        private set

    /** IP address of the selected room's group coordinator, once a poll has found it. */
    @Volatile
    var coordinatorIp: String? = null
        private set

    /** Id of the selected room's group coordinator, once a poll has found it. */
    @Volatile
    var coordinatorUuid: String? = null
        private set

    private val main = Handler(Looper.getMainLooper())
    private var executor: ScheduledExecutorService? = null
    private var groups: List<ZoneGroup> = emptyList()
    @Volatile
    private var groupsFetchedAt = 0L
    private var failures = 0
    private var stationUri: String? = null
    private var station: MediaInfo? = null
    private var stationFetchedAt = 0L
    /** The speaker and track whose source was last read, and whether that was the queue. */
    private var sourceKey: String? = null
    private var fromQueue = false

    /** The room whose Sonos system was checked, and the one last tried with the time of it. */
    @Volatile
    private var checkedRoom: String? = null
    private var triedRoom: String? = null
    private var checkTriedAt = 0L

    /** Starts polling; does nothing if already started. */
    fun start() {
        if (executor != null) return
        executor = Executors.newSingleThreadScheduledExecutor().also {
            it.scheduleWithFixedDelay({ safeTick() }, 0, POLL_SEC, TimeUnit.SECONDS)
        }
    }

    /** Stops polling. Updates still queued are dropped. */
    fun stop() {
        executor?.shutdownNow()
        executor = null
    }

    /**
     * Runs [command] against the group coordinator between polls, then polls
     * at once. [onDone] gets the command's result on the main thread; nothing
     * happens when the speaker cannot be reached or polling has stopped.
     * [onEnd] is called on the main thread once the command has run, failed
     * or been skipped.
     */
    fun <T> control(command: (String) -> T, onEnd: () -> Unit = {}, onDone: (T) -> Unit = {}) {
        val ex = executor ?: return onEnd()
        ex.execute {
            val ip = coordinatorIp
            try {
                if (ip != null) {
                    val result = command(ip)
                    main.post { if (executor != null) onDone(result) }
                }
            } catch (e: Exception) {
                Log.i(TAG, "control failed: $e")
            } finally {
                main.post(onEnd)
            }
            safeTick()
        }
    }

    /** Counts [groupsChanged] calls, so groups read while one came are not taken as current. */
    @Volatile
    private var groupChanges = 0

    /** Reads the zone groups again at the next poll, as a room joined or left one. */
    fun groupsChanged() {
        groupChanges++
        groupsFetchedAt = 0L
    }

    /** Runs one poll and logs any exception. */
    private fun safeTick() {
        try {
            tick()
        } catch (t: Throwable) {
            Log.w(TAG, "poll failed", t)
        }
    }

    /** Refreshes the groups when old, polls the selected room and posts the result. */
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
                refreshGroups()
                poll(uuid)
            }
            val (roomName, track, state) = result
            failures = 0
            post(Update(roomName, state, track, reachable = true))
        } catch (e: IOException) {
            failures++
            Log.i(TAG, "Sonos unreachable ($failures): ${e.message}")
            if (failures >= 3) {
                groups = emptyList()
                // It may come back on another network.
                checkedRoom = null
            }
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
            val memberUri = SonosApi.positionInfo(member.ip).trackUri
            if (!memberUri.startsWith(GROUP_MEMBER_URI + coordinator.uuid)) throw StaleGroups()
        }
        coordinatorIp = coordinator.ip
        coordinatorUuid = coordinator.uuid
        checkHousehold(uuid, member.ip)
        val state = SonosApi.transportState(coordinator.ip)
        var track: Track? = null
        if (state != TransportState.STOPPED && state != TransportState.UNKNOWN) {
            val raw = SonosApi.positionInfo(coordinator.ip)
            if (raw.trackUri.startsWith(GROUP_MEMBER_URI)) throw StaleGroups()
            track = if (raw.isStream) withStation(raw, coordinator.ip) else withSource(raw, coordinator.ip)
        }
        return Triple(member.name, track, state)
    }

    /** Checks in the background, once for each room followed, whether it is in another Sonos system than before. */
    private fun checkHousehold(uuid: String, ip: String) {
        val now = SystemClock.elapsedRealtime()
        if (checkedRoom == uuid || triedRoom == uuid && now - checkTriedAt < CHECK_RETRY_MS) return
        triedRoom = uuid
        checkTriedAt = now
        Thread({
            try {
                if (Household.check(context, ip)) checkedRoom = uuid
            } catch (e: Exception) {
                Log.i(TAG, "Sonos system not checked: ${e.message}")
            }
        }, "household").apply { isDaemon = true }.start()
    }

    /** The cached zone groups no longer match the speakers. */
    private class StaleGroups : IOException("cached zone groups are out of date")

    /**
     * Adds the station name and logo to a stream: the station name becomes the
     * title when there is none, and is shown with the programme as the album.
     * A song's own cover is kept in place of the logo.
     * The station is read again for a new stream and every 20 seconds.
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
            title = track.title ?: name,
            album = listOfNotNull(name?.takeIf { it != track.title }, track.album)
                .joinToString(" · ").ifEmpty { null },
        ).withStationArt(station?.artUrl)
    }

    /** Marks whether [track] plays from the queue; the source is read again for each new track or speaker. */
    private fun withSource(track: Track, ip: String): Track {
        val key = "$ip ${track.trackUri}"
        if (sourceKey != key) {
            fromQueue = SonosApi.mediaInfo(ip).uri?.startsWith(QUEUE_URI) == true
            sourceKey = key
        }
        return track.copy(fromQueue = fromQueue)
    }

    /**
     * Reads the zone groups from the last speaker that answered, then the other
     * known speakers, then speakers found by discovery.
     */
    private fun refreshGroups() {
        val candidates = LinkedHashSet<String>()
        prefs.lastSpeakerIp?.let { candidates += it }
        candidates += knownSpeakerIps
        if (candidates.any { tryGroups(it) }) return
        if (SonosDiscovery.discover(context).any { tryGroups(it) }) return
        throw IOException("no Sonos speakers found")
    }

    /** Reads the zone groups from [ip]; false if it does not answer. */
    private fun tryGroups(ip: String): Boolean = try {
        val changes = groupChanges
        groups = SonosApi.zoneGroups(ip)
        // Groups read across a change may be the old ones: read them again at the next poll.
        groupsFetchedAt = if (changes == groupChanges) SystemClock.elapsedRealtime() else 0L
        knownSpeakerIps = groups.flatMap { it.members }.filterNot { it.invisible }.map { it.ip }
        prefs.lastSpeakerIp = ip
        true
    } catch (e: IOException) {
        false
    }

    /** Delivers [update] on the main thread unless polling has stopped. */
    private fun post(update: Update) {
        main.post { if (executor != null) listener.onPlaybackUpdate(update) }
    }

    companion object {
        private const val TAG = "PlaybackMonitor"
        private const val POLL_SEC = 2L // poll interval
        private const val GROUPS_MAX_AGE_MS = 30_000L // re-read the zone groups after this
        private const val STATION_MAX_AGE_MS = 20_000L // re-read the station after this

        private const val CHECK_RETRY_MS = 30_000L // ask for the Sonos system again after this

        /** Track URI of a group member: "x-rincon:<coordinator UUID>". */
        private const val GROUP_MEMBER_URI = "x-rincon:"

        /** Source URI while the queue plays: "x-rincon-queue:<coordinator UUID>#0". */
        private const val QUEUE_URI = "x-rincon-queue:"
    }
}
