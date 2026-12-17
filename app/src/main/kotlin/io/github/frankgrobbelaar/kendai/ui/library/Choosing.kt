package io.github.frankgrobbelaar.kendai.ui.library

import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The books chosen, kept in memory, and in the saved state as far as it takes them: Android gives
 * an app's saved state about a megabyte, which the paths of a few thousand books pass, failing
 * kendai as it goes into the background. Every book listed is kept as a mark, so they're all chosen
 * again however many there are; another choice of up to [MOST_KEPT] books by their paths; and a
 * bigger one not at all, so it's lost if Android closes kendai behind its back.
 */
internal class Choosing(private val saved: SavedStateHandle) {
    private val chosen =
        MutableStateFlow(
            if (saved.get<Boolean>(ALL) == true) Chosen.AllListed
            else Chosen.Paths(saved.get<List<String>>(PATHS).orEmpty().toSet())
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
     * Chooses only the book at [path], to be pointed out. It's saved by its path, as its folder's
     * books aren't listed yet: the only book in its folder isn't saved as every book listed, which
     * would be every book in the view showing if kendai's closed behind its back.
     */
    fun point(path: String) {
        choose(listOf(path), listed = emptyList())
        pointing.value = path
    }

    /** The folder view has pointed out the book Show in folder chose, or can't. */
    fun pointedOut() {
        pointing.value = null
    }

    /** Chooses the books with these [paths], of those [listed]. */
    fun choose(paths: Collection<String>, listed: Collection<String>) {
        pointing.value = null
        val choice = paths.toSet()
        chosen.value = Chosen.Paths(choice)
        val all = choice.isNotEmpty() && choice == listed.toSet()
        saved[ALL] = if (all) true else null
        saved[PATHS] = if (all || choice.size > MOST_KEPT) null else ArrayList(choice)
    }

    internal companion object {
        const val ALL = "selection_all"
        const val PATHS = "selection"

        /** The most paths the saved state keeps: a bigger choice is lost if kendai's closed. */
        const val MOST_KEPT = 500
    }
}

/** The books chosen: by their [Paths], or, as kendai comes back to a choice of them all, all. */
internal sealed interface Chosen {
    /** The paths of the books chosen, of those [listed]. */
    fun pathsIn(listed: List<BookItem>): Set<String>

    data class Paths(val paths: Set<String>) : Chosen {
        override fun pathsIn(listed: List<BookItem>): Set<String> = paths
    }

    /** Every book listed, however many, until another choice is made. */
    data object AllListed : Chosen {
        override fun pathsIn(listed: List<BookItem>): Set<String> =
            listed.mapTo(mutableSetOf()) { it.path }
    }
}
