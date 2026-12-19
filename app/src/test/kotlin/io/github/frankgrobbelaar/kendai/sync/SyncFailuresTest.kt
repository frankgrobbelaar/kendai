package io.github.frankgrobbelaar.kendai.sync

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import io.github.frankgrobbelaar.kendai.MemoryStore
import io.github.frankgrobbelaar.kendai.files.ConnectionLost
import io.github.frankgrobbelaar.kendai.files.Entry
import io.github.frankgrobbelaar.kendai.files.FileSystem
import io.github.frankgrobbelaar.kendai.files.FileSystemException
import io.github.frankgrobbelaar.kendai.files.FileSystemException.Unwritable
import io.github.frankgrobbelaar.kendai.files.Sink
import io.github.frankgrobbelaar.kendai.places.HighlightColour
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Sync where things go wrong: a server out of reach, files broken, too big or locked, and syncs cut
 * short or failing. What can be synced still is, and what's wrong is said.
 */
@RunWith(RobolectricTestRunner::class)
class SyncFailuresTest {
    private val synced = SyncDevices()
    private val server = synced.server

    private fun TestScope.device(id: String, files: FileSystem = server) =
        synced.device(this, id, files)

    @After fun closeDevices() = synced.close()

    @Test
    fun `changes made while the server's out of reach wait for it`() = runTest {
        val phone = device("phone")
        val tablet = device("tablet")
        server.reachable = false
        phone.marks.bookmark(MOBY, at(0.1), "Call me Ishmael.")

        phone.syncs()

        val state = phone.sync.state.first()
        assertEquals(SyncProblem.NoAnswer, state.problem)
        assertNull(state.lastSynced)

        server.reachable = true
        phone.now = 5_000L
        phone.syncs()
        tablet.syncs()

        assertEquals(listOf("Call me Ishmael."), tablet.bookmarks())
        assertEquals(
            SyncState(FOLDER, lastSynced = 5_000L, devices = listOf(phone.named)),
            phone.sync.state.first(),
        )
    }

    @Test
    fun `a file that's broken or from a newer kendai is left alone, and said`() = runTest {
        val phone = device("phone")
        val broken = "$FOLDER/kendai/$TYPEE.0123456789abcdef.json"
        val newer = "$FOLDER/kendai/$OMOO.fedcba9876543210.json"
        server.put(broken, "{not json".toByteArray())
        server.put(newer, """{"version":2,"book":"$OMOO","everything":"different"}""".toByteArray())
        phone.marks.bookmark(MOBY, at(0.1), "Call me Ishmael.")

        phone.syncs()

        assertEquals(SyncProblem.Newer(1), phone.sync.state.first().problem)
        assertTrue(server.paths.containsAll(listOf(broken, newer)))
        // The rest synced.
        assertEquals(1, synced.filesThere().count { it.startsWith(MOBY) })

        server.remove(newer)
        phone.syncs()

        assertEquals(SyncProblem.Unreadable(1), phone.sync.state.first().problem)
        assertTrue(broken in server.paths)
    }

    @Test
    fun `a sync cut short leaves no file half-written, and clears what it left next time`() =
        runTest {
            val phone = device("phone")
            phone.marks.bookmark(MOBY, at(0.1), "Call me Ishmael.")
            server.writeDrops += 10L

            phone.syncs()

            assertEquals(SyncProblem.NoAnswer, phone.sync.state.first().problem)
            assertEquals(listOf(true), synced.filesThere().map { it.endsWith(".phone.part") })

            phone.syncs()

            assertNull(phone.sync.state.first().problem)
            assertEquals(1, synced.filesThere().size)
            assertTrue(synced.filesThere().single().startsWith(MOBY))
        }

