package se.sonosdisplay

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.ActivityInfo
import android.view.WindowManager
import se.sonosdisplay.sonos.AlbumKind
import se.sonosdisplay.sonos.LibraryAlbum
import java.io.File

/** The app's settings, stored in shared preferences. */
class Prefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** UUID of the selected room's (visible) speaker; its group coordinator is looked up live. */
    var roomUuid: String?
        get() = sp.getString("room_uuid", null)
        set(v) = sp.edit().putString("room_uuid", v).apply()

    /** Name of the selected room. */
    var roomName: String?
        get() = sp.getString("room_name", null)
        set(v) = sp.edit().putString("room_name", v).apply()

    /** Last speaker that answered; tried before falling back to SSDP discovery. */
    var lastSpeakerIp: String?
        get() = sp.getString("last_speaker_ip", null)
        set(v) = sp.edit().putString("last_speaker_ip", v).apply()

    /** True to take idle covers from [coverFolder] instead of the Sonos music library. */
    var useCoverFolder: Boolean
        get() = sp.getBoolean("use_cover_folder", false)
        set(v) = sp.edit().putBoolean("use_cover_folder", v).apply()

    /** True to show the Sonos music library's albums in the grid and as idle covers. */
    var albumsLibrary: Boolean
        get() = sp.getBoolean("albums_library", true)
        set(v) = sp.edit().putBoolean("albums_library", v).apply()

    /** True to show the albums in My Sonos. */
    var albumsFavorites: Boolean
        get() = sp.getBoolean("albums_favorites", true)
        set(v) = sp.edit().putBoolean("albums_favorites", v).apply()

    /** True to show the playlists in My Sonos. */
    var albumsPlaylists: Boolean
        get() = sp.getBoolean("albums_playlists", true)
        set(v) = sp.edit().putBoolean("albums_playlists", v).apply()

    /** True to show the radio stations in My Sonos. */
    var albumsStations: Boolean
        get() = sp.getBoolean("albums_stations", true)
        set(v) = sp.edit().putBoolean("albums_stations", v).apply()

    /** True when any album collection entries are shown. */
    val showsCollection: Boolean
        get() = albumsFavorites || albumsPlaylists || albumsStations

    /** True to show the album collection entry [album], as chosen above. */
    fun shows(album: LibraryAlbum): Boolean = when {
        album.kind == AlbumKind.ALBUM -> albumsFavorites
        album.kind == AlbumKind.PLAYLIST -> albumsPlaylists
        else -> albumsStations
    }

    /** The file name of the cover folder image shown last, so the slideshow goes on from there. */
    var lastImage: String?
        get() = sp.getString("last_image", null)
        set(v) = sp.edit().putString("last_image", v).apply()

    /** Counts changes to the album collection, so the screens hear of them. */
    var collectionVersion: Int
        get() = sp.getInt("collection_version", 0)
        set(v) = sp.edit().putInt("collection_version", v).apply()

    /** The Spotify account's number on the speakers, once learned; -1 before. */
    var spotifyAccount: Int
        get() = sp.getInt("spotify_account", -1)
        set(v) = sp.edit().putInt("spotify_account", v).apply()

    /** The id of the Sonos system the frame keeps covers and albums of; null before one is known. */
    var householdId: String?
        get() = sp.getString("household_id", null)
        set(v) = sp.edit().putString("household_id", v).apply()

    /** True while what was kept of another Sonos system is still to be cleared. */
    var householdClearing: Boolean
        get() = sp.getBoolean("household_clearing", false)
        set(v) = sp.edit().putBoolean("household_clearing", v).apply()

    /** Counts moves to another Sonos system, so the screens hear of them. */
    var householdMoves: Int
        get() = sp.getInt("household_moves", 0)
        set(v) = sp.edit().putInt("household_moves", v).apply()

    /** Folder with idle cover images. */
    val coverFolder: String get() = COVER_FOLDER

    /** Minutes between idle cover changes. */
    var idleIntervalMin: Int
        get() = sp.getInt("idle_interval_min", 3)
        set(v) = sp.edit().putInt("idle_interval_min", v).apply()

    /** How much the idle covers are darkened, in percent. */
    var idleDarkenPct: Int
        get() = sp.getInt("idle_darken_pct", 50)
        set(v) = sp.edit().putInt("idle_darken_pct", v).apply()

    /** True to show the clock small in the bottom-left corner of the idle screen, not large in the middle. */
    var clockInCorner: Boolean
        get() = sp.getBoolean("clock_corner", false)
        set(v) = sp.edit().putBoolean("clock_corner", v).apply()

    /** The clock's look: [CLOCK_NIXIE], [CLOCK_THIN], [CLOCK_LED], [CLOCK_FLIP] or [CLOCK_PLAIN]. */
    var clockStyle: Int
        get() = sp.getInt("clock_style", CLOCK_NIXIE)
        set(v) = sp.edit().putInt("clock_style", v).apply()

    /** True to show the clock also on the now-playing screen, small in the bottom-left corner. */
    var clockWhilePlaying: Boolean
        get() = sp.getBoolean("clock_playing", false)
        set(v) = sp.edit().putBoolean("clock_playing", v).apply()

    /** True to show the clock on the idle screen. */
    var showClock: Boolean
        get() = sp.getBoolean("show_clock", true)
        set(v) = sp.edit().putBoolean("show_clock", v).apply()

    /** When the playback controls show: [CONTROLS_OFF], [CONTROLS_TAP] or [CONTROLS_ALWAYS]. */
    var playControls: Int
        get() = sp.getInt("play_controls", CONTROLS_TAP)
        set(v) = sp.edit().putInt("play_controls", v).apply()

    /** Seconds the now-playing screen stays after playback pauses or stops. */
    var pauseGraceSec: Int
        get() = sp.getInt("pause_grace_sec", 30)
        set(v) = sp.edit().putInt("pause_grace_sec", v).apply()

    /** Radius of the black rounded screen corners, in dp. */
    var cornerRadiusDp: Int
        get() = sp.getInt("corner_radius_dp", 28)
        set(v) = sp.edit().putInt("corner_radius_dp", v).apply()

    /** Backlight brightness in percent outside the off hours; 0 for the system setting. */
    var brightnessPct: Int
        get() = sp.getInt("brightness_pct", 0)
        set(v) = sp.edit().putInt("brightness_pct", v).apply()

    /** [brightnessPct] as a window brightness: 0-1, or "none" for the system setting. */
    val windowBrightness: Float
        get() = brightnessPct.let { if (it <= 0) WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE else it / 100f }

    /** True to black out the idle screen between [offStartMin] and [offEndMin]. */
    var offHours: Boolean
        get() = sp.getBoolean("off_hours", false)
        set(v) = sp.edit().putBoolean("off_hours", v).apply()

    /** Start of the off hours, in minutes after midnight. */
    var offStartMin: Int
        get() = sp.getInt("off_start_min", 23 * 60)
        set(v) = sp.edit().putInt("off_start_min", v).apply()

    /** End of the off hours, in minutes after midnight. */
    var offEndMin: Int
        get() = sp.getInt("off_end_min", 7 * 60)
        set(v) = sp.edit().putInt("off_end_min", v).apply()

    /** True when off hours are enabled and [minuteOfDay] lies within them; they may span midnight. */
    fun isOffHours(minuteOfDay: Int): Boolean = offHours && inOffHours(minuteOfDay, offStartMin, offEndMin)

    /** True to serve the settings page on the local network. */
    var webSettings: Boolean
        get() = sp.getBoolean("web_settings", false)
        set(v) = sp.edit().putBoolean("web_settings", v).apply()

    /** Calls [listener] on the main thread with the key of every changed setting. */
    fun addListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) =
        sp.registerOnSharedPreferenceChangeListener(listener)

    /** Stops calling [listener]. */
    fun removeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) =
        sp.unregisterOnSharedPreferenceChangeListener(listener)

    /** True to show the screens in portrait. */
    var portrait: Boolean
        get() = sp.getBoolean("portrait", false)
        set(v) = sp.edit().putBoolean("portrait", v).apply()

    /** True to rotate the screens by 180°. */
    var upsideDown: Boolean
        get() = sp.getBoolean("upside_down", false)
        set(v) = sp.edit().putBoolean("upside_down", v).apply()

    /** The [ActivityInfo] screen orientation that [portrait] and [upsideDown] select. */
    val screenOrientation: Int
        get() = when {
            portrait && upsideDown -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
            portrait -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            upsideDown -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
            else -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        }

    companion object {
        /**
         * [coverFolder]: in Pictures, where Android 11 and newer still let
         * the app save and delete the images it uploads.
         */
        const val COVER_FOLDER = "/sdcard/Pictures/SonosDisplay"

        /** [clockStyle]: glowing orange nixie tubes. */
        const val CLOCK_NIXIE = 0

        /** [clockStyle]: thin white numerals. */
        const val CLOCK_THIN = 1

        /** [clockStyle]: red seven-segment LEDs. */
        const val CLOCK_LED = 2

        /** [clockStyle]: flip-clock cards. */
        const val CLOCK_FLIP = 3

        /** [clockStyle]: plain white numerals in an ordinary font. */
        const val CLOCK_PLAIN = 4

        /** [playControls]: never shown. */
        const val CONTROLS_OFF = 0

        /** [playControls]: shown for a while after a tap on the now-playing screen. */
        const val CONTROLS_TAP = 1

        /** [playControls]: always shown. */
        const val CONTROLS_ALWAYS = 2

        /** True when [minuteOfDay] lies in the off hours from [start] to [end]; they may span midnight. */
        fun inOffHours(minuteOfDay: Int, start: Int, end: Int): Boolean = when {
            start == end -> false
            start < end -> minuteOfDay in start until end
            else -> minuteOfDay >= start || minuteOfDay < end
        }
    }
}
