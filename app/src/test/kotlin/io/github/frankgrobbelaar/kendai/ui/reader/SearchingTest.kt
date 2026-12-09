package io.github.frankgrobbelaar.kendai.ui.reader

import io.github.frankgrobbelaar.kendai.books.Searched
import io.github.frankgrobbelaar.kendai.books.Snippet
import java.io.IOException
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class SearchingTest {
    private var search = SearchUi<Int>()
    private val asked = mutableListOf<String>()
    private var shown = 0

    /**
     * A search that runs at once, so what it shows can be seen as soon as it's sent, looking for
     * words with [find].
     */
    private fun TestScope.searching(
        find: (String) -> Flow<Searched<FoundRow<Int>>>?
    ): Searching<Int> {
        val scope =
            CoroutineScope(
                backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)
            )
        val show: ((SearchUi<Int>) -> SearchUi<Int>) -> Unit = { change ->
            search = change(search)
            shown++
        }
        return Searching(scope, show) { words ->
            asked += words
            find(words)
        }
    }

    private fun row(at: Int) = FoundRow("$at", at, page = at, chapter = null, Snippet("", "w", ""))

    @Test
    fun `finds show as they're found, and the search says how far it's got`() = runTest {
        val parts = Channel<Searched<FoundRow<Int>>>()
        val searching = searching { parts.consumeAsFlow() }

        searching.start(" whale ")
        assertEquals(listOf("whale"), asked)
        assertEquals(SearchUi<Int>("whale", progress = SearchProgress.Searching(0f)), search)

        parts.send(Searched(listOf(row(1), row(2)), done = 0.5f))
        assertEquals(listOf(1, 2), search.found.map { it.at })
        assertEquals(SearchProgress.Searching(0.5f), search.progress)

        parts.send(Searched(listOf(row(3)), done = 1f))
        parts.close()
        assertEquals(listOf(1, 2, 3), search.found.map { it.at })
        assertEquals(SearchProgress.Done, search.progress)
    }

    @Test
    fun `stopping keeps what's been found`() = runTest {
        val parts = Channel<Searched<FoundRow<Int>>>()
        val searching = searching { parts.consumeAsFlow() }
        searching.start("whale")
        parts.send(Searched(listOf(row(1)), done = 0.25f))

        searching.stop()

        assertEquals(listOf(1), search.found.map { it.at })
        assertEquals(SearchProgress.Stopped(0.25f), search.progress)
    }

    @Test
    fun `a full search says it stopped there`() = runTest {
        searching { flowOf(Searched(listOf(row(1)), done = 0.1f, full = true)) }.start("the")

        assertEquals(SearchProgress.Full(0.1f), search.progress)
    }

    @Test
    fun `a new search starts afresh, and blank words clear it`() = runTest {
        val searching = searching { words ->
            flowOf(Searched(listOf(row(if (words == "whale") 1 else 2)), done = 1f))
        }
        searching.start("whale")

        searching.start("ahab")
        assertEquals(listOf(2), search.found.map { it.at })
        assertEquals("ahab", search.words)

        searching.start("  ")
        assertEquals(SearchUi<Int>(), search)
        assertEquals(listOf("whale", "ahab"), asked)
    }

    @Test
    fun `shows each find and each whole percent, and no more often`() = runTest {
        val parts =
            flowOf(
                Searched(emptyList(), done = 0.001f),
                Searched(emptyList(), done = 0.002f),
                Searched(listOf(row(1)), done = 0.003f),
                Searched(emptyList(), done = 0.011f),
            )
        searching { parts }.start("whale")

        // Starting, the first part, the find, the next percent, and done.
        assertEquals(5, shown)
        assertEquals(listOf(1), search.found.map { it.at })
    }

    @Test
    fun `a book that can't be read stops the search where it couldn't, keeping what it found`() =
        runTest {
            val parts = flow {
                emit(Searched(listOf(row(1)), done = 0.5f))
                throw IOException("The second chapter isn't in the book")
            }

            searching { parts }.start("whale")

            assertEquals(listOf(1), search.found.map { it.at })
            assertEquals(SearchProgress.Failed(0.5f), search.progress)
        }

    @Test
    fun `waits for a search stopped for another to finish reading its part of the book`() =
        runTest {
            val part = CompletableDeferred<Unit>()
            val searching = searching { words ->
                if (words == "whale") flow { withContext(NonCancellable) { part.await() } }
                else flowOf(Searched(listOf(row(2)), done = 1f))
            }
            searching.start("whale")
            searching.start("ahab")

            val stopped = launch(UnconfinedTestDispatcher(testScheduler)) { searching.stopped() }
            assertFalse(stopped.isCompleted)
            part.complete(Unit)
            runCurrent()

            assertTrue(stopped.isCompleted)
            assertEquals(SearchUi("ahab", persistentListOf(row(2)), SearchProgress.Done), search)
        }

    @Test
    fun `a book that can't be searched yet leaves the search be`() = runTest {
        val searching = searching { null }

        searching.start("whale")

        assertEquals(SearchUi<Int>(), search)
    }
}
