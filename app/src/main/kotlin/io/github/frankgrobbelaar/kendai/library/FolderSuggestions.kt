package io.github.frankgrobbelaar.kendai.library

import io.github.frankgrobbelaar.kendai.files.Entry
import io.github.frankgrobbelaar.kendai.files.FileSystem
import io.github.frankgrobbelaar.kendai.files.FileSystemException

/**
 * How many books there are somewhere, and their kind when they're all of one kind; [atLeast] when
 * counting stopped short, so there may be more.
 */
data class BookCount(val books: Int, val kind: BookKind? = null, val atLeast: Boolean = false)

/** A folder at the top of the device's storage, and the books in it. */
data class Suggestion(val path: String, val name: String, val count: BookCount)

/**
 * The folders on the device that hold books, for the first run to suggest, and the books in any
 * folder. Counting goes as deep as the library looks ([DEEPEST]), so it counts what the library
 * would find, but stops past [MOST_BOOKS] books or [MOST_FOLDERS] folders listed, so a huge folder
 * doesn't hold the first run up, nor a server's ask it for ever.
 */
class FolderSuggestions(private val files: FileSystem, private val root: String) {
    /** The folders at the top of the device's storage with books in, the fullest first. */
    suspend fun find(): List<Suggestion> =
        files
            .list(root)
            .filter { it.isFolder && !it.name.startsWith(".") && it.name != "Android" }
            .map { Suggestion(it.path, it.name, countOrNone(it.path)) }
            .filter { it.count.books > 0 }
            .sortedWith(compareByDescending<Suggestion> { it.count.books }.thenBy { it.name })

    /**
     * The books in [path] and the folders inside it. A folder inside that can't be read has none,
     * but [FileSystemException] says when [path] can't be read, or its server stopped answering.
     */
    suspend fun count(path: String): BookCount {
        val tally = Tally()
        tally.add(files.list(path), depth = 0)
        return BookCount(tally.books, tally.kinds.singleOrNull(), atLeast = tally.stopped)
    }

    /** The books in [path], none if it can't be read. */
    suspend fun countOrNone(path: String): BookCount =
        try {
            count(path)
        } catch (_: FileSystemException) {
            BookCount(0)
        }

    private inner class Tally {
        var books = 0
        val kinds = mutableSetOf<BookKind>()

        /** Whether counting stopped short, with a book or a folder still to count. */
        var stopped = false
            private set

        /** The folders listed, the one counted too. */
        private var folders = 1

        suspend fun add(entries: List<Entry>, depth: Int) {
            for (entry in entries) {
                when {
                    stopped -> return
                    entry.name.startsWith(".") -> Unit
                    entry.isFolder -> if (depth < DEEPEST) addFolder(entry.path, depth + 1)
                    else -> BookFormat.of(entry.name)?.let { addBook(it.kind) }
                }
            }
        }

        private suspend fun addFolder(path: String, depth: Int) {
            if (folders == MOST_FOLDERS) {
                stopped = true
                return
            }
            folders++
            add(listed(path), depth)
        }

        private fun addBook(kind: BookKind) {
            if (books == MOST_BOOKS) {
                stopped = true
                return
            }
            books++
            kinds += kind
        }

        /**
         * What's in the folder at [path]: nothing if it can't be read, as long as its server can.
         */
        private suspend fun listed(path: String): List<Entry> =
            try {
                files.list(path)
            } catch (e: FileSystemException) {
                if (e.meansOutOfReach) throw e
                emptyList()
            }
    }

    private companion object {
        const val MOST_BOOKS = 999
        const val MOST_FOLDERS = 200
    }
}
