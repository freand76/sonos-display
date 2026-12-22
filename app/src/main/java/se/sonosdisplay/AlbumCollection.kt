package se.sonosdisplay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import se.sonosdisplay.sonos.AlbumKind
import se.sonosdisplay.sonos.LibraryAlbum
import se.sonosdisplay.sonos.ShareLink
import se.sonosdisplay.sonos.SonosApi
import se.sonosdisplay.sonos.SonosChoice
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The frame's album collection, for music that is not in a Sonos music
 * library: the albums, playlists and stations in My Sonos, and the Sonos
 * playlists. It follows the speakers by itself ([sync]): what is added or
 * removed in the Sonos app shows here within minutes. A Spotify share
 * link added here ([addLink]) goes into My Sonos too, so there is one list.
 *
 * Each entry keeps the speaker's description that plays it, and its cover
 * saved on the frame, so covers show without the speakers or the web.
 * Kept in [dir] as collection.json and a folder of covers.
 */
class AlbumCollection private constructor(dir: File, private val prefs: Prefs) {
    private val file = File(dir, "collection.json")
    private val covers = File(dir, "collection")
    private var cached: List<LibraryAlbum>? = null
    private val syncLock = Any()

    /** Runs [syncQuietly]'s syncs, which may read many covers, away from the screens' threads. */
    private val syncWorker = Executors.newSingleThreadExecutor()
    private val syncing = AtomicBoolean(false)

    @Volatile
    private var lastSync = 0L

    /** The entries, in the speakers' order. */
    @Synchronized
    fun entries(): List<LibraryAlbum> = cached ?: read().also { cached = it }

    /**
     * Brings the collection in line with the favorites in My Sonos on
     * the speaker at [ip], saving the covers of new entries. Does nothing
     * when it was done less than [SYNC_EVERY_MS] ago, unless [now]. Blocking;
     * throws [IOException] when the speaker cannot be read.
     */
    fun sync(ip: String, now: Boolean = false) {
        synchronized(syncLock) {
            if (!now && SystemClock.elapsedRealtime() - lastSync < SYNC_EVERY_MS && lastSync != 0L) return
            requireHome(ip)
            val choices = SonosApi.collectionChoices(ip)
            lastSync = SystemClock.elapsedRealtime()
            val known = entries().associateBy { it.uri }
            val next = choices.distinctBy { it.uri }.map { c ->
                known[c.uri]?.let { old -> if (old.coverPending) retryCover(ip, updated(old, c), c) else updated(old, c) }
                    ?: newEntry(ip, c)
            }
            val kept = next.map { it.id }.toSet()
            for (gone in entries().filter { it.id !in kept }) gone.coverFile?.let { File(it).delete() }
            if (next != entries()) write(next)
        }
    }

    /**
     * Starts [sync] in the background, logging instead of throwing, unless
     * one is running; for the screens, which hear of changes through
     * [Prefs.collectionVersion].
     */
    fun syncQuietly(ip: String) {
        if (!syncing.compareAndSet(false, true)) return
        syncWorker.execute {
            try {
                sync(ip)
            } catch (e: Exception) {
                Log.i(TAG, "collection not synced: ${e.message}")
            } finally {
                syncing.set(false)
            }
        }
    }

    /**
     * Throws [IOException] when the speaker at [ip] is in another Sonos
     * system than the collection's. One may answer on the same network, or
     * after a move until a room there is chosen; ids mean other favorites there.
     */
    private fun requireHome(ip: String) {
        val home = prefs.householdId ?: return
        // Until it is cleared the collection is still the old system's.
        if (prefs.householdClearing) throw IOException("the frame is moving to another Sonos system: try again")
        if (SonosApi.householdId(ip) != home) {
            throw IOException("the frame's room is in another Sonos system: choose a room first")
        }
    }

    /** Forgets every entry and its cover, and the Spotify account; the next [sync] reads the entries again. Blocking. */
    fun clear() {
        synchronized(syncLock) {
            covers.listFiles().orEmpty().forEach { it.delete() }
            write(emptyList())
            prefs.spotifyAccount = -1
            lastSync = 0L
        }
    }

