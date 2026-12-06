package org.fossify.gallery.helpers

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.RecordingCanvas
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.util.AttributeSet
import android.view.View
import android.widget.FrameLayout
import androidx.annotation.RequiresApi
import kotlin.math.max

/**
 * Nav pill background blur, the component shared by FastGallery and Fast Dialer (owner 12-05-2026: "Each app that you
 * did with a nav pill should have an option for bg blur, set to on by default").
 *
 * How it stays free on the scroll path: the screen content that runs under the pill sits in a [BlurSourceLayout], which
 * keeps its children in a display list of its own. The pill background ([PillBlurDrawable]) draws that same display list
 * a second time, shrunk to an eighth and blurred on the GPU, clipped to the pill. Both are references into the live
 * view tree. Before each frame the window draws anyway, the pill's small picture list (three canvas calls) is recorded
 * again; no view is invalidated, no extra frame is asked for, no bitmap is made and nothing is read back from the GPU. Android 12 and up; older systems and
 * software canvases keep the plain tinted pill. Every entry point is wrapped, so it can never take the app down.
 */
/** A view that keeps its children in a display list the pill can draw again. */
interface PillBlurSource {
    var wanted: Boolean
    fun node(): Any?
}

/** The shared part of every [PillBlurSource]: records the children once per draw of the host, never per frame. */
class PillBlurRecording(private val host: View) {
    private val recorder: Any? = if (Build.VERSION.SDK_INT >= 31) try {
        SourceRecorder()
    } catch (_: Throwable) {
        null
    } else null

    /** set by the pill; without it the host draws exactly as before */
    var wanted = false
        set(value) {
            if (field != value) {
                field = value
                host.invalidate()
            }
        }

    fun node(): Any? = if (Build.VERSION.SDK_INT >= 31) (recorder as? SourceRecorder)?.node else null

    /** [drawChildren] is the host's own super.dispatchDraw */
    fun dispatchDraw(canvas: Canvas, drawChildren: (Canvas) -> Unit) {
        if (!wanted || Build.VERSION.SDK_INT < 31 || host.width <= 0 || host.height <= 0 || !canvas.isHardwareAccelerated) {
            drawChildren(canvas)
            return
        }
        val rec = recorder as? SourceRecorder
        val into = try {
            rec?.begin(host.width, host.height)
        } catch (_: Throwable) {
            null
        }
        if (rec == null || into == null) {
            wanted = false
            drawChildren(canvas)
            return
        }
        try {
            drawChildren(into)
        } finally {
            rec.end()
        }
        canvas.drawRenderNode(rec.node)
    }
}

class BlurSourceLayout @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : FrameLayout(context, attrs), PillBlurSource {
    private val recording = PillBlurRecording(this)
    override var wanted: Boolean
        get() = recording.wanted
        set(value) {
            recording.wanted = value
        }

    override fun node() = recording.node()

    override fun dispatchDraw(canvas: Canvas) = recording.dispatchDraw(canvas) { super.dispatchDraw(it) }
}

@RequiresApi(31)
private class SourceRecorder {
    val node = RenderNode("fastPillBlurSource")

    fun begin(width: Int, height: Int): RecordingCanvas {
        node.setPosition(0, 0, width, height)
        return node.beginRecording()
    }

    fun end() {
        node.endRecording()
    }
}

/** The blurred picture of whatever [source] shows behind [host]; a layer under the pill's tint. */
@RequiresApi(31)
internal class PillBlurDrawable(private val source: PillBlurSource, private val sourceView: View, private val host: View, private val corner: Float, radius: Float, private val backdrop: Int) :
    Drawable() {
    private val node = RenderNode("fastPillBlur").apply {
        val r = max(1f, radius / SHRINK)
        setRenderEffect(RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP))
    }
    private val hostAt = IntArray(2)
    private val sourceAt = IntArray(2)
    // the rounded shape is an outline clip on a holder node: a clip the GPU does for free, no stencil and no path
    private val holder = RenderNode("fastPillBlurClip").apply { clipToOutline = true }
    private val shape = android.graphics.Outline()

    private var dx = 0f
    private var dy = 0f
    private var sw = 0
    private var sh = 0
    private var ready = false

    /**
     * Takes the picture of the source again. Called right before a frame that is being drawn anyway (see
     * [PillBlur.follow]); it re-records one tiny display list (three canvas calls), asks for no extra frame and never
     * invalidates a view. Needed because a display list drawn in two places only refreshes its first place by itself.
     */
    fun refresh() {
        try {
            if (!ready || !sourceView.isAttachedToWindow) return
            val from = source.node() as? RenderNode ?: return
            val w = bounds.width()
            val h = bounds.height()
            if (w <= 0 || h <= 0 || sw <= 0 || sh <= 0) return
            val rec = node.beginRecording()
            try {
                // the page color first: the source holds only the list, and a see through picture would let the
                // sharp list show between its blurred shapes
                rec.drawColor(backdrop or (0xFF shl 24))
                rec.scale(sw / w.toFloat(), sh / h.toFloat())
                rec.translate(dx, dy)
                rec.drawRenderNode(from)
            } finally {
                node.endRecording()
            }
        } catch (_: Throwable) {
        }
    }

    override fun draw(canvas: Canvas) {
        try {
            val w = bounds.width()
            val h = bounds.height()
            if (w <= 0 || h <= 0 || !canvas.isHardwareAccelerated || !sourceView.isAttachedToWindow) return
            host.getLocationInWindow(hostAt)
            sourceView.getLocationInWindow(sourceAt)
            dx = (sourceAt[0] - hostAt[0]).toFloat()
            dy = (sourceAt[1] - hostAt[1]).toFloat()
            sw = max(1, (w / SHRINK).toInt())
            sh = max(1, (h / SHRINK).toInt())
            node.setPosition(0, 0, sw, sh)
            ready = true
            refresh()
            holder.setPosition(0, 0, w, h)
            shape.setRoundRect(0, 0, w, h, corner)
            holder.setOutline(shape)
            val out = holder.beginRecording()
            try {
                out.scale(w / sw.toFloat(), h / sh.toFloat())
                out.drawRenderNode(node)
            } finally {
                holder.endRecording()
            }
            canvas.drawRenderNode(holder)
        } catch (_: Throwable) {
        }
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT

    companion object {
        const val SHRINK = 8f
    }
}

