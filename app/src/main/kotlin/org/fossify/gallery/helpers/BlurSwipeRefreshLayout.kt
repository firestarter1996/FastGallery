package org.fossify.gallery.helpers

import android.content.Context
import android.graphics.Canvas
import android.util.AttributeSet
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout

/** fast35: the pull to refresh holder of a grid, also the picture source of the nav pill blur (see PillBlur.kt). */
class BlurSwipeRefreshLayout @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : SwipeRefreshLayout(context, attrs),
    PillBlurSource {
    private val recording = PillBlurRecording(this)
    override var wanted: Boolean
        get() = recording.wanted
        set(value) {
            recording.wanted = value
        }

    override fun node() = recording.node()

    override fun dispatchDraw(canvas: Canvas) = recording.dispatchDraw(canvas) { super.dispatchDraw(it) }
}
