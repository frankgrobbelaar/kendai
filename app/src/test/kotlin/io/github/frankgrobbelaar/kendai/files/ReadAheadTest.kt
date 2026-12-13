package io.github.frankgrobbelaar.kendai.files

import io.github.frankgrobbelaar.kendai.library.Fingerprint
import java.io.EOFException
import java.io.File
import java.io.IOException
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReadAheadTest {
    @get:Rule val folder = TemporaryFolder()

    private val bytes = Random(8).nextBytes(3 * MB)

    @Test
    fun `a file on the device reads whole, as a stream, and fails past its end`() {
        val file = File(folder.root, "book").apply { writeBytes(bytes) }
        FileSource(file).use { source ->
            assertEquals(bytes.size.toLong(), source.size)
            assertArrayEquals(bytes.copyOfRange(100, 200), source.bytesAt(100, 100))
            assertArrayEquals(
                bytes.copyOfRange(bytes.size - 10, bytes.size),
                source.bytesAt(bytes.size - 10L, 100),
            )
            val stream = source.inputStream(start = 1000)
            assertEquals(10L, stream.skip(10))
            assertEquals(bytes[1010].toInt() and 0xFF, stream.read())
            assertThrows(EOFException::class.java) {
                source.readFully(bytes.size - 10L, ByteArray(20))
            }
        }
    }

    @Test
    fun `what's held isn't asked for again, and what's next is asked for ahead`() {
        val server = CountingSource(bytes)
        val ahead = ReadAhead(server)

        assertArrayEquals(bytes.copyOfRange(0, 100), ahead.bytesAt(0, 100))
        assertArrayEquals(bytes.copyOfRange(5000, 9000), ahead.bytesAt(5000, 4000))
        assertEquals(1, server.reads)
        assertEquals(16L * KB, server.read)

        // Reading on from there asks for twice as much, then twice as much again.
        val asked = mutableListOf(server.read)
        ahead.bytesAt(16L * KB, 10)
        asked += server.read
        ahead.bytesAt(48L * KB, 10)
        asked += server.read
        assertEquals(listOf(16L * KB, 48L * KB, 112L * KB), asked)
        assertEquals(server.read, ahead.asked)
    }

    @Test
    fun `a read that's too big to keep is read straight through, once`() {
        val server = CountingSource(bytes)
        val ahead = ReadAhead(server)

        assertArrayEquals(bytes.copyOfRange(10, 20 + 2 * MB), ahead.bytesAt(10, 2 * MB + 10))
        assertEquals(2L * MB + 10, server.read)
    }

    @Test
    fun `past its limit, a read fails rather than download the book, which is noted`() {
        val server = CountingSource(bytes)
        val ahead = ReadAhead(server, limitBytes = 256L * KB)

        ahead.bytesAt(0, 100)
        val failure =
            assertThrows(ReadAhead.TooMuch::class.java) { ahead.bytesAt(MB.toLong(), 300 * KB) }
        assertTrue(failure.message.orEmpty().contains("without downloading"))
        assertSame(failure, ahead.failure)

        // The server stopping answering is noted over it, and never under it.
        server.failing = true
        val dropped = assertThrows(IOException::class.java) { ahead.bytesAt(2L * MB, 10) }
        assertThrows(ReadAhead.TooMuch::class.java) { ahead.bytesAt(MB.toLong(), 300 * KB) }
        assertSame(dropped, ahead.failure)
    }

    @Test
    fun `what's read for reading from what's held stays held until the tries end`() {
        val ahead = ReadAhead(CountingSource(bytes), keptBytes = 4 * 16 * KB)
        val places = (0 until 8).map { it * 256L * KB }
        var tries = 0

        val read = ahead.fromHeld { held ->
            tries++
            places.map { held.bytesAt(it, 10).toList() }
        }

        assertEquals(places.map { bytes.copyOfRange(it.toInt(), it.toInt() + 10).toList() }, read)
        // Eight places, more than the four pages kept, each missed once, then none.
        assertEquals(9, tries)
    }

    @Test
    fun `a read of what's held too big to keep is copied, never asked of the server`() {
        var inside = false
        val server = CountingSource(bytes, refusing = { inside })
        val ahead = ReadAhead(server, keptBytes = 4 * 16 * KB)

        val read = ahead.fromHeld { held ->
            inside = true
            try {
                held.bytesAt(1000, 48 * KB)
            } finally {
                inside = false
            }
        }

        assertArrayEquals(bytes.copyOfRange(1000, 1000 + 48 * KB), read)
    }

    @Test
    fun `reading from what's held in too many places fails as too much, which is noted`() {
        val ahead = ReadAhead(CountingSource(bytes))
        var tries = 0

        val failure =
            assertThrows(ReadAhead.TooMuch::class.java) {
                ahead.fromHeld { held -> held.bytesAt(tries++ * 256L * KB, 10) }
            }
        assertSame(failure, ahead.failure)
    }

    @Test
    fun `a read that fails any way is noted as the file's failure, not the connection's`() {
        val server = CountingSource(bytes)
        val ahead = ReadAhead(server)
        server.failure = IllegalStateException("Could not retrieve data for pending read request")

        val failure = assertThrows(IOException::class.java) { ahead.bytesAt(0, 10) }

        assertSame(failure, ahead.failure)
        assertNull(ahead.dropped)
    }

    @Test
    fun `a server that stops answering is noted, and closing twice closes its file once`() {
        val server = CountingSource(bytes)
        val ahead = ReadAhead(server)
        server.failing = true

        assertThrows(IOException::class.java) { ahead.bytesAt(0, 10) }
        assertTrue(ahead.dropped is ConnectionLost)
        ahead.close()
        ahead.close()
        assertEquals(1, server.closes)
    }

    @Test
    fun `a lost connection stays lost, so later reads fail with it without asking the server`() {
        var refusing = false
        val server = CountingSource(bytes) { refusing }
        val ahead = ReadAhead(server)
        server.failing = true
        val lost = assertThrows(ConnectionLost::class.java) { ahead.bytesAt(0, 10) }

        // A read now would fail the file's own way, and say the connection's back.
        server.failing = false
        refusing = true
        assertSame(lost, assertThrows(IOException::class.java) { ahead.bytesAt(2L * MB, 10) })
        assertSame(lost, ahead.dropped)
    }

    @Test
    fun `a connection lost as the file closes is noted as lost`() {
        val server = CountingSource(bytes)
        val ahead = ReadAhead(server)
        ahead.bytesAt(0, 10)
        server.closeFailure = ConnectionLost("The server stopped answering")

        val lost = assertThrows(ConnectionLost::class.java) { ahead.close() }

        assertSame(lost, ahead.dropped)
    }

    @Test
    fun `reading from what's held never waits on the server, which is asked between tries`() {
        var inside = false
        val server = CountingSource(bytes, refusing = { inside })
        val ahead = ReadAhead(server)
        val places = listOf(0L, MB.toLong(), 2L * MB, 100L)
        var tries = 0

        val read = ahead.fromHeld { held ->
            tries++
            inside = true
            try {
                places.map { held.bytesAt(it, 10).toList() }
            } finally {
                inside = false
            }
        }

        assertEquals(places.map { bytes.copyOfRange(it.toInt(), it.toInt() + 10).toList() }, read)
        // Each try misses the next place it hadn't read, until it misses none.
        assertEquals(4, tries)
    }

    @Test(timeout = HANG_MILLIS)
    fun `a file read in samples, as a fingerprint reads it, still reads whole afterwards`() {
        val file = Random(9).nextBytes(2_000_000)
        val ahead = ReadAhead(CountingSource(file))

        Fingerprint.of(ahead)

        assertArrayEquals(file, ahead.inputStream().readBytes())
    }

    @Test(timeout = HANG_MILLIS)
    fun `64 KB reads one after another, starting between pages, leave no gaps`() {
        val ahead = ReadAhead(CountingSource(bytes))

        for (position in (1000L until 1000L + 8 * 64 * KB step 64L * KB)) {
            val at = position.toInt()
            assertArrayEquals(bytes.copyOfRange(at, at + 64 * KB), ahead.bytesAt(position, 64 * KB))
        }
    }

    @Test(timeout = HANG_MILLIS)
    fun `fetching a whole file read in samples holds every byte of it`() {
        val file = Random(9).nextBytes(2_000_000)
        var inside = false
        val ahead = ReadAhead(CountingSource(file, refusing = { inside }))
        Fingerprint.of(ahead)

        ahead.fetch(0, file.size)

        // All 2,000,000 bytes are held: reading them asks nothing more of the server.
        inside = true
        assertArrayEquals(file, ahead.fromHeld { held -> held.bytesAt(0, file.size) })
    }

    @Test
    fun `a read from before the start of the file is refused`() {
        val ahead = ReadAhead(CountingSource(bytes))

        assertThrows(IllegalArgumentException::class.java) { ahead.bytesAt(-1, 10) }
    }

    private companion object {
        const val KB = 1024
        const val MB = 1024 * KB

        /** Long enough for any of these reads; a read that loops for ever fails instead. */
        const val HANG_MILLIS = 20_000L
    }
}
