package org.fossify.gallery.activities

import android.database.ContentObserver
import android.graphics.PixelFormat
import android.os.Build
import android.os.Bundle
import android.net.Uri
import android.provider.MediaStore.Images
import android.provider.MediaStore.Video
import android.view.WindowManager
import androidx.appcompat.app.AlertDialog
import org.fossify.commons.activities.BaseSimpleActivity
import org.fossify.commons.dialogs.FilePickerDialog
import org.fossify.commons.extensions.*
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.commons.helpers.isPiePlus
import org.fossify.gallery.R
import org.fossify.gallery.dialogs.StoragePermissionRequiredDialog
import org.fossify.gallery.extensions.config
import org.fossify.gallery.helpers.getPermissionsToRequest

open class SimpleActivity : BaseSimpleActivity() {

    private var dialog: AlertDialog? = null

    private val observer = object : ContentObserver(null) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            super.onChange(selfChange, uri)
            // fast11: coalesced, and skipped while no gallery screen is started (see MediaChangeBatcher)
            if (uri != null && org.fossify.gallery.App.startedActivities > 0) {
                org.fossify.gallery.helpers.MediaChangeBatcher.post(applicationContext, uri)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // fast11: every screen other apps can open (VIEW photo/video, REVIEW, EDIT/CROP, ATTACH_DATA/SET_WALLPAPER, plus
        // PICK/GET_CONTENT and the launcher on MainActivity) uses a theme that is translucent on Android 12+ only so
        // Android creates no launch splash for it; become a normal opaque window before the first frame.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && themeIsTranslucent()) {
            setTranslucent(false)
            window.setFormat(PixelFormat.OPAQUE)
        }
    }

    private fun themeIsTranslucent(): Boolean {
        val a = theme.obtainStyledAttributes(intArrayOf(android.R.attr.windowIsTranslucent))
        return try {
            a.getBoolean(0, false)
        } finally {
            a.recycle()
        }
    }

    override fun getAppIconIDs() = arrayListOf(
        R.mipmap.ic_launcher_red,
        R.mipmap.ic_launcher_pink,
        R.mipmap.ic_launcher_purple,
        R.mipmap.ic_launcher_deep_purple,
        R.mipmap.ic_launcher_indigo,
        R.mipmap.ic_launcher_blue,
        R.mipmap.ic_launcher_light_blue,
        R.mipmap.ic_launcher_cyan,
        R.mipmap.ic_launcher_teal,
        R.mipmap.ic_launcher,
        R.mipmap.ic_launcher_light_green,
        R.mipmap.ic_launcher_lime,
        R.mipmap.ic_launcher_yellow,
        R.mipmap.ic_launcher_amber,
        R.mipmap.ic_launcher_orange,
        R.mipmap.ic_launcher_deep_orange,
        R.mipmap.ic_launcher_brown,
        R.mipmap.ic_launcher_blue_grey,
        R.mipmap.ic_launcher_grey_black
    )

    override fun getAppLauncherName() = getString(R.string.app_launcher_name)

    override fun getRepositoryName() = "Gallery"

    protected fun checkNotchSupport() {
        if (isPiePlus()) {
            val cutoutMode = when {
                config.showNotch -> WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                else -> WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER
            }

            window.attributes.layoutInDisplayCutoutMode = cutoutMode
            if (config.showNotch) {
                window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            }
        }
    }

    protected fun registerFileUpdateListener() {
        listening.add(this)
        if (!observersOff) addObserver()
    }

    protected fun unregisterFileUpdateListener() {
        listening.remove(this)
        removeObserver()
    }

    private fun addObserver() {
        if (observerOn) return
        try {
            contentResolver.registerContentObserver(Images.Media.EXTERNAL_CONTENT_URI, true, observer)
            contentResolver.registerContentObserver(Video.Media.EXTERNAL_CONTENT_URI, true, observer)
            observerOn = true
        } catch (ignored: Exception) {
        }
    }

    private fun removeObserver() {
        if (!observerOn) return
        try {
            contentResolver.unregisterContentObserver(observer)
        } catch (ignored: Exception) {
        }
        observerOn = false
    }

    private var observerOn = false

    // fast27: the MediaStore observers stayed registered while the app sat in the background, so every photo saved,
    // moved or deleted anywhere on the phone sent a binder call to the cached (frozen) process; on the 8 Pro Android
    // killed it for "excessive binder traffic during cached". Those calls were already ignored while no gallery screen
    // was started (see the observer above), so the observers now come off when the last screen stops and go back on at
    // the next start; the grids rescan on return as before.
    override fun onStart() {
        super.onStart()
        if (observersOff) {
            observersOff = false
            listening.toList().forEach { it.addObserver() }
            org.fossify.gallery.helpers.PerfTrace.mark("observers_on", "screens=${listening.size}")
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations && !observersOff && org.fossify.gallery.App.startedActivities == 0 &&
            !org.fossify.gallery.helpers.PerfTrace.legacy
        ) {
            observersOff = true
            listening.toList().forEach { it.removeObserver() }
            org.fossify.gallery.helpers.PerfTrace.mark("observers_off", "screens=${listening.size}")
        }
    }

    companion object {
        // main thread only; weak so a destroyed screen never stays here
        private val listening: MutableSet<SimpleActivity> = java.util.Collections.newSetFromMap(java.util.WeakHashMap())
        private var observersOff = false
    }

    protected fun showAddIncludedFolderDialog(callback: () -> Unit) {
        FilePickerDialog(this, config.lastFilepickerPath, false, config.shouldShowHidden, false, true) {
            config.lastFilepickerPath = it
            config.addIncludedFolder(it)
            callback()
            ensureBackgroundThread {
                scanPathRecursively(it)
            }
        }
    }

    protected fun requestMediaPermissions(enableRationale: Boolean = false, onGranted: () -> Unit) {
        when {
            hasAllPermissions(getPermissionsToRequest()) -> onGranted()
            config.showPermissionRationale -> {
                if (enableRationale) {
                    showPermissionRationale()
                } else {
                    onPermissionDenied()
                }
            }

            else -> {
                handlePartialMediaPermissions(getPermissionsToRequest(), force = true) { granted ->
                    if (granted) {
                        onGranted()
                    } else {
                        config.showPermissionRationale = true
                        showPermissionRationale()
                    }
                }
            }
        }
    }

    private fun showPermissionRationale() {
        dialog?.dismiss()
        StoragePermissionRequiredDialog(
            activity = this,
            onOkay = ::openDeviceSettings,
            onCancel = ::onPermissionDenied
        ) { dialog ->
            this.dialog = dialog
        }
    }

    private fun onPermissionDenied() {
        toast(org.fossify.commons.R.string.no_storage_permissions)
        finish()
    }
}
