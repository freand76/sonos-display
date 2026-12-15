package se.sonosdisplay

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.BitmapDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import se.sonosdisplay.sonos.AlbumTrack
import se.sonosdisplay.sonos.LibraryAlbum
import se.sonosdisplay.sonos.PlaybackMonitor
import se.sonosdisplay.sonos.SonosApi
import se.sonosdisplay.sonos.TransportState
import se.sonosdisplay.sonos.Track
import se.sonosdisplay.web.WebServer
import java.io.IOException
import java.util.Calendar
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The home screen. Idle: a random shaded cover with a nixie clock. While the
 * selected Sonos room plays: its cover art and track details, on a blurred
 * copy of the cover. Settings changes, also from the web settings, apply at
 * once.
 */
class MainActivity : AppCompatActivity(), PlaybackMonitor.Listener, WebServer.Host {

    /** Which screen is shown. */
    private enum class Mode { IDLE, PLAYING }

    private lateinit var prefs: Prefs
    private lateinit var monitor: PlaybackMonitor
    private lateinit var idleCovers: IdleCovers
    private val handler = Handler(Looper.getMainLooper())
    private val idleWorker: ExecutorService = Executors.newSingleThreadExecutor()
    private val artWorker: ExecutorService = Executors.newSingleThreadExecutor()

    private lateinit var idleLayer: View
    private lateinit var idleFront: ImageView
    private lateinit var idleBack: ImageView
    private lateinit var playingLayer: View
    private lateinit var playingBackdrop: ImageView
    private lateinit var playingCover: ImageView
    /** The cover with the track list button and list over it. */
    private lateinit var coverFrame: View
    private lateinit var playingTracksButton: View
    private lateinit var playingTracksView: View
    private lateinit var playingTracks: TrackList
    private lateinit var promptInfo: View
    private lateinit var promptTracksPanel: View
    private lateinit var promptTracks: TrackList
    private lateinit var titleView: TextView
    private lateinit var artistView: TextView
    private lateinit var albumView: TextView
    private lateinit var roomView: TextView
    private lateinit var progress: ProgressBar
    private lateinit var mask: ScreenMaskView
    private lateinit var offHoursCover: View
    private lateinit var controls: View
    private lateinit var playPrompt: View
    private lateinit var playPause: ImageButton
    private lateinit var previousButton: View
    private lateinit var nextButton: View
    private lateinit var backToIdle: View
    private lateinit var albumGrid: AlbumGrid
    private lateinit var speakerLost: View
    private lateinit var busy: View
    /** Slow actions the person waits for; the spinner shows while there are any. */
    private var busyCount = 0
    /** Changes when the count is reset, so actions started before then do not count down. */
    private var busyGeneration = 0
    /** Called when the idle cover being loaded is shown or failed. */
    private val idleWaiters = ArrayList<() -> Unit>()
    /** True while the playback controls are shown. */
    private var controlsShown = false
    /** True while the idle screen is browsed while the room plays; it goes back to now playing on its own. */
    private var browsing = false
    /** True while the idle screen shows the playing track's cover, during browsing. */
    private var playingCoverShown = false

    private var mode = Mode.IDLE
    private var lastPlayingAt = 0L
    /** Art URL currently shown; NOT_SHOWN forces the next track to set its art, even "none". */
    private var shownArtUrl: String? = NOT_SHOWN
    /** The library album of the idle cover shown, or null for a folder image. */
    private var shownAlbum: LibraryAlbum? = null
    /** The idle cover shown, for the play prompt. */
    private var shownCover: Bitmap? = null
    /** The album the play prompt asks about. */
    private var promptAlbum: LibraryAlbum? = null
    /** Counts play prompts opened, so a late answer for an earlier one is dropped. */
    private var promptSerial = 0
    /** Counts track lists asked for in the play prompt, so a late one is dropped. */
    private var promptTracksSerial = 0
    /** True while the track list shows over the now-playing cover. */
    private var tracksOpen = false
    /** Counts track lists asked for on the now-playing screen, so a late one is dropped. */
    private var tracksSerial = 0
    /** The queue track the now-playing track list was last matched to. */
    private var tracksNumber = 0

    /** Closes the now-playing track list when nobody uses it. */
    private val closeTracks = Runnable { closePlayingTracks() }

    /** An album that played to its end, with its queue tracks, offered to be played again. */
    private class Finished(val album: String?, val artist: String?, val cover: Bitmap?, val tracks: List<AlbumTrack>)
    /** The album that just ended, while the idle screen may still show its cover. */
    private var finished: Finished? = null
    /** True while the play prompt offers [finished] instead of a library album. */
    private var promptFinished = false
    /** True from opening the play prompt until it starts closing. */
    private var promptOpen = false
    /** The queue tracks of the playing album, read once for each album. */
    private var albumRun: List<AlbumTrack> = emptyList()
    /** The queue track and file [albumRun] was last read for. */
    private var albumRunAsked: String? = null
    /** The last track seen playing, to tell when the album played to its end. */
    private var lastPlayedTrack: Track? = null

    /** True while a tap waits for the first idle cover to offer its album. */
    private var promptWaiting = false
    /** True once the speakers were found, which library covers need. */
    private var speakersFound = false

    /** Tries again to show an idle cover while none is shown. */
    private val retryIdle = Runnable { loadIdleCover() }

    /** Closes the play prompt when nobody answers it. */
    private val hidePrompt = Runnable { showPlayPrompt(false) }

    /** True once an idle cover is shown. */
    private var hasIdleCover = false
    /** True while the next idle cover is loaded. */
    private var idleLoading = false
    /**
     * Idle covers loaded ahead, one for each swipe direction (-1 left, 1
     * right), so swipes either way show a cover at once.
     */
    private val nextCovers = HashMap<Int, IdleCover>()
    /** Set while a change waits for the cover being loaded: how it should come in. */
    private var showWhenLoaded: Int? = null
    /** True while the off-hours black screen is shown. */
    private var offHoursDark = false
    /** Until this [SystemClock.elapsedRealtime], a tap has lifted the off-hours black screen. */
    private var peekUntil = 0L

    /** True while the room plays, as last reported; selects the play/pause icon. */
    private var playingNow = false
    /** The selected room's name, as last reported. */
    private var roomName: String? = null
    /** Volume shown next to the room name, or null. */
    private var shownVolume: Int? = null

    /** Hides the volume next to the room name. */
    private val hideVolume = Runnable {
        shownVolume = null
        setText(roomView, roomName)
    }

    /** Turns the spinner's arc while the spinner shows. */
    private var busySpin: ObjectAnimator? = null

    /** Where the finger went down on the idle screen, less the drag threshold once dragging. */
    private var touchX = 0f
    private var touchY = 0f
    /** True while a sideways drag moves the idle cover. */
    private var dragging = false
    /** True while an up or down drag brings in the album grid. */
    private var gridDragging = false
    /** The key in [nextCovers] of the cover dragged in, or null when none is ready. */
    private var dragKey: Int? = null
    private var velocity: VelocityTracker? = null

    /** Shows the spinner once an action has taken a while. */
    private val showBusy = Runnable {
        if (busySpin == null) {
            busySpin = ObjectAnimator.ofFloat(findViewById(R.id.busyArc), View.ROTATION, 0f, 360f).apply {
                duration = BUSY_TURN_MS
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                start()
            }
        }
        fade(busy, true)
    }

    /** Hides the spinner. */
    private fun hideBusy(animate: Boolean = true) {
        handler.removeCallbacks(showBusy)
        busySpin?.cancel()
        busySpin = null
        if (animate) fade(busy, false) else busy.visibility = View.GONE
    }

    /** Ends browsing after a while without a touch. */
    private val endBrowse = Runnable { stopBrowsing() }

    /** Closes the album grid when nobody uses it. */
    private val closeGrid = Runnable { albumGrid.hide() }

    /** Hides the playback controls a while after the last tap. */
    private val hideControls = Runnable { showControls(false) }

    /** The latest playback update. */
    private var lastUpdate: PlaybackMonitor.Update? = null

