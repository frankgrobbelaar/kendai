package io.github.frankgrobbelaar.kendai.ui.reader

import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import io.github.frankgrobbelaar.kendai.books.Searched
import io.github.frankgrobbelaar.kendai.books.Snippet
import java.io.IOException
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch

/**
 * A find as the search lists it: the words found amid the text around them, in [chapter], if the
 * book's contents say, on [page], counting from 1. [at] is where they are, to go there; [key] tells
 * the find from the search's others.
 */
@Immutable
data class FoundRow<P>(
    val key: String,
    val at: P,
    val page: Int,
    val chapter: String?,
    val snippet: Snippet,
)

/** How far a search in the book has got. */
sealed interface SearchProgress {
    /** Nothing's being looked for. */
    data object NotYet : SearchProgress

    /** Looking, [done] of the way through the book, from 0 to 1. */
    data class Searching(val done: Float) : SearchProgress

    /** Stopped [done] of the way through the book, as the reader asked. */
    data class Stopped(val done: Float) : SearchProgress

    /** Stopped [done] of the way through the book, having found as many as it lists. */
    data class Full(val done: Float) : SearchProgress

    /** Stopped [done] of the way through the book, where it couldn't be read. */
    data class Failed(val done: Float) : SearchProgress

    /** The whole book has been looked through. */
    data object Done : SearchProgress
}

/**
 * A search in the book: the [words] looked for, what's been [found] so far, and how far it's got.
 */
@Immutable
data class SearchUi<P>(
    val words: String = "",
    val found: PersistentList<FoundRow<P>> = persistentListOf(),
    val progress: SearchProgress = SearchProgress.NotYet,
)

/** What the search page asks for. */
@Immutable
class SearchActions(
    /** Looks for the words through the whole book; blank ones clear the search. */
    val find: (String) -> Unit,
    /** Stops the search, keeping what it's found. */
    val stop: () -> Unit,
)

/**
 * Searches a book with [find], one search at a time, in [scope]: a new one stops the one before.
 * Each change to the search goes to [show] as it happens, so what's found shows as it's found.
 */
class Searching<P>(
    private val scope: CoroutineScope,
    private val show: ((SearchUi<P>) -> SearchUi<P>) -> Unit,
    /**
     * Looks for the words through the book, a part at a time, throwing an [IOException] where it
     * can't be read; null until it can be searched.
     */
    private val find: (String) -> Flow<Searched<FoundRow<P>>>?,
) {
    /**
     * The searches that haven't finished: the latest, and any stopped since that are still
     * finishing the part of the book they were reading.
     */
    private var searches: List<Job> = emptyList()

    /** Looks for [words] through the whole book; blank words clear the search. */
    fun start(words: String) {
        val wanted = words.trim()
        if (wanted.isEmpty()) {
            cancel()
            show { SearchUi() }
            return
        }
        val finds = find(wanted) ?: return
        cancel()
        show { SearchUi(words = wanted, progress = SearchProgress.Searching(0f)) }
        val search = scope.launch { collect(finds) }
        searches = searches.filterNot { it.isCompleted } + search
    }

    private suspend fun collect(finds: Flow<Searched<FoundRow<P>>>) {
        // The search shows each find, and each whole percent of the way, but no more often: a
        // book of many short chapters would have its page drawn again for each.
        var shown = -1
        try {
            finds.collect { searched ->
                val percent = (searched.done * PERCENT).toInt()
                if (searched.found.isNotEmpty() || searched.full || percent != shown) {
                    shown = percent
                    show { it.with(searched) }
                }
            }
            show { it.ended { SearchProgress.Done } }
        } catch (e: IOException) {
            // A search stopped meanwhile has nothing more to say.
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Couldn't read the book to search it", e)
            show { it.ended(SearchProgress::Failed) }
        }
    }

    private fun cancel() {
        for (search in searches) search.cancel()
    }

    /** Stops the search under way, if there is one, keeping what it's found. */
    fun stop() {
        cancel()
        show { it.ended(SearchProgress::Stopped) }
    }

    /**
     * Waits for every search to stop, once their scope is cancelled, so their book can be closed.
     */
    suspend fun stopped() {
        searches.joinAll()
    }

    private companion object {
        const val TAG = "Searching"
        const val PERCENT = 100
    }
}

private fun <P> SearchUi<P>.with(searched: Searched<FoundRow<P>>): SearchUi<P> =
    copy(
        found = found.addingAll(searched.found),
        progress =
            if (searched.full) SearchProgress.Full(searched.done)
            else SearchProgress.Searching(searched.done),
    )

/** The search over, as [how] says from how far it got, unless it was over already. */
private fun <P> SearchUi<P>.ended(how: (done: Float) -> SearchProgress): SearchUi<P> {
    val searching = progress as? SearchProgress.Searching ?: return this
    return copy(progress = how(searching.done))
}

/**
 * The words found that the reader went to, where [location] says the page is: marked from the
 * moment the reader chooses them until the page moves on from where the jump to them landed.
 */
@Stable
internal class FoundMark<W>(private val location: () -> Any?) {
    /** The words marked, if any. */
    var words: W? by mutableStateOf(null)
        private set

    /** Where the page was as the jump to the [words] landed, once it has. */
    var landedAt: Any? by mutableStateOf(null)
        private set

    /**
     * The reader is going to [words], which are marked at once. What this gives says the jump there
     * landed, wherever it did, unless the reader has chosen other words since.
     */
    fun goingTo(words: W): () -> Unit {
        this.words = words
        landedAt = null
        return { if (words === this.words) landedAt = location() }
    }

    fun clear() {
        words = null
        landedAt = null
    }
}

/**
 * The words found that the reader goes to, marked until the page, which is where [location] says,
 * moves on from where the jump to them landed.
 */
@Composable
internal fun <W> rememberFoundMark(location: () -> Any?): FoundMark<W> {
    val where by rememberUpdatedState(location)
    val mark = remember { FoundMark<W> { where() } }
    val landedAt = mark.landedAt
    LaunchedEffect(mark, landedAt) {
        if (landedAt != null) {
            snapshotFlow { where() }.first { it != landedAt }
            mark.clear()
        }
    }
    return mark
}
