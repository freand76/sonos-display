package se.sonosdisplay

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

object Bitmaps {
    private const val MAX_DOWNLOAD_BYTES = 8 * 1024 * 1024

    fun decodeFile(file: File, maxW: Int, maxH: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0) return null
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds, maxW, maxH) }
        return BitmapFactory.decodeFile(file.path, opts)
    }

    /**
     * Downloads and decodes an image. Returns null when the server has no
     * image there (or it does not decode); throws on network errors.
     */
    fun download(url: String, maxW: Int, maxH: Int): Bitmap? {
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
                    if (out.size() > MAX_DOWNLOAD_BYTES) throw IOException("image too large: $url")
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
     * A tiny copy of the image; scaled up with filtering it gives a soft,
     * blurred backdrop without a blur library.
     */
    fun backdrop(src: Bitmap): Bitmap {
        var b = src
        // Halve step by step so the result averages the whole image instead of sampling it.
        while (b.width > 32 && b.height > 32) {
            b = Bitmap.createScaledBitmap(b, b.width / 2, b.height / 2, true)
        }
        return b
    }

    private fun sampleSize(bounds: BitmapFactory.Options, maxW: Int, maxH: Int): Int {
        var s = 1
        while (bounds.outWidth / (s * 2) >= maxW && bounds.outHeight / (s * 2) >= maxH) s *= 2
        return s
    }
}