object PillBlur {
    /** how much of the pill's own tint stays over the blurred picture */
    private const val TINT_ALPHA = 0.62f
    private const val RADIUS_DP = 22f
    private val TAG_KEY = org.fossify.gallery.R.id.pill_blur_source

    fun supported() = Build.VERSION.SDK_INT >= 31

    /**
     * The pill background. With [blur] on a system that can blur: the blurred content of [source] under a see through
     * tint. Otherwise the solid tint, exactly as before. [source] may be missing (a screen with nothing under the pill):
     * the pill is then see through over the plain page, the same color on every screen.
     */
    fun background(host: View, sourceView: View?, blur: Boolean, backdrop: Int, tint: Int, stroke: Int, strokeWidth: Int, corner: Float): Drawable {
        val source = sourceView as? PillBlurSource
        val on = blur && supported() // the host is not attached yet when this runs; draw() checks the canvas
        val plate = GradientDrawable().apply {
            cornerRadius = corner
            setColor(if (on && source != null) withAlpha(tint, TINT_ALPHA) else tint)
            setStroke(strokeWidth, stroke)
        }
        if (!on || source == null || Build.VERSION.SDK_INT < 31) {
            source?.wanted = false
            host.setTag(TAG_KEY, null)
            return plate
        }
        return try {
            source.wanted = true
            val radius = RADIUS_DP * host.resources.displayMetrics.density
            val picture = PillBlurDrawable(source, sourceView!!, host, corner, radius, backdrop)
            host.setTag(TAG_KEY, picture)
            LayerDrawable(arrayOf(picture, plate))
        } catch (_: Throwable) {
            source.wanted = false
            host.setTag(TAG_KEY, null)
            plate.apply { setColor(tint) }
        }
    }

    /** the pill moved or the screen under it was laid out again: record the pill once more */
    fun follow(host: View, source: View?) {
        try {
            val redraw = View.OnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
                if (l != ol || t != ot || r != or || b != ob) host.invalidate()
            }
            host.addOnLayoutChangeListener(redraw)
            source?.addOnLayoutChangeListener(redraw)
            if (Build.VERSION.SDK_INT < 31) return
            // one listener per pill: before each frame the window draws anyway, the blurred picture is taken again
            val before = android.view.ViewTreeObserver.OnPreDrawListener {
                if (Build.VERSION.SDK_INT >= 31) (host.getTag(TAG_KEY) as? PillBlurDrawable)?.refresh()
                true
            }
            var on: android.view.ViewTreeObserver? = null
            val attach = object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    try {
                        on = v.viewTreeObserver.also { it.addOnPreDrawListener(before) }
                    } catch (_: Throwable) {
                    }
                }

                override fun onViewDetachedFromWindow(v: View) {
                    try {
                        on?.let { if (it.isAlive) it.removeOnPreDrawListener(before) }
                        v.viewTreeObserver.let { if (it.isAlive) it.removeOnPreDrawListener(before) }
                    } catch (_: Throwable) {
                    }
                    on = null
                }
            }
            host.addOnAttachStateChangeListener(attach)
            if (host.isAttachedToWindow) attach.onViewAttachedToWindow(host)
        } catch (_: Throwable) {
        }
    }

    private fun withAlpha(color: Int, alpha: Float): Int {
        val a = (255 * alpha).toInt().coerceIn(0, 255)
        return (color and 0x00FFFFFF) or (a shl 24)
    }
}