    @Test
    fun `files too big, or the server won't let go, are left alone, and the rest sync`() = runTest {
        // A book's file, whole, but bigger than any kendai writes.
        val padding = SyncedBookmark("big", 1, "laptop", excerpt = "x".repeat(LARGEST.toInt()))
        val typee = BookFile(SYNC_VERSION, TYPEE, bookmarks = listOf(padding))
        val big = synced.put(TYPEE, BookFile.serializer(), typee)
        val omoo = BookFile(SYNC_VERSION, OMOO, favourite = SyncedFlag(1, "laptop"))
        val locked = synced.put(OMOO, BookFile.serializer(), omoo)
        server.unreadable[locked] = FileSystemException.AccessDenied(locked)
        val stuck =
            synced.put(MOBY, BookFile.serializer(), bookFile(SyncedBookmark("one", 1, "laptop")))
        val files =
            object : FileSystem by server {
                override suspend fun delete(path: String) {
                    if (path == stuck) {
                        throw FileSystemException.Unwritable(path, Unwritable.Why.Other)
                    }
                    server.delete(path)
                }
            }
        val phone = device("phone", files)
        phone.marks.bookmark(MOBY, at(0.1), "Call me Ishmael.")

        phone.syncs()

        assertEquals(SyncProblem.Unreadable(3), phone.sync.state.first().problem)
        assertTrue(server.paths.containsAll(listOf(big, locked, stuck)))
        // The book's file the server let go of was replaced.
        assertEquals(2, synced.filesThere().count { it.startsWith(MOBY) })
        assertEquals(2, phone.bookmarks().size)
        assertEquals(emptyList<String>(), phone.bookmarks(TYPEE))
    }

    @Test
    fun `groups too big to sync are said to be, rather than counted as a book`() = runTest {
        val phone = device("phone")
        // A megabyte of name on each of 17 groups: more than a file holds.
        repeat(17) { phone.groups.make("x".repeat(MB) + it, parent = null) }

        phone.syncs()

        assertEquals(SyncProblem.GroupsTooBig, phone.sync.state.first().problem)
        assertEquals(emptyList<String>(), synced.filesThere().filter { it.startsWith(GROUPS) })
    }

    @Test
    fun `a book too big to sync stays as it is there, and it's said each sync`() = runTest {
        val phone = device("phone")
        val tablet = device("tablet")
        phone.marks.bookmark(MOBY, at(0.1), "Call me Ishmael.")
        phone.syncs()
        tablet.syncs()
        val before = synced.filesThere()

        // A megabyte of note on each of 17 highlights: more than a file holds.
        repeat(17) {
            phone.marks.highlight(MOBY, at(it / 20.0), HighlightColour.Sage, "x".repeat(MB))
        }
        phone.syncs()

        assertEquals(SyncProblem.TooBig(1), phone.sync.state.first().problem)
        assertEquals(before, synced.filesThere())

        tablet.now = 2_000L
        tablet.marks.bookmark(MOBY, at(0.5), "Towards thee I roll")
        tablet.syncs()
        phone.syncs()
        server.asked.clear()
        phone.syncs()

        // What changed elsewhere still comes, and with nothing changed since, nothing's read.
        assertEquals(listOf("Call me Ishmael.", "Towards thee I roll"), phone.bookmarks())
        assertEquals(SyncProblem.TooBig(1), phone.sync.state.first().problem)
        assertEquals(emptyList<String>(), server.asked)
        assertEquals(1, synced.filesThere().count { it.startsWith(MOBY) })
        assertEquals(emptyList<String>(), tablet.highlights())
    }

    @Test
    fun `a change the server says no to is said as why, when it says why`() = runTest {
        var why = Unwritable.Why.Other
        val files =
            object : FileSystem by server {
                override suspend fun create(path: String): Sink = throw Unwritable(path, why)
            }
        val phone = device("phone", files)
        phone.marks.bookmark(MOBY, at(0.1), "Call me Ishmael.")

        val said =
            Unwritable.Why.entries.associateWith {
                why = it
                phone.syncs()
                phone.sync.state.first().problem
            }

        val expected =
            mapOf(
                Unwritable.Why.NameTaken to SyncProblem.Unexpected,
                Unwritable.Why.NoSpace to SyncProblem.Full,
                Unwritable.Why.ReadOnly to SyncProblem.ReadOnly,
                Unwritable.Why.FullOrReadOnly to SyncProblem.FullOrReadOnly,
                // A file in use, as one another is deleting is: that's not the folder read-only.
                Unwritable.Why.Other to SyncProblem.Unexpected,
            )
        assertEquals(expected, said)
    }

