package io.github.frankgrobbelaar.kendai.ui.library

import androidx.compose.runtime.Immutable
import io.github.frankgrobbelaar.kendai.convert.PdfLocks
import io.github.frankgrobbelaar.kendai.files.serverIdOf
import io.github.frankgrobbelaar.kendai.jobs.JobBook
import io.github.frankgrobbelaar.kendai.library.BookFormat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The password of a PDF locked with one, the book [title], asked for to convert it: the last one
 * tried was [wrong], and while one is [trying], it waits. The password isn't part of it.
 */
@Immutable
data class PasswordAsk(val title: String, val wrong: Boolean = false, val trying: Boolean = false)

/**
 * Starts conversions with [start], in [scope], asking first for the password of each PDF on the
 * phone converted to EPUB that's locked with one, a book at a time, as converting opens it; a
 * server's is asked for by its job, once it has fetched it. Each is tried, with [locks], before the
 * next is asked for, and handed to the job, which keeps it in memory only. A PDF whose password
 * isn't given is left out, and a conversion with no books left isn't started. The conversion
 * waiting on a password is in memory only, so if kendai closes meanwhile, it isn't.
 */
class Converting(
    private val scope: CoroutineScope,
    private val locks: PdfLocks,
    private val start:
        suspend (books: List<JobBook>, into: BookFormat, passwords: Map<String, String>) -> Unit,
) {
    /** The conversion asking for a password now, if one is. */
    private var asking: Asking? = null
    private val asked = MutableStateFlow<PasswordAsk?>(null)

    /** The password asked for now, if one is. */
    val password: StateFlow<PasswordAsk?> = asked.asStateFlow()

    /** Converts [books] [into] another format, once the passwords of those locked are given. */
    fun convert(books: List<JobBook>, into: BookFormat) {
        scope.launch {
            val locked =
                if (into != BookFormat.Epub) emptyList()
                else books.filter { it.onPhone && it.isPdf && !locks.opens(it.path, null) }
            next(Asking(books, into, locked))
        }
    }

    /** Tries [password] on the PDF asked about, asking again if it isn't its own. */
    fun unlock(password: String) {
        val now = asking ?: return
        if (asked.value?.trying == true) return
        val book = now.locked.first()
        asked.value = PasswordAsk(book.title, trying = true)
        scope.launch {
            val opens = locks.opens(book.path, password)
            // Left out meanwhile.
            if (asking !== now) return@launch
            if (opens) {
                next(
                    now.copy(
                        locked = now.locked.drop(1),
                        given = now.given + (book.path to password),
                    )
                )
            } else {
                asked.value = PasswordAsk(book.title, wrong = true)
            }
        }
    }

    /** Leaves the PDF asked about out of the conversion, as its password isn't given. */
    fun skip() {
        val now = asking ?: return
        val book = now.locked.first()
        // Not asking any more, so a password being tried meanwhile is let go.
        asking = null
        scope.launch { next(now.copy(books = now.books - book, locked = now.locked.drop(1))) }
    }

    /** Asks for the next password [now] wants, or starts it once it has them all. */
    private suspend fun next(now: Asking) {
        val book = now.locked.firstOrNull()
        asking = now.takeIf { book != null }
        asked.value = book?.let { PasswordAsk(it.title) }
        if (book == null && now.books.isNotEmpty()) start(now.books, now.into, now.given)
    }

    /**
     * A conversion of [books] [into] a format, waiting for the passwords of those [locked], the
     * first asked for now; those [given] so far, by the books' paths.
     */
    private data class Asking(
        val books: List<JobBook>,
        val into: BookFormat,
        val locked: List<JobBook>,
        val given: Map<String, String> = emptyMap(),
    ) {
        // Without the passwords, should it ever be written out.
        override fun toString() = "Asking(${books.size} books into $into, ${locked.size} locked)"
    }

    private val JobBook.isPdf: Boolean
        get() = BookFormat.of(path) == BookFormat.Pdf

    private val JobBook.onPhone: Boolean
        get() = serverIdOf(path) == null
}