    /** What a share link holds: its title, artist and cover, read from Spotify. Blocking. */
    fun describe(link: ShareLink): LinkInfo {
        val (title, thumb) = ShareLink.parseOembed(fetchText(link.oembedUrl))
        val (artist, image) = try {
            ShareLink.parsePage(fetchText(link.pageUrl))
        } catch (e: IOException) {
            Log.i(TAG, "Spotify page not read: ${e.message}")
            null to null
        }
        return LinkInfo(link, title, artist.takeIf { link.kind == AlbumKind.ALBUM }, image ?: thumb)
    }

    /**
     * Adds the album or playlist of [link] to My Sonos, through the speaker
     * at [ip], and then to the collection. [ips] are the speakers to learn
     * the Spotify account from. Returns the new entry. Blocking.
     */
    fun addLink(ip: String, ips: List<String>, link: ShareLink): LibraryAlbum {
        val info = describe(link)
        // Up to date first, so what was added in the Sonos app is not added twice.
        sync(ip, now = true)
        val account = spotifyAccount(ips)
        // By the Spotify id: the speakers may keep other flags than the frame's.
        entries().firstOrNull { ShareLink.fromUri(it.uri) == link }?.let { return it }
        val id = SonosApi.addFavorite(ip, info.title, info.artist, info.cover, link.uri(account), link.meta(info.title))
        Log.i(TAG, "added ${info.title} to My Sonos as $id")
        sync(ip, now = true)
        return entries().firstOrNull { ShareLink.fromUri(it.uri) == link } ?: throw IOException("the speakers did not keep it")
    }

    /** Removes entry [id] from My Sonos, through the speaker at [ip]. */
    fun remove(ip: String, id: String) {
        val entry = entries().firstOrNull { it.id == id } ?: throw IllegalArgumentException("no such entry")
        val source = entry.sourceId ?: throw IllegalArgumentException("not in My Sonos")
        requireHome(ip)
        SonosApi.removeFavorite(ip, source)
        sync(ip, now = true)
    }

    /** The Spotify account on the speakers, or the one found before when none of their music names it now. */
    private fun spotifyAccount(ips: List<String>): Int {
        val home = prefs.householdId
        val known = prefs.spotifyAccount.takeIf { it >= 0 }
        val account = SonosApi.spotifyAccount(ips, known) ?: known
            ?: throw IOException("play something from Spotify on Sonos once, so the frame learns the account")
        synchronized(syncLock) {
            // Not when the frame moved to another Sonos system meanwhile: [clear] forgot it.
            if (prefs.householdId != home) throw IOException("the frame moved to another Sonos system")
            prefs.spotifyAccount = account
        }
        return account
    }

    /** [old] with the names and links in [c], keeping its cover. */
    private fun updated(old: LibraryAlbum, c: SonosChoice) = old.copy(
        title = c.title,
        artist = if (c.kind == AlbumKind.ALBUM) old.artist ?: c.subtitle else null,
        kind = c.kind,
        meta = c.meta,
        sourceId = c.id,
    )

    /** A new entry for [c], with its cover saved; a card with its title until the art can be read. */
    private fun newEntry(ip: String, c: SonosChoice): LibraryAlbum {
        val key = keyOf(c.uri)
        val art = makeCover(ip, c)
        val coverFile = saveCover(key, art ?: card(c.title))
        return LibraryAlbum(
            id = key,
            title = c.title,
            artist = if (c.kind == AlbumKind.ALBUM) artistOf(c) else null,
            artPath = "$COVER_KEY$key:${coverFile.lastModified()}",
            uri = c.uri,
            kind = c.kind,
            meta = c.meta,
            coverFile = coverFile.path,
            sourceId = c.id,
            coverPending = art == null,
        )
    }

