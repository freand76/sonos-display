package se.sonosdisplay

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.media.ExifInterface
import android.util.Log
import se.sonosdisplay.sonos.LibraryAlbum
import se.sonosdisplay.sonos.SonosApi
import se.sonosdisplay.sonos.Track
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** The image at a url is larger than the frame should download; asking again does not help. */
class ImageTooLarge(url: String) : IOException("image too large: $url")

/** Image loading, downscaled close to the size it is shown at. */
object Bitmaps {
    private const val MAX_DOWNLOAD_BYTES = 8 * 1024 * 1024 // largest image download
    private const val FILE_URL = "file://"

    /** How much wider or taller than the screen an image may be and still fill it, cropped. */
    private const val MAX_CROP_RATIO = 1.25

    /** The URL of [album]'s cover: saved on the frame for collection entries, else on the speaker at [ip]. */
    fun coverUrl(album: LibraryAlbum, ip: String): String =
        album.coverFile?.let { FILE_URL + it } ?: "http://$ip:${SonosApi.PORT}${album.artPath}"

    /**
     * Decodes an image file to at least [maxW]×[maxH] where possible,
     * turned upright as its EXIF data says, as cameras save photos sideways;
     * null if it does not decode.
     */
    fun decodeFile(file: File, maxW: Int, maxH: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0) return null
        val degrees = exifRotation(file)
        val sideways = degrees % 180 != 0
        val opts = BitmapFactory.Options().apply {
            inSampleSize = if (sideways) sampleSize(bounds, maxH, maxW) else sampleSize(bounds, maxW, maxH)
        }
        val bitmap = BitmapFactory.decodeFile(file.path, opts) ?: return null
        if (degrees == 0) return bitmap
        val turned = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(degrees.toFloat()) }, true)
        if (turned !== bitmap) bitmap.recycle()
        return turned
    }

    /**
     * [src] for a [screenW]×[screenH] screen that crops what does not fit:
     * as it is when it has about the screen's shape, else whole in the
     * middle over a blurred, darkened copy of itself, so a portrait photo
     * on a landscape screen keeps its top and bottom.
     */
    fun fitScreen(src: Bitmap, screenW: Int, screenH: Int): Bitmap {
        if (fillsScreen(src.width, src.height, screenW, screenH)) return src
        val out = Bitmap.createBitmap(screenW, screenH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        // The backdrop: the photo cropped to the screen's shape and blurred.
        val small = backdrop(src)
        val scale = maxOf(screenW.toFloat() / small.width, screenH.toFloat() / small.height)
        val w = small.width * scale
        val h = small.height * scale
        canvas.drawBitmap(small, null, RectF((screenW - w) / 2, (screenH - h) / 2, (screenW + w) / 2, (screenH + h) / 2), paint)
        canvas.drawColor(Color.argb(110, 0, 0, 0))
        val fit = minOf(screenW.toFloat() / src.width, screenH.toFloat() / src.height)
        val fw = src.width * fit
        val fh = src.height * fit
        canvas.drawBitmap(src, null, RectF((screenW - fw) / 2, (screenH - fh) / 2, (screenW + fw) / 2, (screenH + fh) / 2), paint)
        if (small !== src) small.recycle()
        src.recycle()
        return out
    }

    /**
     * True when an [imgW]×[imgH] image is close enough to a [screenW]×[screenH]
     * screen's shape to fill it, cropping a little: a 4:3 or 3:2 photo on a
     * 16:10 screen, but not a square or portrait one.
     */
    internal fun fillsScreen(imgW: Int, imgH: Int, screenW: Int, screenH: Int): Boolean {
        if (imgW <= 0 || imgH <= 0 || screenW <= 0 || screenH <= 0) return true
        val image = imgW.toDouble() / imgH
        val screen = screenW.toDouble() / screenH
        return maxOf(image, screen) / minOf(image, screen) <= MAX_CROP_RATIO
    }

    /** The clockwise turn, in degrees, that puts [file] upright; 0 when it has no EXIF data. */
    private fun exifRotation(file: File): Int = try {
        when (ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
    } catch (e: IOException) {
        Log.i("Bitmaps", "no EXIF data in $file: ${e.message}")
        0
    }

    /** The first of [track]'s images that loads, see [download]; null when none does. */
    fun downloadArt(track: Track, maxW: Int, maxH: Int): Bitmap? =
        track.artChoices.firstNotNullOfOrNull { url ->
            try {
                download(url, maxW, maxH)
            } catch (e: IOException) {
                Log.i("Bitmaps", "no art from $url: ${e.message}")
                null
            }
        }

    /**
     * Downloads and decodes an image, like [decodeFile]. Returns null when the
     * server has no image there or it does not decode; throws [IOException] on
     * network errors and for images over 8 MB. A "file://" URL is read from
     * the frame itself.
     */
    fun download(url: String, maxW: Int, maxH: Int): Bitmap? {
        if (url.startsWith(FILE_URL)) return decodeFile(File(url.removePrefix(FILE_URL)), maxW, maxH)
        val conn = URL(url).openConnection() as HttpURLConnection
        val bytes = try {
            conn.connectTimeout = 3000
            conn.readTimeout = 8000
            if (conn.responseCode != 200) return null
            conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > MAX_DOWNLOAD_BYTES) throw ImageTooLarge(url)
                }
                out.toByteArray()
            }
        } finally {
            conn.disconnect()
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0) return null
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds, maxW, maxH) }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    /**
     * A copy of the image about 32 px across, halved step by step. Scaled up
     * with filtering it shows as a soft, blurred backdrop.
     */
    fun backdrop(src: Bitmap): Bitmap {
        var b = src
        while (b.width > 32 && b.height > 32) {
            b = Bitmap.createScaledBitmap(b, b.width / 2, b.height / 2, true)
        }
        return b
    }

    /** The largest power-of-two subsampling that keeps the image at least [maxW]×[maxH]. */
    private fun sampleSize(bounds: BitmapFactory.Options, maxW: Int, maxH: Int): Int {
        var s = 1
        while (bounds.outWidth / (s * 2) >= maxW && bounds.outHeight / (s * 2) >= maxH) s *= 2
        return s
    }
}
