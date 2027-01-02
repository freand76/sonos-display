package se.sonosdisplay

import android.app.Activity
import android.graphics.Bitmap
import android.os.Handler
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import se.sonosdisplay.sonos.AlbumKind
import se.sonosdisplay.sonos.AlbumTrack
import se.sonosdisplay.sonos.LibraryAlbum
import se.sonosdisplay.sonos.PlaybackMonitor
import se.sonosdisplay.sonos.SonosApi
import se.sonosdisplay.sonos.Track

/** An album that played to its end, with its queue tracks, offered to be played again. */
class FinishedAlbum(val album: String?, val artist: String?, val cover: Bitmap?, val tracks: List<AlbumTrack>)

/**
 * The card over the idle cover that offers to play its album, from the
 * start or from one of its tracks, or to play a finished album again. Its
 * lower row offers what the room would resume, or the way back to what it
 * plays. It closes when nobody answers it.
 *
 * @param onPlayAlbum plays the album from the track whose file is the given URI, or from the start.
 * @param onPlayQueue plays the finished album, still in the queue, from the given queue track.
 * @param onContinue resumes the room, or returns to what it plays.
 * @param onCancel called when the prompt is turned down: its close button, a tap beside it or Back; not when nobody answers.
 * @param onAnother shows another album.
 * @param onBrowse opens the album grid.
 * @param onArtist opens the artist's albums.
 */
