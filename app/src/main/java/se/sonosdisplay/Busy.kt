package se.sonosdisplay

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.os.Handler
import android.view.View
import android.view.animation.LinearInterpolator

/**
 * The spinner shown while the person waits for slow actions: it shows once
 * one has taken [DELAY_MS], and hides when none is left.
 *
 * @param view the spinner, faded in and out.
 * @param arc the part of it that turns.
 */
class Busy(private val view: View, private val arc: View, private val handler: Handler) {
    /** Actions waited for. */
    private var count = 0
    /** Changes on [reset], so actions started before then do not count down. */
    private var generation = 0
    /** Turns the arc while the spinner shows. */
    private var spin: ObjectAnimator? = null

    private val show = Runnable {
        if (spin == null) {
            spin = ObjectAnimator.ofFloat(arc, View.ROTATION, 0f, 360f).apply {
                duration = TURN_MS
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                start()
            }
        }
        fade(view, true)
    }

    /**
     * Starts an action the person waits for; call the returned function, on
     * the main thread, when it is done. Calls after the first do nothing.
     */
    fun begin(): () -> Unit {
        if (count++ == 0) handler.postDelayed(show, DELAY_MS)
        var ended = false
        val started = generation
        return {
            if (!ended && started == generation) {
                ended = true
                if (--count == 0) hide(animate = true)
            }
        }
    }

    /** Forgets every action, as when they were dropped, and hides the spinner at once. */
    fun reset() {
        count = 0
        generation++
        hide(animate = false)
    }

    private fun hide(animate: Boolean) {
        handler.removeCallbacks(show)
        spin?.cancel()
        spin = null
        if (animate) fade(view, false) else view.visibility = View.GONE
    }

    private companion object {
        const val DELAY_MS = 600L // an action shows the spinner after this
        const val TURN_MS = 900L // one turn of the spinner
    }
}
