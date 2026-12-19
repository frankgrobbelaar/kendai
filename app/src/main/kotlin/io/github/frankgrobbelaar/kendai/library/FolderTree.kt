package io.github.frankgrobbelaar.kendai.library

import io.github.frankgrobbelaar.kendai.files.parentOf

/** Changes to which folders the library looks through, as a server's folder chooser makes them. */
data class FolderChanges(
    /** Folders to add to the library's, each with everything in it. */
    val added: Set<String> = emptySet(),
    /** Folders to leave out of the library's, each with everything in it. */
    val leftOut: Set<String> = emptySet(),
    /** Folders left out to put back. */
    val putBack: Set<String> = emptySet(),
    /** The library's folders to take out of it, each with everything in it. */
    val takenOut: Set<String> = emptySet(),
)

/**
 * Which folders the library looks through: its [folders], each with everything in it, except the
 * folders [leftOut] of them, each with everything in it, except one of its folders that's inside,
 * and so on. The nearest of a folder and the folders it's in that's either decides, one of the
 * library's folders winning over one left out at the same place.
 */
data class FolderTree(val folders: Set<String>, val leftOut: Set<String> = emptySet()) {
    /** Whether the library looks through the folder at [path]. */
    fun includes(path: String): Boolean = holderOf(path) != null

    /**
     * The library's folder it looks through the folder or file at [path] with, if it does: the
     * nearest of [path] and the folders it's in that decides, when that's one of the library's.
     */
    fun holderOf(path: String): String? = nearest(path)?.takeIf { it in folders }

    /**
     * Whether the folder at [path] is left out with a folder it's in: the nearest of those that
     * decides is left out.
     */
    fun leftOutAbove(path: String): Boolean {
        val above = parentOf(path)
        return above.isNotEmpty() && nearest(above)?.let { it !in folders } == true
    }

    /** Whether the library looks through the file at [path], in a folder it does. */
    fun holds(path: String): Boolean = includes(parentOf(path))

    /** Whether the library looks through the folder at [path], or a folder inside it. */
    fun reaches(path: String): Boolean = includes(path) || folders.any { it.startsWith("$path/") }

    /**
     * The tree inside the folder at [path], as if it were one of the library's folders: with the
     * folders inside it that are the library's, or left out.
     */
    fun within(path: String): FolderTree {
        val top = path.trimEnd('/')
        val inside = { folder: String -> folder.startsWith("$top/") }
        return FolderTree(
            folders.filterTo(mutableSetOf(top), inside),
            leftOut.filter(inside).toSet(),
        )
    }

    /** The tree with [changes] made, tidied. */
    fun with(changes: FolderChanges): FolderTree =
        FolderTree(
                folders = folders - changes.takenOut + changes.added,
                leftOut = leftOut - changes.putBack + changes.leftOut,
            )
            .tidied()

    /**
     * The same, without what makes no difference: a folder of the library's inside one it looks
     * through, which gives way to that one, and a folder left out of one it doesn't look through.
     * Neither changes what it looks through, so all of them can go at once.
     */
    fun tidied(): FolderTree =
        FolderTree(
            folders = folders.filterTo(mutableSetOf()) { !includesAbove(it) },
            leftOut = leftOut.filterTo(mutableSetOf()) { it !in folders && includesAbove(it) },
        )

    /** Whether the library looks through the folder [path] is in, if it's in one. */
    private fun includesAbove(path: String): Boolean =
        parentOf(path).let { it.isNotEmpty() && includes(it) }

    /** The nearest of [path] and the folders it's in that decides, if any does. */
    private fun nearest(path: String): String? =
        (folders + leftOut)
            .filter { path == it || path.startsWith("$it/") }
            .maxByOrNull { it.length }
}
