package io.github.frankgrobbelaar.kendai.ui.library

import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The books chosen, each by what it's known by ([LibraryUiState.keyOf]), kept in memory, and in the
 * saved state as far as it takes them: Android gives an app's saved state about a megabyte, which
 * the paths of a few thousand books pass, failing kendai as it goes into the background. Every book
 * listed is kept as a mark, so they're all chosen again however many there are; another choice of
 * up to [MOST_KEPT] books by their keys; and a bigger one not at all, so it's lost if Android
 * closes kendai behind its back.
 */
internal class Choosing(private val saved: SavedStateHandle) {
    private val chosen =
        MutableStateFlow(
            if (saved.get<Boolean>(ALL) == true) Chosen.AllListed
            else Chosen.Books(saved.get<List<String>>(KEYS).orEmpty().toSet())
        )

    private val pointing = MutableStateFlow<String?>(null)

    /** The books chosen, as they change. */
    val books: StateFlow<Chosen> = chosen.asStateFlow()

    /**
     * The book Show in folder chose, by its path, for the folder view to point out, until it has or
     * another choice is made. It isn't saved: it's for the moment the folder opens.
     */
    val pointed: StateFlow<String?> = pointing.asStateFlow()

    /**
     * Chooses only the book file at [path], in the folder view, where a book is known by its file,
     * to be pointed out. It's saved by its path, as its folder's books aren't listed yet: the only
     * book in its folder isn't saved as every book listed, which would be every book in the view
     * showing if kendai's closed behind its back.
     */
    fun point(path: String) {
        choose(listOf(path), listed = emptyList())
        pointing.value = path
    }

    /** The folder view has pointed out the book Show in folder chose, or can't. */
    fun pointedOut() {
        pointing.value = null
    }

    /**
     * Holds the books with these [keys] chosen as they are, as a question about them is asked: kept
     * by their keys, as far as the saved state takes them, never as every book listed, which may be
     * more books by the time kendai comes back to the question.
     */
    fun hold(keys: Collection<String>) = choose(keys, listed = emptyList())

    /** Chooses the books with these [keys], of those [listed], by theirs. */
    fun choose(keys: Collection<String>, listed: Collection<String>) {
        pointing.value = null
        val choice = keys.toSet()
        chosen.value = Chosen.Books(choice)
        val all = choice.isNotEmpty() && choice == listed.toSet()
        saved[ALL] = if (all) true else null
        saved[KEYS] = if (all || choice.size > MOST_KEPT) null else ArrayList(choice)
    }

    internal companion object {
        const val ALL = "selection_all"
        const val KEYS = "selection"

        /** The most keys the saved state keeps: a bigger choice is lost if kendai's closed. */
        const val MOST_KEPT = 500
    }
}

/**
 * The books chosen: by their keys ([Books]), or, as kendai comes back to a choice of them all, all.
 */
internal sealed interface Chosen {
    /** The keys of the books chosen, of those [listed], each known by [keyOf]. */
    fun keysIn(listed: List<BookItem>, keyOf: (BookItem) -> String): Set<String>

    data class Books(val keys: Set<String>) : Chosen {
        override fun keysIn(listed: List<BookItem>, keyOf: (BookItem) -> String): Set<String> = keys
    }

    /** Every book listed, however many, until another choice is made. */
    data object AllListed : Chosen {
        override fun keysIn(listed: List<BookItem>, keyOf: (BookItem) -> String): Set<String> =
            listed.mapTo(mutableSetOf(), keyOf)
    }
}
