package io.github.frankgrobbelaar.kendai.sync

import io.github.frankgrobbelaar.kendai.books.OpenBooks
import io.github.frankgrobbelaar.kendai.sync.SyncMoments.Companion.SETTLE
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** Kendai syncs of its own accord as books open and close, and once places settle. */
@OptIn(ExperimentalCoroutinesApi::class)
class SyncMomentsTest {
    private var syncs = 0
    private val places = MutableSharedFlow<Unit>()
    private var front = true

    private fun TestScope.moments(books: OpenBooks = OpenBooks()) =
        SyncMoments({ syncs++ }, books.open.map { it.keys }, places, { front }, backgroundScope)
            .also { runCurrent() }

    @Test
    fun `a book syncs as it opens and as it closes, but not as another reader opens it too`() =
        runTest {
            val books = OpenBooks()
            moments(books)

            books.opened(MOBY)
            runCurrent()

            assertEquals(1, syncs)

            books.opened(MOBY)
            books.closed(MOBY)
            runCurrent()

            assertEquals(1, syncs)

            books.closed(MOBY)
            runCurrent()

            assertEquals(2, syncs)
        }

    @Test
    fun `a place syncs once no other has changed for 30 seconds`() = runTest {
        moments()

        places.emit(Unit)
        advanceTimeBy(SETTLE - 1)
        places.emit(Unit)
        advanceTimeBy(SETTLE - 1)
        runCurrent()

        assertEquals(0, syncs)

        advanceTimeBy(1)
        runCurrent()

        assertEquals(1, syncs)
    }

    @Test
    fun `going into the background syncs a place waiting, and one that changes there, at once`() =
        runTest {
            val moments = moments()
            moments.backgrounded()

            assertEquals(0, syncs)

            places.emit(Unit)
            front = false
            moments.backgrounded()

            assertEquals(1, syncs)

            advanceTimeBy(SETTLE)
            runCurrent()

            assertEquals(1, syncs)

            places.emit(Unit)
            runCurrent()

            assertEquals(2, syncs)
        }
}
