package org.fossify.gallery.helpers

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import com.bumptech.glide.request.target.CustomTarget
import com.bumptech.glide.request.transition.Transition
import com.bumptech.glide.signature.ObjectKey
import org.fossify.commons.extensions.getRealPathFromURI
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.gallery.extensions.mediaDB
import org.fossify.gallery.extensions.buildThumbnailRequest
import org.fossify.gallery.models.Medium
import java.io.File

/**
 * FastGallery (fast12): the video player shows the grid thumbnail the user tapped (Glide memory-cache hit, same request
 * as the grid) in its first frames, drawn over the video's centre square at the video's real displayed size, until
 * ExoPlayer renders the first video frame. Before, the player was black for ~100 ms.
 * Off switch: an empty files/perf_no_video_poster (root).
 */
object VideoPoster {
    private const val EXTRA_PATH = "fg_poster_path"
    private const val EXTRA_SIG = "fg_poster_sig"
    private const val EXTRA_PARENT = "fg_poster_parent"

    fun pathOf(intent: Intent): String? = intent.getStringExtra(EXTRA_PATH)

    fun putExtras(intent: Intent, medium: Medium?) {
        medium ?: return
        intent.putExtra(EXTRA_PATH, medium.path)
        intent.putExtra(EXTRA_SIG, medium.getSignature())
        intent.putExtra(EXTRA_PARENT, medium.parentPath)
    }

    /** calls [onReady] on the main thread with the poster, or never (no cached thumbnail, unknown size, switched off) */
    fun load(activity: Activity, intent: Intent, uri: Uri, onSize: (Int, Int) -> Unit, onReady: (Drawable) -> Unit) {
        val started = PerfTrace.sinceStart()
        // fast27 (owner 11-23-2026: "Fg is slow when opening a video. I see it slowly redraw when it transitions from
        // thumbnail to portrait"): opened from the grid, everything the poster needs is in the intent, so the size
        // lookup (one indexed MediaStore row) and the Glide memory cache hit run right here, before the first frame.
        // The background hop and the post back to the main thread used to land after the first frames had been drawn.
        if (!PerfTrace.legacy && !File(activity.filesDir, "perf_no_video_poster").exists()) {
            val path = intent.getStringExtra(EXTRA_PATH)
            val sig = intent.getStringExtra(EXTRA_SIG)
            val parent = intent.getStringExtra(EXTRA_PARENT)
            if (path != null && sig != null && parent != null) {
                val size = displayedSize(activity, path)
                val spec = ThumbSizes.get(activity, "media:$parent") ?: ThumbSizes.get(activity, "media")
                if (size != null) {
                    val (w, h) = size
                    onSize(w, h)
                    if (spec != null && spec.round == ROUNDED_CORNERS_NONE) {
                        activity.buildThumbnailRequest(
                            path = path, cropThumbnails = spec.crop, roundCorners = spec.round,
                            signature = ObjectKey(sig), animate = spec.animate
                        ).onlyRetrieveFromCache(true)
                            .into(object : CustomTarget<Drawable>(spec.width, spec.height) {
                                override fun onResourceReady(resource: Drawable, transition: Transition<in Drawable>?) {
                                    val bmp = (resource as? BitmapDrawable)?.bitmap ?: return
                                    PerfTrace.mark("player_poster", "took=${PerfTrace.sinceStart() - started} ${w}x$h crop=${spec.crop} sync")
                                    if (!activity.isFinishing && !activity.isDestroyed) onReady(ViewerPlaceholderDrawable(bmp, w, h, spec.crop))
                                }

                                override fun onLoadCleared(placeholder: Drawable?) {}
                            })
                    }
                    return
                }
            }
        }
        ensureBackgroundThread {
            if (File(activity.filesDir, "perf_no_video_poster").exists()) return@ensureBackgroundThread
            var path = intent.getStringExtra(EXTRA_PATH)
            var sig = intent.getStringExtra(EXTRA_SIG)
            var parent = intent.getStringExtra(EXTRA_PARENT)
            if (path == null || sig == null || parent == null) {
                // opened through a VIEW intent (system player setting / "Open with" / other apps): find the grid's row
                val p = (if (uri.scheme == "file") uri.path else try {
                    activity.getRealPathFromURI(uri)
                } catch (e: Exception) {
                    null
                }) ?: return@ensureBackgroundThread
                val medium = try {
                    activity.mediaDB.getMediumByPath(p)
                } catch (e: Exception) {
                    null
                } ?: return@ensureBackgroundThread
                path = medium.path; sig = medium.getSignature(); parent = medium.parentPath
            }
            val vPath: String = path ?: return@ensureBackgroundThread
            val vSig: String = sig ?: return@ensureBackgroundThread
            val vParent: String = parent ?: return@ensureBackgroundThread
            val (w, h) = displayedSize(activity, vPath) ?: return@ensureBackgroundThread
            val spec = ThumbSizes.get(activity, "media:$vParent") ?: ThumbSizes.get(activity, "media")
            if (spec == null || spec.round != ROUNDED_CORNERS_NONE) {
                activity.runOnUiThread { if (!activity.isFinishing && !activity.isDestroyed) onSize(w, h) }
                return@ensureBackgroundThread
            }
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                onSize(w, h)
                activity.buildThumbnailRequest(
                    path = vPath,
                    cropThumbnails = spec.crop,
                    roundCorners = spec.round,
                    signature = ObjectKey(vSig),
                    animate = spec.animate
                ).onlyRetrieveFromCache(true)
                    .into(object : CustomTarget<Drawable>(spec.width, spec.height) {
                        override fun onResourceReady(resource: Drawable, transition: Transition<in Drawable>?) {
                            val bmp = (resource as? BitmapDrawable)?.bitmap ?: return
                            PerfTrace.mark("player_poster", "took=${PerfTrace.sinceStart() - started} ${w}x$h crop=${spec.crop}")
                            onReady(ViewerPlaceholderDrawable(bmp, w, h, spec.crop))
                        }

                        override fun onLoadCleared(placeholder: Drawable?) {}
                    })
            }
        }
    }

    /**
     * fast20: the grid thumbnail of [medium] as a stand in for the viewer's video page, drawn at the video's real
     * displayed size. Cache only (memory or the thumbnail disk cache), never decodes the video. [onReady] runs on the
     * main thread, or never.
     */
    fun pagePlaceholder(activity: Activity, medium: Medium, onReady: (Drawable) -> Unit) {
        val started = PerfTrace.sinceStart()
        ensureBackgroundThread {
            val (w, h) = displayedSize(activity, medium.path) ?: return@ensureBackgroundThread
            val spec = ThumbSizes.get(activity, "media:${medium.parentPath}") ?: ThumbSizes.get(activity, "media")
            if (spec == null || spec.round != ROUNDED_CORNERS_NONE) return@ensureBackgroundThread
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                activity.buildThumbnailRequest(
                    path = medium.path,
                    cropThumbnails = spec.crop,
                    roundCorners = spec.round,
                    signature = medium.getKey(),
                    animate = spec.animate
                ).onlyRetrieveFromCache(true)
                    .into(object : CustomTarget<Drawable>(spec.width, spec.height) {
                        override fun onResourceReady(resource: Drawable, transition: Transition<in Drawable>?) {
                            val bmp = (resource as? BitmapDrawable)?.bitmap ?: return
                            PerfTrace.mark("video_placeholder", "took=${PerfTrace.sinceStart() - started} ${w}x$h crop=${spec.crop} ${medium.name}")
                            onReady(ViewerPlaceholderDrawable(bmp, w, h, spec.crop))
                        }

                        override fun onLoadCleared(placeholder: Drawable?) {}
                    })
            }
        }
    }

    /** the video's displayed size (rotation applied), from MediaStore (one indexed row, a few ms) */
    private fun displayedSize(context: Context, path: String): Pair<Int, Int>? {
        return try {
            val projection = arrayOf(MediaStore.Video.Media.WIDTH, MediaStore.Video.Media.HEIGHT, MediaStore.Video.Media.ORIENTATION)
            context.contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI, projection, "${MediaStore.Video.Media.DATA} = ?", arrayOf(path), null
            )?.use { c ->
                if (!c.moveToFirst()) return null
                val w = c.getInt(0)
                val h = c.getInt(1)
                val rot = c.getInt(2)
                if (w <= 0 || h <= 0) return null
                if (rot == 90 || rot == 270) Pair(h, w) else Pair(w, h)
            }
        } catch (e: Exception) {
            null
        }
    }
}

