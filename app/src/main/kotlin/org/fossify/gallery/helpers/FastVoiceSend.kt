package org.fossify.gallery.helpers

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.view.inspector.WindowInspector
import android.widget.EditText
import java.util.WeakHashMap

/**
 * Shared by the owner's fast apps (Fast Dialer, FastGallery). Owner 12-09-2026: "you need to make sure that that
 * command works in every dialogue in all of my apps". Gboard only offers its spoken "send" where the focused text box
 * says it takes a send action; elsewhere it answers "Command not available in this app". Every text box of the app,
 * the library's own dialogs included, now says so the moment it gets the focus. What send does: in a dialog it
 * presses the dialog's confirm button; anywhere else it is the box's own enter action (a search box searches).
 *
 * Event driven only: one focus listener per window, added when a screen resumes or a dialog takes the focus. Nothing
 * runs per frame or per letter, and a failure in here never reaches the app (every body is wrapped).
 */
object FastVoiceSend {
    private const val TAG = "FastVoiceSend"
    private const val TOKEN = "handlesSendAction"
    private var installed = false
    private val roots = WeakHashMap<View, Boolean>()
    private val boxes = WeakHashMap<EditText, Boolean>()

    fun install(app: Application) {
        if (installed) return
        installed = true
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                try {
                    val root = activity.window.decorView
                    watch(root)
                    root.post { scan() }
                } catch (_: Throwable) {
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

    /** One focus listener per window of this app (a screen, a dialog, a popup). */
    private fun watch(root: View) {
        if (roots.put(root, true) != null) return
        try {
            val vto = root.viewTreeObserver
            vto.addOnGlobalFocusChangeListener { _, now ->
                try {
                    if (now is EditText) prep(now)
                } catch (_: Throwable) {
                }
            }
            vto.addOnWindowFocusChangeListener { has ->
                try {
                    if (has) (root.findFocus() as? EditText)?.let { prep(it) }
                    else root.post { scan() }      // a dialog of this app may have taken the focus: watch its window too
                } catch (_: Throwable) {
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun scan() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        try {
            for (v in WindowInspector.getGlobalWindowViews()) {
                watch(v)
                (v.findFocus() as? EditText)?.let { prep(it) }
            }
        } catch (_: Throwable) {
        }
    }

    private fun confirmButton(box: View): View? {
        val b = box.rootView?.findViewById<View>(android.R.id.button1) ?: return null
        return if (b.isShown && b.isEnabled) b else null
    }

    private fun isSearch(box: EditText): Boolean {
        if ((box.imeOptions and EditorInfo.IME_MASK_ACTION) == EditorInfo.IME_ACTION_SEARCH) return true
        return try {
            box.id != View.NO_ID && box.resources.getResourceEntryName(box.id).contains("search", true)
        } catch (_: Throwable) {
            false
        }
    }

    private fun prep(box: EditText) {
        val cur = box.privateImeOptions ?: ""
        if (cur.split(',', ';').none { it.trim() == TOKEN }) {
            box.privateImeOptions = if (cur.isEmpty()) TOKEN else "$cur,$TOKEN"
            try {
                (box.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.restartInput(box)
            } catch (_: Throwable) {
            }
        }
        if (boxes.put(box, true) != null) return
        // a dialog's text box: send presses the dialog's confirm button. Search boxes and boxes outside a dialog keep
        // their own handling (send reaches them as the enter action).
        if (!isSearch(box) && box.rootView?.findViewById<View>(android.R.id.button1) != null) {
            box.setOnEditorActionListener { v, action, _ ->
                try {
                    if (action == EditorInfo.IME_ACTION_SEND) {
                        val b = confirmButton(v)
                        if (b != null) {
                            Log.i(TAG, "send: the dialog's confirm button pressed")
                            b.performClick()
                            return@setOnEditorActionListener true
                        }
                    }
                } catch (_: Throwable) {
                }
                false
            }
        }
    }
}
