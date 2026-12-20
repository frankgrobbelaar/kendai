package io.github.frankgrobbelaar.kendai.ui.jobs

import android.content.res.Resources
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.books.FetchFailure
import io.github.frankgrobbelaar.kendai.cleanup.Cleanup
import io.github.frankgrobbelaar.kendai.convert.ConvertFailure
import io.github.frankgrobbelaar.kendai.files.nameOf
import io.github.frankgrobbelaar.kendai.jobs.ChangeFailure
import io.github.frankgrobbelaar.kendai.jobs.FileChange
import io.github.frankgrobbelaar.kendai.jobs.Job
import io.github.frankgrobbelaar.kendai.ui.convert.UTF_8
import io.github.frankgrobbelaar.kendai.ui.kit.dayOf
import io.github.frankgrobbelaar.kendai.ui.library.shownSmaller
import io.github.frankgrobbelaar.kendai.ui.library.sizeLabel
import java.io.File

/**
 * What a job says about itself, on its card and in its notification: what it does, then how it's
 * going. Plain functions of [Resources], so the notification can use them too.
 */
object JobWords {
    /**
     * "Converting Kokoro to EPUB", or "Converted 3 books to EPUB" once it's done, counting only the
     * books it could convert, or a guide "to UTF-8"; "Cleaning up Kokoro", or "Cleaned up Kokoro";
     * "Downloading Kokoro", or "Kept offline: Kokoro" once it's done; "Deleting Kokoro", "Renaming
     * 3 books", "Moving Kokoro to Classics" or "Copying 3 books to NAS", or "Deleted Kokoro" and so
     * on once it's done.
     */
    fun title(job: Job, resources: Resources): String {
        val done = job.status == Job.Status.Ready || job.status == Job.Status.Saved
        val what = whatOf(job, done, resources)
        val into = job.into
        val change = job.change
        return when {
            change != null -> changeTitle(change, done, what, resources)
            job.cleanup != null ->
                resources.getString(
                    if (done) R.string.job_cleaned_up else R.string.job_cleaning_up,
                    what,
                )
            into != null ->
                resources.getString(
                    if (done) R.string.job_converted else R.string.job_converting,
                    what,
                    formatOf(job).orEmpty(),
                )
            done -> resources.getString(R.string.job_kept, what)
            else -> resources.getString(R.string.job_keeping, what)
        }
    }

    /** What [job] makes: "UTF-8" for a guide whose encoding changes, else its format's name. */
    fun formatOf(job: Job): String? = if (job.encoding != null) UTF_8 else job.into?.label

    /**
     * The book [job] is about, by its title, or how many: once it's [done], only those it
     * converted, kept or changed. A book with several of its files in a change counts once.
     */
    private fun whatOf(job: Job, done: Boolean, resources: Resources): String {
        val files =
            if (done) {
                job.books.filter {
                    it.path !in job.failures && it.path !in job.notKept && it.path !in job.unchanged
                }
            } else {
                job.books
            }
        val books = if (job.change != null) files.distinctBy { it.fingerprint } else files
        return books.singleOrNull()?.title
            ?: resources.getQuantityString(R.plurals.job_books, books.size, books.size)
    }

    /** What a [change] does to [what], or [done] once it's done. */
    private fun changeTitle(
        change: FileChange,
        done: Boolean,
        what: String,
        resources: Resources,
    ): String =
        when (change) {
            FileChange.Delete ->
                resources.getString(if (done) R.string.job_deleted else R.string.job_deleting, what)
            is FileChange.Rename ->
                resources.getString(if (done) R.string.job_renamed else R.string.job_renaming, what)
            is FileChange.Move -> {
                val words =
                    when {
                        change.copies -> if (done) R.string.job_copied else R.string.job_copying
                        else -> if (done) R.string.job_moved else R.string.job_moving
                    }
                resources.getString(words, what, change.named.ifEmpty { nameOf(change.into) })
            }
        }

    /**
     * How it's going: "Book 2 of 3 · 40% · 1 min left", for Clean up "Page 32 of 64 · 3 min left",
     * "Ready to save · 412 KB", "Saving…", "Paused at 18 of 64 MB" and so on. A job waiting its
     * turn starts [next], or waits behind another.
     */
    fun detail(job: Job, resources: Resources, next: Boolean = true): String =
        when (job.status) {
            Job.Status.Queued -> {
                val turn =
                    resources.getString(
                        if (next) R.string.job_starts_next else R.string.job_waiting
                    )
                if (job.keepsOffline) "$turn · ${fromServer(job, job.bytes, resources)}" else turn
            }
            Job.Status.Running -> running(job, resources)
            Job.Status.Paused -> paused(job, resources)
            Job.Status.Ready -> ready(job, resources)
            Job.Status.Stopped -> stopped(job, resources)
            Job.Status.Saved ->
                when {
                    job.keepsOffline -> kept(job, resources)
                    job.change != null -> changed(job, resources)
                    else -> saved(job, resources)
                }
        }