/**
 * FastGallery (fast12): ExoPlayer's first player in a process queries the device's codec list (MediaCodecUtil, tens of
 * ms, cached in a static map afterwards). An album grid that contains videos warms that cache once per process on a
 * background thread, so the first video opened doesn't pay for it. Off switch: files/perf_no_player_prewarm.
 */
object PlayerPrewarm {
    @Volatile
    private var done = false

    @OptIn(UnstableApi::class)
    fun warm(context: Context) {
        if (done) return
        done = true
        val app = context.applicationContext
        // fast13: always its own thread. warm() is called from MediaActivity.gotMedia, which runs on the album's
        // loader thread; ensureBackgroundThread runs inline when it is not on the main thread, so the 1.5 s sleep
        // below held up the album's own list: the first album with videos opened in a process got its media 1.5 s
        // late (an empty grid for 1.5 s whenever the album had no valid first-screen snapshot, e.g. after a new photo).
        Thread {
            if (File(app.filesDir, "perf_no_player_prewarm").exists()) return@Thread
            val started = PerfTrace.sinceStart()
            try {
                Thread.sleep(1500)   // after the grid's first screens; never competes with them
                for (mime in arrayOf(MimeTypes.VIDEO_H264, MimeTypes.VIDEO_H265, MimeTypes.AUDIO_AAC)) {
                    MediaCodecUtil.getDecoderInfos(mime, false, false)
                }
                PerfTrace.mark("player_prewarm", "took=${PerfTrace.sinceStart() - started - 1500}")
            } catch (e: Throwable) {
            }
        }.apply {
            name = "player-prewarm"
            priority = Thread.MIN_PRIORITY
        }.start()
    }
}
