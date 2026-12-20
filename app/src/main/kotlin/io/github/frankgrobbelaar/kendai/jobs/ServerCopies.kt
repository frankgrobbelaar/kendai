package io.github.frankgrobbelaar.kendai.jobs

import android.util.Log
import io.github.frankgrobbelaar.kendai.books.FetchFailure
import io.github.frankgrobbelaar.kendai.books.FetchedBooks
import io.github.frankgrobbelaar.kendai.books.failureOf
import io.github.frankgrobbelaar.kendai.cleanup.clearKept
import io.github.frankgrobbelaar.kendai.convert.ConvertException
import io.github.frankgrobbelaar.kendai.convert.ConvertFailure
import io.github.frankgrobbelaar.kendai.files.FileSystem
import io.github.frankgrobbelaar.kendai.files.FileSystemException
import io.github.frankgrobbelaar.kendai.files.nameOf
import io.github.frankgrobbelaar.kendai.files.serverIdOf
import io.github.frankgrobbelaar.kendai.library.Fingerprint
import java.io.File
import java.io.IOException

/**
 * Servers' books on the phone, for jobs: one to convert or clean up is done from its copy kept
 * [offline], or [fetched] to be read, or else fetched into that cache first, and one saved on a
 * server is kept on the phone too, so it opens without being fetched back. The servers' [files] say
 * whether a book still isn't the one a job was chosen for. [onChanged] is told of a server one of
 * whose books changed since the library looked.
 */
internal class ServerCopies(
    private val offline: FetchedBooks,
    private val fetched: FetchedBooks,
    private val files: FileSystem,
    private val onChanged: (serverId: String) -> Unit,
) {
    /**
     * Does [block] with [book]'s file on the phone, and the fingerprint of the book it holds: its
     * own, or a server's book's copy, fetched through [partial] if it must be, telling [fetching]
     * how much of it has come. A pause or cancel stops a fetch at once, even on a link that's gone
     * bad, and it starts again from its start when the job carries on. The copy stays open
     * meanwhile, so the cache can't drop it. One that isn't the book the library knew is done as it
     * is now, its own fingerprint handed on, unless the job was [chosen] for the book as it was, as
     * Clean up's pages and Convert to UTF-8's encoding are: that fails, with
     * [ConvertFailure.Changed], as a book on the phone changed in place since does, and what a
     * paused Clean up made of the book as it was goes ([changedSince]). Noted beside [partial], so
     * the job's Try again says so at once, without fetching the book again, while its server's file
     * is still of another size or time. A book that can't be fetched fails with a
     * [ConvertException], saying why.
     */
    suspend fun <T> onDevice(
        book: JobBook,
        partial: File,
        chosen: Boolean,
        fetching: (Float) -> Unit,
        block: suspend (file: File, fingerprint: String) -> T,
    ): T {
        val serverId = serverIdOf(book.path) ?: return onPhone(book, partial, chosen, block)
        val changed = File("${partial.path}$CHANGED")
        if (chosen && changed.exists() && stillChanged(book)) changedSince(partial)
        val copy = copyOf(book, partial, fetching)
        if (copy.fingerprint != book.fingerprint) {
            onChanged(serverId)
            if (chosen) {
                copy.close()
                noteChanged(changed)
                changedSince(partial)
            }
        }
        changed.delete()
        return copy.use { block(it.file, it.fingerprint) }
    }

    /**
     * Whether [book]'s file on its server is still of another size, or changed at another time,
     * than the one the job was chosen for, if that's known; one gone isn't, and fails as fetched.
     */
    private suspend fun stillChanged(book: JobBook): Boolean {
        if (book.modified == 0L) return false
        val found =
            try {
                files.find(book.path)
            } catch (e: FileSystemException) {
                throw ConvertException(failureOf(e).asConvertFailure, e)
            } catch (e: IOException) {
                throw ConvertException(failureOf(e).asConvertFailure, e)
            }
        return found != null && (found.size != book.size || found.modified != book.modified)
    }

    /** Notes in [changed] that a job's book changed since it was chosen for it, if it can. */
    private fun noteChanged(changed: File) {
        try {
            changed.createNewFile()
        } catch (_: IOException) {
            // Try again fetches the book again to tell.
        }
    }

    /**
     * Does [block] with [book]'s own file on the phone, unless the job was [chosen] for the book as
     * it was and it's been changed in place since, by another app, a sync or a Clean up saved in
     * its place: that fails ([changedSince], beside [partial]). One that's gone says so as it's
     * opened.
     */
    private suspend fun <T> onPhone(
        book: JobBook,
        partial: File,
        chosen: Boolean,
        block: suspend (file: File, fingerprint: String) -> T,
    ): T {
        val file = File(book.path)
        if (chosen && file.isFile && Fingerprint.of(file) != book.fingerprint) changedSince(partial)
        return block(file, book.fingerprint)
    }

    /**
     * Fails with [ConvertFailure.Changed], as a job's book changed since it was chosen for it: what
     * a paused Clean up made of the book as it was, in the job's folder with its [partial] file,
     * goes too, as Try again can't use it.
     */
    private fun changedSince(partial: File): Nothing {
        partial.parentFile?.let(::clearKept)
        throw ConvertException(ConvertFailure.Changed)
    }

    /**
     * The copy on the phone of [book], a server's: the one kept offline, or fetched to be read, or
     * else one fetched now through [partial], telling [fetching] how much of it has come.
     */
    private suspend fun copyOf(book: JobBook, partial: File, fetching: (Float) -> Unit) =
        try {
            offline.kept(book.fingerprint, nameOf(book.path))
                ?: fetched.kept(book.fingerprint, nameOf(book.path))
                ?: fetched.download(
                    book.path,
                    partial,
                    from = 0,
                    fingerprint = book.fingerprint,
                    size = book.size,
                    modified = book.modified,
                    progress = { done, size ->
                        fetching(if (size == 0L) 1f else done.toFloat() / size)
                    },
                )
        } catch (e: FileSystemException) {
            throw ConvertException(failureOf(e).asConvertFailure, e)
        } catch (e: IOException) {
            throw ConvertException(failureOf(e).asConvertFailure, e)
        }

    /**
     * Keeps [made], [book] converted or cleaned up and just saved on a server [at] a location
     * there, on the phone too: offline, if the book was kept so, or else with the books fetched to
     * be read. Either way, or once saved on the device, [made] goes. A book kept offline is done
     * from that copy ([onDevice]), which is the book the job knew, so its fingerprint is never
     * swapped for another's on the way, and the book saved from it is kept offline too.
     */
    suspend fun keep(made: File, at: String, book: JobBook) {
        if (serverIdOf(at) != null) {
            val into = if (book.fingerprint in offline.fingerprints.value) offline else fetched
            try {
                into.keepSaved(made, at)
            } catch (e: IOException) {
                Log.w(TAG, "A book saved on a server couldn't be kept on the phone too", e)
            }
        }
        made.delete()
    }

    private companion object {
        const val TAG = "Jobs"

        /** Beside a job's partial file, noting its book changed since the job was chosen for it. */
        const val CHANGED = ".changed"
    }
}

/** Why a server's book couldn't be converted or cleaned up, as it couldn't be fetched for this. */
private val FetchFailure.asConvertFailure: ConvertFailure
    get() =
        when (this) {
            FetchFailure.Gone -> ConvertFailure.Missing
            FetchFailure.NoRoom -> ConvertFailure.NoSpace
            else -> ConvertFailure.NotFetched
        }
