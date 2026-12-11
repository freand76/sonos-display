package se.sonosdisplay

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import se.sonosdisplay.sonos.PlaybackMonitor
import se.sonosdisplay.sonos.TransportState
import se.sonosdisplay.sonos.Track
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * The frame's home screen. Idle: a random shaded cover with a nixie clock.
 * While the selected Sonos room plays: its cover art and track details.
 */
class MainActivity : AppCompatActivity(), PlaybackMonitor.Listener {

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
    private lateinit var titleView: TextView
    private lateinit var artistView: TextView
    private lateinit var albumView: TextView
    private lateinit var roomView: TextView
    private lateinit var progress: ProgressBar
    private lateinit var mask: ScreenMaskView

    private var mode = Mode.IDLE
    private var lastPlayingAt = 0L
    /** Art URL currently shown; NOT_SHOWN forces the next track to set its art, even "none". */
    private var shownArtUrl: String? = NOT_SHOWN
    private var hasIdleCover = false
    private var idleLoading = false

    private val idleTick = object : Runnable {
        override fun run() {
            if (mode == Mode.IDLE || !hasIdleCover) loadIdleCover()
            handler.postDelayed(this, prefs.idleIntervalMin * 60_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        prefs = Prefs(this)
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

        idleFront.colorFilter = shade(IDLE_SHADE)
        idleBack.colorFilter = shade(IDLE_SHADE)
        playingBackdrop.colorFilter = shade(BACKDROP_SHADE)
        findViewById<View>(R.id.settingsButton).setOnClickListener { openSettings() }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), 1)
        }
    }

    override fun onStart() {
        super.onStart()
        mask.reload()
        monitor.start()
        handler.post(idleTick)
    }

    override fun onStop() {
        monitor.stop()
        handler.removeCallbacks(idleTick)
        super.onStop()
    }

    override fun onDestroy() {
        idleWorker.shutdownNow()
        artWorker.shutdownNow()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_ENTER) {
            openSettings()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // This is the home screen; there is nothing to go back to.
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        hasIdleCover = false
        handler.removeCallbacks(idleTick)
        handler.post(idleTick)
    }

    private fun openSettings() = startActivity(Intent(this, SettingsActivity::class.java))

    override fun onPlaybackUpdate(update: PlaybackMonitor.Update) {
        val track = update.track
        val now = SystemClock.elapsedRealtime()
        val playing = update.state == TransportState.PLAYING ||
            (update.state == TransportState.TRANSITIONING && mode == Mode.PLAYING)
        if (playing && track != null) {
            lastPlayingAt = now
            showTrack(track, update.roomName)
            setMode(Mode.PLAYING)
        } else if (mode == Mode.PLAYING && now - lastPlayingAt > prefs.pauseGraceSec * 1000L) {
            setMode(Mode.IDLE)
        }
    }

    private fun showTrack(track: Track, roomName: String?) {
        setText(titleView, track.title)
        setText(artistView, track.artist)
        setText(albumView, track.album)
        setText(roomView, roomName)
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
        artWorker.execute {
            val bitmap = try {
                Bitmaps.download(url, COVER_PX, COVER_PX)
            } catch (e: IOException) {
                Log.i(TAG, "cover download failed: ${e.message}")
                null
            }
            val backdrop = bitmap?.let { Bitmaps.backdrop(it) }
            runOnUiThread { if (shownArtUrl == url) showArt(bitmap, backdrop) }
        }
    }

    /** Without art the track details take the whole screen; nothing is drawn in its place. */
    private fun showArt(cover: Bitmap?, backdrop: Bitmap? = null) {
        playingCover.setImageBitmap(cover)
        playingCover.visibility = if (cover != null) View.VISIBLE else View.GONE
        playingBackdrop.setImageBitmap(backdrop)
    }

    private fun setMode(next: Mode) {
        if (next == mode) return
        mode = next
        val (show, hide) = if (next == Mode.PLAYING) playingLayer to idleLayer else idleLayer to playingLayer
        show.animate().cancel()
        hide.animate().cancel()
        show.alpha = 0f
        show.visibility = View.VISIBLE
        show.animate().alpha(1f).setDuration(FADE_MS)
        hide.animate().alpha(0f).setDuration(FADE_MS).withEndAction { hide.visibility = View.GONE }
        if (next == Mode.IDLE) {
            shownArtUrl = NOT_SHOWN // re-show the art when playback resumes
            loadIdleCover()
        }
    }

    private fun loadIdleCover() {
        if (idleLoading) return
        idleLoading = true
        val metrics = resources.displayMetrics
        idleWorker.execute {
            val bitmap = try {
                idleCovers.next(metrics.widthPixels, metrics.heightPixels)
            } catch (e: Exception) {
                Log.w(TAG, "idle cover failed", e)
                null
            }
            runOnUiThread {
                idleLoading = false
                if (bitmap != null) {
                    crossfadeIdle(bitmap)
                } else if (!hasIdleCover) {
                    // Speakers may not be discovered yet right after start.
                    handler.postDelayed({ loadIdleCover() }, IDLE_RETRY_MS)
                }
            }
        }
    }

    private fun crossfadeIdle(bitmap: Bitmap) {
        idleBack.animate().cancel()
        idleBack.setImageBitmap(bitmap)
        idleBack.alpha = 0f
        idleBack.bringToFront()
        // Keep the clock above both covers.
        findViewById<View>(R.id.clock).bringToFront()
        val old = idleFront
        idleBack.animate().alpha(1f).setDuration(if (hasIdleCover) FADE_MS * 2 else FADE_MS)
            .withEndAction { old.setImageDrawable(null) }
        idleFront = idleBack
        idleBack = old
        hasIdleCover = true
    }

    private fun setText(view: TextView, text: String?) {
        view.text = text
        view.visibility = if (text.isNullOrBlank()) View.GONE else View.VISIBLE
    }

    // WindowInsetsController needs API 30; the frame runs API 23.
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
        const val FADE_MS = 700L
        const val COVER_PX = 640
        const val IDLE_RETRY_MS = 10_000L
        const val NOT_SHOWN = "\u0000not-shown"
        const val IDLE_SHADE = 120 // 0-255 brightness multiplier for idle covers
        const val BACKDROP_SHADE = 70

        fun shade(level: Int) = PorterDuffColorFilter(Color.rgb(level, level, level), PorterDuff.Mode.MULTIPLY)
    }
}
