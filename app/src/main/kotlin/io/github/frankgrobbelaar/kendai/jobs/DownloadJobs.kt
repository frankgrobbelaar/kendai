package io.github.frankgrobbelaar.kendai.jobs

import io.github.frankgrobbelaar.kendai.books.FetchFailure
import io.github.frankgrobbelaar.kendai.books.FetchedBooks
import io.github.frankgrobbelaar.kendai.books.failureOf
import io.github.frankgrobbelaar.kendai.files.FileSystemException
import io.github.frankgrobbelaar.kendai.files.serverIdOf
import java.io.File
import java.io.IOException

/**
 * Runs the jobs that keep a server's books [offline] for [Jobs], each book coming through a partial
 * file in its job's folder ([filesOf]). [show] changes a job on the screen, [change] changes one
 * and writes it down soon, [keep] writes the jobs down soon, and [onChanged] is told of a server
 * whose book changed since the library looked.
 */
internal class DownloadJobs(
    private val offline: FetchedBooks,
    private val clock: () -> Long,
    private val filesOf: (id: Long) -> File,
    private val show: (id: Long, change: (Job) -> Job) -> Unit,
    private val change: (id: Long, change: (Job) -> Job) -> Unit,
    private val keep: () -> Unit,
    private val onChanged: (serverId: String) -> Unit,
) {
    /**
     * Keeps what's [left] of a job's books offline, book by book, writing down each one kept, and
     * how much of the one on its way is safely on the phone. A book that's gone from the server, or
     * can't be read there, is passed over; any other trouble stops the job, leaving what it got of
     * the book for Try again or a resume to carry on from.
     */
    suspend fun run(start: Job): Job {
        var job = start.copy(status = Job.Status.Running)
        val own = filesOf(job.id).apply { mkdirs() }
        val progress = ProgressClock(start, clock)
        for (book in start.left) {
            val index = job.books.indexOf(book)
            val partial = File(own, "${index + 1}$PARTIAL")
            val why = fetchFailureOf {
                val made =
                    downloadOne(job, index, partial, progress) { bytes ->
                        job =
                            job.copy(partlyDownloaded = job.partlyDownloaded + (book.path to bytes))
                    }
                job =
                    job.copy(
                        made = job.made + (book.path to made),
                        partlyDownloaded = job.partlyDownloaded - book.path,
                    )
            }
            if (why != null) {
                job = job.copy(notKept = job.notKept + (book.path to why))
                if (!why.aboutTheFile) {
                    return job.copy(
                        status = Job.Status.Stopped,
                        finishedAt = clock(),
                        progress = Progress(),
                    )
                }
                partial.delete()
                job = job.copy(partlyDownloaded = job.partlyDownloaded - book.path)
            }
            val done = job.copy(progress = progress.done(index))
            show(start.id) { done }
            keep()
        }
        val status = if (job.made.isEmpty()) Job.Status.Stopped else Job.Status.Saved
        return job.copy(status = status, finishedAt = clock(), progress = Progress())
    }

    /**
     * Downloads [job]'s book at [index] into [partial] to keep, carrying on from what of it's
     * [Job.partlyDownloaded], and shows how far it's got: what it's kept as. [synced] is told how
     * much is safely on the phone, as is the journal.
     */
    private suspend fun downloadOne(
        job: Job,
        index: Int,
        partial: File,
        progress: ProgressClock,
        synced: (Long) -> Unit,
    ): Made {
        val path = job.books[index].path
        return offline
            .download(
                path,
                partial,
                from = job.partlyDownloaded[path] ?: 0,
                fingerprint = job.books[index].fingerprint,
                size = job.books[index].size,
                modified = job.books[index].modified,
                progress = { done, size ->
                    val fraction = if (size == 0L) 1f else done.toFloat() / size
                    progress.at(index, fraction)?.let { now ->
                        show(job.id) { it.copy(progress = now) }
                    }
                },
                synced = { bytes ->
                    synced(bytes)
                    change(job.id) {
                        it.copy(partlyDownloaded = it.partlyDownloaded + (path to bytes))
                    }
                },
            )
            .use { copy ->
                val book = job.books[index]
                // Changed on the server since the library looked: kept as it is now, which the
                // library finds as it looks again.
                if (copy.fingerprint != book.fingerprint) serverIdOf(book.path)?.let(onChanged)
                Made(copy.file.path, copy.file.length())
            }
    }
}

/** Why [block], fetching a server's book, failed, or null if it didn't. */
private inline fun fetchFailureOf(block: () -> Unit): FetchFailure? =
    try {
        block()
        null
    } catch (e: FileSystemException) {
        failureOf(e)
    } catch (e: IOException) {
        failureOf(e)
    }

/**
 * Whether this is trouble with the one file, so a job keeping books offline goes on with its
 * others; anything else, as the server out of reach or the phone out of room, would stop them all
 * too.
 */
private val FetchFailure.aboutTheFile: Boolean
    get() =
        this == FetchFailure.Gone || this == FetchFailure.Locked || this == FetchFailure.Unreadable
