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
 * file changes. [current] is a job as it is now, [show] changes one on the screen, [change] changes
 * one and writes it down soon, and [writeDown] writes the jobs down now.
 */
internal class ChangeJobs(
    private val changer: FileChanger,
    private val filed: FileShelf,
    private val openBooks: OpenBooks,
    private val clock: () -> Long,
    private val current: (id: Long) -> Job?,
    private val show: (id: Long, change: (Job) -> Job) -> Unit,
    private val change: (id: Long, change: (Job) -> Job) -> Unit,
    private val writeDown: () -> Unit,
) {
    /** Held while a change's hidden file is undone, so it's undone once. */
    private val undoing = Mutex()

    /**
     * Changes what's [left] of a job's books' files as [change] says, book by book, writing down
     * each one done, once what the job was in the middle of when it last stopped is undone. A book
     * whose file can't be changed is passed over, saying why; a server out of reach, or turning
     * kendai away, stops the job, for Try again to carry on from, as does a hidden file a failure
     * left that can't be undone now. A book the reader has open is waited for, unless it's only
     * copied.
     */
    suspend fun run(start: Job, change: FileChange): Job {
        undo(start)
        var job = (current(start.id) ?: start).copy(status = Job.Status.Running)
        val progress = ProgressClock(start, clock)
        for (book in start.left) {
            val index = job.books.indexOf(book)
            if (change.waitsForReader) awaitClosed(job, index, book)
            val part = partFor(job, book, change)
            if (part != null) {
                val writing = job.copy(writing = Writing(part, book.path))
                job = writing
                show(job.id) { writing }
                // Written down before the hidden file's used, so kendai closing can't lose it.
                writeDown()
            }
            val why = changeFailure {
                val made =
                    changeOne(book, change, part) { fraction ->
                        progress.at(index, fraction)?.let { now ->
                            show(start.id) { it.copy(progress = now) }
                        }
                    }
                job = job.copy(made = job.made + (book.path to made), writing = null)
            }
            if (why != null) {
                job = job.copy(unchanged = job.unchanged + (book.path to why))
                // Most failures clear their hidden file on the way out; one that's left is undone
                // now, before the next book's takes its place, or kept for the job's next run.
                if (!why.stopsAll && job.writing != null && undo(job)) {
                    job = job.copy(writing = null)
                }
                if (why.stopsAll || job.writing != null) {
                    return job.copy(
                        status = Job.Status.Stopped,
                        finishedAt = clock(),
                        progress = Progress(),
                    )
                }
            }
            val done = job.copy(progress = progress.done(index))
            show(start.id) { done }
            writeDown()
        }
        val status = if (job.made.isEmpty()) Job.Status.Stopped else Job.Status.Saved
        return job.copy(status = status, finishedAt = clock(), progress = Progress())
    }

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
     * and a part copy is deleted. Whether nothing's left to undo: a server out of reach leaves it
     * for the job's next run.
     */
    suspend fun undo(job: Job): Boolean = undoing.withLock {
        val writing = (current(job.id) ?: job).writing ?: return@withLock true
        try {
            if (job.change is FileChange.Rename) changer.restore(writing.part, writing.book)
            else changer.delete(writing.part)
            change(job.id) { it.copy(writing = null) }
            true
        } catch (_: FileSystemException) {
            // Out of reach, or its storage said no: tried again as the job next runs.
            false
        }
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
    } catch (e: FileSystemException) {
        changeFailureOf(e)
    } catch (e: IOException) {
        changeFailureOf(e)
    }
