package io.github.frankgrobbelaar.kendai.library

import io.github.frankgrobbelaar.kendai.files.Entry
import io.github.frankgrobbelaar.kendai.files.FileSystem
import io.github.frankgrobbelaar.kendai.files.FileSystemException

/** How many books there are somewhere, and their kind when they're all of one kind. */
data class BookCount(val books: Int, val kind: BookKind? = null)

/** A folder at the top of the device's storage, and the books in it. */
data class Suggestion(val path: String, val name: String, val count: BookCount)

/**
 * The folders on the device that hold books, for the first run to suggest, and the books in any
 * folder. Counting stops at [CAP] books, so a huge folder doesn't hold the first run up, and goes
 * as deep as the library looks ([DEEPEST]), so it counts what the library would find.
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
        return BookCount(tally.books, tally.kinds.singleOrNull())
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

        suspend fun add(entries: List<Entry>, depth: Int) {
            for (entry in entries) {
                if (books >= CAP) return
                when {
                    entry.name.startsWith(".") -> Unit
                    entry.isFolder -> if (depth < DEEPEST) add(listed(entry.path), depth + 1)
                    else ->
                        BookFormat.of(entry.name)?.let {
                            books++
                            kinds += it.kind
                        }
                }
            }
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
        const val CAP = 999
    }
}
