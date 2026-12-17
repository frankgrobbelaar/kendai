package io.github.frankgrobbelaar.kendai.books

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * The books open in Readium's reader, the page reader or the guide reader, by their fingerprints:
 * from when the reader opens one until it has saved its last place in it. The reader reads a book's
 * file, and keeps its places, bookmarks and highlights by its fingerprint, so while the book's
 * open, a job made to take its place, as Edit details' are, waits, as do Clear reading data and a
 * job that deletes, renames or moves it, though not one that copies it.
 */
class OpenBooks {
    private val counts = MutableStateFlow(emptyMap<String, Int>())

    /** How many readers have each open book open, by its fingerprint. */
    val open: StateFlow<Map<String, Int>> = counts.asStateFlow()

    fun opened(fingerprint: String) = counts.update {
        it + (fingerprint to (it[fingerprint] ?: 0) + 1)
    }

    fun closed(fingerprint: String) = counts.update {
        val left = (it[fingerprint] ?: 0) - 1
        if (left > 0) it + (fingerprint to left) else it - fingerprint
    }
}
