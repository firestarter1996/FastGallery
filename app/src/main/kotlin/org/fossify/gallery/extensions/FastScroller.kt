package org.fossify.gallery.extensions

import android.view.View
import androidx.recyclerview.widget.RecyclerView
import com.qtalk.recyclerviewfastscroller.RecyclerViewFastScroller

// fast31 (owner 12-01-2026: "Fsbs should be persistent unless otherwise noted"). Layouts set handleVisibilityDuration 0
// so the handle never fades after a scroll; the library still draws it at scale 0 until the first scroll, so this shows it
// as soon as the list is laid out and can scroll, and hides it for a list that fits on one screen. Event driven (layout
// changes only), no polling. Same code as Fast Dialer fast21 RecentsFragment.showFastScrollHandle.
fun RecyclerViewFastScroller.keepHandleShown() {
    if (getTag(com.qtalk.recyclerviewfastscroller.R.id.thumbIV) != null) return
    val list = (0 until childCount).map { getChildAt(it) }.firstOrNull { it is RecyclerView } as? RecyclerView ?: return
    setTag(com.qtalk.recyclerviewfastscroller.R.id.thumbIV, true)
    // fast33 (owner 12-05-2026: "make all fsbs a consistent size, and make them wider", date pill to the left): the one
    // handle size and pill place shared with Fast Dialer (helpers/FastScrollStandard.kt, same file in both apps)
    org.fossify.gallery.helpers.FastScrollStandard.apply(this)
    val apply = {
        try {
            val handle = findViewById<View>(com.qtalk.recyclerviewfastscroller.R.id.thumbIV)
            if (handle != null) {
                val want = if (list.canScrollVertically(1) || list.canScrollVertically(-1) ||
                    list.canScrollHorizontally(1) || list.canScrollHorizontally(-1)) 1f else 0f
                if (handle.scaleX != want || handle.scaleY != want) {
                    handle.scaleX = want
                    handle.scaleY = want
                }
            }
        } catch (_: Throwable) {
        }
    }
    list.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> apply() }
    post { apply() }
}
