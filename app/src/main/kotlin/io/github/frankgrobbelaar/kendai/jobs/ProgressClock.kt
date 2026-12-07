package io.github.frankgrobbelaar.kendai.jobs

/**
 * Works out how far a running [job] has got, at most once each whole percent so a slow e-ink screen
 * isn't redrawn for every step, and guesses the time left from the pace so far.
 */
internal class ProgressClock(job: Job, private val clock: () -> Long) {
    private val books = job.books.size
    private val startedAt = clock()

    /** How much was done before this run began: the books converted before it was paused. */
    private val startedFrom = (books - job.left.size).toFloat() / books

    private var shown = -1

    /** How far it is [fraction] of the way through the book at [index], unless that's no news. */
    fun at(index: Int, fraction: Float): Progress? {
        val whole = (index + fraction.coerceIn(0f, 1f)) / books
        val percent = (whole * PERCENT).toInt()
        if (percent == shown) return null
        shown = percent
        return Progress(index, whole, secondsLeft(whole))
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

    private companion object {
        const val PERCENT = 100
        const val MILLIS = 1000
        const val SETTLING_MILLIS = 3_000L
        const val SETTLING_SHARE = 0.02f
    }
}
