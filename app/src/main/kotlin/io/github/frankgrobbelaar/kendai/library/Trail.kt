package io.github.frankgrobbelaar.kendai.library

import io.github.frankgrobbelaar.kendai.files.Entry
import io.github.frankgrobbelaar.kendai.files.FileSystem
import io.github.frankgrobbelaar.kendai.files.FileSystemException
import io.github.frankgrobbelaar.kendai.files.join
import io.github.frankgrobbelaar.kendai.files.nameOf

/**
 * The folders a walk is inside, from where it started down to where it is, each known by what
 * identifies it and by what it holds, so it can tell when it's reached one of them again and not go
 * round. A link a server shows as one leads to what identifies the folder it leads to.
 *
 * A loop a server doesn't show as a link, as a Windows junction or a bind mount, has a new path,
 * and no id, each time round, so on a server, which [files] lists, a folder that holds exactly what
 * one the walk is inside holds, each entry's name, kind, size and date alike, may be that folder.
 * It is if what's one level down is alike too: round a loop the same folders come again, while
 * nested folders that only look alike, as ones of one name with a `Thumbs.db` or Synology's
 * `@eaDir` made in the same second, hold something else further down. One that holds a single entry
 * isn't known by what it holds, as nested folders of one name, each holding the next, are all
 * alike; a folder holding only a folder holds no books, and the walk goes on to the next. Nothing
 * on the device loops without being a link, so what its folders hold isn't compared.
 *
 * Only the folders the walk is inside count, so a folder reached two ways that aren't a loop, as
 * through a link beside it, is walked both ways.
 */
internal class Trail(private val files: FileSystem? = null) {
    private val ids = ArrayList<String>()
    private val names = ArrayList<String>()
    private val listings = ArrayList<Listing>()

    /** Whether the folder known by [id] is one the walk is inside. */
    operator fun contains(id: String): Boolean = id in ids

    /**
     * Goes into the folder at [path], known by [id], which holds [entries], unless it's one the
     * walk is inside already, reached again: false then.
     */
    suspend fun enter(path: String, id: String, entries: List<Entry>): Boolean {
        val listing = Listing(entries)
        if (id in ids || loopsBack(path, listing)) return false
        ids += id
        names += nameOf(path)
        listings += listing
        return true
    }

    /** Leaves the folder entered last. */
    fun leave() {
        ids.removeAt(ids.lastIndex)
        names.removeAt(names.lastIndex)
        listings.removeAt(listings.lastIndex)
    }

    /**
     * Whether the folder at [path], which holds [listing], is one the walk is inside, reached round
     * a loop: it holds what one of them holds, and the folder in it named as the next one down from
     * that one holds what the next one does, or what it does itself if it's alike the last.
     */
    private suspend fun loopsBack(path: String, listing: Listing): Boolean {
        val files = files ?: return false
        if (listing.size < 2) return false
        for (at in listings.indices) {
            if (listings[at] == listing) {
                val below = names.getOrElse(at + 1) { nameOf(path) }
                val expected = listings.getOrElse(at + 1) { listing }
                if (listingOf(files, join(path, below)) == expected) return true
            }
        }
        return false
    }

    /**
     * What the folder at [path] holds, or null if it can't be listed: it's walked then, and the
     * depth the walk goes to stops it all the same.
     */
    private suspend fun listingOf(files: FileSystem, path: String): Listing? =
        try {
            Listing(files.list(path))
        } catch (_: FileSystemException) {
            null
        }

    /** What a folder holds, as its listing says. */
    private class Listing(entries: List<Entry>) {
        private val held =
            entries.mapTo(HashSet()) { Held(it.name, it.isFolder, it.size, it.modified) }
        private val hash = held.hashCode()

        val size: Int
            get() = held.size

        override fun equals(other: Any?): Boolean =
            other is Listing && other.hash == hash && other.held == held

        override fun hashCode(): Int = hash
    }

    /** An entry in a listing: its name, its kind, its size and when it changed. */
    private data class Held(
        val name: String,
        val isFolder: Boolean,
        val size: Long,
        val modified: Long,
    )
}
