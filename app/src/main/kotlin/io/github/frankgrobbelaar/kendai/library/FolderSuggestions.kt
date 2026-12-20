package io.github.frankgrobbelaar.kendai.library

import io.github.frankgrobbelaar.kendai.files.Entry
import io.github.frankgrobbelaar.kendai.files.FileSystem
import io.github.frankgrobbelaar.kendai.files.FileSystemException
import io.github.frankgrobbelaar.kendai.files.join
import io.github.frankgrobbelaar.kendai.files.pathWithin
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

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
 * books are counted before the folders in it, and the next few of those are listed while one is
 * counted, so a server's answers don't wait on each other. On a server, where each folder listed is
 * a request, counting stops past [MOST_BOOKS] books or [MOST_FOLDERS] folders listed ([onServer]),
 * so a huge folder doesn't keep it asking for ever, and what it lists is kept for counting again
 * ([KeptListings]); the device's folders are quick to list, and all counted.
 */
class FolderSuggestions(
    private val files: FileSystem,
    private val root: String,
    private val onServer: Boolean = false,
) {
    /** What counting lists of a server's folders, kept, asking it a few things at once. */
    private val kept = if (onServer) KeptListings(files) else null

    /** Where counting lists folders from. */
    private val listing: FileSystem = kept ?: files

    /**
     * What's in the folder at [path] as it is now, as a chooser lists the folder open: on a server,
     * in its turn among the things counting asks it at once ([KeptListings]).
     */
    suspend fun listAfresh(path: String): List<Entry> = kept?.listAfresh(path) ?: files.list(path)

    /** What identifies the folder at [path], asked as counting asks it, in its turn. */
    suspend fun idOf(path: String): String? = listing.idOf(path)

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
        val entries = listing.list(path)
        val tally = Tally(tree.within(path))
        tally.add(path, id ?: listing.idOf(path) ?: pathWithin(path), entries, depth = 0)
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

        private val trail = Trail(listing.takeIf { onServer })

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
                if (depth < DEEPEST) addFolders(shown.filter { it.isFolder }, id, depth + 1)
            } finally {
                trail.leave()
            }
        }

        /**
         * Counts [folders], in the one known by [inside], but those counting is inside, one after
         * another, listing the next few while it counts one. Those listed are all counted, even
         * once counting's stopped short, as that asks nothing more of the server; the first there
         * wasn't room to list ends it.
         */
        private suspend fun addFolders(folders: List<Entry>, inside: String, depth: Int) =
            coroutineScope {
                val going =
                    folders
                        .map { it to (it.id ?: join(inside, it.name)) }
                        .filter { (folder, id) -> id !in trail && tree.reaches(folder.path) }
                val ahead = ArrayDeque<Deferred<List<Entry>>>()
                var next = 0
                for ((folder, id) in going) {
                    while (next < going.size && ahead.size < AHEAD && roomForAnother()) {
                        val path = going[next++].first.path
                        ahead += async { listed(path) }
                    }
                    val entries = ahead.removeFirstOrNull() ?: break
                    add(folder.path, id, entries.await(), depth)
                }
            }

        /**
         * Whether there's room to list another folder, which it then takes: on a server, none once
         * [MOST_FOLDERS] are listed, or once there are more books than are counted.
         */
        private fun roomForAnother(): Boolean {
            if (onServer && folders == MOST_FOLDERS) stopped = true
            if (stopped) return false
            folders++
            return true
        }

        /** Counts the book known by [id], unless it's been counted already. */
        private fun addBook(id: String, kind: BookKind) {
            if (id in books) return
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
                listing.list(path)
            } catch (e: FileSystemException) {
                if (e.meansOutOfReach) throw e
                emptyList()
            }
    }

    private companion object {
        const val MOST_BOOKS = 999
        const val MOST_FOLDERS = 200

        /** How many folders are listed ahead of the one being counted. */
        const val AHEAD = 4
    }
}
