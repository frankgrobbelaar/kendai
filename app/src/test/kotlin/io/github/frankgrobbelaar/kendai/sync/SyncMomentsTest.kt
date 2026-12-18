package io.github.frankgrobbelaar.kendai.sync

import io.github.frankgrobbelaar.kendai.books.OpenBooks
import io.github.frankgrobbelaar.kendai.sync.SyncMoments.Companion.SETTLE
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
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
    /** The syncs asked for, each of which starts at once here. */
    private var syncs = 0
    private val places = MutableSharedFlow<Unit>()
    private val aloud = MutableStateFlow(false)
    private val cameBack = MutableSharedFlow<Unit>()
    private var front = true

    private fun TestScope.moments(books: OpenBooks = OpenBooks()) =
        SyncMoments(
                syncSoon = { syncs++ },
                syncsStarted = { syncs },
                open = books.open.map { it.keys },
                placesKept = places,
                inFront = { front },
                scope = backgroundScope,
                readingAloud = aloud,
                cameBack = cameBack,
            )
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
    fun `coming back into the front with a book open syncs, as opening it does`() = runTest {
        val books = OpenBooks()
        moments(books)

        cameBack.emit(Unit)
        runCurrent()

        assertEquals(0, syncs)

        books.opened(MOBY)
        runCurrent()
        cameBack.emit(Unit)
        runCurrent()

        assertEquals(2, syncs)
    }

    @Test
    fun `a place syncs once no other has been kept for two minutes`() = runTest {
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
    fun `going into the background syncs a place waiting, and one kept as it goes, at once`() =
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

    @Test
    fun `read aloud out of sight, places wait as they do in front, and go as reading stops`() =
        runTest {
            moments()
            front = false
            aloud.value = true
            runCurrent()

            places.emit(Unit)
            advanceTimeBy(SETTLE - 1)
            places.emit(Unit)
            advanceTimeBy(SETTLE - 1)
            runCurrent()

            assertEquals(0, syncs)

            aloud.value = false
            runCurrent()

            assertEquals(1, syncs)

            advanceTimeBy(SETTLE)
            runCurrent()

            assertEquals(1, syncs)

            // Stopped in front, it waits as ever.
            front = true
            aloud.value = true
            runCurrent()
            places.emit(Unit)
            aloud.value = false
            runCurrent()

            assertEquals(1, syncs)

            advanceTimeBy(SETTLE)
            runCurrent()

            assertEquals(2, syncs)
        }

    @Test
    fun `a sync that starts after a place is kept takes it, so it doesn't sync again`() = runTest {
        val books = OpenBooks()
        val moments = moments(books)
        books.opened(MOBY)
        runCurrent()

        // The book closes, its last place kept first.
        places.emit(Unit)
        runCurrent()
        books.closed(MOBY)
        runCurrent()

        assertEquals(2, syncs)

        moments.backgrounded()
        advanceTimeBy(SETTLE)
        runCurrent()

        assertEquals(2, syncs)
    }
}
