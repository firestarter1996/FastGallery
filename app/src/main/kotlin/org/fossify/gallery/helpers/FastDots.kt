package org.fossify.gallery.helpers

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.qtalk.recyclerviewfastscroller.RecyclerViewFastScroller
import org.fossify.commons.helpers.SORT_BY_DATE_MODIFIED
import org.fossify.commons.helpers.SORT_BY_DATE_TAKEN
import org.fossify.gallery.models.Medium
import org.fossify.gallery.models.ThumbnailItem
import java.util.TimeZone
import java.util.concurrent.Executors

/**
 * fast39 (owner 12-07-2026: "Still no guide dots in ... fg"): guide dots on the album fast scroll bar, the same look as
 * Nagram XF's bar (Fast Scroll plugin): white at 70%, 2.5 dp radius, centred on the handle, never closer than 7 dp (closer
 * dots read as a line), at most 60. One dot where each day starts; an album with fewer than 3 days gets a dot at each new
 * clock hour instead, like XF. Only for date sorting (name, size and path have no date groups).
 *
 * A dot sits where the handle centre is when the library's drag lands on that day's first item: the library maps a drag
 * to position = fraction x (items - fully visible items), so the dot is at that fraction of the handle's travel. Dragging
 * onto a dot shows that day's date in the pill.
 *
 * Cost: the group starts are found once per media list, on one background thread (a plain loop over the dates, no
 * Calendar); drawing paints at most 60 circles and runs only when the list or the bar's layout changes, never per frame.
 * Every path is wrapped: a failure means no dots, the bar keeps working.
 */
