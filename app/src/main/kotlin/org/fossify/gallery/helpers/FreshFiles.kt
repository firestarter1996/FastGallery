package org.fossify.gallery.helpers

import android.content.Context
import android.os.Environment
import android.os.FileObserver
import android.os.Handler
import android.os.Looper
import org.fossify.commons.extensions.isMediaFile
import java.io.File

/**
 * fast36 (owner 12-05-2026, a repeat: "Fg still very slow to load latest sc when it was just taken"): the folders where
 * new photos land (Screenshots, Camera) are watched with inotify, so a file that was just finished is known by name the
 * moment it exists, without waiting for MediaStore, the 1.5 s change batcher or a listing of the 20k file Screenshots
 * folder. The album screen puts it on top at once; the normal scan confirms it afterwards.
 *
 * Event driven only: the kernel queues the events, nothing polls, nothing runs while no file is written. While the
 * process sits frozen in the background the events wait in the kernel and arrive the moment it is thawed. No binder
 * call is involved (fast27 removed the MediaStore observers in the background for that reason).
 */
object FreshFiles {
    private const val KEEP = 32
    private const val MAX_AGE_MS = 15 * 60 * 1000L
    private val FOLDERS = arrayOf("Pictures/Screenshots", "DCIM/Screenshots", "DCIM/Camera")

    private val observers = ArrayList<FileObserver>()
    private val recent = ArrayList<Pair<File, Long>>()   // oldest first; guarded by itself
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val listeners = LinkedHashSet<(File) -> Unit>()   // main thread only

    @Volatile
    private var started = false

    fun start(context: Context) {
        if (started || PerfTrace.legacy || PerfTrace.noFresh) return
        started = true
        try {
            val root = Environment.getExternalStorageDirectory()
            for (rel in FOLDERS) {
                val dir = File(root, rel)
                if (!dir.isDirectory) continue
                @Suppress("DEPRECATION")
                val observer = object : FileObserver(dir.absolutePath, CLOSE_WRITE or MOVED_TO) {
                    override fun onEvent(event: Int, name: String?) {
                        if (name != null) found(File(dir, name))
                    }
                }
                observer.startWatching()
                synchronized(observers) { observers.add(observer) }
            }
        } catch (_: Throwable) {
        }
        seed(context)
    }

    /**
     * fast35 cold start: a photo taken while the app was not running was never seen by the watcher, so on process start
     * one indexed MediaStore query (date_added in the last minutes, the watched folders only, newest first, at most
     * [KEEP] rows) fills the same list. The album list then shows it as the cover on its first draw instead of after the
     * listing of the whole Screenshots folder. One query per process start, no observer, nothing repeats.
     */
    private fun seed(context: Context) {
        try {
            val nowSec = System.currentTimeMillis() / 1000
            val uri = android.provider.MediaStore.Files.getContentUri("external")
            val rels = FOLDERS.map { "$it/" }
            val sel = "${android.provider.MediaStore.MediaColumns.DATE_ADDED} >= ? AND " +
                "${android.provider.MediaStore.MediaColumns.RELATIVE_PATH} IN (${rels.joinToString(",") { "?" }})"
            val args = arrayOf((nowSec - MAX_AGE_MS / 1000).toString()) + rels.toTypedArray()
            val cols = arrayOf(android.provider.MediaStore.MediaColumns.DATA, android.provider.MediaStore.MediaColumns.DATE_ADDED)
            val queryArgs = android.os.Bundle().apply {
                putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, sel)
                putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
                putStringArray(android.content.ContentResolver.QUERY_ARG_SORT_COLUMNS, arrayOf(android.provider.MediaStore.MediaColumns.DATE_ADDED))
                putInt(android.content.ContentResolver.QUERY_ARG_SORT_DIRECTION, android.content.ContentResolver.QUERY_SORT_DIRECTION_DESCENDING)
                putInt(android.content.ContentResolver.QUERY_ARG_LIMIT, KEEP)
            }
            val rows = ArrayList<Pair<File, Long>>()
            context.contentResolver.query(uri, cols, queryArgs, null)?.use { c ->
                while (c.moveToNext()) {
                    val path = c.getString(0) ?: continue
                    rows.add(File(path) to c.getLong(1) * 1000)
                }
            }
            if (rows.isEmpty()) return
            var added = 0
            synchronized(recent) {
                for ((file, at) in rows.asReversed()) {   // oldest first, like the watcher adds them
                    val name = file.name
                    if (name.startsWith('.') || !file.path.isMediaFile()) continue
                    if (recent.any { it.first.path == file.path }) continue
                    recent.add(file to at)
                    added++
                }
                recent.sortBy { it.second }
                while (recent.size > KEEP) recent.removeAt(0)
            }
            PerfTrace.mark("fresh_seed", "rows=${rows.size} added=$added")
            if (added == 0) return
            val newest = rows.first().first
            main.post {
                listeners.toList().forEach {
                    try {
                        it(newest)
                    } catch (_: Throwable) {
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun found(file: File) {
        try {
            val name = file.name
            // ".pending-..." and ".trashed-..." files are MediaStore's own; the finished file arrives as a rename
            if (name.startsWith('.') || !file.path.isMediaFile()) return
            val now = System.currentTimeMillis()
            synchronized(recent) {
                recent.removeAll { it.first.path == file.path || now - it.second > MAX_AGE_MS }
                recent.add(file to now)
                while (recent.size > KEEP) recent.removeAt(0)
            }
            PerfTrace.mark("fresh_file", name)
            main.post {
                listeners.toList().forEach {
                    try {
                        it(file)
                    } catch (_: Throwable) {
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }

    /** files seen in [folder] in the last minutes that still exist, newest first */
    fun recentIn(folder: String): List<File> {
        val now = System.currentTimeMillis()
        val list = synchronized(recent) { recent.filter { now - it.second <= MAX_AGE_MS && it.first.parent.equals(folder, true) } }
        if (list.isEmpty()) return emptyList()
        return list.asReversed().map { it.first }.filter { it.exists() }
    }

    /** the newest fresh file per folder (lowercase folder path), files that still exist only */
    fun newestByFolder(): Map<String, File> {
        val now = System.currentTimeMillis()
        val list = synchronized(recent) { recent.filter { now - it.second <= MAX_AGE_MS } }
        if (list.isEmpty()) return emptyMap()
        val out = HashMap<String, File>()
        for ((file, _) in list) {   // oldest first, so the newest wins
            val parent = file.parent ?: continue
            if (file.exists()) out[parent.lowercase()] = file
        }
        return out
    }

    fun addListener(listener: (File) -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: (File) -> Unit) {
        listeners.remove(listener)
    }
}
