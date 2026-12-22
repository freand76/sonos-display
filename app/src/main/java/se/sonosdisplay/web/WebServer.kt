package se.sonosdisplay.web

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.util.Log
import androidx.core.content.ContextCompat
import fi.iki.elonen.NanoHTTPD
import org.json.JSONArray
import org.json.JSONObject
import se.sonosdisplay.AlbumCollection
import se.sonosdisplay.Bitmaps
import se.sonosdisplay.IdleCovers
import se.sonosdisplay.Household
import se.sonosdisplay.Prefs
import se.sonosdisplay.Reboot
import se.sonosdisplay.WifiStatus
import se.sonosdisplay.sonos.Room
import se.sonosdisplay.sonos.RoomFinder
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.IOException

/**
 * The settings page and its JSON API, on port [PORT] of the local network.
 *
 * | Request | Answer |
 * |---|---|
 * | `GET /` | the settings page |
 * | `GET /api/settings`, `POST /api/settings` | all settings; a POST sets the ones in its JSON body |
 * | `GET /api/rooms` | the Sonos rooms |
 * | `GET /api/status` | version, Wi-Fi and what the screen shows |
 * | `GET /api/screen.jpg` | a picture of the screen |
 * | `GET /api/covers`, `POST /api/covers` | the cover folder's images; a POST uploads one in the form field "file" |
 * | `GET /api/covers/<name>[?thumb]`, `DELETE /api/covers/<name>` | one cover image |
 * | `/api/collection…` | the album collection, see [CollectionApi] |
 * | `POST /api/reboot` | restarts the frame right after answering; an error when it has no root access |
 */
class WebServer private constructor(private val context: Context) : NanoHTTPD(PORT) {

    /** The home screen, which knows what is shown. */
    interface Host {
        /** A JPEG picture of the screen, or null when there is none. */
        fun screenshot(): ByteArray?

        /** What the screen shows and plays, for `/api/status`. */
        fun status(): JSONObject
    }

    private val prefs = Prefs(context)
    private val collection = CollectionApi(AlbumCollection.get(context), prefs) { Household.check(context, it) }

    /** The rooms of the last room search, to look up the one a POST selects. */
    @Volatile
    private var rooms: List<Room> = emptyList()

    override fun serve(session: IHTTPSession): Response = try {
        route(session)
    } catch (e: IllegalArgumentException) {
        error(Response.Status.BAD_REQUEST, e.message ?: "bad request")
    } catch (e: Exception) {
        Log.w(TAG, "${session.method} ${session.uri} failed", e)
        error(Response.Status.INTERNAL_ERROR, e.message ?: e.javaClass.simpleName)
    }

    /** Answers one request. */
    private fun route(s: IHTTPSession): Response {
        val path = s.uri
        return when {
            s.method == Method.GET && (path == "/" || path == "/index.html") -> page()
            path == "/api/settings" && s.method == Method.GET -> json(Settings.read(prefs))
            path == "/api/settings" && s.method == Method.POST -> {
                Settings.write(prefs, JSONObject(body(s)), rooms)
                json(Settings.read(prefs))
            }
            path == "/api/rooms" && s.method == Method.GET -> json(findRooms())
            path == "/api/status" && s.method == Method.GET -> json(status())
            path == "/api/screen.jpg" && s.method == Method.GET -> screen()
            path == "/api/covers" && s.method == Method.GET -> json(listCovers())
            path == "/api/covers" && s.method == Method.POST -> upload(s)
            path.startsWith(COVERS) && s.method == Method.GET -> cover(path.removePrefix(COVERS), "thumb" in s.parameters)
            path.startsWith(COVERS) && s.method == Method.DELETE -> deleteCover(path.removePrefix(COVERS))
            path == "/api/collection" && s.method == Method.GET ->
                json(collection.entries(sync = s.parameters["sync"]?.firstOrNull() == "1"))
            path == "/api/collection" && s.method == Method.POST -> json(collection.add(JSONObject(body(s))))
            path == "/api/collection/link" && s.method == Method.GET ->
                json(collection.describe(s.parameters["url"]?.firstOrNull().orEmpty()))
            path.startsWith(COLLECTION_COVER) && s.method == Method.GET -> {
                val file = collection.cover(path.removePrefix(COLLECTION_COVER)) ?: return error(Response.Status.NOT_FOUND, "Not found")
                newFixedLengthResponse(Response.Status.OK, "image/jpeg", file.inputStream(), file.length())
            }
            path.startsWith(COLLECTION_ENTRY) && s.method == Method.DELETE ->
                json(collection.remove(path.removePrefix(COLLECTION_ENTRY)))
            path == "/api/reboot" && s.method == Method.POST -> reboot()
            else -> error(Response.Status.NOT_FOUND, "Not found")
        }
    }

