package io.github.frankgrobbelaar.kendai.ui.library

import androidx.compose.runtime.Immutable
import io.github.frankgrobbelaar.kendai.convert.PdfLocks
import io.github.frankgrobbelaar.kendai.files.serverIdOf
import io.github.frankgrobbelaar.kendai.jobs.JobBook
import io.github.frankgrobbelaar.kendai.library.BookFormat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The password of a PDF locked with one, the book [title], asked for to convert it: the last one
 * tried was [wrong], and while one is [trying], it waits. The password isn't part of it.
 */
@Immutable
data class PasswordAsk(val title: String, val wrong: Boolean = false, val trying: Boolean = false)

/** The PDFs [opened] so far of those to convert, [of], to find those locked with a password. */
@Immutable data class OpeningPdfs(val opened: Int, val of: Int)

/**
 * Starts conversions with [start], in [scope], asking first for the password of each PDF on the
 * phone converted to EPUB that's locked with one, a book at a time, as converting opens it; a
 * server's is asked for by its job, once it has fetched it. Each is tried, with [locks], before the
 * next is asked for, and handed to the job, which keeps it in memory only. A PDF whose password
 * isn't given is left out, and a conversion with no books left isn't started. Conversions asked for
 * meanwhile wait their turn, in the order they were asked for, while the PDFs they convert are
 * opened ([opening]), which can be stopped ([stopOpening]); one whose PDFs fail to open, as they
 * shouldn't, goes, so those after it don't wait for it. It's kendai's, not the library screen's, so
 * a conversion waiting on a password waits for the library to come back; but it's in memory only,
 * so if kendai closes meanwhile, it isn't.
 */
class Converting(
    private val scope: CoroutineScope,
    private val locks: PdfLocks,
    private val start:
        suspend (books: List<JobBook>, into: BookFormat, passwords: Map<String, String>) -> Unit,
) {
    /** The conversions asked for and not started yet, in turn: the first is asked about. */
    private val turns = ArrayDeque<Turn>()
    private val asked = MutableStateFlow<PasswordAsk?>(null)
    private val toOpen = MutableStateFlow<OpeningPdfs?>(null)

    /** The password asked for now, if one is. */
    val password: StateFlow<PasswordAsk?> = asked.asStateFlow()

    /**
     * The PDFs being opened, to find those locked with a password, before their conversions can be
     * asked about or started: none, but for a while after Convert.
     */
    val opening: StateFlow<OpeningPdfs?> = toOpen.asStateFlow()

    /**
     * Converts [books] [into] another format, once the passwords of those locked are given, after
     * the conversions asked for before it.
     */
    fun convert(books: List<JobBook>, into: BookFormat) {
        val pdfs =
            if (into != BookFormat.Epub) emptyList() else books.filter { it.onPhone && it.isPdf }
        val turn = Turn()
        turns += turn
        counted(added = pdfs.size)
        turn.opening = scope.launch {
            try {
                turn.asking = Asking(books, into, lockedOf(turn, pdfs))
            } finally {
                // Should opening its PDFs fail, the conversion goes, and those after it go on.
                val first = turns.firstOrNull() === turn
                if (turn.asking == null) turns.remove(turn)
                if (first) next()
            }
        }
    }

    /** Tries [password] on the PDF asked about, asking again if it isn't its own. */
    fun unlock(password: String) {
        val turn = turns.firstOrNull() ?: return
        val now = turn.asking ?: return
        val ask = asked.value
        if (ask == null || ask.trying) return
        val book = now.locked.first()
        asked.value = PasswordAsk(book.title, trying = true)
        scope.launch {
            var tried = false
            try {
                val opens = locks.opens(book.path, password)
                tried = true
                // Left out meanwhile.
                if (turn.asking !== now) return@launch
                if (opens) {
                    turn.asking =
                        now.copy(
                            locked = now.locked.drop(1),
                            given = now.given + (book.path to password),
                        )
                    next()
                } else {
                    asked.value = PasswordAsk(book.title, wrong = true)
                }
            } finally {
                // Should trying it fail, the password's asked for again, rather than tried for
                // ever.
                if (!tried && turn.asking === now) asked.value = PasswordAsk(book.title)
            }
        }
    }

    /**
     * Stops opening PDFs to convert: the conversions whose PDFs are being opened don't start, and
     * those asked for before them, waiting for a password, still do.
     */
    fun stopOpening() {
        val first = turns.firstOrNull()
        val stopping = turns.filter { it.asking == null }
        for (turn in stopping) {
            turn.stopped = true
            turn.opening?.cancel()
        }
        turns.removeAll(stopping)
        toOpen.value = null
        // The one asked about now, if any, stays asked about as it is.
        if (first in stopping) next()
    }

    /** Leaves the PDF asked about out of the conversion, as its password isn't given. */
    fun skip() {
        val turn = turns.firstOrNull() ?: return
        val now = turn.asking ?: return
        if (asked.value == null) return
        val book = now.locked.first()
        // Not asking any more, so a password being tried meanwhile is let go.
        asked.value = null
        turn.asking = now.copy(books = now.books - book, locked = now.locked.drop(1))
        next()
    }

    /**
     * Asks for the next password the first conversion in turn wants, or starts it once it has them
     * all, and then the next in turn, until one waits for a password or for its PDFs to be opened.
     */
    private fun next() {
        while (true) {
            val now = turns.firstOrNull()?.asking
            val book = now?.locked?.firstOrNull()
            asked.value = book?.let { PasswordAsk(it.title) }
            if (now == null || book != null) return
            turns.removeFirst()
            if (now.books.isNotEmpty()) scope.launch { start(now.books, now.into, now.given) }
        }
    }

    /**
     * Those of [pdfs], [turn]'s, that are locked with a password, each counted as [opening] once
     * opened, unless the turn's stopped.
     */
    private suspend fun lockedOf(turn: Turn, pdfs: List<JobBook>): List<JobBook> {
        var opened = 0
        try {
            return pdfs.filter { pdf ->
                !locks.opens(pdf.path, password = null).also {
                    opened++
                    if (!turn.stopped) counted(opened = 1)
                }
            }
        } finally {
            // Those left unopened, should opening one fail.
            if (!turn.stopped) counted(added = opened - pdfs.size)
        }
    }

    /**
     * Counts PDFs [opened], and those [added] to the ones to open, or dropped from them for less
     * than none, saying none are being opened once all are.
     */
    private fun counted(opened: Int = 0, added: Int = 0) {
        toOpen.update { now ->
            val counts = now ?: OpeningPdfs(0, 0)
            OpeningPdfs(counts.opened + opened, counts.of + added).takeIf { it.opened < it.of }
        }
    }

    /**
     * A conversion asked for, [asking] once its PDFs are opened, which it's [opening] meanwhile,
     * unless they've [stopped] being.
     */
    private class Turn {
        var asking: Asking? = null
        var opening: Job? = null
        var stopped = false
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
