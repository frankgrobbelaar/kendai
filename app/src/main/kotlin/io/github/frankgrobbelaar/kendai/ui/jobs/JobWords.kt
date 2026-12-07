package io.github.frankgrobbelaar.kendai.ui.jobs

import android.content.res.Resources
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.convert.ConvertFailure
import io.github.frankgrobbelaar.kendai.jobs.Job
import io.github.frankgrobbelaar.kendai.ui.library.sizeLabel
import java.io.File

/**
 * What a job says about itself, on its card and in its notification: what it does, then how it's
 * going. Plain functions of [Resources], so the notification can use them too.
 */
object JobWords {
    /**
     * "Converting Kokoro to EPUB", or "Converted 3 books to EPUB" once it's done, counting only the
     * books it could convert.
     */
    fun title(job: Job, resources: Resources): String {
        val done = job.status == Job.Status.Ready || job.status == Job.Status.Saved
        val books = if (done) job.books.filter { it.path !in job.failures } else job.books
        val what =
            books.singleOrNull()?.title
                ?: resources.getQuantityString(R.plurals.job_books, books.size, books.size)
        val words = if (done) R.string.job_converted else R.string.job_converting
        return resources.getString(words, what, job.into.label)
    }

    /**
     * How it's going: "Book 2 of 3 · 40% · 1 min left", "Ready to save · 412 KB", "Saving…" and so
     * on. A job waiting its turn starts [next], or waits behind another.
     */
    fun detail(job: Job, resources: Resources, next: Boolean = true): String =
        when (job.status) {
            Job.Status.Queued ->
                resources.getString(if (next) R.string.job_starts_next else R.string.job_waiting)
            Job.Status.Running -> running(job, resources)
            Job.Status.Paused ->
                if (job.made.isEmpty() || job.books.size == 1)
                    resources.getString(R.string.job_paused)
                else
                    resources.getQuantityString(
                        R.plurals.job_paused_some,
                        job.books.size,
                        job.made.size,
                        job.books.size,
                    )
            Job.Status.Ready -> ready(job, resources)
            Job.Status.Stopped -> stopped(job, resources)
            Job.Status.Saved ->
                job.saved.singleOrNull()?.let {
                    resources.getString(R.string.job_saved_as, File(it).name)
                }
                    ?: resources.getQuantityString(
                        R.plurals.job_saved_books,
                        job.saved.size,
                        job.saved.size,
                    )
        }

    private fun running(job: Job, resources: Resources): String {
        val progress = job.progress
        val parts = buildList {
            if (job.books.size > 1) {
                add(resources.getString(R.string.job_book_of, progress.book + 1, job.books.size))
            }
            add(resources.getString(R.string.job_percent, (progress.fraction * PERCENT).toInt()))
            progress.secondsLeft?.let { seconds ->
                val minutes = ((seconds + MINUTE - 1) / MINUTE).toInt()
                add(
                    if (seconds < MINUTE) resources.getString(R.string.job_left_moment)
                    else resources.getQuantityString(R.plurals.job_left_minutes, minutes, minutes)
                )
            }
        }
        return parts.joinToString(" · ")
    }

    private fun ready(job: Job, resources: Resources): String {
        if (job.saving) return resources.getString(R.string.job_saving)
        val ready = resources.getString(R.string.job_ready, sizeLabel(job.madeBytes))
        val failed = job.failures.size
        return if (failed == 0) ready
        else "$ready · " + resources.getQuantityString(R.plurals.job_failed_some, failed, failed)
    }

    /** Why it stopped: the one book's trouble, or that none of them could be converted. */
    private fun stopped(job: Job, resources: Resources): String {
        val why = job.failures.values.singleOrNull()
        return when {
            job.books.size > 1 || why == null -> resources.getString(R.string.job_failed_all)
            else -> resources.getString(failureWords(why))
        }
    }

    /** What went wrong with a book, in a few words. */
    fun failureWords(why: ConvertFailure): Int =
        when (why) {
            ConvertFailure.Missing -> R.string.job_failed_missing
            ConvertFailure.Damaged -> R.string.job_failed_damaged
            ConvertFailure.NoSpace -> R.string.job_failed_no_space
            ConvertFailure.TooBig -> R.string.job_failed_too_big
            ConvertFailure.Locked -> R.string.job_failed_locked
            ConvertFailure.Password -> R.string.job_failed_password
            ConvertFailure.NoText -> R.string.job_failed_no_text
        }

    private const val PERCENT = 100
    private const val MINUTE = 60L
}
