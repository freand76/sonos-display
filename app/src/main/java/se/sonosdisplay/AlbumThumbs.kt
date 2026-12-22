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
    private val dir = folder(cacheDir).apply { mkdirs() }
    private val memory = object : LruCache<String, Bitmap>(memoryBytes(Runtime.getRuntime().maxMemory())) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    /** [generation] when made: once the saved covers were deleted, this one's no longer belong there. */
    private val startedIn = generation
    private val main = Handler(Looper.getMainLooper())
    private val queue = LinkedBlockingDeque<Job>()
    /** Keys queued or loading; guarded by [queue]. */
    private val pending = HashSet<String>()
    /** Covers the speaker answered without art for. */
    private val missing = HashSet<String>()
    /** Covers in a row the speaker failed to send; guarded by [queue]. */
    private var failures = 0

    /** Keys the grid asked for while they were loading ahead; guarded by [queue]. */
    private val wanted = HashSet<String>()

    private class Job(val key: String, val url: String, val urgent: Boolean) {
        override fun equals(other: Any?) = other is Job && other.key == key
        override fun hashCode() = key.hashCode()
    }

    @Volatile
    private var closed = false

    private val workers = List(WORKERS) {
        Thread({ work() }, "thumbs-$it").apply { isDaemon = true }
    }

    init {
        workers.forEach { it.start() }
    }

    /**
     * Stops loading and lets go of the covers in memory. The threads would
     * otherwise keep them, and the screen they were for, after it is gone.
     */
    fun close() {
        closed = true
        synchronized(queue) { queue.clear() }
        workers.forEach { it.interrupt() }
        memory.evictAll()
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
            val job = Job(key, url, urgent)
            if (key in pending) {
                if (!urgent) return
                if (!queue.remove(job)) {
                    wanted += key
                    return
                }
            } else {
                pending += key
            }
            if (urgent) queue.addFirst(job) else queue.addLast(job)
        }
    }

    private fun work() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
        while (!closed) {
            val job = try {
                queue.takeFirst()
            } catch (e: InterruptedException) {
                return
            }
            // With memory full, covers fetched ahead stay on disk: they would only push others out.
            val skip = synchronized(queue) {
                (!job.urgent && job.key !in wanted && full() && isFresh(File(dir, name(job.key))))
                    .also { if (it) pending -= job.key }
            }
            if (skip) continue
            var failed = false
            val bitmap = try {
                memory.get(job.key) ?: load(job)
            } catch (e: ImageTooLarge) {
                Log.i(TAG, "cover ${job.key} skipped: ${e.message}")
                null
            } catch (e: IOException) {
                Log.i(TAG, "cover ${job.key} failed: ${e.message}")
                failed = true
                null
            } catch (e: Throwable) {
                Log.i(TAG, "cover ${job.key} failed: ${e.message}")
                null
            }
            val show = synchronized(queue) {
                pending -= job.key
                val asked = wanted.remove(job.key) || job.urgent
                failures = if (failed) failures + 1 else 0
                if (failures >= AWAY_AFTER) {
                    // The speaker is away: drop the queue and try again when asked.
                    for (dropped in queue) pending -= dropped.key
                    queue.clear()
                    failures = 0
                } else if (failed) {
                    // Just this cover, such as a very large one cut short: the others go on.
                    Unit
                } else if (bitmap == null) {
                    missing += job.key
                }
                asked || !full()
            }
            if (bitmap != null && show && !closed) {
                memory.put(job.key, bitmap)
                main.post { if (!closed) onLoaded(job.key, bitmap) }
            }
        }
    }

    /**
     * The cover from disk when fresh, else from the speaker, saved to disk.
     * An old copy on disk still serves while the speaker is away.
     */
    private fun load(job: Job): Bitmap? {
        val file = File(dir, name(job.key))
        if (isFresh(file)) decode(file)?.let { return it }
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
            synchronized(disk) { if (generation == startedIn) tmp.renameTo(file) else tmp.delete() }
        } catch (e: IOException) {
            Log.i(TAG, "cover not saved: ${e.message}")
        }
        return thumb
    }

    private fun isFresh(file: File) = file.isFile && System.currentTimeMillis() - file.lastModified() < DISK_MAX_AGE_MS

    /** True when another cover in memory would push one out. */
    private fun full() = memory.size() + SIZE_PX * SIZE_PX * 2 > memory.maxSize()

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
        private const val MAX_MEMORY_BYTES = 64 * 1024 * 1024L // room for about 650 covers
        private const val DISK_MAX_AGE_MS = 7 * 24 * 60 * 60 * 1000L // fetch covers again after this
        private const val JPEG_QUALITY = 88
        private const val WORKERS = 3
        private const val AWAY_AFTER = 4 // failed covers in a row that mean the speaker is away

        private fun folder(cacheDir: File) = File(cacheDir, "thumbs")

        /** Guards saving and deleting covers on disk. */
        private val disk = Any()

        /** Counts [deleteSaved] calls. */
        @Volatile
        private var generation = 0

        /** Deletes every cover saved on disk; loaders made before save no more there. */
        fun deleteSaved(cacheDir: File) = synchronized(disk) {
            generation++
            folder(cacheDir).listFiles().orEmpty().forEach { it.delete() }
        }

        /** Memory for covers when the app may use [appMax] bytes: at most half, as some frames allow little. */
        internal fun memoryBytes(appMax: Long): Int = minOf(MAX_MEMORY_BYTES, appMax / 2).toInt()
    }
}
