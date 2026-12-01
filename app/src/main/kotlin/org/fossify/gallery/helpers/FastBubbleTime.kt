package org.fossify.gallery.helpers

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * fast32 (owner 12-01-2026: "Fsbs should always have hrs and minutes"): the fast scroll bubble shows the date with
 * hours and minutes in his format, "12-01-2026 2:41 PM" (mm-dd-yyyy, 12 hour, no seconds). One formatter, reused; the
 * bubble asks for text only when the row under the handle changes, never per frame.
 */
object FastBubbleTime {
    private val format = SimpleDateFormat("MM-dd-yyyy h:mm a", Locale.US)

    fun of(ts: Long): String = synchronized(format) { format.format(Date(ts)) }
}
