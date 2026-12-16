package se.sonosdisplay.web

import org.json.JSONObject
import se.sonosdisplay.Prefs
import se.sonosdisplay.sonos.Room

/** The settings as JSON for the web page, with the same ranges as the settings screen. */
internal object Settings {
    /** All settings the page shows. */
    fun read(prefs: Prefs): JSONObject = JSONObject()
        .put("roomUuid", prefs.roomUuid ?: JSONObject.NULL)
        .put("roomName", prefs.roomName ?: JSONObject.NULL)
        .put("useCoverFolder", prefs.useCoverFolder)
        .put("albumsLibrary", prefs.albumsLibrary)
        .put("albumsFavorites", prefs.albumsFavorites)
        .put("albumsPlaylists", prefs.albumsPlaylists)
        .put("albumsStations", prefs.albumsStations)
        .put("coverFolder", prefs.coverFolder)
        .put("idleIntervalMin", prefs.idleIntervalMin)
        .put("idleDarkenPct", prefs.idleDarkenPct)
        .put("showClock", prefs.showClock)
        .put("clockInCorner", prefs.clockInCorner)
        .put("clockStyle", prefs.clockStyle)
        .put("clockWhilePlaying", prefs.clockWhilePlaying)
        .put("portrait", prefs.portrait)
        .put("upsideDown", prefs.upsideDown)
        .put("brightnessPct", prefs.brightnessPct)
        .put("pauseGraceSec", prefs.pauseGraceSec)
        .put("playControls", prefs.playControls)
        .put("cornerRadiusDp", prefs.cornerRadiusDp)
        .put("offHours", prefs.offHours)
        .put("offStartMin", prefs.offStartMin)
        .put("offEndMin", prefs.offEndMin)

    /**
     * Sets the settings present in [json]. Numbers are rounded to the
     * settings screen's steps and kept in its ranges; a "roomUuid" must be one
     * of [rooms].
     */
    fun write(prefs: Prefs, json: JSONObject, rooms: List<Room>) {
        if (json.has("roomUuid")) {
            rooms.firstOrNull { it.uuid == json.getString("roomUuid") }?.let {
                prefs.roomUuid = it.uuid
                prefs.roomName = it.name
                prefs.lastSpeakerIp = it.ip
            }
        }
        json.bool("useCoverFolder") { prefs.useCoverFolder = it }
        json.bool("albumsLibrary") { prefs.albumsLibrary = it }
        json.bool("albumsFavorites") { prefs.albumsFavorites = it }
        json.bool("albumsPlaylists") { prefs.albumsPlaylists = it }
        json.bool("albumsStations") { prefs.albumsStations = it }
        if (json.has("coverFolder")) json.getString("coverFolder").trim().takeIf { it.startsWith("/") }?.let { prefs.coverFolder = it }
        json.number("idleIntervalMin", 1, 30, 1) { prefs.idleIntervalMin = it }
        json.number("idleDarkenPct", 0, 90, 5) { prefs.idleDarkenPct = it }
        json.bool("showClock") { prefs.showClock = it }
        json.bool("clockInCorner") { prefs.clockInCorner = it }
        json.number("clockStyle", Prefs.CLOCK_NIXIE, Prefs.CLOCK_PLAIN, 1) { prefs.clockStyle = it }
        json.bool("clockWhilePlaying") { prefs.clockWhilePlaying = it }
        json.bool("portrait") { prefs.portrait = it }
        json.bool("upsideDown") { prefs.upsideDown = it }
        json.number("brightnessPct", 0, 100, 5) { prefs.brightnessPct = it }
        json.number("pauseGraceSec", 0, 120, 5) { prefs.pauseGraceSec = it }
        json.number("playControls", Prefs.CONTROLS_OFF, Prefs.CONTROLS_ALWAYS, 1) { prefs.playControls = it }
        json.number("cornerRadiusDp", 0, 80, 1) { prefs.cornerRadiusDp = it }
        json.bool("offHours") { prefs.offHours = it }
        json.number("offStartMin", 0, 23 * 60 + 45, 15) { prefs.offStartMin = it }
        json.number("offEndMin", 0, 23 * 60 + 45, 15) { prefs.offEndMin = it }
    }

    /** Calls [set] with the boolean [key], if present. */
    private inline fun JSONObject.bool(key: String, set: (Boolean) -> Unit) {
        if (has(key)) set(getBoolean(key))
    }

    /** Calls [set] with the number [key], if present, rounded to [step] and kept in [min]..[max]. */
    private inline fun JSONObject.number(key: String, min: Int, max: Int, step: Int, set: (Int) -> Unit) {
        if (!has(key)) return
        val value = Math.round(getDouble(key) / step).toInt() * step
        set(value.coerceIn(min, max))
    }
}
