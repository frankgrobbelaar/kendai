package io.github.frankgrobbelaar.kendai.jobs

import io.github.frankgrobbelaar.kendai.convert.ConvertException
import io.github.frankgrobbelaar.kendai.convert.ConvertFailure
import io.github.frankgrobbelaar.kendai.convert.PdfLocks
import io.github.frankgrobbelaar.kendai.convert.PdfiumLocks
import io.github.frankgrobbelaar.kendai.library.BookFormat
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred

/**
 * The passwords of the PDFs conversions open, by job and by the books' paths: given as a job
 * starts, or asked for once it has a PDF locked with one on the phone that it has none for, as a
 * server's it fetched, or one in a job carried on after kendai was closed, tried with [locks]. In
 * memory only, never written down. Each goes once its book is converted, and the rest of a job's as
 * it ends, unless it stopped, as a stopped job offers Try again, which they're kept for until the
 * job is forgotten.
 */
class JobPasswords(private val locks: PdfLocks = PdfiumLocks) {
    private val given = ConcurrentHashMap<Long, Map<String, String>>()

    /** The PDF each job waits for the password of, by the job's id. */
    private val asked = ConcurrentHashMap<Long, Asked>()

    internal fun give(job: Long, passwords: Passwords) {
        if (passwords.isNotEmpty()) given[job] = passwords
    }

    /**
     * The password to convert [job]'s book at [index] with, its [file] on the phone: the one given
     * for it, or, for a PDF converted to EPUB that's locked with one, the one typed for it, the job
     * waiting meanwhile, which it [show]s as it is now, and is told as it starts to wait
     * ([asking]); none for any other. A PDF left without one fails, saying it's locked with a
     * password.
     */
    internal suspend fun of(
        job: Job,
        index: Int,
        file: File,
        show: (id: Long, change: (Job) -> Job) -> Unit,
        asking: () -> Unit = {},
    ): String? {
        val path = job.books[index].path
        val known = given[job.id]?.get(path)
        val pdf = job.into == BookFormat.Epub && BookFormat.of(path) == BookFormat.Pdf
        if (known != null || !pdf || locks.opens(file.path, password = null)) return known
        val ask = Asked(file)
        asked[job.id] = ask
        show(job.id) { it.copy(progress = it.progress.copy(book = index, locked = true)) }
        try {
            asking()
            val typed = ask.answer.await() ?: throw ConvertException(ConvertFailure.Password)
            // Kept for the job carried on after a pause, until the book is converted.
            given.merge(job.id, mapOf(path to typed)) { kept, more -> kept + more }
            return typed
        } finally {
            asked.remove(job.id, ask)
            show(job.id) { it.copy(progress = it.progress.copy(locked = false)) }
        }
    }

    /**
     * Tries [password] on the PDF the job with this [id] waits for: whether it's the PDF's, so the
     * job carries on with it, or the job doesn't wait for one any more.
     */
    suspend fun unlock(id: Long, password: String): Boolean {
        val ask = asked[id] ?: return true
        if (!locks.opens(ask.file.path, password)) return false
        ask.answer.complete(password)
        return true
    }

    /** Leaves the PDF the job with this [id] waits for without its password: it isn't converted. */
    fun leave(id: Long) {
        asked[id]?.answer?.complete(null)
    }

    /** Forgets the password of the book at [path] in [job], now it's converted. */
    internal fun used(job: Long, path: String) {
        given.computeIfPresent(job) { _, kept -> (kept - path).ifEmpty { null } }
    }

    internal fun forget(job: Long) {
        given -= job
    }

    /** The paths of the books in [job] whose passwords are kept. */
    internal fun keptFor(job: Long): Set<String> = given[job]?.keys.orEmpty()

    /** A PDF on the phone, [file], waiting for the [answer]: its password, or null if it's left. */
    private class Asked(val file: File) {
        val answer = CompletableDeferred<String?>()
    }
}

/** The passwords given for the PDFs a job converts, by their books' paths. */
typealias Passwords = Map<String, String>
