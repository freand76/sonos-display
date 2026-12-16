package se.sonosdisplay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import java.util.Calendar

/**
 * 24-hour HH:MM clock, centred in the view and sized to fit it, in one of
 * the [Prefs] clock styles: glowing nixie numerals, thin white numerals,
 * red seven-segment LEDs, flip-clock cards or plain white numerals.
 * Updates every minute.
 */
class ClockView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    /** The look, one of the [Prefs] `CLOCK_` styles. */
    var style = Prefs.CLOCK_NIXIE
        set(value) {
            if (field == value) return
            field = value
            layoutClock()
            invalidate()
        }

    private val digits = IntArray(4) { -1 }
    private val digitX = FloatArray(4)
    private var colonX = 0f
    private var centerY = 0f
    private var cellW = 0f
    private var baselineOffset = 0f
    private var digitHeight = 0f

    private val light = Typeface.create("sans-serif-light", Typeface.NORMAL)
    private val thin = Typeface.create("sans-serif-thin", Typeface.NORMAL)
    private val plain = Typeface.create("sans-serif", Typeface.NORMAL)
    private val bold = Typeface.create("sans-serif-condensed", Typeface.BOLD)

    // Nixie: layers that differ in colour and blur.
    private val haze = textPaint(light).apply { color = Color.argb(120, 255, 60, 0) }
    private val glowWide = textPaint(light).apply { color = Color.argb(200, 255, 80, 0) }
    private val glowNear = textPaint(light).apply { color = Color.argb(255, 255, 125, 25) }
    private val core = textPaint(light).apply { color = Color.rgb(255, 218, 168) }

    // Thin: white with a soft shadow to stand out on light covers.
    private val thinPaint = textPaint(thin).apply { color = Color.WHITE }

    // Plain: an ordinary font, white with a shadow.
    private val plainPaint = textPaint(plain).apply {
        color = Color.WHITE
        textScaleX = 1f
    }

    // LED: lit segments with a glow, unlit ones faintly visible.
    private val ledOff = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(34, 255, 40, 30) }
    private val ledGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(190, 255, 20, 10) }
    private val ledOn = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 92, 70) }
    private val segments = Array(7) { Path() }
    private var segmentW = 0f
    private var segmentH = 0f

    // Flip: light numerals on dark cards split across the middle.
    private val card = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(225, 24, 24, 24) }
    private val cardShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(150, 0, 0, 0) }
    private val split = Paint().apply { color = Color.argb(255, 0, 0, 0) }
    private val flipPaint = textPaint(bold).apply { color = Color.rgb(236, 236, 230) }
    private val flipDot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(236, 236, 230) }
    private var flipBaseline = 0f
    private val cardRect = RectF()

    private val tickReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = updateTime()
    }

    init {
        // Glows, blurs and shadows are drawn by the software renderer only.
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        updateTime()
    }

    /** A centred paint for numerals in [face]. */
    private fun textPaint(face: Typeface) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = face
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

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = layoutClock()

    /** Lays out the digit cells, text sizes, glows and shapes for the view size. */
    private fun layoutClock() {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return
        val gap = if (style == Prefs.CLOCK_FLIP) FLIP_GAP else 0f
        val units = 4 + COLON + gap * 2 // in digit cell widths
        // The digits use 80 % of the height; glows fade out around them.
        cellW = minOf(w / units, h * 0.8f / ASPECT)
        val left = (w - cellW * units) / 2
        digitX[0] = left + cellW * 0.5f
        digitX[1] = left + cellW * (1.5f + gap)
        colonX = left + cellW * (2 + gap + COLON / 2)
        digitX[2] = left + cellW * (2.5f + gap + COLON)
        digitX[3] = left + cellW * (3.5f + gap * 2 + COLON)
        centerY = h / 2f

        val textSize = cellW * ASPECT
        for (p in arrayOf(haze, glowWide, glowNear, core, thinPaint)) p.textSize = textSize
        plainPaint.textSize = textSize * 0.92f
        plainPaint.setShadowLayer(cellW * 0.08f, 0f, cellW * 0.02f, Color.argb(170, 0, 0, 0))
        haze.maskFilter = BlurMaskFilter(cellW * 0.45f, BlurMaskFilter.Blur.NORMAL)
        glowWide.maskFilter = BlurMaskFilter(cellW * 0.16f, BlurMaskFilter.Blur.NORMAL)
        glowNear.maskFilter = BlurMaskFilter(cellW * 0.04f, BlurMaskFilter.Blur.NORMAL)
        thinPaint.setShadowLayer(cellW * 0.08f, 0f, cellW * 0.02f, Color.argb(170, 0, 0, 0))
        val bounds = Rect()
        core.getTextBounds("0", 0, 1, bounds)
        digitHeight = bounds.height().toFloat()
        baselineOffset = digitHeight / 2f

        flipPaint.textSize = textSize * 0.82f
        flipPaint.getTextBounds("0", 0, 1, bounds)
        flipBaseline = bounds.height() / 2f
        cardShadow.maskFilter = BlurMaskFilter(cellW * 0.06f, BlurMaskFilter.Blur.NORMAL)

        ledGlow.maskFilter = BlurMaskFilter(cellW * 0.1f, BlurMaskFilter.Blur.NORMAL)
        buildSegments(cellW * 0.66f, digitHeight)
    }

    /**
     * Builds the seven segments of a [w]×[h] LED digit centred on 0,0, in
     * the order a (top), b, c (right), d (bottom), e, f (left), g (middle).
     */
    private fun buildSegments(w: Float, h: Float) {
        segmentW = w
        segmentH = h
        val t = w * 0.19f // thickness
        val gap = t * 0.14f
        val l = -w / 2
        val r = w / 2
        val top = -h / 2
        val bottom = h / 2
        horizontal(segments[0], l + gap, r - gap, top, t)
        vertical(segments[1], r, top + gap, -gap, t)
        vertical(segments[2], r, gap, bottom - gap, t)
        horizontal(segments[3], l + gap, r - gap, bottom, t)
        vertical(segments[4], l, gap, bottom - gap, t)
        vertical(segments[5], l, top + gap, -gap, t)
        horizontal(segments[6], l + gap, r - gap, 0f, t)
    }

    /** A pointed horizontal segment from [x0] to [x1] along [y]. */
    private fun horizontal(p: Path, x0: Float, x1: Float, y: Float, t: Float) {
        p.reset()
        p.moveTo(x0, y)
        p.lineTo(x0 + t / 2, y - t / 2)
        p.lineTo(x1 - t / 2, y - t / 2)
        p.lineTo(x1, y)
        p.lineTo(x1 - t / 2, y + t / 2)
        p.lineTo(x0 + t / 2, y + t / 2)
        p.close()
    }

    /** A pointed vertical segment from [y0] to [y1] along [x]. */
    private fun vertical(p: Path, x: Float, y0: Float, y1: Float, t: Float) {
        p.reset()
        p.moveTo(x, y0)
        p.lineTo(x + t / 2, y0 + t / 2)
        p.lineTo(x + t / 2, y1 - t / 2)
        p.lineTo(x, y1)
        p.lineTo(x - t / 2, y1 - t / 2)
        p.lineTo(x - t / 2, y0 + t / 2)
        p.close()
    }

    override fun onDraw(canvas: Canvas) {
        if (cellW <= 0f) return
        when (style) {
            Prefs.CLOCK_THIN -> drawThin(canvas)
            Prefs.CLOCK_LED -> drawLed(canvas)
            Prefs.CLOCK_FLIP -> drawFlip(canvas)
            Prefs.CLOCK_PLAIN -> drawPlain(canvas)
            else -> drawNixie(canvas)
        }
    }

    /** Each digit and colon dot in layers: haze, wide glow, near glow, core. */
    private fun drawNixie(canvas: Canvas) {
        val baseline = centerY + baselineOffset
        for (i in 0 until 4) {
            if (digits[i] < 0) continue
            val s = digits[i].toString()
            for (p in arrayOf(haze, glowWide, glowNear, core)) canvas.drawText(s, digitX[i], baseline, p)
        }
        val dot = cellW * 0.065f
        for (fy in COLON_DOTS) {
            val y = centerY + digitHeight * fy
            canvas.drawCircle(colonX, y, dot * 3f, haze)
            canvas.drawCircle(colonX, y, dot * 1.8f, glowWide)
            canvas.drawCircle(colonX, y, dot * 1.15f, glowNear)
            canvas.drawCircle(colonX, y, dot, core)
        }
    }

    /** Thin white numerals and colon dots with a shadow. */
    private fun drawThin(canvas: Canvas) {
        val baseline = centerY + baselineOffset
        for (i in 0 until 4) {
            if (digits[i] >= 0) canvas.drawText(digits[i].toString(), digitX[i], baseline, thinPaint)
        }
        for (fy in COLON_DOTS) canvas.drawCircle(colonX, centerY + digitHeight * fy, cellW * 0.035f, thinPaint)
    }

    /** White numerals in an ordinary font, with a colon of the same font. */
    private fun drawPlain(canvas: Canvas) {
        val baseline = centerY + baselineOffset * 0.92f
        for (i in 0 until 4) {
            if (digits[i] >= 0) canvas.drawText(digits[i].toString(), digitX[i], baseline, plainPaint)
        }
        canvas.drawText(":", colonX, baseline - digitHeight * 0.06f, plainPaint)
    }

    /** Slanted seven-segment digits: unlit segments, then the lit ones' glow and core. */
    private fun drawLed(canvas: Canvas) {
        for (i in 0 until 4) {
            if (digits[i] < 0) continue
            val lit = SEGMENTS[digits[i]]
            canvas.save()
            canvas.translate(digitX[i], centerY)
            canvas.skew(-LED_SLANT, 0f)
            for (s in 0 until 7) if (lit and (1 shl s) == 0) canvas.drawPath(segments[s], ledOff)
            for (s in 0 until 7) if (lit and (1 shl s) != 0) canvas.drawPath(segments[s], ledGlow)
            for (s in 0 until 7) if (lit and (1 shl s) != 0) canvas.drawPath(segments[s], ledOn)
            canvas.restore()
        }
        val dot = segmentW * 0.1f
        for (fy in COLON_DOTS) {
            val y = centerY + segmentH * fy
            val x = colonX - (y - centerY) * LED_SLANT
            canvas.drawCircle(x, y, dot * 1.6f, ledGlow)
            canvas.drawCircle(x, y, dot, ledOn)
        }
    }

    /** Each digit on a dark card with a split across its middle. */
    private fun drawFlip(canvas: Canvas) {
        val halfW = cellW * 0.48f
        val halfH = cellW * 0.74f
        val radius = cellW * 0.1f
        for (i in 0 until 4) {
            if (digits[i] < 0) continue
            val x = digitX[i]
            cardRect.set(x - halfW, centerY - halfH + cellW * 0.04f, x + halfW, centerY + halfH + cellW * 0.04f)
            canvas.drawRoundRect(cardRect, radius, radius, cardShadow)
            cardRect.set(x - halfW, centerY - halfH, x + halfW, centerY + halfH)
            canvas.drawRoundRect(cardRect, radius, radius, card)
            canvas.drawText(digits[i].toString(), x, centerY + flipBaseline, flipPaint)
            canvas.drawRect(x - halfW, centerY - cellW * 0.012f, x + halfW, centerY + cellW * 0.012f, split)
        }
        for (fy in COLON_DOTS) canvas.drawCircle(colonX, centerY + halfH * 2 * fy, cellW * 0.06f, flipDot)
    }

    private companion object {
        const val ASPECT = 1.55f // digit text size / cell width
        const val COLON = 0.5f // colon slot width, in cells
        const val FLIP_GAP = 0.1f // extra space between flip cards, in cells
        const val LED_SLANT = 0.08f // forward lean of the LED digits
        val COLON_DOTS = floatArrayOf(-0.18f, 0.18f) // colon dot heights, in digit heights from the middle

        /** The lit segments of 0-9, bit 0 = a ... bit 6 = g. */
        val SEGMENTS = intArrayOf(
            0b0111111, 0b0000110, 0b1011011, 0b1001111, 0b1100110,
            0b1101101, 0b1111101, 0b0000111, 0b1111111, 0b1101111,
        )
    }
}