    @Test
    fun `a folder kendai can look in but not change is read-only, though said as no access`() =
        runTest {
            var refused = ""
            val files =
                object : FileSystem by server {
                    override suspend fun list(path: String): List<Entry> {
                        refuse("list", path)
                        return server.list(path)
                    }

                    override suspend fun makeFolder(path: String) {
                        refuse("make", path)
                        server.makeFolder(path)
                    }

                    override suspend fun create(path: String): Sink {
                        refuse("create", path)
                        return server.create(path)
                    }

                    override suspend fun rename(from: String, to: String): Boolean {
                        refuse("rename", to)
                        return server.rename(from, to)
                    }

                    private fun refuse(call: String, path: String) {
                        if (call == refused) throw FileSystemException.AccessDenied(path)
                    }
                }
            val phone = device("phone", files)
            phone.marks.bookmark(MOBY, at(0.1), "Call me Ishmael.")

            val said =
                listOf("make", "create", "rename", "list").associateWith {
                    refused = it
                    phone.syncs()
                    phone.sync.state.first().problem
                }

            val expected =
                mapOf(
                    "make" to SyncProblem.ReadOnly,
                    "create" to SyncProblem.ReadOnly,
                    "rename" to SyncProblem.ReadOnly,
                    // Kept out of the folder altogether.
                    "list" to SyncProblem.Locked,
                )
            assertEquals(expected, said)
        }

    @Test
    fun `a sync cut short as it wrote leaves nothing in the way of the next`() = runTest {
        var held: String? = null
        val files =
            object : FileSystem by server {
                override suspend fun delete(path: String) {
                    // As an SMB server holds a file open for a while once its connection drops.
                    if (path == held) throw Unwritable(path, Unwritable.Why.Other)
                    server.delete(path)
                }
            }
        val phone = device("phone", files)
        phone.marks.bookmark(MOBY, at(0.1), "Call me Ishmael.")
        server.writeDrops += 10L
        phone.syncs()
        val part = server.paths.single { it.endsWith(".phone.part") }
        held = part

        phone.syncs()

        assertNull(phone.sync.state.first().problem)
        assertEquals(listOf("Call me Ishmael."), synced.bookThere().bookmarks.map { it.excerpt })
        assertTrue(part in server.paths)

        held = null
        phone.syncs()

        assertFalse(part in server.paths)
    }

    @Test
    fun `a sync that fails, out of memory even, leaves the next to run`() = runTest {
        var failing = true
        val files =
            object : FileSystem by server {
                override suspend fun list(path: String): List<Entry> {
                    if (failing) {
                        failing = false
                        throw OutOfMemoryError("A file too big to hold")
                    }
                    return server.list(path)
                }
            }
        val phone = device("phone", files)
        phone.marks.bookmark(MOBY, at(0.1), "Call me Ishmael.")

        phone.syncs()

        assertEquals(SyncProblem.Unexpected, phone.sync.state.first().problem)

        phone.syncs()

        assertNull(phone.sync.state.first().problem)
        assertEquals(1, synced.filesThere().size)
    }

    @Test
    fun `a file that fails part-way through is left alone, and the books after it still sync`() =
        runTest {
            val phone = device("phone")
            val flag = SyncedFlag(1, "laptop")
            val typee = BookFile(SYNC_VERSION, TYPEE, favourite = flag)
            val failing = synced.put(TYPEE, BookFile.serializer(), typee)
            synced.put(OMOO, BookFile.serializer(), BookFile(SYNC_VERSION, OMOO, favourite = flag))
            server.unreadable[failing] = IOException("A disk error")

            phone.syncs()

            assertEquals(SyncProblem.Unreadable(1), phone.sync.state.first().problem)
            assertFalse(phone.favourite(TYPEE))
            assertTrue(phone.favourite(OMOO))
            assertTrue(failing in server.paths)

            // The connection lost as a file's read is the server's, though: the sync stops.
            server.unreadable[failing] = ConnectionLost("The connection dropped")
            phone.syncs()

            assertEquals(SyncProblem.NoAnswer, phone.sync.state.first().problem)
        }

    @Test
    fun `settings that can't be read end that sync alone`() = runTest {
        val failing = AtomicBoolean(false)
        val memory = MemoryStore()
        val store =
            object : DataStore<Preferences> by memory {
                override val data =
                    memory.data.onEach {
                        if (failing.getAndSet(false)) throw IOException("Settings unreadable")
                    }
            }
        val phone = synced.device(this, "phone", store = store)
        phone.syncs()

        failing.set(true)
        phone.sync.syncSoon().await()

        assertEquals(SyncProblem.Unexpected, phone.sync.state.first().problem)

        phone.marks.bookmark(MOBY, at(0.1), "Call me Ishmael.")
        phone.syncs()

        assertNull(phone.sync.state.first().problem)
        assertEquals(1, synced.filesThere().size)
    }
}
