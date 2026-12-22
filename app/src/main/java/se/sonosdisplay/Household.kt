package se.sonosdisplay

import android.content.Context
import android.util.Log
import se.sonosdisplay.sonos.SonosApi
import java.io.IOException

/**
 * Notices when the frame has moved to another Sonos system, and then
 * forgets what it kept of the old one: the album covers, the My Sonos
 * collection and the number of the Spotify account.
 */
object Household {
    private const val TAG = "Household"

    /**
     * Compares the system of the speaker at [ip] with the one known before.
     * Counts only once the followed room is in it, so another system on the
     * same network clears nothing. True when the system is known to be the
     * one kept for; false when that has to be asked again. Blocking; throws
     * [IOException] when the speaker cannot be read.
     */
    @Synchronized
    fun check(context: Context, ip: String): Boolean {
        val app = context.applicationContext
        val prefs = Prefs(app)
        val room = prefs.roomUuid ?: return false
        if (SonosApi.zoneGroups(ip).none { g -> g.members.any { it.uuid == room } }) return false
        val now = SonosApi.householdId(ip)
        val known = prefs.householdId
        // Noted before the new id, so a clearing cut short is done again.
        if (moved(known, now)) prefs.householdClearing = true
        // Before the clearing, so the collection no longer follows the old system.
        if (known != now) prefs.householdId = now
        if (prefs.householdClearing) {
            Log.i(TAG, "another Sonos system: clearing what was kept of the old one")
            AlbumCollection.get(app).clear()
            AlbumThumbs.deleteSaved(app.cacheDir)
            prefs.householdClearing = false
            // The screen starts afresh, without the old albums it has in memory.
            prefs.householdMoves++
        }
        return true
    }

    /** True when [now] is another system than the one [known] before; the first one seen is no move. */
    internal fun moved(known: String?, now: String): Boolean = known != null && known != now
}
