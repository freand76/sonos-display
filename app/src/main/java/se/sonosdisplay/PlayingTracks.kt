package se.sonosdisplay

import android.app.Activity
import android.os.Handler
import android.view.View
import android.widget.TextView
import se.sonosdisplay.sonos.AlbumTrack
import se.sonosdisplay.sonos.PlaybackMonitor
import se.sonosdisplay.sonos.SonosApi
import se.sonosdisplay.sonos.Track

/**
 * The playing album's tracks on the now-playing screen: the list over the
 * cover, opened by the button on it, and the album's queue tracks, read once
 * for each album, for "track 3 of 12" and to tell when the album has ended.
 *
 * @param currentTrack the track playing now.
 * @param onScreen true while the now-playing screen is shown.
 * @param showControls shows the playback controls, which stay while the list is open.
 * @param onRunRead called when the album's tracks were read, to show its track number.
 * @param onPick plays the chosen queue track; the list has closed.
 */
class PlayingTracks(
    activity: Activity,
    private val monitor: PlaybackMonitor,
    private val handler: Handler,
    private val busy: Busy,
    private val currentTrack: () -> Track?,
    private val onScreen: () -> Boolean,
    private val showControls: (Boolean) -> Unit,
    private val onRunRead: () -> Unit,
    private val onPick: (AlbumTrack) -> Unit,
) {
    private val res = activity.resources
    private val panel: View = activity.findViewById(R.id.playingTracksPanel)
    private val title: TextView = activity.findViewById(R.id.playingTracksTitle)
    private val button: View = activity.findViewById(R.id.playingTracksButton)
    private val list = TrackList(activity.findViewById(R.id.playingTracks)) {
        close()
        onPick(it)
    }

    /** True while the list shows over the cover. */
    var isOpen = false
        private set

    /** The queue tracks of the playing album, as last read. */
    var run: List<AlbumTrack> = emptyList()
        private set

    /** Counts lists asked for, so a late one is dropped. */
    private var serial = 0
    /** The queue track the list was last matched to. */
    private var shownNumber = 0
    /** The queue track and file [run] was last read for. */
    private var runAsked: String? = null

    /** Closes the list when nobody uses it. */
    private val autoClose = Runnable { close() }

    init {
        button.setOnClickListener { if (isOpen) close() else open() }
    }

    /** Reads the playing album's tracks from the queue and shows them over the cover. */
    fun open() {
        val track = currentTrack()?.takeIf { QueueAlbum.canChooseTrack(it) } ?: return
        val number = track.queueNumber
        val asked = ++serial
        shownNumber = number
        if (QueueAlbum.indexOf(run, track) >= 0) return show(run, number)
        monitor.control({ SonosApi.queueAlbumTracks(it, number) }, busy.begin()) { tracks ->
            if (asked != serial || !onScreen() || tracks.isEmpty()) return@control
            show(tracks, currentTrack()?.queueNumber ?: number)
        }
    }

    /** Shows [tracks] over the cover, marking queue track [now]. */
    private fun show(tracks: List<AlbumTrack>, now: Int) {
        run = tracks
        list.setTracks(tracks, tracks.indexOfFirst { it.queueNumber == now })
        title.text = tracks.first().album
        if (!isOpen) {
            isOpen = true
            fade(panel, true)
            // The controls, with the button that closes the list, stay while it is open.
            showControls(true)
        }
        touched()
    }

    /** Hides the list; the controls then stay a while when [keepControls]. */
    fun close(keepControls: Boolean = true) {
        handler.removeCallbacks(autoClose)
        serial++
        if (!isOpen) return
        isOpen = false
        if (keepControls) {
            fade(panel, false)
            showControls(true)
        } else {
            panel.animate().cancel()
            panel.visibility = View.GONE
        }
    }

    /** Keeps the open list a while longer, as it is used. */
    fun touched() {
        if (!isOpen) return
        handler.removeCallbacks(autoClose)
        handler.postDelayed(autoClose, SHOWN_MS)
    }

    /** Shows the button that opens the list when [show] and a track can be chosen. */
    fun showButton(show: Boolean, animate: Boolean) {
        val visible = show && QueueAlbum.canChooseTrack(currentTrack())
        if (animate) {
            fade(button, visible)
        } else {
            button.animate().cancel()
            button.alpha = 1f
            button.visibility = if (visible) View.VISIBLE else View.GONE
        }
    }

    /** Reads the album's queue tracks once for each album that [track] starts. */
    fun readRun(track: Track) {
        if (!QueueAlbum.canChooseTrack(track) || QueueAlbum.indexOf(run, track) >= 0) return
        val key = "${track.queueNumber} ${track.trackUri}"
        if (key == runAsked) return
        runAsked = key
        monitor.control({ SonosApi.queueAlbumTracks(it, track.queueNumber) }) { tracks ->
            if (key != runAsked) return@control
            run = tracks
            onRunRead()
        }
    }

    /** Follows [track] in the open list, reading the list again for another album. */
    fun follow(track: Track) {
        if (!isOpen) return
        if (!QueueAlbum.canChooseTrack(track)) return close()
        if (track.queueNumber == shownNumber) return
        shownNumber = track.queueNumber
        val index = list.tracks.indexOfFirst { it.queueNumber == track.queueNumber }
        list.setCurrent(index)
        // Another album: its tracks replace the list.
        if (index < 0) open()
    }

    /** The album line on the now-playing screen: with "track 3 of 12" when the album's tracks are known. */
    fun albumLine(track: Track): String? {
        val i = QueueAlbum.indexOf(run, track)
        if (!QueueAlbum.canChooseTrack(track) || i < 0 || run.size < 2) return track.album
        val album = track.album
        return if (album.isNullOrBlank()) res.getString(R.string.track_of, i + 1, run.size)
        else res.getString(R.string.album_track_of, album, i + 1, run.size)
    }

    /** True when [track], stopping now, was the end of the album: it played through. */
    fun playedThrough(track: Track) = QueueAlbum.playedThrough(run, track, END_MARGIN_SEC)

    private companion object {
        const val SHOWN_MS = 30_000L // the list closes after this without a touch
        const val END_MARGIN_SEC = 8 // an album stopping this close to its last track's end has played through
    }
}
