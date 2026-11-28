package org.fossify.gallery.helpers

import android.app.Activity
import android.app.Application
import android.os.Build
import android.os.Bundle
import android.view.View
import androidx.core.view.ScrollingView
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.activities.EdgeToEdgeActivity
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.commons.views.MyAppBarLayout

/**
 * Shared by the owner's fast apps (Fast Dialer, FastGallery): the top bar keeps ONE color, the screen background,
 * on every screen, at rest and while a list scrolls (owner 11-27-2026: "Header changes color on scroll in other
 * tabs ... I don't want this"). The commons library tints the bar with the primary color once a list leaves its
 * top; this switches that off for every screen, the library's own screens (About, Colors, Blocked numbers) included,
 * without touching them one by one. No listener stays behind: the scroll hook is removed, nothing runs on scroll.
 */
object FastTopBar {
    private var installed = false

    fun install(app: Application) {
        if (installed) return
        installed = true
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityPostResumed(activity: Activity) = fix(activity)

            override fun onActivityResumed(activity: Activity) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                    try {
                        activity.window.decorView.post { fix(activity) }
                    } catch (_: Throwable) {
                    }
                }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityStarted(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }

    fun fix(activity: Activity) {
        if (activity !is BaseSimpleActivity) return
        try {
            var bar: MyAppBarLayout? = null
            var scroller: Any? = null
            // found by type, so code shrinking that renames the fields cannot break it
            for (field in EdgeToEdgeActivity::class.java.declaredFields) {
                when {
                    MyAppBarLayout::class.java.isAssignableFrom(field.type) -> {
                        field.isAccessible = true
                        bar = field.get(activity) as? MyAppBarLayout
                    }

                    ScrollingView::class.java.isAssignableFrom(field.type) -> {
                        field.isAccessible = true
                        scroller = field.get(activity)
                    }
                }
            }
            (scroller as? View)?.setOnScrollChangeListener(null)
            bar?.let { activity.updateTopBarColors(it, activity.getProperBackgroundColor()) }
        } catch (_: Throwable) {
        }
    }
}
