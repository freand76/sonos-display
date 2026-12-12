package se.sonosdisplay

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import se.sonosdisplay.sonos.SonosApi
import java.io.File
import java.io.IOException

/**
 * Random covers for idle mode: album art from the Sonos music library, or,
 * when enabled in settings, images in a folder (e.g. on an SD card). An empty
 * or unreadable folder falls back to the library. Albums without art are
 * skipped. Blocking; call from a background thread.
 *
 * @param speakerIps speakers to browse the music library on.
 */
class IdleCovers(
    private val prefs: Prefs,
    private val speakerIps: () -> List<String>,
) {
    private var libraryArt: List<String> = emptyList()
    private var libraryIp: String? = null
    private var libraryLoadedAt = 0L
    private val missingArt = HashSet<String>()
    private var lastPick: String? = null

    /** Number of library albums with art, once the library has been read. */
    @Volatile
    var librarySize = 0
        private set

    /** The image files in the cover folder. */
    fun folderImages(): List<File> =
        File(prefs.coverFolder).listFiles { f -> f.isFile && f.extension.lowercase() in IMAGE_EXTENSIONS }
            ?.toList().orEmpty()

    /** The next random cover, decoded for a [maxW]×[maxH] screen; null if none could be loaded. */
    fun next(maxW: Int, maxH: Int): Bitmap? =
        (if (prefs.useCoverFolder) nextFromFolder(maxW, maxH) else null) ?: nextFromLibrary(maxW, maxH)

    /** A random image from the cover folder, trying up to five files. */
    private fun nextFromFolder(maxW: Int, maxH: Int): Bitmap? {
        val files = folderImages()
        for (file in pickOrder(files.map { it.path }).take(5)) {
            Bitmaps.decodeFile(File(file), maxW, maxH)?.let { lastPick = file; return it }
        }
        return null
    }

    /**
     * A random library cover, trying up to six albums. Albums whose art the
     * speaker cannot serve are not tried again.
     */
    private fun nextFromLibrary(maxW: Int, maxH: Int): Bitmap? {
        ensureLibrary()
        val ip = libraryIp ?: return null
        for (uri in pickOrder(libraryArt.filterNot { it in missingArt }).take(6)) {
            try {
                val bitmap = Bitmaps.download("http://$ip:${SonosApi.PORT}$uri", maxW, maxH)
                if (bitmap != null) {
                    lastPick = uri
                    return bitmap
                }
                missingArt += uri
            } catch (e: IOException) {
                Log.i(TAG, "library speaker $ip unreachable: ${e.message}")
                libraryArt = emptyList()
                return null
            }
        }
        return null
    }

    /** Reads the library's album art list when it is missing or older than six hours. */
    private fun ensureLibrary() {
        val fresh = SystemClock.elapsedRealtime() - libraryLoadedAt < LIBRARY_MAX_AGE_MS
        if (libraryArt.isNotEmpty() && fresh) return
        for (ip in speakerIps()) {
            try {
                libraryArt = SonosApi.libraryAlbumArt(ip)
                libraryIp = ip
                libraryLoadedAt = SystemClock.elapsedRealtime()
                librarySize = libraryArt.size
                Log.i(TAG, "library: ${libraryArt.size} albums with art via $ip")
                return
            } catch (e: IOException) {
                Log.i(TAG, "library browse on $ip failed: ${e.message}")
            }
        }
    }

    /** [items] shuffled, with the previously shown one last. */
    private fun pickOrder(items: List<String>): List<String> =
        items.shuffled().sortedBy { it == lastPick }

    companion object {
        private const val TAG = "IdleCovers"
        private const val LIBRARY_MAX_AGE_MS = 6 * 60 * 60 * 1000L // re-read the library after this
        /** File extensions of cover folder images. */
        private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp")
    }
}