    /** [entry], whose art could not be read before, with its art if it can be read now. */
    private fun retryCover(ip: String, entry: LibraryAlbum, c: SonosChoice): LibraryAlbum {
        val art = makeCover(ip, c) ?: return entry
        val coverFile = saveCover(entry.id, art)
        return entry.copy(artPath = "$COVER_KEY${entry.id}:${coverFile.lastModified()}", coverPending = false)
    }

    /** Saves [bitmap] as the cover of entry [key]. */
    private fun saveCover(key: String, bitmap: Bitmap): File {
        covers.mkdirs()
        val coverFile = File(covers, "$key.jpg")
        coverFile.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        return coverFile
    }

    /**
     * The artist of album [c]: for Spotify, from its public page, as a
     * favorite added in the Sonos app may not name it; else what the
     * favorite says.
     */
    private fun artistOf(c: SonosChoice): String? {
        val spotifyId = SPOTIFY_ALBUM.find(c.uri)?.groupValues?.get(1)
        if (spotifyId != null) {
            try {
                ShareLink.parsePage(fetchText(ShareLink(AlbumKind.ALBUM, spotifyId).pageUrl)).first?.let { return it }
            } catch (e: IOException) {
                Log.i(TAG, "artist of ${c.title} not read: ${e.message}")
            }
        }
        return c.subtitle
    }

    @Synchronized
    private fun write(list: List<LibraryAlbum>) {
        file.parentFile?.mkdirs()
        val temp = File(file.path + ".new")
        temp.writeText(toJson(list))
        if (!temp.renameTo(file)) throw IOException("cannot save the collection")
        cached = list
        // Tells the screens, which listen to the settings, that the collection changed.
        prefs.collectionVersion++
    }

    private fun read(): List<LibraryAlbum> = try {
        if (file.isFile) fromJson(file.readText(), covers) else emptyList()
    } catch (e: Exception) {
        Log.w(TAG, "collection unreadable", e)
        emptyList()
    }

    /** A square cover for [choice] from its art; null when no art can be read. */
    private fun makeCover(ip: String, choice: SonosChoice): Bitmap? {
        // The speaker serves the art of service items it can play.
        val viaSpeaker = "http://$ip:${SonosApi.PORT}/getaa?s=1&u=" + URLEncoder.encode(choice.uri, "UTF-8")
        val art = choice.artUrls.firstNotNullOfOrNull { load(ip, it) } ?: tryLoad(viaSpeaker)
        return art?.let { square(it) }
    }

    /** The art at [url], a path on the speaker at [ip] or a web address; null when it cannot be read. */
    private fun load(ip: String, url: String): Bitmap? = SonosApi.absoluteUrl(ip, url)?.let { tryLoad(it) }

    private fun tryLoad(url: String): Bitmap? = try {
        Bitmaps.download(url, COVER_PX, COVER_PX)
    } catch (e: IOException) {
        Log.i(TAG, "cover not read from $url: ${e.message}")
        null
    }

