package se.sonosdisplay

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import se.sonosdisplay.sonos.AlbumKind
import se.sonosdisplay.sonos.LibraryAlbum
import se.sonosdisplay.sonos.SonosApi
import java.io.File
import java.io.IOException

/**
 * The albums to show, and the speaker at [ip] that serves the library's art.
 * Not [complete] when the library is missing or cut short, as before Wi-Fi is
 * up or while it is indexed: albums not listed are then not known to be gone.
 */
class AlbumList(val ip: String, val albums: List<LibraryAlbum>, val complete: Boolean)

/** An idle cover, with its album when it comes from the music library, or its file name in the cover folder. */
class IdleCover(val bitmap: Bitmap, val album: LibraryAlbum?, val image: String? = null)

/**
 * Random covers for idle mode: album art from the Sonos music library, the
 * frame's album collection or both, as chosen in settings; or images in a
 * folder (e.g. on an SD card). An empty or unreadable folder falls back to
 * the albums. Albums without art are skipped. Blocking; call from a
 * background thread.
 *
 * @param speakerIps speakers to browse the music library on.
 * @param collection the frame's album collection, or null to leave it out.
 */
class IdleCovers(
    private val prefs: Prefs,
    private val collection: AlbumCollection? = null,
    private val speakerIps: () -> List<String>,
) {
    private var library: List<LibraryAlbum> = emptyList()
    private var libraryIp: String? = null
    private var libraryLoadedAt = 0L
    private var libraryTriedAt = 0L

    /** True while [library] is a speaker's whole list, not cut short or empty for want of an answer. */
    private var libraryKnown = false
    private val missingArt = HashSet<String>()
    private var lastPick: String? = null

    /** The cover folder image loaded last; ahead of [Prefs.lastImage], the one shown. */
    private var lastLoadedImage: String? = prefs.lastImage

    /** Goes on from the image shown last, after the images loaded ahead were dropped. */
    fun rewindImages() {
        lastLoadedImage = prefs.lastImage
    }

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
        (if (prefs.useCoverFolder) nextFromFolder(maxW, maxH) else null)
            ?: nextFromLibrary(maxW, maxH)

    /** A random library album's cover, also when the cover folder is used; null if none could be loaded. */
    fun nextAlbum(maxW: Int, maxH: Int): IdleCover? = nextFromLibrary(maxW, maxH)

    /** True when there are albums to show, without reading the library again. */
    val hasAlbums: Boolean
        get() = (prefs.albumsLibrary && librarySize > 0) ||
            collection?.entries()?.any { prefs.shows(it) } == true

    /**
     * The albums with art from the source chosen in settings, and the
     * speaker serving the library's art; null when there are none.
     */
    fun libraryAlbums(): AlbumList? {
        val all = albums()
        if (all.isEmpty()) return null
        val ip = libraryIp ?: speakerIps().firstOrNull() ?: ""
        return AlbumList(ip, all, complete = !prefs.albumsLibrary || libraryKnown)
    }

    /** The library's albums and the collection's entries, as the settings choose. */
    private fun albums(): List<LibraryAlbum> {
        val fromLibrary = if (prefs.albumsLibrary) {
            ensureLibrary()
            library
        } else {
            emptyList()
        }
        val fromCollection = if (prefs.showsCollection && collection != null) {
            // Follows My Sonos in the background; at most every few minutes.
            (libraryIp ?: speakerIps().firstOrNull())?.let { collection.syncQuietly(it) }
            collection.entries().filter { prefs.shows(it) }
        } else {
            emptyList()
        }
        return fromLibrary + fromCollection
    }

    /**
     * The cover folder's next image by file name, after the one shown last,
     * from the first again after the last; tries up to five files.
     */
    private fun nextFromFolder(maxW: Int, maxH: Int): IdleCover? {
        val names = folderImages().map { it.name }
        for (name in inNameOrder(names, lastLoadedImage).take(5)) {
            // A file that does not decode is passed over, so it cannot stop the slideshow.
            lastLoadedImage = name
            val bitmap = Bitmaps.decodeFile(File(prefs.coverFolder, name), maxW, maxH) ?: continue
            return IdleCover(Bitmaps.fitScreen(bitmap, maxW, maxH), null, name)
        }
        return null
    }

    /**
     * A random album's cover, trying up to six albums. Only albums are
     * picked, not playlists or stations, unless there are no albums. Albums
     * whose art cannot be read are not tried again.
     */
    private fun nextFromLibrary(maxW: Int, maxH: Int): IdleCover? {
        val all = albums()
        val pool = all.filter { it.kind == AlbumKind.ALBUM }.ifEmpty { all }
        val byArt = pool.associateBy { it.artPath }
        var libraryDown = false
        for (key in pickOrder(byArt.keys.filterNot { it in missingArt }).take(6)) {
            val album = byArt.getValue(key)
            if (libraryDown && !album.inCollection) continue
            val ip = if (album.inCollection) "" else libraryIp ?: continue
            try {
                val bitmap = Bitmaps.download(Bitmaps.coverUrl(album, ip), maxW, maxH)
                if (bitmap != null) {
                    lastPick = key
                    return IdleCover(bitmap, album)
                }
                missingArt += key
            } catch (e: IOException) {
                if (album.inCollection) {
                    missingArt += key
                    continue
                }
                Log.i(TAG, "library speaker $ip unreachable: ${e.message}")
                library = emptyList()
                libraryKnown = false
                // The collection's covers are on the frame: those can still be shown.
                libraryDown = true
                continue
            }
        }
        return null
    }

    /** Reads the library's album list when it is missing or older than six hours. */
    private fun ensureLibrary() {
        val now = SystemClock.elapsedRealtime()
        if (library.isNotEmpty() && now - libraryLoadedAt < LIBRARY_MAX_AGE_MS) return
        // An empty or unreachable library, as on frames without one, is not asked again at every cover.
        if (library.isEmpty() && libraryTriedAt != 0L && now - libraryTriedAt < EMPTY_RETRY_MS) return
        // Before a speaker is known there was nothing to ask: no wait then.
        val ips = speakerIps().takeIf { it.isNotEmpty() } ?: return
        libraryTriedAt = now
        for (ip in ips) {
            try {
                val answer = SonosApi.libraryAlbums(ip)
                library = answer.albums
                libraryKnown = answer.whole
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
        private const val EMPTY_RETRY_MS = 5 * 60 * 1000L // ask again for an empty or unreachable library after this
        /** File extensions of cover folder images. */
        val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp")

        /**
         * [names] sorted by name, starting with the first after [last], which
         * comes at the end; [last] need not be one of them any more.
         */
        internal fun inNameOrder(names: List<String>, last: String?): List<String> {
            val order = compareBy(String.CASE_INSENSITIVE_ORDER) { it: String -> it }.thenBy { it }
            val sorted = names.sortedWith(order)
            if (last == null) return sorted
            val (upTo, after) = sorted.partition { order.compare(it, last) <= 0 }
            return after + upTo
        }
    }
}