    /** When a change was done, and how many files it left as they were, if any: "today". */
    private fun changed(job: Job, resources: Resources): String {
        val parts = buildList {
            job.finishedAt?.let { add(dayOf(it)) }
            val missed = job.unchanged.size
            if (missed > 0) {
                add(resources.getQuantityString(R.plurals.job_unchanged_some, missed, missed))
            }
        }
        return parts.joinToString(" · ")
    }

    /** "Paused", "Paused · 1 of 3 converted", or for a download, "Paused at 18 of 64 MB". */
    private fun paused(job: Job, resources: Resources): String =
        when {
            job.keepsOffline && job.bytes > 0 ->
                resources.getString(
                    R.string.job_paused_at,
                    partOf(job.keptBytes, job.bytes, resources),
                )
            job.made.isEmpty() || job.books.size == 1 -> resources.getString(R.string.job_paused)
            else ->
                resources.getQuantityString(
                    R.plurals.job_paused_some,
                    job.books.size,
                    job.made.size,
                    job.books.size,
                )
        }

    /**
     * Where a converted job's books were saved; for a book shrunk smaller, as the board's done
     * notice has it, how much: "Saved as Router manual (clean).pdf · 18 MB to 4.1 MB".
     */
    private fun saved(job: Job, resources: Resources): String {
        val saved =
            job.saved.singleOrNull()?.let {
                resources.getString(R.string.job_saved_as, File(it).name)
            }
                ?: resources.getQuantityString(
                    R.plurals.job_saved_books,
                    job.saved.size,
                    job.saved.size,
                )
        if (!job.shrunk || !shownSmaller(job.bytes, job.savedBytes)) return saved
        val change =
            resources.getString(
                R.string.job_size_change,
                sizeLabel(job.bytes),
                sizeLabel(job.savedBytes),
            )
        return "$saved · $change"
    }

    /** Whether it's a Clean up job that shrinks its book. */
    private val Job.shrunk: Boolean
        get() = cleanup?.fixes?.shrink == true

    /** "640 KB from NAS · today", and how many books couldn't be kept, if any. */
    private fun kept(job: Job, resources: Resources): String {
        val parts = buildList {
            add(fromServer(job, job.madeBytes, resources))
            job.finishedAt?.let { add(dayOf(it)) }
            val missed = job.notKept.size
            if (missed > 0) {
                add(resources.getQuantityString(R.plurals.job_not_kept_some, missed, missed))
            }
        }
        return parts.joinToString(" · ")
    }

    /** "64 MB from NAS": [bytes] of the books a job keeps offline, and their server. */
    private fun fromServer(job: Job, bytes: Long, resources: Resources): String =
        resources.getString(R.string.job_from, sizeLabel(bytes), job.from)

    /**
     * "18 of 64 MB", or "800 KB of 64 MB": [done] of [whole] bytes, a unit said once if it can be.
     */
    private fun partOf(done: Long, whole: Long, resources: Resources): String {
        val of = sizeLabel(whole)
        val unit = " " + of.substringAfterLast(' ')
        val part = sizeLabel(done).let { if (it.endsWith(unit)) it.removeSuffix(unit) else it }
        return resources.getString(R.string.job_part_of, part, of)
    }

    /**
     * The page a Clean up job is on, [done] of the way through those planned for [cleanup], the one
     * after those done: by its own number, of the book's own pages; or, in a job from before it
     * knew the book's pages, by its place among those planned.
     */
    private fun pageOn(cleanup: Cleanup, done: Float, resources: Resources): String {
        val planned = cleanup.pages
        val index = (done * planned.size).toInt().coerceIn(0, planned.size - 1)
        return if (cleanup.count > 0) {
            resources.getString(R.string.job_page_of, planned[index].page + 1, cleanup.count)
        } else {
            resources.getString(R.string.job_page_of, index + 1, planned.size)
        }
    }

