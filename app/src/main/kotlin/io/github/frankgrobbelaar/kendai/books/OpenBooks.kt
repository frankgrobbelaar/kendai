package io.github.frankgrobbelaar.kendai.books

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * The books open in Readium's reader, the page reader or the guide reader, by their fingerprints:
 * from when the reader opens one until it has saved its last place in it. The reader keeps a book's
 * places, bookmarks and highlights by its fingerprint, so a job made to take a book's place, as
 * Edit details' are, and Clear reading data wait while the book's open.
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
