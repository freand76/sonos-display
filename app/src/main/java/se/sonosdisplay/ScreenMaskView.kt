package se.sonosdisplay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View

/**
 * Drawn on top of every screen: rounded black corners, a soft dark fade along
 * all edges and a stronger one into the corners.
 */
class ScreenMaskView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val prefs = Prefs(context)
    private val cornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val edgePaints = Array(4) { Paint(Paint.ANTI_ALIAS_FLAG) }
    private val edgeRects = Array(4) { RectF() }
    private val cornerFadePaints = Array(4) { Paint(Paint.ANTI_ALIAS_FLAG) }
    private val cornerFadeRects = Array(4) { RectF() }
    /** Outside each rounded corner; apart, as one path around the screen is drawn as a picture of all of it. */
    private val cornerPaths = Array(4) { Path() }
    private var cornerRadiusPx = 0f
    private val density = resources.displayMetrics.density

    init {
        isClickable = false
        isFocusable = false
        reload()
    }

    /** Re-reads the corner radius from settings and redraws. */
    fun reload() {
        cornerRadiusPx = prefs.cornerRadiusDp * density
        rebuild()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = rebuild()

    /** Builds the corner path and the edge and corner gradients for the current size. */
    private fun rebuild() {
        val w = width.toFloat()
        val h = height.toFloat()
        cornerPaths.forEach { it.reset() }
        if (w <= 0 || h <= 0) return
        if (cornerRadiusPx > 0) {
            val r = minOf(cornerRadiusPx, w / 2, h / 2)
            for ((i, path) in cornerPaths.withIndex()) {
                val right = i % 2 == 1
                val bottom = i >= 2
                val x = if (right) w else 0f
                val y = if (bottom) h else 0f
                val left = if (right) w - 2 * r else 0f
                val top = if (bottom) h - 2 * r else 0f
                // From the corner along the side, back over the arc, and home.
                path.moveTo(x, y)
                path.lineTo(x, if (bottom) h - r else r)
                val start = if (right) 0f else 180f
                path.arcTo(RectF(left, top, left + 2 * r, top + 2 * r), start, if (right == bottom) 90f else -90f)
                path.close()
            }
        }

        // A band along each edge, fading inwards; the bands overlap at the corners.
        val e = EDGE_DP * density
        val dark = Color.argb(EDGE_ALPHA, 0, 0, 0)
        val clear = Color.argb(0, 0, 0, 0)
        edgeRects[0].set(0f, 0f, w, e) // top
        edgeRects[1].set(0f, h - e, w, h) // bottom
        edgeRects[2].set(0f, 0f, e, h) // left
        edgeRects[3].set(w - e, 0f, w, h) // right
        edgePaints[0].shader = LinearGradient(0f, 0f, 0f, e, dark, clear, Shader.TileMode.CLAMP)
        edgePaints[1].shader = LinearGradient(0f, h, 0f, h - e, dark, clear, Shader.TileMode.CLAMP)
        edgePaints[2].shader = LinearGradient(0f, 0f, e, 0f, dark, clear, Shader.TileMode.CLAMP)
        edgePaints[3].shader = LinearGradient(w, 0f, w - e, 0f, dark, clear, Shader.TileMode.CLAMP)

        // A further fade into each corner.
        val c = CORNER_DP * density
        val corners = arrayOf(floatArrayOf(0f, 0f), floatArrayOf(w, 0f), floatArrayOf(0f, h), floatArrayOf(w, h))
        for (i in 0 until 4) {
            val (x, y) = corners[i]
            cornerFadeRects[i].set(
                if (x == 0f) 0f else w - c, if (y == 0f) 0f else h - c,
                if (x == 0f) c else w, if (y == 0f) c else h,
            )
            cornerFadePaints[i].shader = RadialGradient(
                x, y, c,
                intArrayOf(Color.argb(CORNER_ALPHA, 0, 0, 0), Color.argb(CORNER_ALPHA / 3, 0, 0, 0), clear),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (width == 0) return
        for (i in 0 until 4) canvas.drawRect(edgeRects[i], edgePaints[i])
        for (i in 0 until 4) canvas.drawRect(cornerFadeRects[i], cornerFadePaints[i])
        for (path in cornerPaths) if (!path.isEmpty) canvas.drawPath(path, cornerPaint)
    }

    private companion object {
        const val EDGE_DP = 36f // width of the edge fade
        const val EDGE_ALPHA = 110 // darkness at the very edge, 0-255
        const val CORNER_DP = EDGE_DP // radius of the corner fade
        const val CORNER_ALPHA = 200 // darkness in the very corner, 0-255
    }
}
