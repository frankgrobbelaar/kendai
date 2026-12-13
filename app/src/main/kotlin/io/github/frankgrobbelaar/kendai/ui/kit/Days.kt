package io.github.frankgrobbelaar.kendai.ui.kit

import android.text.format.DateUtils
import kotlin.math.abs

/** "today", "yesterday" or the date, for "Checked today" or "Kept offline today". */
internal fun dayOf(millis: Long, now: Long = System.currentTimeMillis()): String {
    val said =
        DateUtils.getRelativeTimeSpanString(
                millis,
                now,
                DateUtils.DAY_IN_MILLIS,
                DateUtils.FORMAT_ABBREV_MONTH,
            )
            .toString()
    // "Today" reads "today" mid-line; a date, given after a week, keeps its capital: "Dec 3".
    return if (abs(now - millis) < DateUtils.WEEK_IN_MILLIS)
        said.replaceFirstChar { it.lowercase() }
    else said
}
