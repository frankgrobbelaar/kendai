package io.github.frankgrobbelaar.kendai.jobs

import io.github.frankgrobbelaar.kendai.cleanup.Reading

/**
 * Works out how far a running [job] has got, at most once each whole percent so a slow e-ink screen
 * isn't redrawn for every step, and guesses the time left from the pace so far, the time it waited
 * for someone left out.
 */
internal class ProgressClock(job: Job, private val clock: () -> Long) {
    private val books = job.books.size
    private val startedAt = clock()

    /**
     * How much of the job each book is: its bytes, for books kept offline, whose time goes by their
     * size, so a big one doesn't sit at one percent; one share for every other book.
     */
    private val weights: List<Float> = weightsOf(job)

    /** How far through the job each book starts, and, last, whole. */
    private val starts: List<Float> =
        weights.runningFold(0f) { before, weight -> before + weight }.dropLast(1) + 1f

    /**
     * How much was done before this run began: the books done before it was paused, and as much of
     * the book it was keeping offline as it had.
     */
    private val startedFrom = startedFrom(job)

    private var shown = -1
    private var shownReading: Reading? = null
    private var shownFetched = -1

    /** How long the job has waited for someone, as for a PDF's password, in milliseconds. */
    private var waited = 0L

    /**
     * Does [block], which waits for someone, as asking for a PDF's password does, leaving the time
     * it takes out of the pace, so a job that waited doesn't guess it has long left.
     */
    suspend fun <T> waiting(block: suspend () -> T): T {
        val from = clock()
        try {
            return block()
        } finally {
            waited += clock() - from
        }
    }

    /**
     * How far it is [fraction] of the way through the book at [index], [reading] the text on one of
     * its pages, if it is, unless that's no news.
     */
    fun at(index: Int, fraction: Float, reading: Reading? = null): Progress? {
        val whole = starts[index] + fraction.coerceIn(0f, 1f) * weights[index]
        val percent = (whole * PERCENT).toInt()
        if (percent == shown && reading == shownReading) return null
        shown = percent
        shownReading = reading
        shownFetched = -1
        return Progress(index, whole, secondsLeft(whole), reading)
    }

    /**
     * How far it is with the server's book at [index] [fraction] of the way on its way to the
     * phone, before it's converted or cleaned up, unless that's no news: the job stays where the
     * book starts, as how long the book then takes isn't known, and says how far the book has come.
     */
    fun fetching(index: Int, fraction: Float): Progress? {
        val percent = (fraction.coerceIn(0f, 1f) * PERCENT).toInt()
        if (percent == shownFetched) return null
        shownFetched = percent
        // So the book's own first step shows, however near where it starts.
        shown = -1
        return Progress(index, starts[index], fetched = fraction.coerceIn(0f, 1f))
    }

    /** How far it is once the book at [index] is done with. */
    fun done(index: Int): Progress {
        val whole = starts[index + 1]
        shown = (whole * PERCENT).toInt()
        return Progress((index + 1).coerceAtMost(books - 1), whole, secondsLeft(whole))
    }

    /** The time left at the pace so far, once there's been enough of it to go on. */
    private fun secondsLeft(whole: Float): Long? {
        val spent = clock() - startedAt - waited
        val done = whole - startedFrom
        if (spent < SETTLING_MILLIS || done < SETTLING_SHARE) return null
        return ((1 - whole) / done * spent / MILLIS).toLong()
    }

    private fun startedFrom(job: Job): Float {
        val first = job.left.firstOrNull()?.let(job.books::indexOf) ?: return 1f
        return starts[first] + carriedOn(job) * weights[first]
    }

    /** How much of the first book left a job had downloaded before, as a share of it. */
    private fun carriedOn(job: Job): Float {
        val first = job.left.firstOrNull() ?: return 0f
        val carried = job.partlyDownloaded[first.path] ?: 0
        return if (!job.keepsOffline || first.size <= 0) 0f
        else (carried.toFloat() / first.size).coerceIn(0f, 1f)
    }

    private fun weightsOf(job: Job): List<Float> {
        val total = job.bytes
        return if (job.keepsOffline && job.books.all { it.size > 0 }) {
            job.books.map { it.size.toFloat() / total }
        } else {
            job.books.map { 1f / books }
        }
    }

    private companion object {
        const val PERCENT = 100
        const val MILLIS = 1000
        const val SETTLING_MILLIS = 3_000L
        const val SETTLING_SHARE = 0.02f
    }
}