    private fun running(job: Job, resources: Resources): String {
        val progress = job.progress
        // Its password typed, while another job has its lane.
        if (progress.waitingTurn) return resources.getString(R.string.job_waiting)
        if (progress.waiting || progress.locked) {
            return resources.getString(
                if (progress.locked) R.string.job_waits_for_password
                else R.string.job_waits_for_reader,
                job.books[progress.book].title,
            )
        }
        // An EPUB or an FB2 has no pages Clean up goes through: how far, then.
        val cleanup = job.cleanup?.takeIf { it.pages.isNotEmpty() }
        val parts = buildList {
            if (job.books.size > 1) {
                add(resources.getString(R.string.job_book_of, progress.book + 1, job.books.size))
            }
            val reading = progress.reading
            val fetched = progress.fetched
            if (fetched != null) {
                add(resources.getString(R.string.job_fetching))
                add(resources.getString(R.string.job_percent, (fetched * PERCENT).toInt()))
            } else if (reading != null) {
                add(resources.getString(R.string.job_recognising_page, reading.page, reading.pages))
            } else if (cleanup != null) {
                add(pageOn(cleanup, progress.fraction, resources))
            } else {
                add(
                    resources.getString(R.string.job_percent, (progress.fraction * PERCENT).toInt())
                )
            }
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
        // Shrunk, but no smaller as its sizes show, it says so rather than pass for shrunk.
        val words =
            if (job.shrunk && !shownSmaller(job.bytes, job.madeBytes))
                R.string.job_ready_not_smaller
            else R.string.job_ready
        val ready = resources.getString(words, sizeLabel(job.madeBytes))
        val failed = job.failures.size
        return if (failed == 0) ready
        else "$ready · " + resources.getQuantityString(R.plurals.job_failed_some, failed, failed)
    }

    /**
     * Why it stopped: the one book's trouble, or that none of them could be converted; or what
     * stopped a download.
     */
    private fun stopped(job: Job, resources: Resources): String {
        val missed = job.notKept.values.lastOrNull()
        if (job.keepsOffline && missed != null) return notKeptWords(missed, job.from, resources)
        val unchanged = job.unchanged.values.lastOrNull()
        if (unchanged != null) return unchangedWords(unchanged, job.from, resources)
        val why = job.failures.values.singleOrNull()
        return when {
            job.books.size > 1 || why == null -> resources.getString(R.string.job_failed_all)
            else -> resources.getString(failureWords(why))
        }
    }

    /** What kept a book from being kept offline, from the server called [from], in a few words. */
    private fun notKeptWords(why: FetchFailure, from: String, resources: Resources): String =
        when (why) {
            FetchFailure.OutOfReach -> resources.getString(R.string.job_keep_out_of_reach, from)
            FetchFailure.Gone -> resources.getString(R.string.job_failed_missing)
            FetchFailure.NoRoom -> resources.getString(R.string.job_failed_no_space)
            FetchFailure.Locked -> resources.getString(R.string.job_keep_locked, from)
            FetchFailure.Unreadable -> resources.getString(R.string.job_keep_unreadable, from)
            FetchFailure.ServerGone -> resources.getString(R.string.job_keep_server_gone, from)
            FetchFailure.KeyChanged -> resources.getString(R.string.key_changed_title, from)
            else -> resources.getString(R.string.server_refused, from)
        }

    /** What kept a book's file from being changed, through the servers called [from], if any. */
    private fun unchangedWords(why: ChangeFailure, from: String, resources: Resources): String =
        when (why) {
            ChangeFailure.Gone -> resources.getString(R.string.job_failed_missing)
            ChangeFailure.Locked -> resources.getString(R.string.job_change_locked)
            ChangeFailure.ReadOnly -> resources.getString(R.string.job_change_read_only)
            ChangeFailure.NoSpace -> resources.getString(R.string.job_change_no_space)
            ChangeFailure.OutOfReach -> resources.getString(R.string.job_keep_out_of_reach, from)
            ChangeFailure.Refused -> resources.getString(R.string.server_refused, from)
            ChangeFailure.Failed -> resources.getString(R.string.job_change_failed)
            ChangeFailure.Changed -> resources.getString(R.string.job_change_changed)
            ChangeFailure.Unchecked -> resources.getString(R.string.job_change_unchecked)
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
            ConvertFailure.NotSaved -> R.string.job_failed_not_saved
            ConvertFailure.NotFetched -> R.string.job_failed_not_fetched
            ConvertFailure.Changed -> R.string.job_failed_changed
            ConvertFailure.Blank,
            ConvertFailure.NotSmaller,
            ConvertFailure.NoLanguage,
            ConvertFailure.NoRecogniser -> cleanUpFailureWords(why)
        }

    /** What went wrong with a book that only cleaning it up can go wrong with, in a few words. */
    private fun cleanUpFailureWords(why: ConvertFailure): Int =
        when (why) {
            ConvertFailure.Blank -> R.string.job_failed_blank
            ConvertFailure.NotSmaller -> R.string.job_failed_not_smaller
            ConvertFailure.NoLanguage -> R.string.job_failed_no_language
            ConvertFailure.NoRecogniser -> R.string.job_failed_no_recogniser
            else -> error("Only cleaning up fails as $why")
        }

    private const val PERCENT = 100
    private const val MINUTE = 60L
}
