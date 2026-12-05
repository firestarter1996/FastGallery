package org.fossify.gallery.helpers

import android.content.Context
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.widget.AppCompatTextView
import com.qtalk.recyclerviewfastscroller.RecyclerViewFastScroller

/**
 * The one fast scroll bar look for every fast app (owner 12-05-2026: "make all fsbs a consistent size, and make them
 * wider" and "maybe don't move the date pill up, but rather left. Whatever is standard"). This file is the same in
 * Fast Dialer and FastGallery (only the package line differs): change it in one, copy it to the other.
 *
 * Handle: 16 dp wide and 48 dp tall on screen (it was about 10 x 40), with a 32 dp wide touch strip.
 * Date pill: straight left of the handle, centred on it, 28 dp clear of it so a thumb on the handle never covers it
 * (the way Google Photos and Google Files place theirs). It was above the handle, its bottom edge at the handle's top.
 *
 * Nothing here runs per frame: sizes are set once, and the pill's place is corrected inside the one setY call the
 * library already makes when the handle moves.
 */
object FastScrollStandard {
    const val HANDLE_WIDTH_DP = 16f
    const val HANDLE_HEIGHT_DP = 48f
    const val PILL_GAP_DP = 28f

    // the library pads its handle picture 12 dp on the inside and 4 dp on the screen edge side
    private const val LIBRARY_PADDING_DP = 16f

    fun apply(scroller: RecyclerViewFastScroller) {
        try {
            val ctx = scroller.context
            val handleH = dp(ctx, HANDLE_HEIGHT_DP).coerceAtLeast(1)
            scroller.handleHeight = handleH
            scroller.handleWidth = dp(ctx, HANDLE_WIDTH_DP + LIBRARY_PADDING_DP).coerceAtLeast(1)
            val old = scroller.popupTextView
            val pill = if (old is FastPill) old else swapPill(scroller, old)
            pill.handleHeightPx = handleH
            pill.translationX = -dp(ctx, PILL_GAP_DP).toFloat()
        } catch (_: Throwable) {
            // a library change must never break the list: the stock look stays
        }
    }

    private fun swapPill(scroller: RecyclerViewFastScroller, old: android.widget.TextView): FastPill {
        val pill = FastPill(scroller.context)
        pill.id = old.id
        pill.layoutParams = old.layoutParams
        pill.background = old.background
        pill.setPadding(old.paddingLeft, old.paddingTop, old.paddingRight, old.paddingBottom)
        pill.setTextColor(old.textColors)
        pill.setTextSize(TypedValue.COMPLEX_UNIT_PX, old.textSize)
        pill.typeface = old.typeface
        pill.setLines(1)
        pill.ellipsize = old.ellipsize
        pill.gravity = old.gravity
        pill.scaleX = old.scaleX
        pill.scaleY = old.scaleY
        pill.text = old.text
        val at = scroller.indexOfChild(old)
        scroller.removeView(old)
        if (at >= 0) scroller.addView(pill, at) else scroller.addView(pill)
        scroller.popupTextView = pill
        return pill
    }

    private fun dp(context: Context, value: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.resources.displayMetrics).toInt()

    /** The date pill. The library puts its bottom edge at the top of the handle; this drops it level with the handle. */
    class FastPill(context: Context) : AppCompatTextView(context) {
        var handleHeightPx = 0

        override fun setY(y: Float) {
            var want = y + (height + handleHeightPx) / 2f
            val room = ((parent as? ViewGroup)?.height ?: 0) - height
            if (room > 0 && want > room) want = room.toFloat()
            if (want < 0f) want = 0f
            super.setY(want)
        }
    }
}
