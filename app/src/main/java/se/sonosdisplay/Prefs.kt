package se.sonosdisplay

import android.content.Context

class Prefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** UUID of the selected room's (visible) speaker; its group coordinator is looked up live. */
    var roomUuid: String?
        get() = sp.getString("room_uuid", null)
        set(v) = sp.edit().putString("room_uuid", v).apply()

    var roomName: String?
        get() = sp.getString("room_name", null)
        set(v) = sp.edit().putString("room_name", v).apply()

    /** Last speaker that answered; tried before falling back to SSDP discovery. */
    var lastSpeakerIp: String?
        get() = sp.getString("last_speaker_ip", null)
        set(v) = sp.edit().putString("last_speaker_ip", v).apply()

    /** Idle covers from a folder instead of the Sonos music library. */
    var useCoverFolder: Boolean
        get() = sp.getBoolean("use_cover_folder", false)
        set(v) = sp.edit().putBoolean("use_cover_folder", v).apply()

    var coverFolder: String
        get() = sp.getString("cover_folder", DEFAULT_COVER_FOLDER) ?: DEFAULT_COVER_FOLDER
        set(v) = sp.edit().putString("cover_folder", v).apply()

    var idleIntervalMin: Int
        get() = sp.getInt("idle_interval_min", 3)
        set(v) = sp.edit().putInt("idle_interval_min", v).apply()

    /** How long a paused/stopped player keeps the now-playing screen. */
    var pauseGraceSec: Int
        get() = sp.getInt("pause_grace_sec", 30)
        set(v) = sp.edit().putInt("pause_grace_sec", v).apply()

    var cornerRadiusDp: Int
        get() = sp.getInt("corner_radius_dp", 28)
        set(v) = sp.edit().putInt("corner_radius_dp", v).apply()

    companion object {
        const val DEFAULT_COVER_FOLDER = "/sdcard/SonosDisplay/covers"
    }
}