    companion object {
        private const val TAG = "AlbumCollection"
        private const val COVER_PX = 600 // side of a saved cover
        /** Start of [LibraryAlbum.artPath] for collection covers, which are keyed by entry and save time. */
        const val COVER_KEY = "collection:"

        /** How often the screens bring the collection in line with the speakers. */
        private const val SYNC_EVERY_MS = 2 * 60_000L
        private const val TIMEOUT_MS = 15_000
        private const val MAX_TEXT_BYTES = 2 * 1024 * 1024
        private val SPOTIFY_ALBUM = Regex("""spotify%3aalbum%3a([A-Za-z0-9]+)""")

        @Volatile
        private var instance: AlbumCollection? = null

        /** The app's collection, shared by the screens and the web settings. */
        fun get(context: Context): AlbumCollection =
            instance ?: synchronized(this) {
                instance ?: run {
                    val app = context.applicationContext
                    AlbumCollection(app.filesDir, Prefs(app)).also { instance = it }
                }
            }

        /** The text at web address [url]. */
        private fun fetchText(url: String): String {
            val conn = URL(url).openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = TIMEOUT_MS
                conn.readTimeout = TIMEOUT_MS
                // The page in English, so it reads the same everywhere.
                conn.setRequestProperty("Accept-Language", "en")
                conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 6.0.1) SonosDisplay")
                if (conn.responseCode != 200) throw IOException("$url answered ${conn.responseCode}")
                val bytes = conn.inputStream.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        if (out.size() > MAX_TEXT_BYTES) throw IOException("page too large")
                    }
                    out.toByteArray()
                }
                return String(bytes, Charsets.UTF_8)
            } finally {
                conn.disconnect()
            }
        }

        /** A short, stable key for the entry that plays [uri]. */
        fun keyOf(uri: String): String =
            MessageDigest.getInstance("SHA-1").digest(uri.toByteArray()).take(8).joinToString("") { "%02x".format(it) }

        /** [entries] as stored. */
        internal fun toJson(entries: List<LibraryAlbum>): String {
            val list = JSONArray()
            for (e in entries) {
                list.put(
                    JSONObject()
                        .put("key", e.id)
                        .put("title", e.title)
                        .put("artist", e.artist ?: JSONObject.NULL)
                        .put("kind", e.kind.name)
                        .put("uri", e.uri)
                        .put("meta", e.meta)
                        .put("source", e.sourceId ?: JSONObject.NULL)
                        .put("coverPending", e.coverPending)
                        .put("cover", e.artPath),
                )
            }
            return JSONObject().put("version", 1).put("entries", list).toString(1)
        }

        /** The entries stored in [text], their covers in [coversDir]; unreadable entries are left out. */
        internal fun fromJson(text: String, coversDir: File): List<LibraryAlbum> {
            val list = JSONObject(text).optJSONArray("entries") ?: return emptyList()
            val out = ArrayList<LibraryAlbum>()
            for (i in 0 until list.length()) {
                val o = list.optJSONObject(i) ?: continue
                val key = o.optString("key").takeIf { it.isNotEmpty() } ?: continue
                val kind = AlbumKind.values().firstOrNull { it.name == o.optString("kind") } ?: continue
                out += LibraryAlbum(
                    id = key,
                    title = o.optString("title"),
                    artist = o.optString("artist").takeUnless { o.isNull("artist") || it.isEmpty() },
                    artPath = o.optString("cover").ifEmpty { "$COVER_KEY$key" },
                    uri = o.optString("uri"),
                    kind = kind,
                    meta = o.optString("meta"),
                    coverFile = File(coversDir, "$key.jpg").path,
                    sourceId = o.optString("source").takeUnless { o.isNull("source") || it.isEmpty() },
                    coverPending = o.optBoolean("coverPending"),
                )
            }
            return out
        }

        /** The middle square of [src], at the cover size. */
        private fun square(src: Bitmap): Bitmap {
            val side = minOf(src.width, src.height)
            val out = Bitmap.createBitmap(COVER_PX, COVER_PX, Bitmap.Config.ARGB_8888)
            val from = Rect((src.width - side) / 2, (src.height - side) / 2, (src.width + side) / 2, (src.height + side) / 2)
            Canvas(out).drawBitmap(src, from, Rect(0, 0, COVER_PX, COVER_PX), Paint(Paint.FILTER_BITMAP_FLAG))
            return out
        }

        /** A dark card with [title], for entries without art. */
        @Suppress("DEPRECATION")
        private fun card(title: String): Bitmap {
            val out = Bitmap.createBitmap(COVER_PX, COVER_PX, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            canvas.drawColor(Color.rgb(40, 34, 30))
            val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(255, 190, 120)
                textSize = COVER_PX / 9f
                typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            }
            val margin = COVER_PX / 10
            val layout = StaticLayout(title, paint, COVER_PX - 2 * margin, Layout.Alignment.ALIGN_CENTER, 1f, 0f, false)
            canvas.translate(margin.toFloat(), (COVER_PX - layout.height) / 2f)
            layout.draw(canvas)
            return out
        }
    }
}

/** What a share link holds, as Spotify describes it: [artist] for albums only. */
data class LinkInfo(val link: ShareLink, val title: String, val artist: String?, val cover: String?)
