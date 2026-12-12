package se.sonosdisplay

import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.TextView

/**
 * Scales a view tree laid out for a 1280×800 dp screen (800×1280 in portrait)
 * to the actual screen: text sizes, paddings, margins and fixed view sizes.
 * The layout's own sizes are kept on each view, so a tree can be scaled again.
 */
object Scaler {

    /** Layout reference size in dp: 1280×800 landscape, 800×1280 portrait. */
    private const val LONG_DP = 1280f
    private const val SHORT_DP = 800f

    /** The factor that fits the reference layout into [width]×[height] px. */
    fun factor(view: View, width: Int, height: Int): Float {
        val density = view.resources.displayMetrics.density
        val w = width / density
        val h = height / density
        return if (w >= h) minOf(w / LONG_DP, h / SHORT_DP) else minOf(w / SHORT_DP, h / LONG_DP)
    }

    /** Scales [view] and its descendants by [factor] relative to their layout sizes. */
    fun apply(view: View, factor: Float) {
        val base = view.getTag(R.id.scale_base) as? Base ?: Base(view).also { view.setTag(R.id.scale_base, it) }
        base.applyTo(view, factor)
        if (view is ViewGroup) for (i in 0 until view.childCount) apply(view.getChildAt(i), factor)
    }

    /** A view's sizes as inflated from the layout. */
    private class Base(view: View) {
        private val textPx = (view as? TextView)?.textSize ?: 0f
        private val padding = intArrayOf(view.paddingStart, view.paddingTop, view.paddingEnd, view.paddingBottom)
        private val width = view.layoutParams?.width ?: 0
        private val height = view.layoutParams?.height ?: 0
        private val margins = (view.layoutParams as? ViewGroup.MarginLayoutParams)?.let {
            intArrayOf(it.marginStart, it.topMargin, it.marginEnd, it.bottomMargin)
        }

        /** Sets [view]'s sizes to these sizes times [f]. */
        fun applyTo(view: View, f: Float) {
            fun s(px: Int) = Math.round(px * f)
            if (view is TextView) view.setTextSize(TypedValue.COMPLEX_UNIT_PX, textPx * f)
            view.setPaddingRelative(s(padding[0]), s(padding[1]), s(padding[2]), s(padding[3]))
            val lp = view.layoutParams ?: return
            if (width > 0) lp.width = s(width)
            if (height > 0) lp.height = s(height)
            if (lp is ViewGroup.MarginLayoutParams && margins != null) {
                lp.marginStart = s(margins[0])
                lp.topMargin = s(margins[1])
                lp.marginEnd = s(margins[2])
                lp.bottomMargin = s(margins[3])
            }
            view.layoutParams = lp
        }
    }
}
