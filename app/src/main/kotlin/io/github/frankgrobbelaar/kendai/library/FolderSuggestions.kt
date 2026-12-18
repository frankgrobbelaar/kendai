package io.github.frankgrobbelaar.kendai.library

import io.github.frankgrobbelaar.kendai.files.Entry
import io.github.frankgrobbelaar.kendai.files.FileSystem
import io.github.frankgrobbelaar.kendai.files.FileSystemException
import io.github.frankgrobbelaar.kendai.files.join
import io.github.frankgrobbelaar.kendai.files.pathWithin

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
 * would find, each book once however it's reached, and never round a loop ([Trail]). A folder's own
 * books are counted before the folders in it. On a server, where each folder listed is a request,
 * counting stops past [MOST_BOOKS] books or [MOST_FOLDERS] folders listed ([onServer]), so a huge
 * folder doesn't keep it asking for ever; the device's folders are quick to list, and all counted.
 */
class FolderSuggestions(
    private val files: FileSystem,
    private val root: String,
    private val onServer: Boolean = false,
) {
    /** The folders at the top of the device's storage with books in, the fullest first. */
    suspend fun find(): List<Suggestion> =
        files
            .list(root)
            .filter { it.isFolder && !it.name.startsWith(".") && it.name != "Android" }
            .map { Suggestion(it.path, it.name, countOrNone(it.path)) }
            .filter { it.count.books > 0 }
            .sortedWith(compareByDescending<Suggestion> { it.count.books }.thenBy { it.name })

    /**
     * The books in [path] and the folders inside it, [id] being what identifies it, as
     * [FileSystem.idOf] says, which its file system is asked if it isn't known. As if [path] were
     * in the library, the folders [tree] leaves out inside it aren't counted, but for the library's
     * own folders in those. A folder inside that can't be read has none, but [FileSystemException]
     * says when [path] can't be read, or its server stopped answering.
     */
    suspend fun count(
        path: String,
        id: String? = null,
        tree: FolderTree = FolderTree(emptySet()),
    ): BookCount {
        val entries = files.list(path)
        val tally = Tally(tree.within(path))
        tally.add(path, id ?: files.idOf(path) ?: pathWithin(path), entries, depth = 0)
        return BookCount(tally.books.size, tally.kinds.singleOrNull(), atLeast = tally.stopped)
    }

    /** The books in [path], none if it can't be read. */
    suspend fun countOrNone(path: String): BookCount =
        try {
            count(path)
        } catch (_: FileSystemException) {
            BookCount(0)
        }

    /** Counting the books in the folders [tree] looks through, going in only as far as they are. */
    private inner class Tally(private val tree: FolderTree) {
        /** The books counted, each known by where it is from the folder it's in, as it's known. */
        val books = mutableSetOf<String>()
        val kinds = mutableSetOf<BookKind>()

        /** Whether counting stopped short, with a book or a folder still to count. */
        var stopped = false
            private set

        /** The folders listed, the one counted too. */
        private var folders = 1

        private val trail = Trail(files.takeIf { onServer })

        /**
         * Counts what the folder at [path], known by [id], holds, [entries], unless counting is
         * inside it already, reached again: its own books, unless it's left out, then the folders
         * in it.
         */
        suspend fun add(path: String, id: String, entries: List<Entry>, depth: Int) {
            if (!trail.enter(path, id, entries)) return
            try {
                val shown = entries.filterNot { it.name.startsWith(".") }
                val own = if (tree.includes(path)) shown.filterNot { it.isFolder } else emptyList()
                for (file in own) {
                    BookFormat.of(file.name)?.let { addBook(join(id, file.name), it.kind) }
                }
                if (depth < DEEPEST) {
                    for (entry in shown) if (entry.isFolder) addFolder(entry, id, depth + 1)
                }
            } finally {
                trail.leave()
            }
        }

        /**
         * Counts the folder [entry], in the one known by [inside], unless counting is inside it.
         */
        private suspend fun addFolder(entry: Entry, inside: String, depth: Int) {
            val id = entry.id ?: join(inside, entry.name)
            if (stopped || id in trail || !tree.reaches(entry.path)) return
            if (onServer && folders == MOST_FOLDERS) {
                stopped = true
                return
            }
            folders++
            add(entry.path, id, listed(entry.path), depth)
        }

        /** Counts the book known by [id], unless it's been counted already. */
        private fun addBook(id: String, kind: BookKind) {
            if (stopped || id in books) return
            if (onServer && books.size == MOST_BOOKS) {
                stopped = true
                return
            }
            books += id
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
