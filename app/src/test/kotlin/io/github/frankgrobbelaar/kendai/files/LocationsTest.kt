package io.github.frankgrobbelaar.kendai.files

import io.github.frankgrobbelaar.kendai.servers.Server
import java.io.Closeable
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationsTest {
    private val nas =
        Server(id = "nas", name = "NAS", kind = Server.Kind.Sftp, host = "nas", port = 22)
    private var servers = listOf(nas)
    private val connected = mutableListOf<Connection>()

    /** What a listing on a server waits for before it answers, if anything. */
    private var listingWaitsFor: CompletableDeferred<Unit>? = null
    private val listingStarted = CompletableDeferred<Unit>()
    private val locations =
        Locations(
            device = FakeServer("device").apply { put("/sdcard/Books/a.epub", ByteArray(1)) },
            serverOf = { id -> servers.find { it.id == id } },
            connect = { server -> Connection(server).also { connected += it } },
        )

    @Test
    fun `a location on a server says which server and where on it`() {
        assertEquals("server:nas", serverLocation("nas", "/"))
        assertEquals("server:nas/Books/a.epub", serverLocation("nas", "/Books/a.epub"))
        assertEquals("nas", serverIdOf("server:nas/Books"))
        assertNull(serverIdOf("/storage/emulated/0/Books"))
        assertEquals("/", serverPathOf("server:nas"))
        assertEquals("/Books/a.epub", serverPathOf("server:nas/Books/a.epub"))
    }

    @Test
    fun `a path on the device stays on the device, and one on a server goes to it`() = runTest {
        assertEquals(
            listOf("/sdcard/Books/a.epub"),
            locations.list("/sdcard/Books").map { it.path },
        )
        assertEquals(
            listOf("server:nas/Books/b.epub"),
            locations.list("server:nas/Books").map { it.path },
        )
        assertEquals(1, connected.size)
    }

    @Test
    fun `a server that's changed is connected to afresh, and one removed is let go`() = runTest {
        locations.list("server:nas/Books")
        servers = listOf(nas.copy(host = "nas.tailnet"))
        locations.list("server:nas/Books")

        assertEquals(listOf("nas", "nas.tailnet"), connected.map { it.server.host })
        assertTrue(connected[0].closed)

        servers = emptyList()
        locations.keepOnly(servers)
        assertTrue(connected[1].closed)
    }

    @Test
    fun `a server let go of stays connected while a listing or a file needs it`() = runTest {
        val gate = CompletableDeferred<Unit>()
        listingWaitsFor = gate
        val listing = async { locations.list("server:nas/Books") }
        listingStarted.await()
        val book = locations.open("server:nas/Books/b.epub")

        servers = emptyList()
        locations.keepOnly(servers)
        gate.complete(Unit)

        assertEquals(1, listing.await().size)
        assertFalse(connected.single().closed)
        book.close()
        assertTrue(connected.single().closed)
    }

    private inner class Connection(val server: Server, private val held: FileSystem = files()) :
        FileSystem by held, Closeable {
        var closed = false

        override suspend fun list(path: String): List<Entry> {
            listingStarted.complete(Unit)
            listingWaitsFor?.await()
            return held.list(path)
        }

        override fun close() {
            closed = true
        }
    }
}

private fun files() = FakeServer().apply { put("/Books/b.epub", ByteArray(1)) }
