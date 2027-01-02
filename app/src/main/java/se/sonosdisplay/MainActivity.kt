package se.sonosdisplay

import android.Manifest
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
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
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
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
 * The home screen. Idle: a random shaded cover with a clock. While the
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
    private lateinit var playingTracks: PlayingTracks
    private lateinit var titleView: TextView
    private lateinit var artistView: TextView
    private lateinit var albumView: TextView
    private lateinit var roomView: TextView
    private lateinit var progress: ProgressBar
    private lateinit var mask: ScreenMaskView
    private lateinit var offHoursCover: View
    private lateinit var controls: View
    private lateinit var playPrompt: PlayPrompt
    private lateinit var playPause: ImageButton
    private lateinit var previousButton: View
    private lateinit var nextButton: View
    private lateinit var backToIdle: View
    private lateinit var albumGrid: AlbumGrid
    private lateinit var roomsPanel: RoomsPanel
    private lateinit var speakerLost: View
    private lateinit var busy: Busy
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
    /** The album that just ended, while the idle screen may still show its cover. */
    private var finished: FinishedAlbum? = null
    /** The last track seen playing, to tell when the album played to its end. */
    private var lastPlayedTrack: Track? = null

    /** True while a tap waits for the first idle cover to offer its album. */
    private var promptWaiting = false
    /** True once the speakers were found, which library covers need. */
    private var speakersFound = false

    /** Tries again to show an idle cover while none is shown. */
    private val retryIdle = Runnable { loadIdleCover() }

    /** True once an idle cover is shown. */
    private var hasIdleCover = false
    /** True while the next idle cover is loaded. */
    private var idleLoading = false
    /**
     * Idle covers loaded ahead, one for each swipe direction (-1 left, 1
     * right), so swipes either way show a cover at once. With folder
     * images on the idle screen, swipes bring album covers and key 0
     * holds the next folder image; see [aheadKeys].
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

    /** Where the finger went down on the idle screen, less the drag threshold once dragging. */
    private var touchX = 0f
    private var touchY = 0f
    /** True while a sideways drag moves the idle cover. */
    private var dragging = false
    /** True while a drag up brings in the album grid. */
    private var gridDragging = false
    /** True while a drag down brings in the rooms panel. */
    private var roomsDragging = false
    /** The key in [nextCovers] of the cover dragged in, or null when none is ready. */
    private var dragKey: Int? = null
    private var velocity: VelocityTracker? = null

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
    /** The factor the layout was last scaled by. */
    private var layoutScale = 1f

    /** Changes the idle cover every [Prefs.idleIntervalMin] minutes. */
    private val idleTick = object : Runnable {
        override fun run() {
            val idleShown = mode == Mode.IDLE && !offHoursDark && !playPrompt.isShown &&
                !albumGrid.isShown && !roomsPanel.isShown && !dragging && !gridDragging && !roomsDragging
            if (idleShown || !hasIdleCover) loadIdleCover()
            handler.postDelayed(this, prefs.idleIntervalMin * 60_000L)
        }
    }

    /**
     * True while the idle screen shows an album cover swiped in or picked
     * over the cover folder's images, which [backToPhotos] puts away again.
     */
    private var albumOverPhotos = false

    /**
     * Brings the folder images back [Prefs.pauseGraceSec] seconds after an
     * album cover was brought in over them and nothing was played or touched.
     */
    private val backToPhotos = object : Runnable {
        override fun run() {
            if (!photosWanted()) return
            if (playPrompt.isShown || albumGrid.isShown || dragging || gridDragging || offHoursDark) {
                // The setting can be 0, which would check without a pause.
                handler.postDelayed(this, maxOf(1000L, prefs.pauseGraceSec * 1000L))
                return
            }
            showPhotoAgain()
        }
    }

    /** True when an album cover covers the folder images and nothing else needs the idle screen. */
    private fun photosWanted() = albumOverPhotos && mode == Mode.IDLE && !browsing && !playingCoverShown

    /** Puts the next folder image in place of the album cover over them. */
    private fun showPhotoAgain() {
        restartIdleInterval()
        loadIdleCover()
    }

    /** Checks the off hours twice a minute. */
    private val offHoursTick = object : Runnable {
        override fun run() {
            updateOffHours()
            handler.postDelayed(this, OFF_HOURS_CHECK_MS)
        }
    }

    /** [Prefs.householdMoves] when this screen was made. */
    private var householdMoves = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        requestedOrientation = prefs.screenOrientation
        setContentView(R.layout.activity_main)
        // The layout has its own black background; the window's would be drawn under it.
        window.setBackgroundDrawable(null)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        fitToScreen()

        householdMoves = prefs.householdMoves
        monitor = PlaybackMonitor(applicationContext, prefs, this)
        idleCovers = IdleCovers(prefs, AlbumCollection.get(this)) { monitor.knownSpeakerIps }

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
        busy = Busy(findViewById(R.id.busy), findViewById(R.id.busyArc), handler)
        playingBackdrop.colorFilter = shade(BACKDROP_SHADE)
        bindControls()
        bindPlayPrompt()
        albumGrid = AlbumGrid(
            findViewById(R.id.albumGrid),
            ::pickAlbum,
            { leaveAlbumGrid() },
            covered = listOf(findViewById(R.id.settingsButton)),
            behind = listOf(findViewById(R.id.idleLayer), findViewById(R.id.playingLayer)),
        )
        findViewById<View>(R.id.settingsButton).setOnClickListener { openSettings() }
        roomsPanel = RoomsPanel(
            findViewById(R.id.roomsPanel), prefs, handler, busy,
            speakerIps = { listOfNotNull(prefs.lastSpeakerIp) + monitor.knownSpeakerIps },
            scale = { layoutScale },
            onGroupsChanged = { monitor.groupsChanged() },
        )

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
        startAfreshIfMoved()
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
        roomsPanel.close()
        monitor.stop()
        // Actions still queued were dropped with the polling.
        busy.reset()
        handler.removeCallbacks(idleTick)
        handler.removeCallbacks(offHoursTick)
        handler.removeCallbacks(backToPhotos)
        super.onStop()
    }

    override fun onDestroy() {
        prefs.removeListener(prefsListener)
        if (WebServer.host === this) WebServer.host = null
        idleWorker.shutdownNow()
        artWorker.shutdownNow()
        roomsPanel.destroy()
        albumGrid.destroy()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    /** Runs [action] on the main thread, unless the screen is gone by then, as after turning to portrait. */
    private fun whileAlive(action: () -> Unit) = runOnUiThread { if (!isDestroyed) action() }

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
        // On the home screen Back closes the rooms, a track list, the play prompt or the album grid, else ends browsing.
        when {
            roomsPanel.isShown -> roomsPanel.hide()
            albumGrid.isShown -> leaveAlbumGrid()
            playingTracks.isOpen -> playingTracks.close()
            playPrompt.isOpen -> playPrompt.back()
            else -> stopBrowsing()
        }
    }

    /**
     * Keeps the rooms, the album grid, the play prompt and track lists open
     * while they are used. A swipe up on the rooms panel closes it.
     */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        roomsPanel.touched()
        if (roomsPanel.isShown && !roomsDragging) {
            val taken = roomsPanel.closing
            if (roomsPanel.swipe(event)) {
                // The rows under the finger let go of the touch the swipe took.
                if (!taken) {
                    val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
                    super.dispatchTouchEvent(cancel)
                    cancel.recycle()
                }
                return true
            }
        }
        playingTracks.touched()
        playPrompt.touched()
        scheduleBackToPhotos()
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
                layoutScale = Scaler.factor(v, w, h)
                v.post { Scaler.apply(v, layoutScale) }
            }
        }
    }

    /** Starts the screen again when the frame moved to another Sonos system since it was made. */
    private fun startAfreshIfMoved() {
        if (prefs.householdMoves != householdMoves) handler.post { recreate() }
    }

    /** Applies a changed setting, whether changed here, in the settings screen or in the web settings. */
    private fun onSettingChanged(key: String?) {
        when (key) {
            "portrait", "upside_down" -> requestedOrientation = prefs.screenOrientation
            "corner_radius_dp" -> mask.reload()
            "idle_darken_pct", "show_clock", "clock_corner", "clock_style", "clock_playing" -> applyIdleLook()
            "play_controls" -> showControls(false, animate = false)
            "brightness_pct" -> applyBrightness()
            "off_hours", "off_start_min", "off_end_min" -> updateOffHours()
            "idle_interval_min" -> {
                handler.removeCallbacks(idleTick)
                handler.postDelayed(idleTick, prefs.idleIntervalMin * 60_000L)
            }
            "use_cover_folder", "albums_library", "albums_favorites", "albums_playlists",
            "albums_stations" -> {
                nextCovers.clear()
                idleCovers.rewindImages()
                if (mode == Mode.IDLE) loadIdleCover()
            }
            // A background sync changed the collection: the shown cover stays, the albums loaded ahead and the grid follow.
            "collection_version" -> {
                nextCovers.values.removeAll { it.album != null }
                preloadIdleCover()
            }
            // Another Sonos system: its albums and covers in place of the old ones.
            "household_moves" -> if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) startAfreshIfMoved()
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
    private fun albumEnded(track: Track) = mode == Mode.PLAYING && !browsing && playingTracks.playedThrough(track)

    /**
     * Offers to play the album that just ended again: over its cover on the
     * idle screen, or with the photos from a tap on the next photo.
     */
    private fun showAlbumFinished(track: Track) {
        val art = (playingCover.drawable as? BitmapDrawable)?.bitmap
        finished = FinishedAlbum(track.album, QueueAlbum.albumArtist(track), art, playingTracks.run)
        if (prefs.useCoverFolder) return setMode(Mode.IDLE)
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
            if (playingTracks.isOpen) playingTracks.close()
            else if (prefs.playControls == Prefs.CONTROLS_TAP) showControls(controls.visibility != View.VISIBLE)
        }
        coverFrame = findViewById(R.id.coverFrame)
        playingTracks = PlayingTracks(
            this, monitor, handler, busy,
            currentTrack = { lastUpdate?.track },
            onScreen = { mode == Mode.PLAYING },
            showControls = { showControls(it) },
            onRunRead = { lastUpdate?.track?.let { setText(albumView, playingTracks.albumLine(it)) } },
            onPick = ::pickQueueTrack,
        )
        val playingTouch = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                val track = lastUpdate?.track
                if (!playingTracks.isOpen && track != null && !track.isStream && hits(artistView, e)) {
                    openArtist(QueueAlbum.artistNames(track), fromPlaying = true)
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

    /** Wires the tap on the idle screen that offers to play the cover's album, and the prompt. */
    private fun bindPlayPrompt() {
        idleLayer.setOnClickListener {
            when {
                browsing && playingCoverShown -> stopBrowsing()
                // Over a photo too: the photos come back at once when an album ends.
                finished != null && (playingCoverShown || prefs.useCoverFolder && shownAlbum == null) ->
                    showFinishedPrompt()
                !hasIdleCover -> promptWhenCoverShown()
                else -> showPlayPrompt(true)
            }
        }
        val swipe = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapUp(e: MotionEvent) = idleLayer.performClick()
        })
        idleLayer.setOnTouchListener { _, event -> onScreenTouch(event, swipe, fromPlaying = false) }
        playPrompt = PlayPrompt(
            this, prefs, monitor, handler, busy,
            onPlayAlbum = ::playAlbum,
            onPlayQueue = ::playQueueFrom,
            onContinue = {
                if (playingNow) {
                    stopBrowsing()
                } else {
                    stopBrowsing(show = false)
                    monitor.control(SonosApi::play, busy.begin())
                }
            },
            // Turning the album down brings the photos back at once.
            onCancel = { if (photosWanted()) showPhotoAgain() },
            onAnother = ::anotherAlbum,
            onBrowse = ::openAlbumGrid,
            onArtist = { openArtist(listOf(it), fromPlaying = false) },
        )
    }

    /** Plays [album] in full, starting from the track whose file is [startUri] when given. */
    private fun playAlbum(album: LibraryAlbum?, startUri: String?) {
        // The new album shows on the now-playing screen once it plays.
        stopBrowsing(show = false)
        if (album != null) {
            monitor.control({ ip ->
                val uuid = monitor.coordinatorUuid ?: throw IOException("no group coordinator yet")
                SonosApi.playAlbum(ip, uuid, album, startUri)
            }, busy.begin())
        }
    }

    /** Plays the queue, holding the finished album, from queue track [number]. */
    private fun playQueueFrom(number: Int) {
        monitor.control({
            SonosApi.seekTrack(it, number)
            SonosApi.play(it)
        }, busy.begin())
    }

    /** True when [e] falls on [view] as shown. */
    private fun hits(view: View, e: MotionEvent): Boolean {
        if (!view.isShown) return false
        val rect = android.graphics.Rect()
        return view.getGlobalVisibleRect(rect) && rect.contains(e.rawX.toInt(), e.rawY.toInt())
    }

    /**
     * Opens the album grid on the albums of the first of [names] that the
     * library has any by; nothing happens when it has none. From the
     * now-playing screen ([fromPlaying]) it starts browsing, and leaving the
     * grid returns there.
     */
    private fun openArtist(names: List<String>, fromPlaying: Boolean) {
        if (names.isEmpty()) return
        val end = busy.begin()
        idleWorker.execute {
            val found = try {
                idleCovers.libraryAlbums()
            } catch (e: Throwable) {
                Log.w(TAG, "library failed", e)
                null
            }
            whileAlive {
                end()
                if (found == null) return@whileAlive
                albumGrid.setAlbums(found)
                val name = names.firstOrNull { albumGrid.albumsBy(it).isNotEmpty() } ?: return@whileAlive
                if (fromPlaying) {
                    if (mode != Mode.PLAYING) return@whileAlive
                    startBrowsing()
                } else if (mode != Mode.IDLE) {
                    return@whileAlive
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

    /** Plays queue track [track] of the playing album. */
    private fun pickQueueTrack(track: AlbumTrack) {
        onControl {
            SonosApi.seekTrack(it, track.queueNumber)
            SonosApi.play(it)
        }
    }

    /**
     * Shows the prompt for the album of the idle cover, or over a folder
     * image the prompt to continue what the room would resume; or hides it.
     * Nothing is shown before a room is chosen.
     */
    private fun showPlayPrompt(show: Boolean) {
        val album = shownAlbum
        val room = prefs.roomName
        if (!show || room == null || mode != Mode.IDLE) return playPrompt.hide()
        // While the room plays it offers the way back to it instead.
        val playing = if (playingNow) {
            lastUpdate?.track?.let { it to (playingCover.drawable as? BitmapDrawable)?.bitmap }
        } else {
            null
        }
        if (album == null) {
            return playPrompt.openResume(room, playing) {
                mode == Mode.IDLE && shownAlbum == null && !albumGrid.isShown && !offHoursDark
            }
        }
        playPrompt.open(album, shownCover, playing, resume = !playingNow)
    }

    /** Offers to play the album that just ended again, from the start or from one of its tracks. */
    private fun showFinishedPrompt() {
        val done = finished ?: return
        val room = prefs.roomName ?: return
        if (mode != Mode.IDLE || albumGrid.isShown) return
        playPrompt.openFinished(done, room)
    }

    /**
     * A tap before the first idle cover is shown: waits for it with the
     * spinner, then offers to play its album.
     */
    private fun promptWhenCoverShown() {
        if (promptWaiting) return
        promptWaiting = true
        val end = busy.begin()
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

    /** Shows a random library album in the prompt and behind it. */
    private fun anotherAlbum() {
        val stillAsked = playPrompt.lookForAnother()
        val metrics = resources.displayMetrics
        val end = busy.begin()
        idleWorker.execute {
            val cover = try {
                idleCovers.nextAlbum(metrics.widthPixels, metrics.heightPixels)
            } catch (e: Throwable) {
                Log.w(TAG, "another album failed", e)
                null
            }
            whileAlive {
                end()
                if (!stillAsked()) return@whileAlive
                playPrompt.anotherFound()
                val album = cover?.album ?: return@whileAlive
                shownAlbum = album
                shownCover = cover.bitmap
                noteAlbumOverPhotos(true)
                crossfadeIdle(cover.bitmap)
                playPrompt.setAlbum(album, cover.bitmap)
            }
        }
    }

    /** Sends [command] to the speakers and keeps the controls shown a while longer. */
    private fun onControl(command: (String) -> Unit) {
        lastPlayingAt = SystemClock.elapsedRealtime()
        monitor.control(command, busy.begin())
        showControls(true)
    }

    /** Changes the group volume by [delta] and shows the new volume next to the room name. */
    private fun changeVolume(delta: Int) {
        showControls(true)
        monitor.control({ SonosApi.changeGroupVolume(it, delta) }, busy.begin()) { volume ->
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
        if (visible && setting == Prefs.CONTROLS_TAP && !playingTracks.isOpen) handler.postDelayed(hideControls, CONTROLS_SHOWN_MS)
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
    private fun showTracksButton(animate: Boolean = true) = playingTracks.showButton(controlsShown, animate)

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
            whileAlive { if (full != null && mode == Mode.IDLE && playingCoverShown) idleFront.setImageBitmap(full) }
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
        playingTracks.readRun(track)
        setText(albumView, playingTracks.albumLine(track))
        setText(roomView, roomLabel())
        val skip = if (track.isStream) View.GONE else View.VISIBLE
        previousButton.visibility = skip
        nextButton.visibility = skip
        showTracksButton()
        playingTracks.follow(track)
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
                Bitmaps.downloadArt(track, coverPx, coverPx)?.let { it to Bitmaps.backdrop(it) }
            } catch (e: Throwable) {
                // Also out of memory: a bad image must not stop the display.
                Log.i(TAG, "cover failed: $e")
                null
            }
            whileAlive { if (shownArtUrl == url) showArt(art?.first, art?.second) }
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
            playingTracks.close(keepControls = false)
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
        val shown = { on: Boolean -> if (on) View.VISIBLE else View.GONE }
        val big = findViewById<ClockView>(R.id.clock)
        val corner = findViewById<ClockView>(R.id.clockCorner)
        val playing = findViewById<ClockView>(R.id.playingClock)
        big.visibility = shown(prefs.showClock && !prefs.clockInCorner)
        corner.visibility = shown(prefs.showClock && prefs.clockInCorner)
        playing.visibility = shown(prefs.clockWhilePlaying)
        for (clock in arrayOf(big, corner, playing)) clock.style = prefs.clockStyle
    }

    /** Puts the idle clocks back above the covers after the covers were reordered. */
    private fun clocksToFront() {
        findViewById<View>(R.id.clock).bringToFront()
        findViewById<View>(R.id.clockCorner).bringToFront()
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
        val ready = nextCovers.remove(slide) ?: nextCovers.keys.firstOrNull { sameKind(it, slide) }?.let { nextCovers.remove(it) }
        if (ready != null) {
            showIdleCover(ready, slide)
            endIdleWaiters()
            preloadIdleCover()
        } else {
            showWhenLoaded = slide
            preloadIdleCover()
        }
    }

    /**
     * Keys of the covers loaded ahead: the swipe directions, and with folder
     * images on the idle screen also 0, the next image, as swipes there
     * bring album covers to play instead.
     */
    private fun aheadKeys(): List<Int> = if (prefs.useCoverFolder) listOf(0) + SIDES else SIDES

    /** True when the covers loaded ahead for keys [a] and [b] are of the same kind. */
    private fun sameKind(a: Int, b: Int) = !prefs.useCoverFolder || (a == 0) == (b == 0)

    /** Loads idle covers in the background until one is ready for each key in [aheadKeys]. */
    private fun preloadIdleCover() {
        if (idleLoading) return
        val side = showWhenLoaded ?: aheadKeys().firstOrNull { it !in nextCovers } ?: return
        val album = prefs.useCoverFolder && side != 0
        idleLoading = true
        val metrics = resources.displayMetrics
        idleWorker.execute {
            val cover = try {
                if (album) {
                    idleCovers.nextAlbum(metrics.widthPixels, metrics.heightPixels)
                } else {
                    idleCovers.next(metrics.widthPixels, metrics.heightPixels)
                }
            } catch (e: Throwable) {
                Log.w(TAG, "idle cover failed", e)
                null
            }
            // Lets the album grid fetch its covers ahead.
            val library = try {
                if (idleCovers.hasAlbums) idleCovers.libraryAlbums() else null
            } catch (e: Throwable) {
                Log.w(TAG, "library failed", e)
                null
            }
            whileAlive {
                library?.let { albumGrid.setAlbums(it) }
                idleLoading = false
                val slide = showWhenLoaded
                if (slide == null) {
                    if (cover != null) {
                        nextCovers[side] = cover
                        preloadIdleCover()
                    }
                    return@whileAlive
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
     * idle cover loaded for that direction; a drag up brings in the album
     * grid, and a drag down the rooms panel over the screen. On the
     * now-playing screen ([fromPlaying]) a sideways drag or one up starts
     * browsing. Other touches go to [detector] (tap).
     */
    private fun onScreenTouch(e: MotionEvent, detector: GestureDetector, fromPlaying: Boolean): Boolean {
        // An open track list takes the screen's drags; a tap closes it.
        if (fromPlaying && playingTracks.isOpen && !dragging && !gridDragging && !roomsDragging) {
            return detector.onTouchEvent(e)
        }
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            touchX = e.rawX
            touchY = e.rawY
            dragging = false
            gridDragging = false
            roomsDragging = false
            velocity?.recycle()
            velocity = VelocityTracker.obtain()
        }
        velocity?.addMovement(e)
        val dx = e.rawX - touchX
        val dy = e.rawY - touchY
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        val moving = !dragging && !gridDragging && !roomsDragging && e.actionMasked == MotionEvent.ACTION_MOVE
        if (moving && Math.abs(dx) > slop && Math.abs(dx) > 2 * Math.abs(dy)) {
            dragging = true
            touchX += Math.signum(dx) * slop // starts the screen from where it is, without a jump
            startDrag(fromPlaying)
            cancelGesture(e, detector)
        } else if (moving && dy < -slop && Math.abs(dy) > 2 * Math.abs(dx)) {
            gridDragging = true
            touchY -= slop
            startGridDrag(fromPlaying)
            cancelGesture(e, detector)
        } else if (moving && dy > slop && Math.abs(dy) > 2 * Math.abs(dx)) {
            roomsDragging = true
            touchY += slop
            cancelGesture(e, detector)
        }
        if (!dragging && !gridDragging && !roomsDragging) return detector.onTouchEvent(e)
        val offset = if (dragging) e.rawX - touchX else e.rawY - touchY
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> when {
                dragging -> dragTo(offset)
                gridDragging -> gridDragTo(minOf(0f, offset))
                else -> roomsPanel.dragTo(maxOf(0f, offset))
            }
            MotionEvent.ACTION_UP -> {
                val tracker = velocity
                tracker?.computeCurrentVelocity(1000)
                when {
                    dragging -> endDrag(offset, tracker?.xVelocity ?: 0f)
                    gridDragging -> endGridDrag(minOf(0f, offset), tracker?.yVelocity ?: 0f)
                    else -> endRoomsDrag(maxOf(0f, offset), tracker?.yVelocity ?: 0f)
                }
            }
            MotionEvent.ACTION_CANCEL -> when {
                dragging -> endDrag(0f, 0f)
                gridDragging -> endGridDrag(0f, 0f)
                else -> endRoomsDrag(0f, 0f)
            }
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
            playingTracks.close(keepControls = false)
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

    /** Starts a drag up that brings in the album grid; its albums load meanwhile. */
    private fun startGridDrag(fromPlaying: Boolean) {
        showPlayPrompt(false)
        gridFromPlaying = fromPlaying
        albumGrid.showArtist(null)
        dragOut = startDragOut(fromPlaying)
        loadGridAlbums()
    }

    /** Moves the screen [y] pixels up, with the grid coming in behind it from the bottom. */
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

    /**
     * Ends a drag down at [y] with the finger moving at [vy] px/s: a drag past
     * [SWIPE_UP_MIN_FRACTION] of the height, or a flick, opens the rooms
     * panel; anything else slides it away again.
     */
    private fun endRoomsDrag(y: Float, vy: Float) {
        roomsDragging = false
        velocity?.recycle()
        velocity = null
        if (!roomsPanel.isShown) return
        val height = idleLayer.height.toFloat()
        val open = y > 0f && (y > height * SWIPE_UP_MIN_FRACTION || vy > FLICK_PX_PER_SEC)
        val rest = 1f - minOf(1f, y / height)
        roomsPanel.settle(open, maxOf(MIN_SETTLE_MS, (SLIDE_MS * if (open) rest else 1f - rest).toLong()))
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
        clocksToFront()
        dragKey = null
    }

    /** Moves the screen [x] pixels sideways, with the cover for that direction coming in beside it. */
    private fun dragTo(x: Float) {
        val out = dragOut ?: return
        val width = idleLayer.width.toFloat()
        val side = if (x < 0) -1 else 1
        val key = if (side in nextCovers) side else nextCovers.keys.firstOrNull { sameKind(it, side) }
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
        noteAlbumOverPhotos(key != 0)
        restartIdleInterval()
        preloadIdleCover()
    }

    /** Shows [cover] as the idle cover, sliding in from the side for a swipe in direction [slide]. */
    private fun showIdleCover(cover: IdleCover, slide: Int) {
        shownAlbum = cover.album
        shownCover = cover.bitmap
        cover.image?.let { prefs.lastImage = it }
        noteAlbumOverPhotos(slide != 0)
        if (slide != 0 && hasIdleCover) slideIdle(cover.bitmap, slide) else crossfadeIdle(cover.bitmap)
    }

    /**
     * Notes whether the idle cover just shown is an album [brought] in over
     * the cover folder's images, and starts the wait to bring them back.
     */
    private fun noteAlbumOverPhotos(brought: Boolean) {
        albumOverPhotos = brought && prefs.useCoverFolder && shownAlbum != null
        scheduleBackToPhotos()
    }

    /** Starts the wait in [backToPhotos] over while an album cover is shown over the folder images. */
    private fun scheduleBackToPhotos() {
        handler.removeCallbacks(backToPhotos)
        if (albumOverPhotos) handler.postDelayed(backToPhotos, prefs.pauseGraceSec * 1000L)
    }

    private fun endIdleWaiters() {
        idleWaiters.forEach { it() }
        idleWaiters.clear()
    }

    /** Shows a new idle cover now, sliding it in in the swipe direction [slide], and starts the change interval over. */
    private fun nextIdleCover(slide: Int) {
        restartIdleInterval()
        loadIdleCover(busy.begin(), slide)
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
        val end = busy.begin()
        idleWorker.execute {
            val found = try {
                idleCovers.libraryAlbums()
            } catch (e: Throwable) {
                Log.w(TAG, "library failed", e)
                null
            }
            whileAlive {
                end()
                if (found != null) albumGrid.setAlbums(found)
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
        val end = busy.begin()
        idleWorker.execute {
            val bitmap = try {
                Bitmaps.download(Bitmaps.coverUrl(album, ip), metrics.widthPixels, metrics.heightPixels)
            } catch (e: Throwable) {
                Log.i(TAG, "album cover failed: $e")
                null
            }
            whileAlive {
                end()
                if (mode != Mode.IDLE || !albumGrid.isShown) return@whileAlive
                closeAlbumGrid()
                if (bitmap == null) return@whileAlive
                shownAlbum = album
                shownCover = bitmap
                noteAlbumOverPhotos(true)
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
        clocksToFront()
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
        clocksToFront()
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
        const val PROMPT_WAIT_TRIES = 3 // idle cover tries a tap waits through to offer the album
        const val OFF_HOURS_CHECK_MS = 30_000L // off-hours check interval
        const val PEEK_MS = 30_000L // how long a tap lifts the off-hours black screen
        const val NOT_SHOWN = "\u0000not-shown" // shownArtUrl before any art is shown
        const val CONTROLS_SHOWN_MS = 8_000L // how long a tap shows the playback controls
        const val SWIPE_MIN_FRACTION = 0.25f // share of the screen width a drag must cross to change the cover
        const val FLICK_PX_PER_SEC = 1000f // a faster sideways flick changes the cover however short
        const val DRAG_RESISTANCE = 0.25f // how far the cover follows a drag with nothing to bring in
        const val MIN_SETTLE_MS = 120L // shortest animation after a drag is let go
        const val SWIPE_UP_MIN_FRACTION = 0.25f // share of the screen height a drag up or down must cross to open the grid or the rooms
        const val SLIDE_MS = 320L // how long a swiped-in idle cover takes to slide in
        val SIDES = listOf(-1, 1) // swipe directions an idle cover is loaded ahead for
        const val BROWSE_MS = 30_000L // browsing while music plays ends after this without a touch
        const val BACK_DIM_ALPHA = 0.35f // the back arrow on the now-playing screen while the controls are hidden
        const val GRID_SHOWN_MS = 120_000L // the album grid closes after this without a touch
        const val VOLUME_STEP = 2 // volume change per tap on a volume button
        const val VOLUME_SHOWN_MS = 3_000L // how long the volume shows next to the room name
        const val PREVIEW_PX = 640 // width of the screen preview for the web settings
        const val BACKDROP_SHADE = 70 // 0-255 brightness multiplier for the now-playing backdrop
    }
}