    /** Applies changed settings to the screen. */
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> onSettingChanged(key) }

    /** The root size the layout was last scaled for, width in the high 32 bits. */
    private var scaledSize = 0L

    /** Changes the idle cover every [Prefs.idleIntervalMin] minutes. */
    private val idleTick = object : Runnable {
        override fun run() {
            val idleShown = mode == Mode.IDLE && !offHoursDark && playPrompt.visibility != View.VISIBLE &&
                !albumGrid.isShown && !dragging && !gridDragging
            if (idleShown || !hasIdleCover) loadIdleCover()
            handler.postDelayed(this, prefs.idleIntervalMin * 60_000L)
        }
    }

    /** Checks the off hours twice a minute. */
    private val offHoursTick = object : Runnable {
        override fun run() {
            updateOffHours()
            handler.postDelayed(this, OFF_HOURS_CHECK_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        requestedOrientation = prefs.screenOrientation
        setContentView(R.layout.activity_main)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        fitToScreen()

        monitor = PlaybackMonitor(applicationContext, prefs, this)
        idleCovers = IdleCovers(prefs) { monitor.knownSpeakerIps }

        idleLayer = findViewById(R.id.idleLayer)
        idleFront = findViewById(R.id.idleCoverA)
        idleBack = findViewById(R.id.idleCoverB)
        playingLayer = findViewById(R.id.playingLayer)
        playingBackdrop = findViewById(R.id.playingBackdrop)
        playingCover = findViewById(R.id.playingCover)
        titleView = findViewById(R.id.title)
        artistView = findViewById(R.id.artist)
        albumView = findViewById(R.id.album)
        roomView = findViewById(R.id.room)
        progress = findViewById(R.id.progress)
        mask = findViewById(R.id.mask)
        offHoursCover = findViewById(R.id.offHoursCover)
        offHoursCover.setOnClickListener {
            peekUntil = SystemClock.elapsedRealtime() + PEEK_MS
            updateOffHours()
            handler.postDelayed({ updateOffHours() }, PEEK_MS + 100)
        }

        speakerLost = findViewById(R.id.speakerLost)
        busy = findViewById(R.id.busy)
        playingBackdrop.colorFilter = shade(BACKDROP_SHADE)
        bindControls()
        bindPlayPrompt()
        albumGrid = AlbumGrid(
            findViewById(R.id.albumGrid),
            ::pickAlbum,
            { leaveAlbumGrid() },
            listOf(findViewById(R.id.settingsButton)),
        )
        findViewById<View>(R.id.settingsButton).setOnClickListener { openSettings() }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE),
                1,
            )
        }

        prefs.addListener(prefsListener)
        WebServer.host = this
        WebServer.sync(this)
    }

    override fun onStart() {
        super.onStart()
        requestedOrientation = prefs.screenOrientation
        mask.reload()
        applyIdleLook()
        showControls(prefs.playControls == Prefs.CONTROLS_ALWAYS, animate = false)
        monitor.start()
        handler.post(idleTick)
        handler.post(offHoursTick)
        applyBrightness()
    }

    override fun onStop() {
        monitor.stop()
        // Actions still queued were dropped with the polling.
        busyCount = 0
        busyGeneration++
        hideBusy(animate = false)
        handler.removeCallbacks(idleTick)
        handler.removeCallbacks(offHoursTick)
        super.onStop()
    }

    override fun onDestroy() {
        prefs.removeListener(prefsListener)
        if (WebServer.host === this) WebServer.host = null
        idleWorker.shutdownNow()
        artWorker.shutdownNow()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    /** Menu and Enter open the settings. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_ENTER) {
            openSettings()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // On the home screen Back closes a track list, the play prompt or the album grid, else ends browsing.
        when {
            albumGrid.isShown -> leaveAlbumGrid()
            tracksOpen -> closePlayingTracks()
            promptOpen ->
                if (promptTracksPanel.visibility == View.VISIBLE) showPromptTracks(false) else showPlayPrompt(false)
            else -> stopBrowsing()
        }
    }

    /** Keeps the album grid, the play prompt and track lists open while they are used. */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (tracksOpen) {
            handler.removeCallbacks(closeTracks)
            handler.postDelayed(closeTracks, TRACKS_SHOWN_MS)
        }
        if (promptOpen) {
            handler.removeCallbacks(hidePrompt)
            handler.postDelayed(hidePrompt, PROMPT_SHOWN_MS)
        }
        if (browsing) {
            handler.removeCallbacks(endBrowse)
            handler.postDelayed(endBrowse, BROWSE_MS)
        }
        if (albumGrid.isShown) {
            handler.removeCallbacks(closeGrid)
            handler.postDelayed(closeGrid, GRID_SHOWN_MS)
        }
        return super.dispatchTouchEvent(event)
    }

    /** Loads a new idle cover once storage access was granted or denied. */
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        hasIdleCover = false
        handler.removeCallbacks(idleTick)
        handler.post(idleTick)
    }

    /** Scales the layout with [Scaler] whenever the window size changes. */
    private fun fitToScreen() {
        val root = findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        root.addOnLayoutChangeListener { v, left, top, right, bottom, _, _, _, _ ->
            val w = right - left
            val h = bottom - top
            val size = w.toLong() shl 32 or h.toLong()
            if (w > 0 && h > 0 && size != scaledSize) {
                scaledSize = size
                v.post { Scaler.apply(v, Scaler.factor(v, w, h)) }
            }
        }
    }

    /** Applies a changed setting, whether changed here, in the settings screen or in the web settings. */
    private fun onSettingChanged(key: String?) {
        when (key) {
            "portrait", "upside_down" -> requestedOrientation = prefs.screenOrientation
            "corner_radius_dp" -> mask.reload()
            "idle_darken_pct", "show_clock" -> applyIdleLook()
            "play_controls" -> showControls(false, animate = false)
            "brightness_pct" -> applyBrightness()
            "off_hours", "off_start_min", "off_end_min" -> updateOffHours()
            "idle_interval_min" -> {
                handler.removeCallbacks(idleTick)
                handler.postDelayed(idleTick, prefs.idleIntervalMin * 60_000L)
            }
            "use_cover_folder", "cover_folder" -> {
                nextCovers.clear()
                if (mode == Mode.IDLE) loadIdleCover()
            }
            "web_settings" -> WebServer.sync(this)
        }
    }

    /** Draws the window into a bitmap on the main thread and returns it as a JPEG. */
    override fun screenshot(): ByteArray? {
        var bitmap: Bitmap? = null
        val done = CountDownLatch(1)
        handler.post {
            try {
                val root = window.decorView
                if (root.width > 0 && root.height > 0) {
                    val scale = minOf(1f, PREVIEW_PX.toFloat() / root.width)
                    val b = Bitmap.createBitmap(
                        Math.round(root.width * scale), Math.round(root.height * scale), Bitmap.Config.ARGB_8888,
                    )
                    val canvas = Canvas(b)
                    canvas.scale(scale, scale)
                    root.draw(canvas)
                    bitmap = b
                }
            } finally {
                done.countDown()
            }
        }
        if (!done.await(3, TimeUnit.SECONDS)) return null
        return bitmap?.let { WebServer.jpeg(it, PREVIEW_PX) }
    }

    /** The screen mode, the playing track or the idle album, and the speaker in use. */
    override fun status(): JSONObject {
        val out = JSONObject()
        val done = CountDownLatch(1)
        handler.post {
            try {
                out.put("mode", if (offHoursDark) "off" else mode.name.lowercase())
                out.put("room", prefs.roomName ?: JSONObject.NULL)
                out.put("speaker", monitor.coordinatorIp ?: JSONObject.NULL)
                val update = lastUpdate
                if (update != null) {
                    out.put("state", update.state.name.lowercase())
                    out.put("reachable", update.reachable)
                    update.track?.let {
                        out.put(
                            "track",
                            JSONObject().put("title", it.title).put("artist", it.artist).put("album", it.album),
                        )
                    }
                }
                shownAlbum?.let { out.put("idleAlbum", JSONObject().put("title", it.title).put("artist", it.artist)) }
            } finally {
                done.countDown()
            }
        }
        done.await(3, TimeUnit.SECONDS)
        return out
    }

    /** Opens the settings screen. */
    private fun openSettings() = startActivity(Intent(this, SettingsActivity::class.java))

    /**
     * Shows the playing track, or returns to idle once playback has been
     * paused or stopped for [Prefs.pauseGraceSec] seconds.
     */
    override fun onPlaybackUpdate(update: PlaybackMonitor.Update) {
        lastUpdate = update
        fade(speakerLost, !update.reachable)
        if (!speakersFound && monitor.knownSpeakerIps.isNotEmpty()) {
            speakersFound = true
            // The first cover failed while the speakers were unknown: no need to wait for the retry.
            if (!hasIdleCover && !idleLoading && showWhenLoaded == null) {
                handler.removeCallbacks(retryIdle)
                loadIdleCover()
            }
        }
        val track = update.track
        val now = SystemClock.elapsedRealtime()
        val playing = update.state == TransportState.PLAYING ||
            (update.state == TransportState.TRANSITIONING && mode == Mode.PLAYING)
        roomName = update.roomName
        setPlayingNow(update.state == TransportState.PLAYING || update.state == TransportState.TRANSITIONING)
        val ended = lastPlayedTrack
        if (playing && track != null) {
            lastPlayingAt = now
            lastPlayedTrack = track
            showTrack(track)
            if (!browsing) setMode(Mode.PLAYING)
        } else if (update.state == TransportState.STOPPED && ended != null && albumEnded(ended)) {
            lastPlayedTrack = null
            showAlbumFinished(ended)
        } else if (now - lastPlayingAt > prefs.pauseGraceSec * 1000L) {
            lastPlayedTrack = null
            // Stopped while browsing: the idle screen simply stays.
            if (browsing) {
                browsing = false
                handler.removeCallbacks(endBrowse)
                updateOffHours()
            }
            if (mode == Mode.PLAYING) setMode(Mode.IDLE)
        }
    }

    /**
     * True when [track], the last one seen playing on the now-playing screen,
     * was the end of its album and of the queue: the album played through.
     */
    private fun albumEnded(track: Track): Boolean {
        if (mode != Mode.PLAYING || browsing || !canChooseTrack(track) || track.durationSec <= 0) return false
        val last = albumRun.lastOrNull() ?: return false
        return last.queueNumber == track.queueNumber && last.uri == track.trackUri &&
            track.positionSec >= track.durationSec - END_MARGIN_SEC
    }

    /** Keeps the cover of the album that just ended on the idle screen and offers to play it again. */
    private fun showAlbumFinished(track: Track) {
        val art = (playingCover.drawable as? BitmapDrawable)?.bitmap
        // A compilation's album artist is "(Compilations)": no artist then, rather than one of many.
        val artist = track.albumArtist?.takeUnless { it.startsWith("(") }
            ?: track.artist.takeIf { track.albumArtist == null }
        finished = Finished(track.album, artist, art, albumRun)
        showPlayingCoverIdle(track.artUrl)
        if (playingCoverShown) showFinishedPrompt()
    }

    /** Wires the playback controls and the tap that shows them. */
    private fun bindControls() {
        controls = findViewById(R.id.controls)
        playPause = findViewById(R.id.playPause)
        previousButton = findViewById(R.id.previous)
        nextButton = findViewById(R.id.next)
        backToIdle = findViewById(R.id.backToIdle)
        backToIdle.setOnClickListener { if (playingNow) startBrowsing() else setMode(Mode.IDLE) }
        playingLayer.setOnClickListener {
            if (tracksOpen) closePlayingTracks()
            else if (prefs.playControls == Prefs.CONTROLS_TAP) showControls(controls.visibility != View.VISIBLE)
        }
        coverFrame = findViewById(R.id.coverFrame)
        playingTracksView = findViewById(R.id.playingTracksPanel)
        playingTracks = TrackList(findViewById(R.id.playingTracks), ::pickQueueTrack)
        playingTracksButton = findViewById(R.id.playingTracksButton)
        playingTracksButton.setOnClickListener { if (tracksOpen) closePlayingTracks() else openPlayingTracks() }
        val playingTouch = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                val track = lastUpdate?.track
                if (!tracksOpen && track != null && !track.isStream && hits(artistView, e)) {
                    openArtist(artistNames(track), fromPlaying = true)
                    return true
                }
                return playingLayer.performClick()
            }
        })
        playingLayer.setOnTouchListener { _, event -> onScreenTouch(event, playingTouch, fromPlaying = true) }
        playPause.setOnClickListener {
            val pause = playingNow
            setPlayingNow(!pause)
            onControl {
                if (!pause) {
                    SonosApi.play(it)
                } else {
                    try {
                        SonosApi.pause(it)
                    } catch (e: IOException) {
                        SonosApi.stop(it)
                    }
                }
            }
        }
        previousButton.setOnClickListener { onControl(SonosApi::previous) }
        nextButton.setOnClickListener { onControl(SonosApi::next) }
        findViewById<View>(R.id.volumeDown).setOnClickListener { changeVolume(-VOLUME_STEP) }
        findViewById<View>(R.id.volumeUp).setOnClickListener { changeVolume(VOLUME_STEP) }
    }

    /** Wires the tap on the idle screen that offers to play the cover's album. */
    private fun bindPlayPrompt() {
        playPrompt = findViewById(R.id.playPrompt)
        idleLayer.setOnClickListener {
            when {
                browsing && playingCoverShown -> stopBrowsing()
                finished != null && playingCoverShown -> showFinishedPrompt()
                !hasIdleCover -> promptWhenCoverShown()
                else -> showPlayPrompt(true)
            }
        }
        val swipe = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapUp(e: MotionEvent) = idleLayer.performClick()
        })
        idleLayer.setOnTouchListener { _, event -> onScreenTouch(event, swipe, fromPlaying = false) }
        playPrompt.setOnClickListener { showPlayPrompt(false) }
        findViewById<View>(R.id.promptCancel).setOnClickListener { showPlayPrompt(false) }
        findViewById<View>(R.id.promptContinue).setOnClickListener {
            showPlayPrompt(false)
            if (playingNow) {
                stopBrowsing()
                return@setOnClickListener
            }
            stopBrowsing(show = false)
            monitor.control(SonosApi::play, busyBegin())
        }
        findViewById<View>(R.id.promptAnother).setOnClickListener { anotherAlbum() }
        findViewById<View>(R.id.promptBrowse).setOnClickListener { openAlbumGrid() }
        findViewById<View>(R.id.promptPlay).setOnClickListener {
            val again = finished?.tracks?.firstOrNull()
            if (promptFinished && again != null) playFinishedFrom(again.queueNumber) else playPromptAlbum(null)
        }
        promptInfo = findViewById(R.id.promptInfo)
        promptTracksPanel = findViewById(R.id.promptTracksPanel)
        // Queue tracks are those of the finished album, still in the queue.
        promptTracks = TrackList(findViewById(R.id.promptTracks)) {
            if (it.queueNumber > 0) playFinishedFrom(it.queueNumber) else playPromptAlbum(it.uri)
        }
        findViewById<View>(R.id.promptArtist).setOnClickListener { view ->
            val name = (view as TextView).text?.toString()
            if (!name.isNullOrBlank()) openArtist(listOf(name), fromPlaying = false)
        }
        findViewById<View>(R.id.promptTracksButton).setOnClickListener {
            showPromptTracks(promptTracksPanel.visibility != View.VISIBLE)
        }
    }

    /** Plays the prompt's album in full, starting from the track whose file is [startUri] when given. */
    private fun playPromptAlbum(startUri: String?) {
        val album = promptAlbum
        showPlayPrompt(false)
        // The new album shows on the now-playing screen once it plays.
        stopBrowsing(show = false)
        if (album != null) {
            monitor.control({ ip ->
                val uuid = monitor.coordinatorUuid ?: throw IOException("no group coordinator yet")
                SonosApi.playAlbum(ip, uuid, album, startUri)
            }, busyBegin())
        }
    }

    /** Plays the finished album again, still in the queue, from queue track [number]. */
    private fun playFinishedFrom(number: Int) {
        showPlayPrompt(false)
        monitor.control({
            SonosApi.seekTrack(it, number)
            SonosApi.play(it)
        }, busyBegin())
    }

    /** Shows the prompt album's tracks in place of the prompt's text, or the text again. */
    private fun showPromptTracks(show: Boolean) {
        val serial = ++promptTracksSerial
        if (!show) {
            promptTracksPanel.visibility = View.GONE
            promptInfo.visibility = View.VISIBLE
            return
        }
        if (promptFinished) {
            finished?.tracks?.takeIf { it.isNotEmpty() }?.let { showPromptTrackList(it) }
            return
        }
        val album = promptAlbum ?: return
        monitor.control({ SonosApi.albumTracks(it, album) }, busyBegin()) { tracks ->
            if (serial != promptTracksSerial || album != promptAlbum || tracks.isEmpty()) return@control
            showPromptTrackList(tracks)
        }
    }

    /** Puts [tracks] in the prompt in place of its text. */
    private fun showPromptTrackList(tracks: List<AlbumTrack>) {
        promptTracks.setTracks(tracks)
        // In the text's place, at the text's height, so the card keeps its size.
        promptTracksPanel.layoutParams.height = promptInfo.height
        promptInfo.visibility = View.INVISIBLE
        promptTracksPanel.visibility = View.VISIBLE
    }

    /** True when [e] falls on [view] as shown. */
    private fun hits(view: View, e: MotionEvent): Boolean {
        if (!view.isShown) return false
        val rect = android.graphics.Rect()
        return view.getGlobalVisibleRect(rect) && rect.contains(e.rawX.toInt(), e.rawY.toInt())
    }

    /** The names to look up [track]'s artist by: the album artist, then the track's own. */
    private fun artistNames(track: Track): List<String> =
        listOfNotNull(track.albumArtist?.takeUnless { it.startsWith("(") }, track.artist).distinct()

    /**
     * Opens the album grid on the albums of the first of [names] that the
     * library has any by; nothing happens when it has none. From the
     * now-playing screen ([fromPlaying]) it starts browsing, and leaving the
     * grid returns there.
     */
    private fun openArtist(names: List<String>, fromPlaying: Boolean) {
        if (names.isEmpty()) return
        val end = busyBegin()
        idleWorker.execute {
            val found = try {
                idleCovers.libraryAlbums()
            } catch (e: Throwable) {
                Log.w(TAG, "library failed", e)
                null
            }
            runOnUiThread {
                end()
                if (found == null) return@runOnUiThread
                albumGrid.setAlbums(found.first, found.second)
                val name = names.firstOrNull { albumGrid.albumsBy(it).isNotEmpty() } ?: return@runOnUiThread
                if (fromPlaying) {
                    if (mode != Mode.PLAYING) return@runOnUiThread
                    startBrowsing()
                } else if (mode != Mode.IDLE) {
                    return@runOnUiThread
                }
                showPlayPrompt(false)
                albumGrid.showArtist(name)
                albumGrid.show()
                gridFromPlaying = fromPlaying
                handler.removeCallbacks(closeGrid)
                handler.postDelayed(closeGrid, GRID_SHOWN_MS)
            }
        }
    }

    /** True when another track of [track]'s album can be chosen: it plays from the queue. */
    private fun canChooseTrack(track: Track?) =
        track != null && track.fromQueue && !track.isStream && track.queueNumber > 0

    /** Reads the playing album's tracks from the queue and shows them over the cover. */
    private fun openPlayingTracks() {
        val track = lastUpdate?.track?.takeIf { canChooseTrack(it) } ?: return
        val number = track.queueNumber
        val serial = ++tracksSerial
        tracksNumber = number
        if (inAlbumRun(track)) return showPlayingTracks(albumRun, number)
        monitor.control({ SonosApi.queueAlbumTracks(it, number) }, busyBegin()) { tracks ->
            if (serial != tracksSerial || mode != Mode.PLAYING || tracks.isEmpty()) return@control
            showPlayingTracks(tracks, lastUpdate?.track?.queueNumber ?: number)
        }
    }

    /** Shows [tracks] over the now-playing cover, marking queue track [now]. */
    private fun showPlayingTracks(tracks: List<AlbumTrack>, now: Int) {
        albumRun = tracks
        playingTracks.setTracks(tracks, tracks.indexOfFirst { it.queueNumber == now })
        findViewById<TextView>(R.id.playingTracksTitle).text = tracks.first().album
        if (!tracksOpen) {
            tracksOpen = true
            fade(playingTracksView, true)
            // The controls, with the button that closes the list, stay while it is open.
            showControls(true)
        }
        handler.removeCallbacks(closeTracks)
        handler.postDelayed(closeTracks, TRACKS_SHOWN_MS)
    }

    /** True when [track] is in [albumRun] as read. */
    private fun inAlbumRun(track: Track) =
        albumRun.any { it.queueNumber == track.queueNumber && it.uri == track.trackUri }

    /** Reads the playing album's queue tracks once for each album, for its track numbers. */
    private fun followAlbumRun(track: Track) {
        if (!canChooseTrack(track) || inAlbumRun(track)) return
        val key = "${track.queueNumber} ${track.trackUri}"
        if (key == albumRunAsked) return
        albumRunAsked = key
        monitor.control({ SonosApi.queueAlbumTracks(it, track.queueNumber) }) { run ->
            if (key != albumRunAsked) return@control
            albumRun = run
            lastUpdate?.track?.let { setText(albumView, albumLine(it)) }
        }
    }

    /** The album line on the now-playing screen: with "track 3 of 12" when the album's tracks are known. */
    private fun albumLine(track: Track): String? {
        val i = albumRun.indexOfFirst { it.queueNumber == track.queueNumber && it.uri == track.trackUri }
        if (!canChooseTrack(track) || i < 0 || albumRun.size < 2) return track.album
        val album = track.album
        return if (album.isNullOrBlank()) getString(R.string.track_of, i + 1, albumRun.size)
        else getString(R.string.album_track_of, album, i + 1, albumRun.size)
    }

    /** Hides the track list over the now-playing cover; the controls then stay a while when [keepControls]. */
    private fun closePlayingTracks(keepControls: Boolean = true) {
        handler.removeCallbacks(closeTracks)
        tracksSerial++
        if (!tracksOpen) return
        tracksOpen = false
        if (keepControls) {
            fade(playingTracksView, false)
            showControls(true)
        } else {
            playingTracksView.animate().cancel()
            playingTracksView.visibility = View.GONE
        }
    }

    /** Follows the playing track in the open track list, reading the list again for another album. */
    private fun followPlayingTracks(track: Track) {
        if (!tracksOpen) return
        if (!canChooseTrack(track)) return closePlayingTracks()
        if (track.queueNumber == tracksNumber) return
        tracksNumber = track.queueNumber
        val index = playingTracks.tracks.indexOfFirst { it.queueNumber == track.queueNumber }
        playingTracks.setCurrent(index)
        // Another album: its tracks replace the list.
        if (index < 0) openPlayingTracks()
    }

    /** Plays queue track [track] of the playing album. */
    private fun pickQueueTrack(track: AlbumTrack) {
        closePlayingTracks()
        onControl {
            SonosApi.seekTrack(it, track.queueNumber)
            SonosApi.play(it)
        }
    }

    /**
     * Shows the prompt for the album of the idle cover, or hides it. Nothing
     * is shown for folder images or before a room is chosen.
     */
    private fun showPlayPrompt(show: Boolean) {
        handler.removeCallbacks(hidePrompt)
        playPrompt.animate().cancel()
        val album = shownAlbum
        val room = prefs.roomName
        if (show && album != null && room != null && mode == Mode.IDLE) {
            showPromptAlbum(album, shownCover)
            findViewById<View>(R.id.promptAnother).isEnabled = true
            showResumable(null)
            val serial = ++promptSerial
            val artPx = resources.displayMetrics.widthPixels / 8
            // While the room plays it offers the way back to it instead.
            if (playingNow) showNowPlayingRow() else monitor.control({ ip ->
                SonosApi.resumable(ip)?.let { it to it.artUrl?.let { url -> Bitmaps.download(url, artPx, artPx) } }
            }) { found ->
                if (serial == promptSerial && playPrompt.visibility == View.VISIBLE) showResumable(found)
            }
            presentPrompt()
        } else if (playPrompt.visibility == View.VISIBLE) {
            promptOpen = false
            promptFinished = false
            promptAlbum = null
            promptSerial++
            promptTracksSerial++
            playPrompt.animate().alpha(0f).setDuration(CONTROLS_FADE_MS)
                .withEndAction { playPrompt.visibility = View.GONE }
        }
    }

    /** Fades the filled-in play prompt in; it closes again when nobody answers it. */
    private fun presentPrompt() {
        promptOpen = true
        playPrompt.alpha = 0f
        playPrompt.visibility = View.VISIBLE
        playPrompt.animate().alpha(1f).setDuration(CONTROLS_FADE_MS)
        handler.postDelayed(hidePrompt, PROMPT_SHOWN_MS)
    }

    /** Offers to play the album that just ended again, from the start or from one of its tracks. */
    private fun showFinishedPrompt() {
        val done = finished ?: return
        val room = prefs.roomName ?: return
        if (mode != Mode.IDLE || albumGrid.isShown) return
        handler.removeCallbacks(hidePrompt)
        playPrompt.animate().cancel()
        promptAlbum = null
        promptFinished = true
        promptSerial++
        showPromptTracks(false)
        findViewById<TextView>(R.id.promptLabel).setText(R.string.album_finished)
        findViewById<TextView>(R.id.promptAlbum).text = done.album.orEmpty()
        setText(findViewById(R.id.promptArtist), done.artist)
        findViewById<TextView>(R.id.promptRoom).text = getString(R.string.in_room, room)
        findViewById<ImageView>(R.id.promptCover).setImageBitmap(done.cover)
        findViewById<View>(R.id.promptPlay).contentDescription = getString(R.string.play_again)
        findViewById<View>(R.id.promptAnother).isEnabled = true
        showResumable(null)
        presentPrompt()
    }

    /**
     * A tap before the first idle cover is shown: waits for it with the
     * spinner, then offers to play its album.
     */
    private fun promptWhenCoverShown() {
        if (promptWaiting) return
        promptWaiting = true
        val end = busyBegin()
        var tries = 0
        lateinit var waiter: () -> Unit
        waiter = {
            // Posted: the waiters are told just before the cover is shown.
            handler.post {
                if (!hasIdleCover && ++tries < PROMPT_WAIT_TRIES) {
                    // That cover failed: wait for the next try.
                    idleWaiters += waiter
                } else {
                    end()
                    promptWaiting = false
                    if (hasIdleCover && !albumGrid.isShown) showPlayPrompt(true)
                }
            }
        }
        idleWaiters += waiter
        if (!idleLoading && showWhenLoaded == null) {
            handler.removeCallbacks(retryIdle)
            loadIdleCover()
        }
    }

    /** Puts [album] and its [cover] in the play prompt. */
    private fun showPromptAlbum(album: LibraryAlbum, cover: Bitmap?) {
        promptAlbum = album
        promptFinished = false
        showPromptTracks(false)
        findViewById<TextView>(R.id.promptLabel).setText(R.string.play_album_question)
        findViewById<View>(R.id.promptPlay).contentDescription = getString(R.string.play)
        prefs.roomName?.let { findViewById<TextView>(R.id.promptRoom).text = getString(R.string.play_in_room, it) }
        findViewById<TextView>(R.id.promptAlbum).text = album.title
        setText(findViewById(R.id.promptArtist), album.artist)
        findViewById<ImageView>(R.id.promptCover).setImageBitmap(cover)
    }

    /** Fills the prompt's lower row with the playing track and its cover, as the way back to it. */
    private fun showNowPlayingRow() {
        val track = lastUpdate?.track ?: return
        val art = (playingCover.drawable as? BitmapDrawable)?.bitmap
        showResumable(track to art, playing = true)
        val by = listOfNotNull(track.artist, track.album).joinToString(" · ")
        setText(findViewById(R.id.promptContinueSub), by)
    }

    /**
     * Shows what the room would resume, or with [playing] what it plays now,
     * with its art; hides the choice when there is nothing.
     */
    private fun showResumable(found: Pair<Track, Bitmap?>?, playing: Boolean = false) {
        val group = findViewById<View>(R.id.promptContinueGroup)
        if (found == null) {
            group.visibility = View.GONE
            return
        }
        findViewById<TextView>(R.id.promptContinueLabel)
            .setText(if (playing) R.string.now_playing_back else R.string.or_continue)
        findViewById<ImageView>(R.id.promptContinueIcon).apply {
            setImageResource(if (playing) R.drawable.ic_now_playing else R.drawable.ic_play)
            contentDescription = getString(if (playing) R.string.cd_now_playing_back else R.string.play)
        }
        val (track, art) = found
        findViewById<TextView>(R.id.promptContinueTitle).text = track.title
        val by = (if (track.isStream) track.album else track.artist).orEmpty()
        setText(
            findViewById(R.id.promptContinueSub),
            if (track.isStream || track.positionSec <= 0) by
            else getString(R.string.continue_at, by, clockTime(track.positionSec)).removePrefix(" · "),
        )
        val artView = findViewById<ImageView>(R.id.promptContinueArt)
        artView.setImageBitmap(art)
        artView.visibility = if (art != null) View.VISIBLE else View.GONE
        group.visibility = View.VISIBLE
    }

    /** Shows a random library album in the prompt and behind it, and gives the prompt its full time again. */
    private fun anotherAlbum() {
        val button = findViewById<View>(R.id.promptAnother)
        button.isEnabled = false
        handler.removeCallbacks(hidePrompt)
        handler.postDelayed(hidePrompt, PROMPT_SHOWN_MS)
        val serial = promptSerial
        val metrics = resources.displayMetrics
        val end = busyBegin()
        idleWorker.execute {
            val cover = try {
                idleCovers.nextAlbum(metrics.widthPixels, metrics.heightPixels)
            } catch (e: Throwable) {
                Log.w(TAG, "another album failed", e)
                null
            }
            runOnUiThread {
                end()
                if (serial != promptSerial) return@runOnUiThread
                button.isEnabled = true
                val album = cover?.album ?: return@runOnUiThread
                shownAlbum = album
                shownCover = cover.bitmap
                crossfadeIdle(cover.bitmap)
                showPromptAlbum(album, cover.bitmap)
            }
        }
    }

    /** Sends [command] to the speakers and keeps the controls shown a while longer. */
    private fun onControl(command: (String) -> Unit) {
        lastPlayingAt = SystemClock.elapsedRealtime()
        monitor.control(command, busyBegin())
        showControls(true)
    }

    /** Changes the group volume by [delta] and shows the new volume next to the room name. */
    private fun changeVolume(delta: Int) {
        showControls(true)
        monitor.control({ SonosApi.changeGroupVolume(it, delta) }, busyBegin()) { volume ->
            shownVolume = volume
            setText(roomView, roomLabel())
            handler.removeCallbacks(hideVolume)
            handler.postDelayed(hideVolume, VOLUME_SHOWN_MS)
        }
    }

    /** The room name, with the volume while it is shown. */
    private fun roomLabel(): String? {
        val volume = shownVolume ?: return roomName
        return getString(R.string.room_volume, roomName.orEmpty(), volume)
    }

    /** Sets the play/pause icon for [playing]. */
    private fun setPlayingNow(playing: Boolean) {
        if (playing == playingNow) return
        playingNow = playing
        playPause.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        showBackToIdle()
    }

    /**
     * Shows or hides the playback controls as [Prefs.playControls] allows. In
     * tap mode they hide again after [CONTROLS_SHOWN_MS].
     */
    private fun showControls(show: Boolean, animate: Boolean = true) {
        handler.removeCallbacks(hideControls)
        val setting = prefs.playControls
        if (setting == Prefs.CONTROLS_OFF) {
            controls.visibility = View.GONE
            controlsShown = false
            showBackToIdle(animate)
            showTracksButton(animate)
            return
        }
        val visible = show || setting == Prefs.CONTROLS_ALWAYS
        controlsShown = visible
        showBackToIdle(animate)
        showTracksButton(animate)
        // An open track list keeps them; closing it shows them for the full time again.
        if (visible && setting == Prefs.CONTROLS_TAP && !tracksOpen) handler.postDelayed(hideControls, CONTROLS_SHOWN_MS)
        controls.animate().cancel()
        if (visible) {
            if (controls.visibility != View.VISIBLE) controls.alpha = 0f
            controls.visibility = View.VISIBLE
            controls.animate().alpha(1f).setDuration(if (animate) CONTROLS_FADE_MS else 0)
        } else if (animate && controls.visibility == View.VISIBLE) {
            controls.animate().alpha(0f).setDuration(CONTROLS_FADE_MS)
                .withEndAction { controls.visibility = View.INVISIBLE }
        } else {
            controls.visibility = View.INVISIBLE
        }
    }

    /** Shows the track list button on the now-playing cover with the controls, when a track can be chosen. */
    private fun showTracksButton(animate: Boolean = true) {
        val show = controlsShown && canChooseTrack(lastUpdate?.track)
        if (animate) {
            fade(playingTracksButton, show)
        } else {
            playingTracksButton.animate().cancel()
            playingTracksButton.alpha = 1f
            playingTracksButton.visibility = if (show) View.VISIBLE else View.GONE
        }
    }

    /**
     * Shows the way to the idle screen on the now-playing screen: dimmed,
     * and at full strength while the controls are shown.
     */
    private fun showBackToIdle(animate: Boolean = true) {
        backToIdle.animate().cancel()
        if (mode == Mode.PLAYING) {
            if (backToIdle.visibility != View.VISIBLE) backToIdle.alpha = 0f
            backToIdle.visibility = View.VISIBLE
            backToIdle.animate().alpha(if (controlsShown) 1f else BACK_DIM_ALPHA)
                .setDuration(if (animate) CONTROLS_FADE_MS else 0)
        } else if (animate && backToIdle.visibility == View.VISIBLE) {
            backToIdle.animate().alpha(0f).setDuration(CONTROLS_FADE_MS)
                .withEndAction { backToIdle.visibility = View.GONE }
        } else {
            backToIdle.visibility = View.GONE
        }
    }

    /**
     * Goes to the idle screen while the room plays, starting from the playing
     * cover. Covers and the album grid can be browsed there; after
     * [BROWSE_MS] without a touch the now-playing screen comes back.
     */
    private fun startBrowsing() {
        browsing = true
        handler.removeCallbacks(endBrowse)
        handler.postDelayed(endBrowse, BROWSE_MS)
        showPlayingCoverIdle(lastUpdate?.track?.takeUnless { it.isStream }?.artUrl)
    }

    /**
     * Switches to the idle screen showing the now-playing cover, sharper
     * once loaded from [url] at screen size; a random cover without either.
     */
    private fun showPlayingCoverIdle(url: String?) {
        val art = (playingCover.drawable as? BitmapDrawable)?.bitmap
        setMode(Mode.IDLE, loadCover = art == null || url == null)
        if (art == null || url == null) return
        // The cover shown now at once, then sharper at screen size.
        shownAlbum = null
        shownCover = null
        crossfadeIdle(art, fast = true)
        playingCoverShown = true
        restartIdleInterval()
        val metrics = resources.displayMetrics
        artWorker.execute {
            val full = try {
                Bitmaps.download(url, metrics.widthPixels, metrics.heightPixels)
            } catch (e: Throwable) {
                Log.i(TAG, "playing cover failed: $e")
                null
            }
            runOnUiThread { if (full != null && mode == Mode.IDLE && playingCoverShown) idleFront.setImageBitmap(full) }
        }
    }

    /** Ends browsing; the now-playing screen comes back when [show] and the room still plays. */
    private fun stopBrowsing(show: Boolean = true) {
        handler.removeCallbacks(endBrowse)
        if (!browsing) return
        browsing = false
        if (show && playingNow) setMode(Mode.PLAYING) else updateOffHours()
    }

    /** Shows the track details and loads its cover art when it changed. */
    private fun showTrack(track: Track) {
        setText(titleView, track.title)
        setText(artistView, track.artist)
        followAlbumRun(track)
        setText(albumView, albumLine(track))
        setText(roomView, roomLabel())
        val skip = if (track.isStream) View.GONE else View.VISIBLE
        previousButton.visibility = skip
        nextButton.visibility = skip
        showTracksButton()
        followPlayingTracks(track)
        if (track.durationSec > 0) {
            progress.visibility = View.VISIBLE
            progress.progress = (track.positionSec * 1000L / track.durationSec).toInt().coerceIn(0, 1000)
        } else {
            progress.visibility = View.INVISIBLE
        }

        val url = track.artUrl
        if (url == shownArtUrl) return
        shownArtUrl = url
        if (url == null) {
            showArt(null)
            return
        }
        val coverPx = maxOf(coverFrame.layoutParams.width, MIN_COVER_PX)
        artWorker.execute {
            val art = try {
                Bitmaps.download(url, coverPx, coverPx)?.let { it to Bitmaps.backdrop(it) }
            } catch (e: Throwable) {
                // Also out of memory: a bad image must not stop the display.
                Log.i(TAG, "cover failed: $e")
                null
            }
            runOnUiThread { if (shownArtUrl == url) showArt(art?.first, art?.second) }
        }
    }

    /** Shows the cover and backdrop; without a cover the track details take the whole width. */
    private fun showArt(cover: Bitmap?, backdrop: Bitmap? = null) {
        playingCover.setImageBitmap(cover)
        coverFrame.visibility = if (cover != null) View.VISIBLE else View.GONE
        playingBackdrop.setImageBitmap(backdrop)
    }

    /** Crossfades between the idle and the now-playing screen. */
    private fun setMode(next: Mode, loadCover: Boolean = true) {
        if (next == mode) return
        mode = next
        if (next == Mode.PLAYING) {
            browsing = false
            finished = null
            handler.removeCallbacks(endBrowse)
        }
        val (show, hide) = if (next == Mode.PLAYING) playingLayer to idleLayer else idleLayer to playingLayer
        show.animate().cancel()
        hide.animate().cancel()
        show.alpha = 0f
        show.visibility = View.VISIBLE
        show.animate().alpha(1f).setDuration(FADE_MS)
        hide.animate().alpha(0f).setDuration(FADE_MS).withEndAction { hide.visibility = View.GONE }
        showPlayPrompt(false)
        closeAlbumGrid()
        if (next == Mode.IDLE) {
            closePlayingTracks(keepControls = false)
            showControls(false, animate = false)
            shownArtUrl = NOT_SHOWN
            if (loadCover) loadIdleCover()
        } else {
            showBackToIdle()
        }
        updateOffHours()
    }

    /** Applies the idle darkening and clock settings. */
    private fun applyIdleLook() {
        val filter = shade(255 * (100 - prefs.idleDarkenPct) / 100)
        idleFront.colorFilter = filter
        idleBack.colorFilter = filter
        findViewById<View>(R.id.clock).visibility = if (prefs.showClock) View.VISIBLE else View.GONE
    }

    /**
     * Blacks out the idle screen and dims the backlight to its minimum during
     * the off hours, unless something plays or a tap lifted it a moment ago.
     */
    private fun updateOffHours() {
        val now = Calendar.getInstance()
        val minute = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        val dark = mode == Mode.IDLE && !browsing && prefs.isOffHours(minute) &&
            SystemClock.elapsedRealtime() >= peekUntil
        if (dark == offHoursDark) return
        offHoursDark = dark
        offHoursCover.animate().cancel()
        if (dark) {
            showPlayPrompt(false)
            closeAlbumGrid()
            offHoursCover.alpha = 0f
            offHoursCover.visibility = View.VISIBLE
            offHoursCover.animate().alpha(1f).setDuration(FADE_MS * 2)
        } else {
            offHoursCover.animate().alpha(0f).setDuration(FADE_MS)
                .withEndAction { offHoursCover.visibility = View.GONE }
        }
        applyBrightness()
    }

    /** Minimum backlight during the off hours, else the brightness from settings. */
    private fun applyBrightness() {
        window.attributes = window.attributes.apply {
            screenBrightness = if (offHoursDark) 0f else prefs.windowBrightness
        }
    }

    /**
     * Shows the next idle cover: the one loaded ahead at once, else as soon as
     * it is loaded; retries after 10 s while none is shown. [slide] is the
     * swipe direction (-1 left, 1 right) to slide the cover in, 0 to fade.
     * [onEnd] is called once the cover is shown or failed.
     */
    private fun loadIdleCover(onEnd: (() -> Unit)? = null, slide: Int = 0) {
        onEnd?.let { idleWaiters += it }
        // The cover for this direction, else the other one.
        val ready = nextCovers.remove(slide) ?: nextCovers.keys.firstOrNull()?.let { nextCovers.remove(it) }
        if (ready != null) {
            showIdleCover(ready, slide)
            endIdleWaiters()
            preloadIdleCover()
        } else {
            showWhenLoaded = slide
            preloadIdleCover()
        }
    }

    /** Loads idle covers in the background until one is ready for each swipe direction. */
    private fun preloadIdleCover() {
        if (idleLoading) return
        val side = if (showWhenLoaded != null) 0 else SIDES.firstOrNull { it !in nextCovers } ?: return
        idleLoading = true
        val metrics = resources.displayMetrics
        idleWorker.execute {
            val cover = try {
                idleCovers.next(metrics.widthPixels, metrics.heightPixels)
            } catch (e: Throwable) {
                Log.w(TAG, "idle cover failed", e)
                null
            }
            // Lets the album grid fetch its covers ahead.
            val library = try {
                if (idleCovers.librarySize > 0) idleCovers.libraryAlbums() else null
            } catch (e: Throwable) {
                Log.w(TAG, "library failed", e)
                null
            }
            runOnUiThread {
                library?.let { albumGrid.setAlbums(it.first, it.second) }
                idleLoading = false
                val slide = showWhenLoaded
                if (slide == null) {
                    if (cover != null) {
                        nextCovers[side] = cover
                        preloadIdleCover()
                    }
                    return@runOnUiThread
                }
                showWhenLoaded = null
                endIdleWaiters()
                if (cover != null) {
                    showIdleCover(cover, slide)
                    preloadIdleCover()
                } else if (!hasIdleCover) {
                    handler.postDelayed(retryIdle, IDLE_RETRY_MS)
                }
            }
        }
    }

    /**
     * A sideways drag moves the screen with the finger and brings in the
     * idle cover loaded for that direction; an up or down drag brings in the
     * album grid. On the now-playing screen ([fromPlaying]) either drag
     * starts browsing. Other touches go to [detector] (tap).
     */
    private fun onScreenTouch(e: MotionEvent, detector: GestureDetector, fromPlaying: Boolean): Boolean {
        // An open track list takes the screen's drags; a tap closes it.
        if (fromPlaying && tracksOpen && !dragging && !gridDragging) return detector.onTouchEvent(e)
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            touchX = e.rawX
            touchY = e.rawY
            dragging = false
            gridDragging = false
            velocity?.recycle()
            velocity = VelocityTracker.obtain()
        }
        velocity?.addMovement(e)
        val dx = e.rawX - touchX
        val dy = e.rawY - touchY
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        val moving = !dragging && !gridDragging && e.actionMasked == MotionEvent.ACTION_MOVE
        if (moving && Math.abs(dx) > slop && Math.abs(dx) > 2 * Math.abs(dy)) {
            dragging = true
            touchX += Math.signum(dx) * slop // starts the screen from where it is, without a jump
            startDrag(fromPlaying)
            cancelGesture(e, detector)
        } else if (moving && Math.abs(dy) > slop && Math.abs(dy) > 2 * Math.abs(dx)) {
            gridDragging = true
            touchY += Math.signum(dy) * slop
            startGridDrag(fromPlaying)
            cancelGesture(e, detector)
        }
        if (!dragging && !gridDragging) return detector.onTouchEvent(e)
        val offset = if (dragging) e.rawX - touchX else e.rawY - touchY
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> if (dragging) dragTo(offset) else gridDragTo(offset)
            MotionEvent.ACTION_UP -> {
                val tracker = velocity
                tracker?.computeCurrentVelocity(1000)
                if (dragging) endDrag(offset, tracker?.xVelocity ?: 0f) else endGridDrag(offset, tracker?.yVelocity ?: 0f)
            }
            MotionEvent.ACTION_CANCEL -> if (dragging) endDrag(0f, 0f) else endGridDrag(0f, 0f)
        }
        return true
    }

    /** Tells [detector] the gesture it saw so far is over, as a drag took it. */
    private fun cancelGesture(e: MotionEvent, detector: GestureDetector) {
        val cancel = MotionEvent.obtain(e).apply { action = MotionEvent.ACTION_CANCEL }
        detector.onTouchEvent(cancel)
        cancel.recycle()
    }

    /**
     * The view a drag moves away: the idle cover, or the now-playing screen
     * with the idle screen shown beneath it. A drag from the now-playing
     * screen starts browsing; [endDragOut] ends it again if the drag is let go.
     */
    private fun startDragOut(fromPlaying: Boolean): View {
        if (!fromPlaying) {
            idleFront.animate().cancel()
            idleFront.translationX = 0f
            idleFront.translationY = 0f
            idleFront.alpha = 1f
            return idleFront
        }
        browsing = true
        handler.removeCallbacks(endBrowse)
        handler.postDelayed(endBrowse, BROWSE_MS)
        backToIdle.animate().cancel()
        backToIdle.visibility = View.GONE
        idleLayer.animate().cancel()
        idleLayer.alpha = 1f
        idleLayer.visibility = View.VISIBLE
        playingLayer.animate().cancel()
        return playingLayer
    }

    /**
     * Ends a drag that moved [out] away: when [away], the idle screen is kept
     * (switching to it from the now-playing screen); else [out] is back and a
     * drag from the now-playing screen stops browsing.
     */
    private fun endDragOut(out: View, away: Boolean) {
        if (out !== playingLayer) return
        if (away) {
            // The now-playing screen has left: switch to idle without a fade.
            mode = Mode.IDLE
            closePlayingTracks(keepControls = false)
            playingLayer.visibility = View.GONE
            playingLayer.translationX = 0f
            playingLayer.translationY = 0f
            playingLayer.alpha = 1f
            showControls(false, animate = false)
            shownArtUrl = NOT_SHOWN
            updateOffHours()
        } else {
            browsing = false
            handler.removeCallbacks(endBrowse)
            idleFront.alpha = 1f
            // The music may have stopped during the drag, making idle the screen to show.
            if (mode == Mode.PLAYING) idleLayer.visibility = View.GONE
            showBackToIdle()
        }
    }

    /** The view the current drag moves away. */
    private var dragOut: View? = null
    /** True when the open album grid was dragged in over the now-playing screen. */
    private var gridFromPlaying = false

    /** Starts an up or down drag that brings in the album grid; its albums load meanwhile. */
    private fun startGridDrag(fromPlaying: Boolean) {
        showPlayPrompt(false)
        gridFromPlaying = fromPlaying
        albumGrid.showArtist(null)
        dragOut = startDragOut(fromPlaying)
        loadGridAlbums()
    }

    /** Moves the screen [y] pixels up or down, with the grid coming in behind it from that edge. */
    private fun gridDragTo(y: Float) {
        val height = idleLayer.height.toFloat()
        dragOut?.translationY = y
        albumGrid.dragTo(if (y < 0) height + y else y - height)
    }

    /**
     * Ends a grid drag at [y] with the finger moving at [vy] px/s: a drag past
     * [SWIPE_UP_MIN_FRACTION] of the height, or a flick, opens the grid;
     * anything else slides it away again.
     */
    private fun endGridDrag(y: Float, vy: Float) {
        gridDragging = false
        velocity?.recycle()
        velocity = null
        val out = dragOut ?: return
        dragOut = null
        val height = idleLayer.height.toFloat()
        val side = if (y < 0) -1 else 1
        val flick = Math.abs(vy) > FLICK_PX_PER_SEC && Math.signum(vy).toInt() == side
        val open = y != 0f && (Math.abs(y) > height * SWIPE_UP_MIN_FRACTION || flick)
        val rest = 1f - minOf(1f, Math.abs(y) / height)
        val duration = maxOf(MIN_SETTLE_MS, (SLIDE_MS * if (open) rest else 1f - rest).toLong())
        albumGrid.settle(open, -side * height, duration)
        if (open) {
            out.animate().translationY(side * height).setDuration(duration)
                .setInterpolator(DecelerateInterpolator())
                .withEndAction {
                    out.translationY = 0f
                    endDragOut(out, away = true)
                }
            handler.removeCallbacks(closeGrid)
            handler.postDelayed(closeGrid, GRID_SHOWN_MS)
        } else {
            out.animate().translationY(0f).setDuration(duration).setInterpolator(DecelerateInterpolator())
                .withEndAction { endDragOut(out, away = false) }
        }
    }

    /** Gets the hidden cover view ready to be dragged in beside the screen moved away. */
    private fun startDrag(fromPlaying: Boolean) {
        idleBack.animate().cancel()
        dragOut = startDragOut(fromPlaying)
        // From the now-playing screen only the cover coming in shows.
        if (fromPlaying) idleFront.alpha = 0f
        idleBack.setImageDrawable(null)
        idleBack.translationX = 0f
        idleBack.translationY = 0f
        idleBack.alpha = 0f
        idleBack.bringToFront()
        findViewById<View>(R.id.clock).bringToFront()
        dragKey = null
    }

    /** Moves the screen [x] pixels sideways, with the cover for that direction coming in beside it. */
    private fun dragTo(x: Float) {
        val out = dragOut ?: return
        val width = idleLayer.width.toFloat()
        val side = if (x < 0) -1 else 1
        val key = if (side in nextCovers) side else nextCovers.keys.firstOrNull()
        if (key != dragKey) {
            dragKey = key
            idleBack.setImageBitmap(key?.let { nextCovers[it]?.bitmap })
        }
        if (key == null) {
            // Nothing to bring in yet: the screen moves a little to show the drag is felt.
            out.translationX = x * DRAG_RESISTANCE
            return
        }
        val progress = minOf(1f, Math.abs(x) / width)
        out.translationX = x
        out.alpha = 1f - progress
        idleBack.translationX = x - side * width
        idleBack.alpha = progress
    }

    /**
     * Ends a drag at [x] with the finger moving at [vx] px/s: a drag past
     * [SWIPE_MIN_FRACTION] of the width, or a flick, shows the new cover;
     * anything else puts the screen back.
     */
    private fun endDrag(x: Float, vx: Float) {
        dragging = false
        velocity?.recycle()
        velocity = null
        val out = dragOut ?: return
        dragOut = null
        val width = idleLayer.width.toFloat()
        val side = if (x < 0) -1 else 1
        val flick = Math.abs(vx) > FLICK_PX_PER_SEC && Math.signum(vx).toInt() == side
        val change = x != 0f && (Math.abs(x) > width * SWIPE_MIN_FRACTION || flick)
        val key = dragKey
        dragKey = null
        val cover = if (change && key != null) nextCovers.remove(key) else null
        val back = idleBack
        val rest = 1f - minOf(1f, Math.abs(x) / width)
        val duration = maxOf(MIN_SETTLE_MS, (SLIDE_MS * if (cover != null) rest else 1f - rest).toLong())
        if (cover == null) {
            out.animate().translationX(0f).alpha(1f).setDuration(duration).setInterpolator(DecelerateInterpolator())
                .withEndAction { if (!change) endDragOut(out, away = false) }
            back.animate().translationX(-side * width).alpha(0f).setDuration(duration)
                .setInterpolator(DecelerateInterpolator())
                .withEndAction {
                    back.setImageDrawable(null)
                    back.translationX = 0f
                }
            if (change) {
                // Nothing was ready: go to the idle screen and slide a cover in when it comes.
                if (out === playingLayer) {
                    out.animate().cancel()
                    idleFront.alpha = 1f
                    endDragOut(out, away = true)
                }
                nextIdleCover(side)
            }
            return
        }
        back.animate().translationX(0f).alpha(1f).setDuration(duration).setInterpolator(DecelerateInterpolator())
        val oldCover = idleFront
        out.animate().translationX(side * width).alpha(0f).setDuration(duration)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                if (out === playingLayer) {
                    endDragOut(out, away = true)
                } else {
                    (out as? ImageView)?.setImageDrawable(null)
                    out.translationX = 0f
                    out.alpha = 1f
                }
            }
        if (out === playingLayer) {
            oldCover.setImageDrawable(null)
            oldCover.alpha = 1f
        }
        idleFront = back
        idleBack = oldCover
        hasIdleCover = true
        playingCoverShown = false
        shownAlbum = cover.album
        shownCover = cover.bitmap
        restartIdleInterval()
        preloadIdleCover()
    }

    /** Shows [cover] as the idle cover, sliding in from the side for a swipe in direction [slide]. */
    private fun showIdleCover(cover: IdleCover, slide: Int) {
        shownAlbum = cover.album
        shownCover = cover.bitmap
        if (slide != 0 && hasIdleCover) slideIdle(cover.bitmap, slide) else crossfadeIdle(cover.bitmap)
    }

    private fun endIdleWaiters() {
        idleWaiters.forEach { it() }
        idleWaiters.clear()
    }

    /** Shows a new idle cover now, sliding it in in the swipe direction [slide], and starts the change interval over. */
    private fun nextIdleCover(slide: Int) {
        restartIdleInterval()
        loadIdleCover(busyBegin(), slide)
    }

    /** Starts the idle cover change interval over. */
    private fun restartIdleInterval() {
        handler.removeCallbacks(idleTick)
        handler.postDelayed(idleTick, prefs.idleIntervalMin * 60_000L)
    }

    /** Opens the grid of all library albums. */
    private fun openAlbumGrid() {
        showPlayPrompt(false)
        gridFromPlaying = false
        albumGrid.showArtist(null)
        albumGrid.show()
        handler.removeCallbacks(closeGrid)
        handler.postDelayed(closeGrid, GRID_SHOWN_MS)
        loadGridAlbums()
    }

    /** Reads the library's albums in the background and puts them in the grid. */
    private fun loadGridAlbums() {
        val end = busyBegin()
        idleWorker.execute {
            val found = try {
                idleCovers.libraryAlbums()
            } catch (e: Throwable) {
                Log.w(TAG, "library failed", e)
                null
            }
            runOnUiThread {
                end()
                if (found != null) albumGrid.setAlbums(found.first, found.second)
            }
        }
    }

    /** Closes the album grid by its back button or Back, returning to now playing if that is where it came from. */
    private fun leaveAlbumGrid() {
        closeAlbumGrid()
        if (gridFromPlaying) stopBrowsing()
        gridFromPlaying = false
    }

    private fun closeAlbumGrid() {
        handler.removeCallbacks(closeGrid)
        albumGrid.hide()
    }

    /** Shows [album] as the idle cover and offers to play it. */
    private fun pickAlbum(album: LibraryAlbum, ip: String) {
        val metrics = resources.displayMetrics
        val end = busyBegin()
        idleWorker.execute {
            val bitmap = try {
                Bitmaps.download("http://$ip:${SonosApi.PORT}${album.artPath}", metrics.widthPixels, metrics.heightPixels)
            } catch (e: Throwable) {
                Log.i(TAG, "album cover failed: $e")
                null
            }
            runOnUiThread {
                end()
                if (mode != Mode.IDLE || !albumGrid.isShown) return@runOnUiThread
                closeAlbumGrid()
                if (bitmap == null) return@runOnUiThread
                shownAlbum = album
                shownCover = bitmap
                crossfadeIdle(bitmap)
                restartIdleInterval()
                showPlayPrompt(true)
            }
        }
    }

    /** Fades [bitmap] in over the current idle cover, below the clock. */
    private fun crossfadeIdle(bitmap: Bitmap, fast: Boolean = false) {
        playingCoverShown = false
        idleBack.animate().cancel()
        idleFront.animate().cancel()
        idleFront.translationX = 0f
        idleFront.alpha = 1f
        idleBack.translationX = 0f
        idleBack.setImageBitmap(bitmap)
        idleBack.alpha = 0f
        idleBack.bringToFront()
        findViewById<View>(R.id.clock).bringToFront()
        val old = idleFront
        idleBack.animate().alpha(1f).setDuration(if (fast) FADE_MS else if (hasIdleCover) FADE_MS * 2 else FADE_MS)
            .withEndAction { old.setImageDrawable(null) }
        idleFront = idleBack
        idleBack = old
        hasIdleCover = true
    }

    /** Slides and fades [bitmap] in over the idle cover, pushing it out in the swipe direction [slide]. */
    private fun slideIdle(bitmap: Bitmap, slide: Int) {
        playingCoverShown = false
        val width = idleLayer.width.toFloat()
        val old = idleFront
        val new = idleBack
        old.animate().cancel()
        new.animate().cancel()
        new.setImageBitmap(bitmap)
        new.alpha = 0f
        new.translationX = -slide * width
        new.bringToFront()
        findViewById<View>(R.id.clock).bringToFront()
        new.animate().translationX(0f).alpha(1f).setDuration(SLIDE_MS).setInterpolator(DecelerateInterpolator())
        old.animate().translationX(slide * width).alpha(0f).setDuration(SLIDE_MS)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                old.setImageDrawable(null)
                old.translationX = 0f
                old.alpha = 1f
            }
        idleFront = new
        idleBack = old
        hasIdleCover = true
    }

    /**
     * Starts an action the person waits for. The spinner shows when it takes
     * longer than [BUSY_DELAY_MS]; call the returned function, on the main
     * thread, when it is done. Calls after the first do nothing.
     */
    private fun busyBegin(): () -> Unit {
        if (busyCount++ == 0) handler.postDelayed(showBusy, BUSY_DELAY_MS)
        var ended = false
        val generation = busyGeneration
        return {
            if (!ended && generation == busyGeneration) {
                ended = true
                if (--busyCount == 0) hideBusy()
            }
        }
    }

    /** Fades [view] in or out, unless it already is. */
    private fun fade(view: View, show: Boolean) {
        if (show == (view.visibility == View.VISIBLE && view.alpha > 0f)) return
        view.animate().cancel()
        if (show) {
            if (view.visibility != View.VISIBLE) view.alpha = 0f
            view.visibility = View.VISIBLE
            view.animate().alpha(1f).setDuration(CONTROLS_FADE_MS)
        } else {
            view.animate().alpha(0f).setDuration(CONTROLS_FADE_MS).withEndAction { view.visibility = View.GONE }
        }
    }

    /** Sets [text] on [view] and hides the view when the text is blank. */
    private fun setText(view: TextView, text: String?) {
        view.text = text
        view.visibility = if (text.isNullOrBlank()) View.GONE else View.VISIBLE
    }

    /** [sec] as m:ss, or h:mm:ss from an hour. */
    private fun clockTime(sec: Int): String =
        if (sec >= 3600) "%d:%02d:%02d".format(sec / 3600, sec / 60 % 60, sec % 60)
        else "%d:%02d".format(sec / 60, sec % 60)

    /** Sticky immersive full screen: no status or navigation bar. */
    @Suppress("DEPRECATION")
    private fun hideSystemBars() {
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            )
    }

    private companion object {
        const val TAG = "SonosDisplay"
        const val FADE_MS = 700L // screen crossfade duration
        const val MIN_COVER_PX = 320 // smallest size covers are downloaded at
        const val IDLE_RETRY_MS = 10_000L // retry delay while no idle cover is shown
        const val END_MARGIN_SEC = 8 // an album stopping this close to its last track's end has played through
        const val PROMPT_WAIT_TRIES = 3 // idle cover tries a tap waits through to offer the album
        const val OFF_HOURS_CHECK_MS = 30_000L // off-hours check interval
        const val PEEK_MS = 30_000L // how long a tap lifts the off-hours black screen
        const val NOT_SHOWN = "\u0000not-shown" // shownArtUrl before any art is shown
        const val CONTROLS_SHOWN_MS = 8_000L // how long a tap shows the playback controls
        const val PROMPT_SHOWN_MS = 15_000L // how long the play prompt waits for an answer
        const val CONTROLS_FADE_MS = 250L // playback controls fade duration
        const val SWIPE_MIN_FRACTION = 0.25f // share of the screen width a drag must cross to change the cover
        const val FLICK_PX_PER_SEC = 1000f // a faster sideways flick changes the cover however short
        const val DRAG_RESISTANCE = 0.25f // how far the cover follows a drag with nothing to bring in
        const val MIN_SETTLE_MS = 120L // shortest animation after a drag is let go
        const val SWIPE_UP_MIN_FRACTION = 0.25f // share of the screen height an up or down drag must cross to open the grid
        const val SLIDE_MS = 320L // how long a swiped-in idle cover takes to slide in
        val SIDES = listOf(-1, 1) // swipe directions an idle cover is loaded ahead for
        const val BUSY_DELAY_MS = 600L // an action shows the spinner after this
        const val BUSY_TURN_MS = 900L // one turn of the spinner
        const val BROWSE_MS = 30_000L // browsing while music plays ends after this without a touch
        const val BACK_DIM_ALPHA = 0.35f // the back arrow on the now-playing screen while the controls are hidden
        const val GRID_SHOWN_MS = 120_000L // the album grid closes after this without a touch
        const val TRACKS_SHOWN_MS = 30_000L // the now-playing track list closes after this without a touch
        const val VOLUME_STEP = 2 // volume change per tap on a volume button
        const val VOLUME_SHOWN_MS = 3_000L // how long the volume shows next to the room name
        const val PREVIEW_PX = 640 // width of the screen preview for the web settings
        const val BACKDROP_SHADE = 70 // 0-255 brightness multiplier for the now-playing backdrop

        /** A filter that darkens an image to [level]/255 of its brightness. */
        fun shade(level: Int) = PorterDuffColorFilter(Color.rgb(level, level, level), PorterDuff.Mode.MULTIPLY)
    }
}
