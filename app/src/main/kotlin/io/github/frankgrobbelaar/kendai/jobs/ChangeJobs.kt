package io.github.frankgrobbelaar.kendai.jobs

import android.util.Log
import io.github.frankgrobbelaar.kendai.books.OpenBooks
import io.github.frankgrobbelaar.kendai.files.FileSystemException
import io.github.frankgrobbelaar.kendai.files.join
import io.github.frankgrobbelaar.kendai.files.parentOf
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Runs the jobs that change books' files for [Jobs], through the [changer], telling [filed] as each
 * file changes, each book's file changed holding its lock in [locks]. [current] is a job as it is
 * now, [show] changes one on the screen, [change] changes one and writes it down soon, and
 * [writeDown] writes the jobs down now, saying whether it could.
 */
internal class ChangeJobs(
    private val changer: FileChanger,
    private val filed: FileShelf,
    private val openBooks: OpenBooks,
    private val locks: PathLocks,
    private val clock: () -> Long,
    private val current: (id: Long) -> Job?,
    private val show: (id: Long, change: (Job) -> Job) -> Unit,
    private val change: (id: Long, change: (Job) -> Job) -> Unit,
    private val writeDown: () -> Boolean,
) {
    /** Held while a change's hidden file is undone, so it's undone once. */
    private val undoing = Mutex()

    /**
     * Changes what's [left] of a job's books' files as [change] says, book by book, writing down
     * each one done, once what the job was in the middle of when it last stopped is undone: if that
     * can't be yet, the job stops again. A book whose file can't be changed is passed over, saying
     * why, unless that would stop the books after it too, as a server out of reach or a disk full
     * would: then the job stops, for Try again to carry on from, as it does over a hidden file a
     * failure left that can't be undone now. A book the reader has open is waited for, unless it's
     * only copied. Once it's done, the folders it changed are looked at again.
     */
    suspend fun run(start: Job, change: FileChange): Job {
        undo(start)?.let { why ->
            val now = current(start.id) ?: start
            return stopped(now, checkNotNull(now.writing).book, why)
        }
        try {
            return changeAll(start, change)
        } finally {
            val into = (change as? FileChange.Move)?.into
            filed.done(start.books.map { it.path } + listOfNotNull(into))
        }
    }

    /** Changes what's [left] of [start]'s books' files as [change] says, as [run] does. */
    private suspend fun changeAll(start: Job, change: FileChange): Job {
        var job = (current(start.id) ?: start).copy(status = Job.Status.Running)
        val progress = ProgressClock(start, clock)
        for (book in start.left) {
            val index = job.books.indexOf(book)
            if (change.waitsForReader) awaitClosed(job, index, book)
            val before = job
            job =
                locks.withLock(book.path) {
                    changeBook(before, book, change) { fraction ->
                        progress.at(index, fraction)?.let { now ->
                            show(start.id) { it.copy(progress = now) }
                        }
                    }
                }
            if (job.status == Job.Status.Stopped) return job
            val done = job.copy(progress = progress.done(index))
            show(start.id) { done }
            // One that can't be written down now is with the next book, or with the job's end.
            val _ = writeDown()
        }
        val status = if (job.made.isEmpty()) Job.Status.Stopped else Job.Status.Saved
        return job.copy(status = status, finishedAt = clock(), progress = Progress())
    }

    /**
     * [job] with [book]'s file changed as [change] says, telling [copied] how much of it a copy has
     * got through; or not, saying why. A hidden file is used only once it's written down, so kendai
     * closing can't lose it: the job stops if it can't be, as when the device is full.
     */
    private suspend fun changeBook(
        job: Job,
        book: JobBook,
        change: FileChange,
        copied: (Float) -> Unit,
    ): Job {
        val part = partFor(job, book, change)
        val writing = part?.let { job.copy(writing = Writing(it, book.path)) }
        if (writing != null) {
            show(job.id) { writing }
            if (!writeDown()) {
                show(job.id) { job }
                return stopped(job, book.path, ChangeFailure.NoSpace)
            }
        }
        var now = writing ?: job
        val why = changeFailure {
            val made = changeOne(book, change, part, copied)
            now = now.copy(made = now.made + (book.path to made), writing = null)
        }
        return if (why == null) now else failed(now, book, why)
    }

    /**
     * [job] with [book]'s file left as it was for the reason [why]: stopped if that stops the books
     * after it too, or if a hidden file the failure left can't be undone now.
     */
    private suspend fun failed(job: Job, book: JobBook, why: ChangeFailure): Job {
        var now = job.copy(unchanged = job.unchanged + (book.path to why))
        // Most failures clear their hidden file on the way out; one that's left is undone now,
        // before the next book's takes its place, or kept for the job's next run.
        if (!why.stopsAll && now.writing != null && undo(now) == null)
            now = now.copy(writing = null)
        return if (why.stopsAll || now.writing != null) {
            now.copy(status = Job.Status.Stopped, finishedAt = clock(), progress = Progress())
        } else {
            now
        }
    }

    /** [job] stopped, the book at [path] left as it was for the reason [why]. */
    private fun stopped(job: Job, path: String, why: ChangeFailure): Job =
        job.copy(
            status = Job.Status.Stopped,
            unchanged = job.unchanged + (path to why),
            finishedAt = clock(),
            progress = Progress(),
        )

    /** The hidden file [job] uses for [book] as [change] says, if it uses one. */
    private fun partFor(job: Job, book: JobBook, change: FileChange): String? {
        val folder =
            when (change) {
                FileChange.Delete -> return null
                is FileChange.Rename -> parentOf(book.path)
                is FileChange.Move -> change.into
            }
        return join(folder, ".kendai-${job.id}.part")
    }

    /**
     * Changes [book]'s file as [change] says, through the hidden [part], telling [copied] how much
     * of it a copy has got through, and [filed] once it's changed: what the file is now.
     */
    private suspend fun changeOne(
        book: JobBook,
        change: FileChange,
        part: String?,
        copied: (Float) -> Unit,
    ): Made =
        when (change) {
            FileChange.Delete -> {
                changer.delete(book.path)
                tell { filed.deleted(book) }
                Made("", book.size)
            }
            is FileChange.Rename -> {
                val name = change.names.getValue(book.path)
                val renamed = changer.rename(book.path, name, checkNotNull(part))
                tell { filed.placed(book, renamed, copied = false) }
                Made(renamed.path, renamed.size)
            }
            is FileChange.Move -> {
                val moved =
                    changer.move(book.path, change.into, change.copies, checkNotNull(part), copied)
                tell { filed.placed(book, moved, change.copies) }
                Made(moved.path, moved.size)
            }
        }

    /** Tells the library what [telling] says, which it finds on its next look if it can't now. */
    // Whatever the library trips over, the file is changed: that's what counts here.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun tell(telling: suspend () -> Unit) {
        try {
            telling()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "The library couldn't take note of a file changed", e)
        }
    }

    /**
     * Waits while the reader has [job]'s [book], at [index], open, saying so: the reader reads its
     * file, and keeps its places by it, until it closes it.
     */
    private suspend fun awaitClosed(job: Job, index: Int, book: JobBook) {
        if (book.fingerprint !in openBooks.open.value) return
        show(job.id) { it.copy(progress = it.progress.copy(book = index, waiting = true)) }
        openBooks.open.first { book.fingerprint !in it }
        show(job.id) { it.copy(progress = it.progress.copy(waiting = false)) }
    }

    /**
     * Undoes what [job] was in the middle of, if it was: a file part-renamed gets its name back,
     * and a part copy is deleted. Null once nothing's left to undo, or why it couldn't be undone,
     * as with a server out of reach: it's tried again as the job next runs.
     */
    suspend fun undo(job: Job): ChangeFailure? = undoing.withLock {
        val writing = (current(job.id) ?: job).writing ?: return@withLock null
        val why = changeFailure {
            if (job.change is FileChange.Rename) changer.restore(writing.part, writing.book)
            else changer.delete(writing.part)
        }
        if (why == null) change(job.id) { it.copy(writing = null) }
        why
    }

    private companion object {
        const val TAG = "Jobs"
    }
}

/** Why [block], changing a book's file, failed, or null if it didn't. */
private inline fun changeFailure(block: () -> Unit): ChangeFailure? =
    try {
        block()
        null
    } catch (e: ChangeException) {
        e.why
    } catch (e: FileSystemException) {
        changeFailureOf(e)
    } catch (e: IOException) {
        changeFailureOf(e)
    }
