package org.fossify.gallery.helpers

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.gallery.extensions.config
import kotlin.math.max

/**
 * fast21: the floating bottom bar of the main screen (Camera, Gallery, Search, Settings); fast22: icons only by default.
 * Four static views inflated with the screen: no animation, no scroll listener, no redraw of its own. Every size is
 * clamped and every entry point is wrapped, so the bar can never take the app down.
 */
class BottomTabs(private val bar: LinearLayout, private val grid: RecyclerView?, private val onRoom: ((Int) -> Unit)? = null) {
    // fast25: without a grid (Settings) the room under the last row is handed to [onRoom] instead of an item decoration
    companion object {
        // fast25: the Gallery tab on Settings goes back to the folder list, closing an album screen in between
        @Volatile
        private var homeAt = 0L

        fun requestHome() {
            homeAt = android.os.SystemClock.uptimeMillis()
        }

        /** True once, within 3 s of a request. */
        fun consumeHome(): Boolean {
            val at = homeAt
            homeAt = 0L
            return at != 0L && android.os.SystemClock.uptimeMillis() - at < 3000
        }
    }

    private var selected = 1
    private var extraBottom = 0
    private var baseMargin = -1
    private var iconsOnly: Boolean? = null
    private var followed = false

    private val spacer = object : RecyclerView.ItemDecoration() {
        override fun getItemOffsets(outRect: android.graphics.Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
            try {
                if (extraBottom <= 0 || bar.visibility != View.VISIBLE) return
                val lm = parent.layoutManager as? GridLayoutManager ?: return
                if (lm.orientation != RecyclerView.VERTICAL) return
                val count = state.itemCount
                val span = max(1, lm.spanCount)
                val pos = parent.getChildAdapterPosition(view)
                if (pos == RecyclerView.NO_POSITION || count <= 0) return
                val lastRowStart = ((count - 1) / span) * span
                if (pos >= lastRowStart) outRect.bottom = extraBottom
            } catch (_: Throwable) {
            }
        }
    }

