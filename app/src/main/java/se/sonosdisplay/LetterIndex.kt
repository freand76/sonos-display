package se.sonosdisplay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat

/**
 * A strip of letters down the side of a list, like the tabs of a record
 * shelf: touching or dragging along it jumps to that letter.
 */
class LetterIndex(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    /** The letters shown, top to bottom. */
    var letters: List<String> = emptyList()
        set(value) {
            field = value
            touched = -1
            invalidate()
        }

    /** Called with the index in [letters] touched, or -1 once the finger is lifted. */
    var onTouchLetter: ((Int) -> Unit)? = null

    private var touched = -1
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val dim = ContextCompat.getColor(context, R.color.text_secondary)
    private val lit = ContextCompat.getColor(context, R.color.nixie_orange)

    override fun onDraw(canvas: Canvas) {
        if (letters.isEmpty()) return
        val slot = strip() / letters.size
        // Sized by the width, as the layout is scaled; smaller when the letters are crowded.
        paint.textSize = minOf(width * 0.42f, slot * 0.8f)
        val lift = (paint.descent() + paint.ascent()) / 2
        for ((i, letter) in letters.withIndex()) {
            paint.color = if (i == touched) lit else dim
            canvas.drawText(letter, width / 2f, paddingTop + slot * (i + 0.5f) - lift, paint)
        }
    }

    /** The height the letters share, inside the padding. */
    private fun strip() = (height - paddingTop - paddingBottom).toFloat().coerceAtLeast(1f)

    // Not a click target: it is dragged along, and each letter is announced by the list moving.
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (letters.isEmpty()) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val i = ((event.y - paddingTop) / strip() * letters.size).toInt().coerceIn(0, letters.size - 1)
                if (i != touched) {
                    touched = i
                    invalidate()
                    onTouchLetter?.invoke(i)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                touched = -1
                invalidate()
                onTouchLetter?.invoke(-1)
            }
        }
        return true
    }
}