class PlayPrompt(
    activity: Activity,
    private val prefs: Prefs,
    private val monitor: PlaybackMonitor,
    private val handler: Handler,
    private val busy: Busy,
    private val onPlayAlbum: (LibraryAlbum?, String?) -> Unit,
    private val onPlayQueue: (Int) -> Unit,
    private val onContinue: () -> Unit,
    private val onCancel: () -> Unit,
    private val onAnother: () -> Unit,
    private val onBrowse: () -> Unit,
    private val onArtist: (String) -> Unit,
) {
    private val res = activity.resources
    private val prompt: View = activity.findViewById(R.id.playPrompt)
    private val info: View = activity.findViewById(R.id.promptInfo)
    private val tracksPanel: View = activity.findViewById(R.id.promptTracksPanel)
    private val label: TextView = activity.findViewById(R.id.promptLabel)
    private val albumView: TextView = activity.findViewById(R.id.promptAlbum)
    private val artistView: TextView = activity.findViewById(R.id.promptArtist)
    private val roomView: TextView = activity.findViewById(R.id.promptRoom)
    private val coverView: ImageView = activity.findViewById(R.id.promptCover)
    private val playButton: View = activity.findViewById(R.id.promptPlay)
    private val anotherButton: View = activity.findViewById(R.id.promptAnother)
    private val tracksButton: View = activity.findViewById(R.id.promptTracksButton)
    private val continueGroup: View = activity.findViewById(R.id.promptContinueGroup)
    private val continueLabel: TextView = activity.findViewById(R.id.promptContinueLabel)
    private val continueIcon: ImageView = activity.findViewById(R.id.promptContinueIcon)
    private val continueTitle: TextView = activity.findViewById(R.id.promptContinueTitle)
    private val continueSub: TextView = activity.findViewById(R.id.promptContinueSub)
    private val continueArt: ImageView = activity.findViewById(R.id.promptContinueArt)
    // Queue tracks are those of the finished album, still in the queue.
    private val tracks = TrackList(activity.findViewById(R.id.promptTracks)) {
        if (it.queueNumber > 0) playQueue(it.queueNumber) else playAlbum(it.uri)
    }

    /** The library album asked about, or null. */
    private var album: LibraryAlbum? = null
    /** The finished album offered again, or null. */
    private var finished: FinishedAlbum? = null
    /** True while the prompt offers to continue what the room would resume. */
    private var resuming = false
    /** True when the room had something to resume when last asked, or was not asked yet. */
    private var resumeExpected = true
    /** Counts prompts opened, so a late answer for an earlier one is dropped. */
    private var serial = 0
    /** Counts track lists asked for, so a late one is dropped. */
    private var tracksSerial = 0

    /** True from opening the prompt until it starts closing. */
    var isOpen = false
        private set

    /** True while the prompt shows, also while it fades out. */
    val isShown get() = prompt.visibility == View.VISIBLE

    /** Closes the prompt when nobody answers it. */
    private val autoHide = Runnable { hide() }

    init {
        prompt.setOnClickListener { cancel() }
        prompt.findViewById<View>(R.id.promptCancel).setOnClickListener { cancel() }
        prompt.findViewById<View>(R.id.promptContinue).setOnClickListener {
            hide()
            onContinue()
        }
        anotherButton.setOnClickListener { onAnother() }
        prompt.findViewById<View>(R.id.promptBrowse).setOnClickListener { onBrowse() }
        playButton.setOnClickListener {
            if (resuming) {
                hide()
                return@setOnClickListener onContinue()
            }
            val again = finished?.tracks?.firstOrNull()
            if (again != null) playQueue(again.queueNumber) else playAlbum(null)
        }
        artistView.setOnClickListener {
            // In the resume card it names the track's artist with its position, or a station.
            if (resuming || album == null && finished == null) return@setOnClickListener
            val name = artistView.text?.toString()
            if (!name.isNullOrBlank()) onArtist(name)
        }
        tracksButton.setOnClickListener {
            showTracks(tracksPanel.visibility != View.VISIBLE)
        }
    }

    /**
     * Asks whether to play [album], with its [cover]. The lower row shows
     * [playing], what the room plays now, with its art; or with [resume],
     * what the room would resume, once read from the speaker. Its place is
     * kept free until then, so the card does not grow.
     */
    fun open(album: LibraryAlbum, cover: Bitmap?, playing: Pair<Track, Bitmap?>?, resume: Boolean) {
        handler.removeCallbacks(autoHide)
        prompt.animate().cancel()
        setAlbum(album, cover)
        showContinue(null)
        val asked = ++serial
        if (playing != null) {
            showContinue(playing, playing = true)
            setText(continueSub, listOfNotNull(playing.first.artist, playing.first.album).joinToString(" · "))
        } else if (resume) {
            if (resumeExpected) continueGroup.visibility = View.INVISIBLE
            val artPx = res.displayMetrics.widthPixels / 8
            monitor.control({ ip ->
                SonosApi.resumable(ip)?.let { it to Bitmaps.downloadArt(it, artPx, artPx) }
            }) { found ->
                resumeExpected = found != null
                if (asked != serial || !isShown) return@control
                // With nothing to resume the place stays empty: the card does not shrink either.
                if (found == null) return@control
                showContinue(found)
                continueGroup.alpha = 0f
                continueGroup.animate().alpha(1f).setDuration(CONTROLS_FADE_MS)
            }
        }
        present()
    }

    /** Offers to play [done], the album that just ended, again, from the start or from one of its tracks. */
    fun openFinished(done: FinishedAlbum, room: String) {
        handler.removeCallbacks(autoHide)
        prompt.animate().cancel()
        album = null
        finished = done
        resuming = false
        serial++
        showTracks(false)
        label.setText(R.string.album_finished)
        playButton.visibility = View.VISIBLE
        tracksButton.visibility = View.VISIBLE
        albumView.text = done.album.orEmpty()
        setText(artistView, done.artist)
        roomView.text = res.getString(R.string.in_room, room)
        coverView.setImageBitmap(done.cover)
        playButton.contentDescription = res.getString(R.string.play_again)
        anotherButton.isEnabled = true
        showContinue(null)
        present()
    }

    /**
     * Over a photo: offers [playing], what the room plays now, with its art;
     * else asks whether to continue what the room in [room] would resume,
     * once read from the speaker, or says there is nothing to continue.
     * Another album and the album grid are offered either way. A late
     * answer is shown only while [stillWanted]; none is shown when the
     * speaker could not be asked.
     */
    fun openResume(room: String, playing: Pair<Track, Bitmap?>?, stillWanted: () -> Boolean) {
        handler.removeCallbacks(autoHide)
        prompt.animate().cancel()
        // A card still fading out would otherwise stay, as the fade's end no longer hides it.
        if (!isOpen) prompt.visibility = View.GONE
        val asked = ++serial
        if (playing != null) return showResume(playing, room, isPlaying = true)
        val artPx = res.displayMetrics.widthPixels / 3
        var answered = false
        var found: Pair<Track, Bitmap?>? = null
        monitor.control({ ip ->
            SonosApi.resumable(ip)?.let { it to Bitmaps.downloadArt(it, artPx, artPx) }
        }, onEnd = busy.begin().let { end ->
            {
                end()
                if (answered && asked == serial && stillWanted()) showResume(found, room, isPlaying = false)
            }
        }) {
            answered = true
            found = it
        }
    }

    /**
     * Fills the prompt with [found], what the room would resume or with
     * [isPlaying] plays now, or with nothing to continue, and shows it.
     */
    private fun showResume(found: Pair<Track, Bitmap?>?, room: String, isPlaying: Boolean) {
        album = null
        finished = null
        resuming = found != null
        showTracks(false)
        showContinue(null)
        tracksButton.visibility = View.GONE
        anotherButton.isEnabled = true
        roomView.text = res.getString(R.string.in_room, room)
        playButton.visibility = if (found != null) View.VISIBLE else View.GONE
        if (found == null) {
            label.setText(R.string.nothing_to_continue)
            albumView.setText(R.string.pick_an_album)
            setText(artistView, null)
            coverView.setImageBitmap(null)
        } else {
            val (track, art) = found
            label.setText(if (isPlaying) R.string.keep_listening else R.string.continue_question)
            playButton.contentDescription = res.getString(if (isPlaying) R.string.cd_now_playing_back else R.string.play)
            albumView.text = track.title
            val by = track.byLine
            setText(
                artistView,
                if (isPlaying || track.isStream || track.positionSec <= 0) by
                else res.getString(R.string.continue_at, by, clockTime(track.positionSec)).removePrefix(" · "),
            )
            coverView.setImageBitmap(art)
        }
        present()
    }

    /** Puts [album] and its [cover] in the prompt in place of the album asked about. */
    fun setAlbum(album: LibraryAlbum, cover: Bitmap?) {
        this.album = album
        finished = null
        resuming = false
        playButton.visibility = View.VISIBLE
        anotherButton.isEnabled = true
        showTracks(false)
        label.setText(
            when (album.kind) {
                AlbumKind.PLAYLIST -> R.string.play_playlist_question
                AlbumKind.RADIO -> R.string.play_radio_question
                AlbumKind.ALBUM -> R.string.play_album_question
            },
        )
        playButton.contentDescription = res.getString(R.string.play)
        // A station leaves the queue alone.
        val roomText = if (album.kind == AlbumKind.RADIO) R.string.in_room else R.string.play_in_room
        prefs.roomName?.let { roomView.text = res.getString(roomText, it) }
        // The speaker lists the tracks of library albums, not of service albums or stations.
        tracksButton.visibility = if (album.inCollection) View.GONE else View.VISIBLE
        albumView.text = album.title
        setText(artistView, album.artist)
        coverView.setImageBitmap(cover)
    }

    /**
     * Starts looking for another album: its button waits, and the prompt
     * gets its full time again. Returns the check that the prompt is still
     * the one to show the album in.
     */
    fun lookForAnother(): () -> Boolean {
        anotherButton.isEnabled = false
        touched()
        val asked = serial
        return { asked == serial }
    }

    /** The search for another album ended; [setAlbum] shows the one found. */
    fun anotherFound() {
        anotherButton.isEnabled = true
    }

    /** Fades the prompt out, if it shows. */
    fun hide() {
        handler.removeCallbacks(autoHide)
        prompt.animate().cancel()
        // Also drops a prompt still waiting for the speaker.
        serial++
        if (!isShown) return
        isOpen = false
        album = null
        finished = null
        resuming = false
        tracksSerial++
        prompt.animate().alpha(0f).setDuration(CONTROLS_FADE_MS).withEndAction { prompt.visibility = View.GONE }
    }

    /** Back: from the track list to the text, else closes the prompt. */
    fun back() = if (tracksPanel.visibility == View.VISIBLE) showTracks(false) else cancel()

    /** Closes the prompt as turned down. */
    private fun cancel() {
        // A second tap while it fades out is not another answer.
        if (!isOpen) return
        hide()
        onCancel()
    }

    /** Keeps the open prompt a while longer, as it is used. */
    fun touched() {
        if (!isOpen) return
        handler.removeCallbacks(autoHide)
        handler.postDelayed(autoHide, SHOWN_MS)
    }

    /** Fades the filled-in prompt in; it closes again when nobody answers it. */
    private fun present() {
        isOpen = true
        prompt.alpha = 0f
        prompt.visibility = View.VISIBLE
        prompt.animate().alpha(1f).setDuration(CONTROLS_FADE_MS)
        handler.postDelayed(autoHide, SHOWN_MS)
    }

    /** Plays the album asked about in full, from the track whose file is [startUri] when given. */
    private fun playAlbum(startUri: String?) {
        val chosen = album
        hide()
        onPlayAlbum(chosen, startUri)
    }

    /** Plays the finished album again from queue track [number]. */
    private fun playQueue(number: Int) {
        hide()
        onPlayQueue(number)
    }

    /** Shows the album's tracks in place of the text, or the text again. */
    private fun showTracks(show: Boolean) {
        val asked = ++tracksSerial
        if (!show) {
            tracksPanel.visibility = View.GONE
            info.visibility = View.VISIBLE
            return
        }
        finished?.let { done ->
            done.tracks.takeIf { it.isNotEmpty() }?.let { showTrackList(it) }
            return
        }
        val chosen = album ?: return
        monitor.control({ SonosApi.albumTracks(it, chosen) }, busy.begin()) { found ->
            if (asked != tracksSerial || chosen != album || found.isEmpty()) return@control
            showTrackList(found)
        }
    }

    /** Puts [list] in the prompt in place of its text. */
    private fun showTrackList(list: List<AlbumTrack>) {
        tracks.setTracks(list)
        // In the text's place, at the text's height, so the card keeps its size.
        tracksPanel.layoutParams.height = info.height
        info.visibility = View.INVISIBLE
        tracksPanel.visibility = View.VISIBLE
    }

    /**
     * Shows what the room would resume, or with [playing] what it plays now,
     * with its art; hides the choice when there is nothing.
     */
    private fun showContinue(found: Pair<Track, Bitmap?>?, playing: Boolean = false) {
        continueGroup.animate().cancel()
        continueGroup.alpha = 1f
        if (found == null) {
            continueGroup.visibility = View.GONE
            return
        }
        continueLabel.setText(if (playing) R.string.now_playing_back else R.string.or_continue)
        continueIcon.setImageResource(if (playing) R.drawable.ic_now_playing else R.drawable.ic_play)
        continueIcon.contentDescription = res.getString(if (playing) R.string.cd_now_playing_back else R.string.play)
        val (track, art) = found
        continueTitle.text = track.title
        val by = track.byLine
        setText(
            continueSub,
            if (track.isStream || track.positionSec <= 0) by
            else res.getString(R.string.continue_at, by, clockTime(track.positionSec)).removePrefix(" · "),
        )
        continueArt.setImageBitmap(art)
        continueArt.visibility = if (art != null) View.VISIBLE else View.GONE
        continueGroup.visibility = View.VISIBLE
    }

    private companion object {
        const val SHOWN_MS = 15_000L // how long the prompt waits for an answer
    }
}
