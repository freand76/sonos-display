package se.sonosdisplay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.View
import androidx.core.content.ContextCompat

/**
 * An album in the grid, [tileWidth] pixels wide: its cover, name and artist.
 * One view that draws all three, as a scroll moves and binds dozens of
 * them, which is slow with a view for each on a photo frame.
 */
@SuppressLint("ViewConstructor") // only made in code
class AlbumTile(context: Context, private val tileWidth: Int) : View(context) {
    private val gap = tileWidth / 14
    private val coverRect = Rect(gap, gap, tileWidth - gap, tileWidth - gap)
    private val coverPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val emptyPaint = Paint().apply { color = Color.rgb(30, 30, 30) }
    private val namePaint = textPaint(R.color.text_primary, tileWidth * 0.075f)
    private val artistPaint = textPaint(R.color.text_dim, tileWidth * 0.075f * 0.9f)
    private val nameBaseline: Float
    private val artistBaseline: Float
    private val tileHeight: Int
    private var name = ""
    private var artist = ""

    /** The cover, or null for a grey square until it is loaded. */
    var cover: Bitmap? = null
        set(value) {
            if (field === value) return
            field = value
            invalidate()
        }

    init {
        val n = namePaint.fontMetricsInt
        val a = artistPaint.fontMetricsInt
        val nameTop = coverRect.bottom + gap / 2
        val artistTop = nameTop + n.bottom - n.top
        nameBaseline = (nameTop - n.top).toFloat()
        artistBaseline = (artistTop - a.top).toFloat()
        tileHeight = artistTop + a.bottom - a.top + gap
        isClickable = true
        isFocusable = false
        val ripple = TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
        setBackgroundResource(ripple.resourceId)
    }

    private fun textPaint(color: Int, size: Float) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = ContextCompat.getColor(context, color)
        textSize = size
    }

    /** Shows the album's [name] and [artist], each cut to the width of the cover. */
    fun setText(name: String, artist: String) {
        val width = coverRect.width().toFloat()
        this.name = TextUtils.ellipsize(name, namePaint, width, TextUtils.TruncateAt.END).toString()
        this.artist = TextUtils.ellipsize(artist, artistPaint, width, TextUtils.TruncateAt.END).toString()
        contentDescription = if (artist.isEmpty()) name else "$name, $artist"
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) = setMeasuredDimension(tileWidth, tileHeight)

    override fun onDraw(canvas: Canvas) {
        val bitmap = cover
        if (bitmap == null) canvas.drawRect(coverRect, emptyPaint) else canvas.drawBitmap(bitmap, null, coverRect, coverPaint)
        canvas.drawText(name, gap.toFloat(), nameBaseline, namePaint)
        canvas.drawText(artist, gap.toFloat(), artistBaseline, artistPaint)
    }
}
