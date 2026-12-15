package se.sonosdisplay

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import android.util.LruCache
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.LinkedBlockingDeque

/**
 * Small square album covers for the album grid, kept in memory and on disk
 * so the grid scrolls without waiting for the speaker. Covers asked for by
 * the grid are loaded first; the rest are fetched ahead in the background.
 *
 * @param onLoaded called on the main thread when a cover was loaded.
 */
class AlbumThumbs(cacheDir: File, private val onLoaded: (key: String, bitmap: Bitmap) -> Unit) {
    private val dir = File(cacheDir, "thumbs").apply { mkdirs() }
    private val memory = object : LruCache<String, Bitmap>(MEMORY_BYTES) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val main = Handler(Looper.getMainLooper())
    private val queue = LinkedBlockingDeque<Job>()
    /** Keys queued or loading; guarded by [queue]. */
    private val pending = HashSet<String>()
    /** Covers the speaker answered without art for. */
    private val missing = HashSet<String>()

    private class Job(val key: String, val url: String) {
        override fun equals(other: Any?) = other is Job && other.key == key
        override fun hashCode() = key.hashCode()
    }

    init {
        repeat(WORKERS) {
            Thread({ work() }, "thumbs-$it").apply { isDaemon = true }.start()
        }
    }

    /** The cover for [key] if it is in memory. */
    fun get(key: String): Bitmap? = memory.get(key)

    /**
     * Loads the cover for [key] from [url] unless it is in memory. An [urgent]
     * request goes before everything queued.
     */
    fun request(key: String, url: String, urgent: Boolean) {
        if (memory.get(key) != null) return
        synchronized(queue) {
            if (key in missing) return
            val job = Job(key, url)
            if (key in pending) {
                if (!urgent || !queue.remove(job)) return
            } else {
                pending += key
            }
            if (urgent) queue.addFirst(job) else queue.addLast(job)
        }
    }

    private fun work() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
        while (true) {
            val job = try {
                queue.takeFirst()
            } catch (e: InterruptedException) {
                return
            }
            var unreachable = false
            val bitmap = try {
                memory.get(job.key) ?: load(job)
            } catch (e: IOException) {
                Log.i(TAG, "cover ${job.key} failed: ${e.message}")
                unreachable = true
                null
            } catch (e: Throwable) {
                Log.i(TAG, "cover ${job.key} failed: ${e.message}")
                null
            }
            synchronized(queue) {
                pending -= job.key
                if (unreachable) {
                    // The speaker is away: drop the queue and try again when asked.
                    for (dropped in queue) pending -= dropped.key
                    queue.clear()
                } else if (bitmap == null) {
                    missing += job.key
                }
            }
            if (bitmap != null) {
                memory.put(job.key, bitmap)
                main.post { onLoaded(job.key, bitmap) }
            }
        }
    }

    /**
     * The cover from disk when fresh, else from the speaker, saved to disk.
     * An old copy on disk still serves while the speaker is away.
     */
    private fun load(job: Job): Bitmap? {
        val file = File(dir, name(job.key))
        if (System.currentTimeMillis() - file.lastModified() < DISK_MAX_AGE_MS) decode(file)?.let { return it }
        val full = try {
            Bitmaps.download(job.url, SIZE_PX, SIZE_PX)
        } catch (e: IOException) {
            decode(file)?.let { return it }
            throw e
        } ?: return null
        val thumb = square(full)
        if (full !== thumb) full.recycle()
        try {
            val tmp = File(dir, file.name + ".tmp")
            tmp.outputStream().use { thumb.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
            tmp.renameTo(file)
        } catch (e: IOException) {
            Log.i(TAG, "cover not saved: ${e.message}")
        }
        return thumb
    }

    private fun decode(file: File): Bitmap? {
        if (!file.isFile) return null
        val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
        return BitmapFactory.decodeFile(file.path, opts)
    }

    /** Deletes, in the background, the covers on disk of albums other than those of [keys]. */
    fun keepOnly(keys: Collection<String>) {
        val names = keys.mapTo(HashSet()) { name(it) }
        Thread({
            val gone = dir.listFiles { f -> f.name !in names && !f.name.endsWith(".tmp") }.orEmpty()
            for (file in gone) file.delete()
            if (gone.isNotEmpty()) Log.i(TAG, "${gone.size} covers of removed albums deleted")
        }, "thumbs-prune").apply { isDaemon = true }.start()
    }

    /** [src] cropped to its centre square and scaled to [SIZE_PX]. */
    private fun square(src: Bitmap): Bitmap {
        val side = minOf(src.width, src.height)
        val left = (src.width - side) / 2
        val top = (src.height - side) / 2
        val out = Bitmap.createBitmap(SIZE_PX, SIZE_PX, Bitmap.Config.RGB_565)
        Canvas(out).drawBitmap(
            src,
            Rect(left, top, left + side, top + side),
            Rect(0, 0, SIZE_PX, SIZE_PX),
            Paint(Paint.FILTER_BITMAP_FLAG),
        )
        return out
    }

    private fun name(key: String): String {
        val md5 = MessageDigest.getInstance("MD5").digest(key.toByteArray())
        return md5.joinToString("") { "%02x".format(it) } + "_$SIZE_PX.jpg"
    }

    companion object {
        private const val TAG = "AlbumThumbs"
        const val SIZE_PX = 224 // cover side in the grid's caches
        private const val MEMORY_BYTES = 64 * 1024 * 1024 // room for about 650 covers
        private const val DISK_MAX_AGE_MS = 7 * 24 * 60 * 60 * 1000L // fetch covers again after this
        private const val JPEG_QUALITY = 88
        private const val WORKERS = 3
    }
}