    /** The settings page from the app's assets. */
    private fun page(): Response {
        val html = context.assets.open("web/index.html").use { it.readBytes() }
        return newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", html.inputStream(), html.size.toLong())
            // An update changes the page: browsers must not keep showing an old one.
            .apply { addHeader("Cache-Control", "no-cache") }
    }

    /** The request body as text, whatever its content type; at most 64 kB. */
    private fun body(s: IHTTPSession): String {
        val length = s.headers["content-length"]?.toIntOrNull() ?: 0
        if (length !in 0..MAX_BODY_BYTES) throw IOException("Body too large")
        val bytes = ByteArray(length)
        DataInputStream(s.inputStream).readFully(bytes)
        return String(bytes, Charsets.UTF_8).ifBlank { "{}" }
    }

    /** Searches for rooms; blocks for the few seconds discovery takes. */
    private fun findRooms(): JSONObject {
        val found = RoomFinder.find(context, prefs.lastSpeakerIp)
        rooms = found
        val list = JSONArray()
        for (room in found) {
            list.put(
                JSONObject()
                    .put("uuid", room.uuid)
                    .put("name", room.name)
                    .put("groupedWith", JSONArray(room.groupedWith))
                    .put("state", room.state.name.lowercase())
            )
        }
        return JSONObject().put("rooms", list).put("selected", prefs.roomUuid ?: JSONObject.NULL)
    }

    /** App version, Wi-Fi and the host's view of the screen. */
    private fun status(): JSONObject {
        val out = host?.status() ?: JSONObject()
        val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName
        out.put("version", version)
        WifiStatus.read(context)?.let {
            out.put("wifi", JSONObject().put("ssid", it.ssid).put("level", it.level).put("ip", it.ip))
        }
        return out
    }

    /** A picture of the screen, never cached. */
    private fun screen(): Response {
        val jpeg = host?.screenshot() ?: return error(Response.Status.SERVICE_UNAVAILABLE, "No screen")
        return newFixedLengthResponse(Response.Status.OK, "image/jpeg", jpeg.inputStream(), jpeg.size.toLong())
            .apply { addHeader("Cache-Control", "no-store") }
    }

    /** The images in the cover folder, sorted by name. */
    private fun listCovers(): JSONObject {
        val files = IdleCovers(prefs) { emptyList() }.folderImages().sortedBy { it.name.lowercase() }
        val list = JSONArray()
        for (f in files) list.put(JSONObject().put("name", f.name).put("size", f.length()))
        return JSONObject()
            .put("folder", prefs.coverFolder)
            .put("writable", canWrite())
            .put("covers", list)
    }

    /** Saves the uploaded image in the form field "file" in the cover folder, under a free name. */
    private fun upload(s: IHTTPSession): Response {
        if (!canWrite()) return error(Response.Status.FORBIDDEN, "The app may not write to storage")
        // Refused before it is saved, so a huge upload cannot fill the storage.
        val length = s.headers["content-length"]?.toLongOrNull()
            ?: return error(Response.Status.LENGTH_REQUIRED, "Length required")
        if (length > MAX_UPLOAD_BYTES + UPLOAD_FORM_BYTES) return error(Response.Status.BAD_REQUEST, "Larger than 20 MB")
        val files = HashMap<String, String>()
        s.parseBody(files)
        val temp = files["file"]?.let { File(it) } ?: return error(Response.Status.BAD_REQUEST, "No file")
        val original = s.parameters["file"]?.firstOrNull().orEmpty()
        val name = safeName(original) ?: return error(Response.Status.BAD_REQUEST, "Not a JPEG, PNG or WebP image")
        if (temp.length() > MAX_UPLOAD_BYTES) return error(Response.Status.BAD_REQUEST, "Larger than 20 MB")
        val folder = File(prefs.coverFolder)
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Cannot create $folder")
        val target = freeFile(folder, name)
        temp.copyTo(target)
        return json(JSONObject().put("name", target.name))
    }

    /** A cover image, or with [thumb] a small JPEG of it. */
    private fun cover(name: String, thumb: Boolean): Response {
        val file = coverFile(name) ?: return error(Response.Status.NOT_FOUND, "Not found")
        if (thumb) {
            val bitmap = Bitmaps.decodeFile(file, THUMB_PX, THUMB_PX) ?: return error(Response.Status.NOT_FOUND, "Not an image")
            val jpeg = jpeg(bitmap, THUMB_PX)
            return newFixedLengthResponse(Response.Status.OK, "image/jpeg", jpeg.inputStream(), jpeg.size.toLong())
        }
        val type = if (file.extension.lowercase() == "jpg") "image/jpeg" else "image/${file.extension.lowercase()}"
        return newFixedLengthResponse(Response.Status.OK, type, file.inputStream(), file.length())
    }

