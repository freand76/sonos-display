package se.sonosdisplay

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import se.sonosdisplay.sonos.LibraryAlbum
import se.sonosdisplay.sonos.SonosApi
import java.io.File
import java.io.IOException

/** An idle cover, with its album when it comes from the music library. */
class IdleCover(val bitmap: Bitmap, val album: LibraryAlbum?)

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
    private var library: List<LibraryAlbum> = emptyList()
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
    fun next(maxW: Int, maxH: Int): IdleCover? =
        (if (prefs.useCoverFolder) nextFromFolder(maxW, maxH)?.let { IdleCover(it, null) } else null)
            ?: nextFromLibrary(maxW, maxH)

    /** A random library album's cover, also when the cover folder is used; null if none could be loaded. */
    fun nextAlbum(maxW: Int, maxH: Int): IdleCover? = nextFromLibrary(maxW, maxH)

    /** The library's albums with art and the speaker serving their art; null when none could be read. */
    fun libraryAlbums(): Pair<String, List<LibraryAlbum>>? {
        ensureLibrary()
        val ip = libraryIp ?: return null
        return library.takeIf { it.isNotEmpty() }?.let { ip to it }
    }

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
    private fun nextFromLibrary(maxW: Int, maxH: Int): IdleCover? {
        ensureLibrary()
        val ip = libraryIp ?: return null
        val byArt = library.associateBy { it.artPath }
        for (uri in pickOrder(byArt.keys.filterNot { it in missingArt }).take(6)) {
            try {
                val bitmap = Bitmaps.download("http://$ip:${SonosApi.PORT}$uri", maxW, maxH)
                if (bitmap != null) {
                    lastPick = uri
                    return IdleCover(bitmap, byArt[uri])
                }
                missingArt += uri
            } catch (e: IOException) {
                Log.i(TAG, "library speaker $ip unreachable: ${e.message}")
                library = emptyList()
                return null
            }
        }
        return null
    }

    /** Reads the library's album list when it is missing or older than six hours. */
    private fun ensureLibrary() {
        val fresh = SystemClock.elapsedRealtime() - libraryLoadedAt < LIBRARY_MAX_AGE_MS
        if (library.isNotEmpty() && fresh) return
        for (ip in speakerIps()) {
            try {
                library = SonosApi.libraryAlbums(ip)
                libraryIp = ip
                libraryLoadedAt = SystemClock.elapsedRealtime()
                librarySize = library.size
                Log.i(TAG, "library: ${library.size} albums with art via $ip")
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
        val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp")
    }
}
