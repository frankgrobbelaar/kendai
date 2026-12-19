package io.github.frankgrobbelaar.kendai.ui.reader

import android.os.SystemClock

/**
 * How long the reader takes over one of Readium's pages, about a thousand characters of a book's
 * HTML: an average reader's pace to begin with, which becomes the reader's own as they read.
 */
@JvmInline
value class Pace(val secondsPerPage: Double = AVERAGE_SECONDS_PER_PAGE) {
    val minutesPerPage: Double
        get() = secondsPerPage / SECONDS_PER_MINUTE

    /**
     * This pace, a step towards [seconds] a page, as a page just took: a tenth of the way, so it
     * comes to the reader's own over a chapter or so, and one page read slowly hardly moves it.
     */
    fun learned(seconds: Double): Pace =
        Pace(secondsPerPage + (seconds - secondsPerPage) * LEARNING)

    private companion object {
        /** About 140 words, a thousand-odd bytes of a book's HTML, read at about 230 a minute. */
        const val AVERAGE_SECONDS_PER_PAGE = 36.0
        const val SECONDS_PER_MINUTE = 60.0
        const val LEARNING = 0.1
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

        /** Faster than 1,600 words a minute is skimming. */
        const val FASTEST = 5.0

        /** Slower than 30 words a minute, the book was put down. */
        const val SLOWEST = 300.0
    }
}
