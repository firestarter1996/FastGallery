package org.fossify.gallery

import android.app.Activity
import android.os.Bundle
import com.bumptech.glide.Glide
import com.github.ajalt.reprint.core.Reprint
import com.squareup.picasso.Downloader
import com.squareup.picasso.Picasso
import okhttp3.Request
import okhttp3.Response
import org.fossify.commons.FossifyApp
import org.fossify.gallery.helpers.PerfTrace
import org.fossify.gallery.jobs.ThumbnailPreloader
import org.fossify.gallery.svg.SvgModule

class App : FossifyApp() {
    companion object {
        /** FastGallery: activities currently started; the nightly thumbnail pre-load pauses while the UI is in use */
        @Volatile
        var startedActivities = 0
    }

    override val isAppLockFeatureAvailable = true

    // fast28 (owner 11-28-2026: "normal text white. Special / highlighted is my cyan. Just like the pa theme"): names,
    // titles and rows turn pure white once; the cyan primary color stays and only marks what is special. Applied one
    // time per theme version, so a color he later picks in Settings stays.
    private fun applyFastTheme() {
        try {
            val prefs = getSharedPreferences("fast_theme", MODE_PRIVATE)
            if (prefs.getInt("version", 0) < 2) {
                val white = 0xFFFFFFFF.toInt()
                val config = org.fossify.commons.helpers.BaseConfig.newInstance(this)
                if (!config.isSystemThemeEnabled) {
                    config.textColor = white
                    config.customTextColor = white
                }
                prefs.edit().putInt("version", 2).apply()
            }
        } catch (_: Throwable) {
        }
    }

    override fun onCreate() {
        PerfTrace.mark("app_onCreate")
        super.onCreate()
        PerfTrace.init(this)
        // shared fast app pieces (fast28): one fixed top bar color on every screen, and the white text theme
        org.fossify.gallery.helpers.FastTopBar.install(this)
        // fast40: the spoken Send command works in every text box and dialog (shared fast app piece)
        org.fossify.gallery.helpers.FastVoiceSend.install(this)
        applyFastTheme()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                startedActivities++
            }

            override fun onActivityStopped(activity: Activity) {
                startedActivities = (startedActivities - 1).coerceAtLeast(0)
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
        // FastGallery: build Glide (registry, caches, executors) off the main thread while the first activity starts,
        // instead of on the main thread during the first album-cover bind
        if (!PerfTrace.legacy) {
            Thread { Glide.get(this) }.start()
        }
        Thread {
            ThumbnailPreloader.ensureScheduled(this)
            org.fossify.gallery.services.KeepAlive.start(this)
            org.fossify.gallery.helpers.FreshFiles.start(this)   // fast36: new screenshots and photos known by name at once
            SvgModule.deleteOldCacheOnce(this)
        }.start()
        Reprint.initialize(this)
        Picasso.setSingletonInstance(Picasso.Builder(this).downloader(object : Downloader {
            override fun load(request: Request) = Response.Builder().build()

            override fun shutdown() {}
        }).build())
    }
}