    fun setup(visible: Boolean, iconsOnly: Boolean, onTab: (Int) -> Unit) {
        try {
            if (!visible) {
                bar.visibility = View.GONE
                return
            }
            applyMode(iconsOnly)
            for (i in 0 until bar.childCount) {
                bar.getChildAt(i).setOnClickListener { safely { onTab(i) } }
            }
            grid?.addItemDecoration(spacer)
            bar.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
                if (bottom - top != oldBottom - oldTop || extraBottom == 0) safely { place() }
            }
            ViewCompat.setOnApplyWindowInsetsListener(bar) { _, insets ->
                safely { place(insets) }
                insets
            }
            applyColors()
        } catch (_: Throwable) {
            bar.visibility = View.GONE
        }
    }

    private fun place(given: WindowInsetsCompat? = null) {
        val lp = bar.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        if (baseMargin < 0) baseMargin = max(0, lp.bottomMargin)
        val insets = given ?: ViewCompat.getRootWindowInsets(bar)
        val nav = max(0, insets?.getInsets(WindowInsetsCompat.Type.systemBars())?.bottom ?: 0)
        val want = baseMargin + nav
        if (lp.bottomMargin != want) {
            lp.bottomMargin = want
            bar.layoutParams = lp
        }
        // the grid already pads for the system bar itself; the last row only has to clear the bar and its gap
        val extra = max(0, bar.height + baseMargin * 2)
        if (extra != extraBottom) {
            extraBottom = extra
            roomChanged()
        }
    }

    /**
     * fast22: icons only (the default) hides the four labels and lets the pill shrink to its icons, centered; with
     * labels the bar spans the screen as before. Called before the first layout and again when the screen comes back
     * from Settings; a call with the mode already shown does nothing. The bar height never changes, so the room kept
     * under the last folder row stays the same.
     */
    fun applyMode(only: Boolean) {
        safely {
            if (bar.visibility != View.VISIBLE || iconsOnly == only) return@safely
            iconsOnly = only
            val density = bar.context.resources.displayMetrics.density
            val tabWidth = max(1, (56f * density).toInt())
            val iconSize = max(1, ((if (only) 24f else 22f) * density).toInt())
            for (i in 0 until bar.childCount) {
                val tab = bar.getChildAt(i) as? ViewGroup ?: continue
                (tab.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                    lp.width = if (only) tabWidth else 0
                    lp.weight = if (only) 0f else 1f
                    tab.layoutParams = lp
                }
                (tab.getChildAt(0) as? ImageView)?.let { icon ->
                    icon.layoutParams?.let { lp ->
                        lp.width = iconSize
                        lp.height = iconSize
                        icon.layoutParams = lp
                    }
                }
                (tab.getChildAt(1) as? TextView)?.visibility = if (only) View.GONE else View.VISIBLE
            }
            bar.layoutParams?.let { lp ->
                lp.width = if (only) ViewGroup.LayoutParams.WRAP_CONTENT else ViewGroup.LayoutParams.MATCH_PARENT
                bar.layoutParams = lp
            }
        }
    }

    /**
     * fast23: show or hide a bar that was set up with visible = true (the album grid follows Settings, Keep navigation
     * bar shown in albums). A call with the state already shown does nothing; hidden means GONE, so the grid keeps no
     * room for it, exactly like a build without the bar.
     */
    fun setShown(show: Boolean, iconsOnly: Boolean) {
        safely {
            val want = if (show) View.VISIBLE else View.GONE
            if (bar.visibility == want) {
                if (show) applyMode(iconsOnly)
                return@safely
            }
            bar.visibility = want
            if (show) {
                applyMode(iconsOnly)
                applyColors()
            }
            roomChanged()
        }
    }

    private fun roomChanged() {
        val g = grid
        if (g != null) {
            g.post { safely { g.invalidateItemDecorations() } }
        } else {
            safely { onRoom?.invoke(if (bar.visibility == View.VISIBLE) extraBottom else 0) }
        }
    }

    fun select(index: Int) {
        if (index == selected) return
        selected = index
        applyColors()
    }

    fun applyColors() {
        safely {
            if (bar.visibility != View.VISIBLE) return@safely
            val ctx = bar.context
            val text = ctx.getProperTextColor()
            val primary = ctx.getProperPrimaryColor()
            val back = ctx.getProperBackgroundColor()
            val radius = 30f * ctx.resources.displayMetrics.density
            // fast35: the blurred screen content under a see through tint when Settings, Nav pill background blur is on
            val source = try {
                val root = bar.rootView
                root.findViewById<android.view.View>(org.fossify.gallery.R.id.pill_blur_source)
                    ?: root.findViewById(org.fossify.gallery.R.id.directories_refresh_layout)
                    ?: root.findViewById(org.fossify.gallery.R.id.media_refresh_layout)
            } catch (_: Throwable) {
                null
            }
            bar.background = PillBlur.background(
                host = bar,
                sourceView = source,
                blur = ctx.config.navPillBlur,
                backdrop = back,
                tint = blend(back, text, 0.10f),
                stroke = withAlpha(text, 0.14f),
                strokeWidth = max(1, ctx.resources.displayMetrics.density.toInt()),
                corner = radius,
            )
            if (!followed) {
                followed = true
                PillBlur.follow(bar, source)
            }
            for (i in 0 until bar.childCount) {
                val tab = bar.getChildAt(i) as? ViewGroup ?: continue
                val on = i == selected
                val color = if (on) primary else withAlpha(text, 0.78f)
                tab.background = if (on) GradientDrawable().apply {
                    cornerRadius = radius
                    setColor(withAlpha(primary, 0.16f))
                } else null
                (tab.getChildAt(0) as? ImageView)?.imageTintList = ColorStateList.valueOf(color)
                (tab.getChildAt(1) as? TextView)?.setTextColor(color)
            }
        }
    }

    private fun withAlpha(color: Int, alpha: Float): Int {
        val a = (255 * alpha).toInt().coerceIn(0, 255)
        return (color and 0x00FFFFFF) or (a shl 24)
    }

    private fun blend(a: Int, b: Int, t: Float): Int {
        fun ch(shift: Int): Int {
            val x = (a shr shift) and 0xFF
            val y = (b shr shift) and 0xFF
            return (x + (y - x) * t).toInt().coerceIn(0, 255)
        }
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    private inline fun safely(block: () -> Unit) {
        try {
            block()
        } catch (_: Throwable) {
        }
    }
}
