package io.github.frankgrobbelaar.kendai.library

import io.github.frankgrobbelaar.kendai.files.Entry

/**
 * The folders a walk is inside, from where it started down to where it is, each known by what
 * identifies it and by what it holds, so it can tell when it's reached one of them again and not go
 * round. A link a server shows as one leads to what identifies the folder it leads to. A loop it
 * doesn't show as one, as a Windows junction or a bind mount, has a new path, and no id, each time
 * round, so a folder that holds exactly what one the walk is inside holds, each entry's name, kind,
 * size and date alike, is that folder: a real one can't hold the very folder it's inside. One that
 * holds a single entry isn't known that way, as nested folders of one name, each holding the next,
 * can be alike; a folder holding only a folder holds no books, and the walk goes on to the next.
 *
 * Only the folders the walk is inside count, so a folder reached two ways that aren't a loop, as
 * through a link beside it, is walked both ways.
 */
internal class Trail {
    private val ids = ArrayList<String>()
    private val listings = ArrayList<Listing?>()

    /** Whether the folder known by [id] is one the walk is inside. */
    operator fun contains(id: String): Boolean = id in ids

    /**
     * Goes into the folder known by [id], which holds [entries], unless it's one the walk is inside
     * already, reached again: false then.
     */
    fun enter(id: String, entries: List<Entry>): Boolean {
        val listing = if (entries.size > 1) Listing(entries) else null
        if (id in ids || (listing != null && listing in listings)) return false
        ids += id
        listings += listing
        return true
    }

    /** Leaves the folder entered last. */
    fun leave() {
        ids.removeAt(ids.lastIndex)
        listings.removeAt(listings.lastIndex)
    }

    /** What a folder holds, as its listing says. */
    private class Listing(entries: List<Entry>) {
        private val held =
            entries.mapTo(HashSet()) { Held(it.name, it.isFolder, it.size, it.modified) }
        private val hash = held.hashCode()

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