class FastDots(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xB3FFFFFF.toInt() }
    private var starts = IntArray(0)
    private var total = 0
    var list: RecyclerView? = null

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        setWillNotDraw(false)
    }

    fun set(newStarts: IntArray, newTotal: Int) {
        if (newStarts.contentEquals(starts) && newTotal == total) return
        starts = newStarts
        total = newTotal
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        try {
            if (starts.isEmpty() || total <= 1) return
            val sc = parent as? RecyclerViewFastScroller ?: return
            val handle = sc.findViewById<View>(com.qtalk.recyclerviewfastscroller.R.id.thumbIV) ?: return
            val track = sc.findViewById<View>(com.qtalk.recyclerviewfastscroller.R.id.trackView) ?: return
            // list fits on one screen: no bar, no dots. (Not the handle's scale: it is still 0 on the first draw, and
            // nothing would draw the dots again; the list's layout listener below redraws them instead.)
            val l = list ?: return
            if (!l.canScrollVertically(1) && !l.canScrollVertically(-1)) return
            val d = resources.displayMetrics.density
            val hl = handle.height.toFloat()
            val travel = track.height - hl
            if (travel <= 1f) return
            val top = track.top + hl / 2f
            // the visible bar is drawn 4 dp from the screen edge, 16 dp wide (FastScrollStandard)
            // the handle sits inside the track view: add up its offsets to the scroller's own coordinates
            var right = handle.right.toFloat()
            var p = handle.parent as? View
            while (p != null && p !== sc) { right += p.left; p = p.parent as? View }
            val x = right - (4f + FastScrollStandard.HANDLE_WIDTH_DP / 2f) * d
            val visible = (list?.childCount ?: 0).coerceAtLeast(1)
            val span = (total - visible).coerceAtLeast(1).toFloat()
            val rad = (2.5f * d).coerceAtLeast(1f)
            val minGap = 7f * d
            var lastY = -1e9f
            for (p in starts) {
                val f = (p / span).coerceIn(0f, 1f)
                val y = top + f * travel
                if (y - lastY < minGap) continue
                canvas.drawCircle(x, y, rad, paint)
                lastY = y
            }
        } catch (_: Throwable) {
        }
    }

    companion object {
        private const val MAX = 60
        private const val HOUR = 3_600_000L
        private const val DAY = 86_400_000L
        private val worker = Executors.newSingleThreadExecutor()
        private val main = Handler(Looper.getMainLooper())

        /** Finds or adds the dots view of the fast scroller holding [list], then computes the dots for [media]. */
        fun update(list: RecyclerView, media: List<ThumbnailItem>, sorting: Int) {
            try {
                val sc = (list.parent as? RecyclerViewFastScroller) ?: (list.parent?.parent as? RecyclerViewFastScroller) ?: return
                var dots: FastDots? = null
                for (i in 0 until sc.childCount) (sc.getChildAt(i) as? FastDots)?.let { dots = it }
                val view = dots ?: FastDots(sc.context).also {
                    sc.addView(it, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                    // the list lays itself out on data changes only (never per scroll frame): redraw the dots then
                    list.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> it.invalidate() }
                    sc.addOnLayoutChangeListener { v, l, t, r, b, ol, ot, or_, ob ->
                        if (b - t != ob - ot || r - l != or_ - ol) (v as? ViewGroup)?.let { g ->
                            for (i in 0 until g.childCount) (g.getChildAt(i) as? FastDots)?.invalidate()
                        }
                    }
                }
                view.list = list
                // drawn over the list, under the track, handle and pill: keep it right below the track (the list can be
                // added or moved after us, and a view under the list is never seen)
                val track = sc.findViewById<View>(com.qtalk.recyclerviewfastscroller.R.id.trackView)
                val ti = if (track != null) sc.indexOfChild(track) else -1
                val di = sc.indexOfChild(view)
                if (ti >= 0 && di != ti - 1) {
                    sc.removeView(view)
                    sc.addView(view, sc.indexOfChild(track))
                }
                val byTaken = sorting and SORT_BY_DATE_TAKEN != 0
                val byModified = sorting and SORT_BY_DATE_MODIFIED != 0
                if (!byTaken && !byModified) {
                    view.set(IntArray(0), 0); return
                }
                val snapshot = ArrayList(media)
                worker.execute {
                    val res = try { starts(snapshot, byTaken) } catch (_: Throwable) { IntArray(0) }
                    main.post { try { view.set(res, snapshot.size) } catch (_: Throwable) { } }
                }
            } catch (_: Throwable) {
            }
        }

        private fun starts(media: List<ThumbnailItem>, byTaken: Boolean): IntArray {
            val n = media.size
            if (n < 2) return IntArray(0)
            val tz = TimeZone.getDefault()
            val days = IntArray(n) { Int.MIN_VALUE }
            val hours = LongArray(n) { Long.MIN_VALUE }
            var distinctDays = 0
            var lastDay = Int.MIN_VALUE
            for (i in 0 until n) {
                val m = media[i] as? Medium ?: continue
                val ts = if (byTaken) m.taken else m.modified
                if (ts <= 0L) continue
                val local = ts + tz.getOffset(ts)
                val day = Math.floorDiv(local, DAY).toInt()
                days[i] = day
                hours[i] = Math.floorDiv(local, HOUR)
                if (day != lastDay) { distinctDays++; lastDay = day }
            }
            val useDays = distinctDays >= 3
            val out = ArrayList<Int>()
            var prevKey = Long.MIN_VALUE
            for (i in 0 until n) {
                if (days[i] == Int.MIN_VALUE) continue
                val key = if (useDays) days[i].toLong() else hours[i]
                if (key != prevKey) {
                    // the first item of the group; a section title right above it is where the drag lands first
                    val at = if (i > 0 && media[i - 1] !is Medium) i - 1 else i
                    if (prevKey != Long.MIN_VALUE || out.isEmpty()) out.add(at)
                    prevKey = key
                }
            }
            if (out.size <= 1) return IntArray(0)   // one group: nothing to guide to
            if (out.size <= MAX) return out.toIntArray()
            return IntArray(MAX) { j -> out[Math.round(j.toFloat() * (out.size - 1) / (MAX - 1))] }
        }
    }
}
