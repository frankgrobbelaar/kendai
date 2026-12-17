package io.github.frankgrobbelaar.kendai.library

import androidx.room.Entity
import androidx.room.Index

/** What a removal remembers was taken away. */
enum class Removed {
    /** A bookmark, by its id. */
    Bookmark,
    /** The status a book was marked by hand, by the book's fingerprint. */
    Status,
    /** A book's star, by its fingerprint. */
    Favourite,
    /** A book hidden from the library, by its fingerprint. */
    Hidden,
    /** Every detail edited in kendai of a book, by its fingerprint. */
    Edits,
    /** A group, by its id. */
    Group,
    /** A book in a group, by both ([memberKey]). */
    Member,
    /**
     * A book's reading data, cleared, by its fingerprint: its places, bookmarks, highlights and
     * status from before then go, on every device.
     */
    ReadingData,
}

/**
 * Something taken away, remembered so that sync takes it away on the user's other devices too: what
 * it was, by its [key], when, and on which [device], by its sync id, empty for this one. Its [key]
 * is its id, or its book's fingerprint.
 */
@Entity(tableName = "removals", primaryKeys = ["kind", "key"], indices = [Index("fingerprint")])
data class RemovalEntity(
    val kind: Removed,
    val key: String,
    /** The book it was of; empty for a group. */
    val fingerprint: String,
    /** When it was taken away, in milliseconds since the epoch. */
    val at: Long,
    val device: String = "",
)

/** The key of the book with [fingerprint] in the group [groupId], as its removal is kept by. */
fun memberKey(groupId: String, fingerprint: String) = "$groupId/$fingerprint"
