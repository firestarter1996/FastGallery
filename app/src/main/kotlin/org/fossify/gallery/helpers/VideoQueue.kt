package org.fossify.gallery.helpers

import org.fossify.gallery.models.Medium

/**
 * FastGallery fast27 (owner 11-23-2026: "I also want next / previous buttons on either side of play pause in video
 * player in fg that cycle through vids in current array"). The album grid hands the player its videos, in the grid's
 * current order, photos skipped. Kept in memory only (an album can hold thousands of videos, too many for an intent);
 * when the process was recreated the queue is empty and the buttons stay hidden.
 */
object VideoQueue {
    @Volatile
    private var items: List<Medium> = emptyList()

    fun set(videos: List<Medium>) {
        items = videos
    }

    /** index of [path] in the queue, or -1 */
    fun indexOf(path: String?): Int {
        if (path == null) return -1
        val list = items
        for (i in list.indices) if (list[i].path == path) return i
        return -1
    }

    fun size() = items.size

    fun at(index: Int): Medium? = items.getOrNull(index)
}
