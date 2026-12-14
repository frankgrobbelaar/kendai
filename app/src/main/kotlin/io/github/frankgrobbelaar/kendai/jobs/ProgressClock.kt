package io.github.frankgrobbelaar.kendai.jobs

import io.github.frankgrobbelaar.kendai.cleanup.Reading

/**
 * Works out how far a running [job] has got, at most once each whole percent so a slow e-ink screen
 * isn't redrawn for every step, and guesses the time left from the pace so far.
 */
internal class ProgressClock(job: Job, private val clock: () -> Long) {
    private val books = job.books.size
    private val startedAt = clock()

    /**
     * How much was done before this run began: the books done before it was paused, and as much of
     * the book it was keeping offline as it had.
     */
    private val startedFrom = (books - job.left.size + carriedOn(job)) / books

    private var shown = -1
    private var shownReading: Reading? = null

    /**
     * How far it is [fraction] of the way through the book at [index], [reading] the text on one of
     * its pages, if it is, unless that's no news.
     */
    fun at(index: Int, fraction: Float, reading: Reading? = null): Progress? {
        val whole = (index + fraction.coerceIn(0f, 1f)) / books
        val percent = (whole * PERCENT).toInt()
        if (percent == shown && reading == shownReading) return null
        shown = percent
        shownReading = reading
        return Progress(index, whole, secondsLeft(whole), reading)
    }

    /** How far it is once the book at [index] is done with. */
    fun done(index: Int): Progress {
        val whole = (index + 1f) / books
        shown = (whole * PERCENT).toInt()
        return Progress((index + 1).coerceAtMost(books - 1), whole, secondsLeft(whole))
    }

    /** The time left at the pace so far, once there's been enough of it to go on. */
    private fun secondsLeft(whole: Float): Long? {
        val spent = clock() - startedAt
        val done = whole - startedFrom
        if (spent < SETTLING_MILLIS || done < SETTLING_SHARE) return null
        return ((1 - whole) / done * spent / MILLIS).toLong()
    }

    /** How much of the first book left a job had downloaded before, as a share of it. */
    private fun carriedOn(job: Job): Float {
        val size = job.left.firstOrNull()?.size ?: 0
        return if (!job.keepsOffline || size <= 0) 0f
        else (job.downloaded.toFloat() / size).coerceIn(0f, 1f)
    }

    private companion object {
        const val PERCENT = 100
        const val MILLIS = 1000
        const val SETTLING_MILLIS = 3_000L
        const val SETTLING_SHARE = 0.02f
    }
}