    /** Deletes a cover image. */
    private fun deleteCover(name: String): Response {
        if (!canWrite()) return error(Response.Status.FORBIDDEN, "The app may not write to storage")
        val file = coverFile(name) ?: return error(Response.Status.NOT_FOUND, "Not found")
        if (!file.delete()) throw IOException("Cannot delete ${file.name}")
        return json(JSONObject().put("deleted", file.name))
    }

    /** The image [name] in the cover folder; null for other names and paths. */
    private fun coverFile(name: String): File? {
        if (name.isEmpty() || name.contains('/') || name.startsWith(".")) return null
        val file = File(prefs.coverFolder, name)
        return file.takeIf { it.isFile && it.extension.lowercase() in IdleCovers.IMAGE_EXTENSIONS }
    }

    /** True when the app may write to the cover folder's storage. */
    private fun canWrite() = ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
        PackageManager.PERMISSION_GRANTED

    /** A JSON response. */
    /** Restarts the frame a moment after the answer is sent, when su gives root access. */
    private fun reboot(): Response {
        if (!Reboot.canRoot()) return error(Response.Status.INTERNAL_ERROR, "the frame gives no root access")
        Thread {
            Thread.sleep(REBOOT_DELAY_MS)
            Reboot.now()
        }.start()
        return json(JSONObject().put("rebooting", true))
    }

    private fun json(body: JSONObject): Response =
        newFixedLengthResponse(Response.Status.OK, "application/json; charset=utf-8", body.toString())
            .apply { addHeader("Cache-Control", "no-store") }

    /** A JSON error response with [message]. */
    private fun error(status: Response.Status, message: String): Response =
        newFixedLengthResponse(status, "application/json; charset=utf-8", JSONObject().put("error", message).toString())

    companion object {
        private const val TAG = "WebServer"
        /** The port the page is served on. */
        const val PORT = 8080
        private const val COVERS = "/api/covers/"
        private const val COLLECTION_ENTRY = "/api/collection/"
        private const val COLLECTION_COVER = "/api/collection/cover/"
        private const val REBOOT_DELAY_MS = 500L // lets the reboot answer reach the browser first
        private const val THUMB_PX = 240 // cover thumbnail size
        private const val MAX_BODY_BYTES = 64 * 1024 // largest settings request
        private const val MAX_UPLOAD_BYTES = 20L * 1024 * 1024 // largest uploaded image
        private const val UPLOAD_FORM_BYTES = 64L * 1024 // room for the form around the image

        /** The running server, if any. */
        private var running: WebServer? = null

        /** The home screen to ask for the screen and status; null while there is none. */
        @Volatile
        var host: Host? = null

        /** Starts or stops the server to match [Prefs.webSettings]. Call on the main thread. */
        fun sync(context: Context) {
            val wanted = Prefs(context).webSettings
            val server = running
            if (wanted && server == null) {
                val started = WebServer(context.applicationContext)
                try {
                    started.start(SOCKET_READ_TIMEOUT, true)
                    running = started
                    Log.i(TAG, "serving on port $PORT")
                } catch (e: IOException) {
                    Log.w(TAG, "cannot listen on port $PORT", e)
                }
            } else if (!wanted && server != null) {
                server.stop()
                running = null
                Log.i(TAG, "stopped")
            }
        }

        /** [bitmap] scaled to at most [maxPx] wide and compressed as JPEG. */
        fun jpeg(bitmap: Bitmap, maxPx: Int): ByteArray {
            val scaled = if (bitmap.width > maxPx) {
                Bitmap.createScaledBitmap(bitmap, maxPx, bitmap.height * maxPx / bitmap.width, true)
            } else {
                bitmap
            }
            return ByteArrayOutputStream().also { scaled.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
        }

        /** A cover file name for an upload named [original]; null when it is not a supported image. */
        private fun safeName(original: String): String? {
            val base = original.substringAfterLast('/').substringAfterLast('\\')
            val ext = base.substringAfterLast('.', "").lowercase()
            if (ext !in IdleCovers.IMAGE_EXTENSIONS) return null
            val stem = base.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9 ()._-]"), "_").trim('.', ' ')
            return "${stem.ifEmpty { "cover" }.take(80)}.$ext"
        }

        /** [name] in [folder], with " 2", " 3" … added when the name is taken. */
        private fun freeFile(folder: File, name: String): File {
            var file = File(folder, name)
            var n = 2
            while (file.exists()) {
                file = File(folder, "${name.substringBeforeLast('.')} $n.${name.substringAfterLast('.')}")
                n++
            }
            return file
        }
    }
}
