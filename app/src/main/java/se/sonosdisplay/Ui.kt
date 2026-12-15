package se.sonosdisplay

import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.view.View
import android.widget.TextView

/** How long controls, prompts and lists fade in and out. */
internal const val CONTROLS_FADE_MS = 250L

/**
 * Fades [view] in or out, unless it already is or is fading that way. A
 * view faded here is shown or hidden at once with [setShown] only.
 */
internal fun fade(view: View, show: Boolean) {
    // While it fades, the direction counts: its look does not yet tell, as
    // a view just starting to fade in is still invisible.
    val shown = view.getTag(R.id.fading) as Boolean? ?: (view.visibility == View.VISIBLE && view.alpha > 0f)
    if (show == shown) return
    view.animate().cancel()
    view.setTag(R.id.fading, show)
    if (show) {
        if (view.visibility != View.VISIBLE) view.alpha = 0f
        view.visibility = View.VISIBLE
        view.animate().alpha(1f).setDuration(CONTROLS_FADE_MS).withEndAction { view.setTag(R.id.fading, null) }
    } else {
        view.animate().alpha(0f).setDuration(CONTROLS_FADE_MS).withEndAction {
            view.visibility = View.GONE
            view.setTag(R.id.fading, null)
        }
    }
}

/** Shows or hides [view] at once, stopping a [fade]. */
internal fun setShown(view: View, show: Boolean) {
    view.animate().cancel()
    view.setTag(R.id.fading, null)
    view.alpha = 1f
    view.visibility = if (show) View.VISIBLE else View.GONE
}

/** Sets [text] on [view] and hides the view when the text is blank. */
internal fun setText(view: TextView, text: String?) {
    view.text = text
    view.visibility = if (text.isNullOrBlank()) View.GONE else View.VISIBLE
}

/** [sec] as m:ss, or h:mm:ss from an hour. */
internal fun clockTime(sec: Int): String =
    if (sec >= 3600) "%d:%02d:%02d".format(sec / 3600, sec / 60 % 60, sec % 60)
    else "%d:%02d".format(sec / 60, sec % 60)

/** A filter that darkens an image to [level]/255 of its brightness. */
internal fun shade(level: Int) = PorterDuffColorFilter(Color.rgb(level, level, level), PorterDuff.Mode.MULTIPLY)
