package se.sonosdisplay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import java.util.Calendar

/**
 * 24-hour HH:MM clock with glowing nixie-style numerals and a neon colon,
 * centred in the view and sized to fit it. Updates every minute.
 */
class NixieClockView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val digits = IntArray(4) { -1 }
    private val digitX = FloatArray(4)
    private var colonX = 0f
    private var centerY = 0f
    private var cellW = 0f
    private var baselineOffset = 0f
    private var digitHeight = 0f

    private val typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
    private val haze = textPaint().apply { color = Color.argb(120, 255, 60, 0) }
    private val glowWide = textPaint().apply { color = Color.argb(200, 255, 80, 0) }
    private val glowNear = textPaint().apply { color = Color.argb(255, 255, 125, 25) }
    private val core = textPaint().apply { color = Color.rgb(255, 218, 168) }

    private val tickReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = updateTime()
    }

    init {
        // The glow's BlurMaskFilter is drawn by the software renderer only.
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        updateTime()
    }

    /** A paint for the numerals; the glow layers differ in colour and blur. */
    private fun textPaint() = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = this@NixieClockView.typeface
        textAlign = Paint.Align.CENTER
        textScaleX = 0.88f
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        context.registerReceiver(tickReceiver, filter)
        updateTime()
    }

    override fun onDetachedFromWindow() {
        context.unregisterReceiver(tickReceiver)
        super.onDetachedFromWindow()
    }

    /** Reads the time and redraws when a digit changed. */
    private fun updateTime() {
        val now = Calendar.getInstance()
        val h = now.get(Calendar.HOUR_OF_DAY)
        val m = now.get(Calendar.MINUTE)
        val next = intArrayOf(h / 10, h % 10, m / 10, m % 10)
        if (!next.contentEquals(digits)) {
            next.copyInto(digits)
            invalidate()
        }
    }

    /** Lays out the digit cells, text size and glow radii for the view size. */
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val units = 4 + COLON // in digit cell widths
        // The digits use 80 % of the height; the glow fades out around them.
        cellW = minOf(w / units, h * 0.8f / ASPECT)
        val left = (w - cellW * units) / 2
        digitX[0] = left + cellW * 0.5f
        digitX[1] = left + cellW * 1.5f
        colonX = left + cellW * (2 + COLON / 2)
        digitX[2] = left + cellW * (2.5f + COLON)
        digitX[3] = left + cellW * (3.5f + COLON)
        centerY = h / 2f

        val textSize = cellW * ASPECT
        for (p in arrayOf(haze, glowWide, glowNear, core)) p.textSize = textSize
        haze.maskFilter = BlurMaskFilter(cellW * 0.45f, BlurMaskFilter.Blur.NORMAL)
        glowWide.maskFilter = BlurMaskFilter(cellW * 0.16f, BlurMaskFilter.Blur.NORMAL)
        glowNear.maskFilter = BlurMaskFilter(cellW * 0.04f, BlurMaskFilter.Blur.NORMAL)
        val bounds = Rect()
        core.getTextBounds("0", 0, 1, bounds)
        digitHeight = bounds.height().toFloat()
        baselineOffset = digitHeight / 2f
    }

    /** Draws each digit and colon dot in layers: haze, wide glow, near glow, core. */
    override fun onDraw(canvas: Canvas) {
        if (cellW <= 0f) return
        val baseline = centerY + baselineOffset
        for (i in 0 until 4) {
            if (digits[i] < 0) continue
            val s = digits[i].toString()
            for (p in arrayOf(haze, glowWide, glowNear, core)) canvas.drawText(s, digitX[i], baseline, p)
        }
        val dot = cellW * 0.065f
        for (fy in floatArrayOf(-0.18f, 0.18f)) {
            val y = centerY + digitHeight * fy
            canvas.drawCircle(colonX, y, dot * 3f, haze)
            canvas.drawCircle(colonX, y, dot * 1.8f, glowWide)
            canvas.drawCircle(colonX, y, dot * 1.15f, glowNear)
            canvas.drawCircle(colonX, y, dot, core)
        }
    }

    private companion object {
        const val ASPECT = 1.55f // digit text size / cell width
        const val COLON = 0.5f // colon slot width, in cells
    }
}
