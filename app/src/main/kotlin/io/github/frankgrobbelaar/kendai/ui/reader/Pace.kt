package io.github.frankgrobbelaar.kendai.ui.reader

import android.os.SystemClock

/**
 * How long the reader takes over one of Readium's pages, which it counts a kilobyte of each
 * chapter's share of the book's zip to, about 400 words: an average reader's pace to begin with,
 * which becomes the reader's own as they read.
 */
@JvmInline
value class Pace(val secondsPerPage: Double = AVERAGE_SECONDS_PER_PAGE) {
    val minutesPerPage: Double
        get() = secondsPerPage / SECONDS_PER_MINUTE

    /**
     * This pace, a step towards [seconds] a page, as a page just took: a tenth of the way, so it
     * comes to the reader's own over a chapter or so. A page counts as taking at most half as long
     * again as the pace, and at least half of it, so one read slowly, or skimmed, moves the pace a
     * twentieth at most, while pages read at another pace still bring it there.
     */
    fun learned(seconds: Double): Pace {
        val counted = seconds.coerceIn(secondsPerPage * LEAST_SHARE, secondsPerPage * MOST_SHARE)
        return Pace(secondsPerPage + (counted - secondsPerPage) * LEARNING)
    }

    companion object {
        /** About 400 words, read at about 250 a minute. */
        private const val AVERAGE_SECONDS_PER_PAGE = 96.0
        private const val SECONDS_PER_MINUTE = 60.0
        private const val LEARNING = 0.1
        private const val LEAST_SHARE = 0.5
        private const val MOST_SHARE = 1.5

        /** The pace [kept], or an average reader's if none is, learned from a page of [seconds]. */
        fun learnedFrom(kept: Double?, seconds: Double): Double =
            (kept?.let(::Pace) ?: Pace()).learned(seconds).secondsPerPage
    }
}

/**
 * Times the reader's pages as they read on, to learn their [Pace]: from the page they turned to
 * till they read on from it, to the next or a few further, as a screen of small text can hold more
 * than one of Readium's pages. A page read faster than anyone reads was skimmed, and one read
 * slower was put down, so neither counts; nor does a move back or a jump, or a page the book was
 * laid out at, as it opened or the phone turned, which may have been partly read before; nor the
 * page the timing was [lost] on, as when kendai went into the background.
 */
class PageTimer(private val now: () -> Long = SystemClock::elapsedRealtime) {
    /** The page the reader read on to, and when, while it's being timed. */
    private var from: Int? = null
    private var since = 0L

    /**
     * The reader is on [page], after [move]: how many seconds each page took them since they came
     * to the one before, if they read on to here from it; null if not.
     */
    fun on(page: Int, move: Move): Double? {
        if (move == Move.Stayed) return null
        val start = from
        val elapsed = now() - since
        from = page.takeIf { move == Move.Moved }
        since = now()
        if (move != Move.Moved || start == null || page - start !in 1..MOST_PAGES) return null
        return (elapsed / MILLIS_PER_SECOND / (page - start)).takeIf { it in FASTEST..SLOWEST }
    }

    /** Stops timing the page the reader is on, as they've been away from it, or jumped from it. */
    fun lost() {
        from = null
    }

    private companion object {
        /** The most of Readium's pages one screen holds: small text on a tablet's two columns. */
        const val MOST_PAGES = 4
        const val MILLIS_PER_SECOND = 1_000.0

        /** Faster than 1,500 words a minute is skimming. */
        const val FASTEST = 16.0

        /** Slower than 40 words a minute, the book was put down. */
        const val SLOWEST = 600.0
    }
}
