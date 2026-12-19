package io.github.frankgrobbelaar.kendai.library

import io.github.frankgrobbelaar.kendai.files.Entry
import io.github.frankgrobbelaar.kendai.files.FakeServer
import io.github.frankgrobbelaar.kendai.files.FileSystem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class KeptListingsTest {
    private val nas = FakeServer()

    /** Answers the server gives once they're asked for, as on a slow link. */
    private val answer = CompletableDeferred<Unit>()

    /** [nas], answering each listing only once [answer] comes, though it's asked for at once. */
    private val slow =
        object : FileSystem by nas {
            override suspend fun list(path: String): List<Entry> =
                nas.list(path).also { answer.await() }
        }

    @Test
    fun `a folder's listed once, until it's among those listed longest ago past 20,000 entries`() =
        runTest {
            repeat(20_000) { nas.put("/Big/$it.epub", byteArrayOf(1)) }
            nas.put("/Small/Moby-Dick.epub", byteArrayOf(1))
            val kept = KeptListings(nas)

            assertEquals(20_000, kept.list("/Big").size)
            kept.list("/Big")
            assertEquals(listOf("/Big"), nas.listed)

            kept.list("/Small")
            kept.list("/Big")
            assertEquals(listOf("/Big", "/Small", "/Big"), nas.listed)
        }

    @Test
    fun `two counts wanting a folder at once share its listing`() = runTest {
        nas.put("/Comics/Nemo.cbz", byteArrayOf(1))
        val kept = KeptListings(slow)

        val first = async { kept.list("/Comics") }
        val second = async { kept.list("/Comics") }
        runCurrent()
        answer.complete(Unit)

        assertEquals(first.await(), second.await())
        assertEquals(listOf("/Comics"), nas.listed)
    }

    @Test
    fun `a listing asked for is kept, even once the count that wanted it has stopped`() = runTest {
        nas.put("/Comics/Nemo.cbz", byteArrayOf(1))
        val kept = KeptListings(slow)

        val counting = launch { kept.list("/Comics") }
        runCurrent()
        counting.cancel()
        answer.complete(Unit)
        counting.join()

        assertEquals(1, kept.list("/Comics").size)
        assertEquals(listOf("/Comics"), nas.listed)
    }

    @Test
    fun `no more than four things are asked of the server at once, folders' ids too`() = runTest {
        var asking = 0
        var most = 0
        val kept =
            KeptListings(
                object : FileSystem by nas {
                    override suspend fun idOf(path: String): String {
                        most = maxOf(most, ++asking)
                        delay(1_000)
                        asking--
                        return path
                    }
                }
            )

        coroutineScope { repeat(8) { launch { kept.idOf("/Comics/$it") } } }

        assertEquals(4, most)
    }
}
