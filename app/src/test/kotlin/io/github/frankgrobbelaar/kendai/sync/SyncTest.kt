package io.github.frankgrobbelaar.kendai.sync

import io.github.frankgrobbelaar.kendai.files.FileSystem
import io.github.frankgrobbelaar.kendai.files.SftpFileSystem
import io.github.frankgrobbelaar.kendai.files.Sink
import io.github.frankgrobbelaar.kendai.files.Source
import io.github.frankgrobbelaar.kendai.files.hostKeyOf
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.library.EditEntity
import io.github.frankgrobbelaar.kendai.library.ReadingStatus
import io.github.frankgrobbelaar.kendai.places.HighlightColour
import io.github.frankgrobbelaar.kendai.servers.Secret
import io.github.frankgrobbelaar.kendai.servers.Secrets
import io.github.frankgrobbelaar.kendai.servers.Server
import java.io.File
import java.nio.file.Files
import java.security.KeyPairGenerator
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.apache.sshd.common.file.virtualfs.VirtualFileSystemFactory
import org.apache.sshd.common.keyprovider.KeyPairProvider
import org.apache.sshd.server.SshServer
import org.apache.sshd.server.auth.password.PasswordAuthenticator
import org.apache.sshd.sftp.server.SftpSubsystemFactory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Two devices, each with its own database, syncing through one folder on a server: what one
 * changes, the other takes, newest first, and nothing is lost on the way.
 */
@RunWith(RobolectricTestRunner::class)
class SyncTest {
    private val synced = SyncDevices()
    private val server = synced.server

    private fun TestScope.device(id: String, files: FileSystem = server) =
        synced.device(this, id, files)

    @After fun closeDevices() = synced.close()

    @Test
    fun `the books open sync first, then the groups, the other books and the devices`() = runTest {
        val tablet = device("tablet")
        for (book in listOf(MOBY, TYPEE, OMOO)) tablet.places.keep(book, at(0.5))
        tablet.groups.make("Sea stories", parent = null)
        tablet.syncs()
        val phone = device("phone")
        phone.open = setOf(OMOO)
        server.opened.clear()

        phone.syncs()

        assertEquals(
            listOf(OMOO, GROUPS, MOBY, TYPEE, DEVICES),
            server.opened.map { (path, _) -> path.substringAfterLast('/').substringBefore('.') },
        )
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun `a sync of many books says how far it's got, and nothing once it's done`() = runTest {
        val tablet = device("tablet")
        repeat(450) { tablet.places.keep("%032x".format(it + 1), at(0.5)) }
        tablet.syncs()
        val phone = device("phone")
        val seen = mutableListOf<SyncProgress>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            phone.sync.state.collect { it.progress?.let(seen::add) }
        }

        phone.syncs()

        // However many of the counts a collector gets to see, they're of 450 and only rise.
        assertTrue(seen.isNotEmpty())
        assertTrue(seen.all { it.total == 450 })
        assertTrue(seen.map { it.done }.zipWithNext().all { (a, b) -> a <= b })
        assertNull(phone.sync.state.first().progress)
    }

    @Test
    fun `what one device changes the other takes, and the other way round`() = runTest {
        val phone = device("phone")
        val tablet = device("tablet")
        phone.places.keep(MOBY, at(0.3))
        phone.marks.bookmark(MOBY, at(0.1), "Call me Ishmael.")
        phone.marks.highlight(MOBY, at(0.2), HighlightColour.Sage, note = "Grand")
        phone.states.mark(listOf(TYPEE), ReadingStatus.Finished)
        phone.states.favour(listOf(MOBY), favourite = true)
        phone.states.hide(listOf(TYPEE))
        phone.edits.save(listOf(EditEntity(MOBY, title = "Moby Dick", kind = BookKind.Book)))
        val sea = phone.groups.make("Sea", parent = null)
        phone.groups.add(sea, listOf(MOBY))

        phone.syncs()
        tablet.syncs()

        assertEquals(listOf("Call me Ishmael."), tablet.bookmarks())
        assertEquals(listOf("Grand"), tablet.highlights())
        assertEquals(ReadingStatus.Finished, tablet.status(TYPEE))
        assertTrue(tablet.favourite(MOBY))
        assertTrue(tablet.hidden(TYPEE))
        assertEquals("Moby Dick", tablet.edit(MOBY)?.title)
        assertEquals(listOf("Sea" to MOBY), tablet.members())
        // Where the phone left the book is the phone's, but the tablet, with none of its own, opens
        // the book there.
        assertEquals(mapOf("phone" to 0.3), tablet.othersPlaces())
        assertNull(tablet.database.places().place(MOBY))
        assertEquals(0.3, tablet.places.of(MOBY)?.locations?.totalProgression)

        tablet.now = 2_000L
        tablet.groups.rename(sea, "The sea")
        tablet.marks.bookmark(MOBY, at(0.5), "Towards thee I roll")
        val grand = tablet.database.marks().highlightList(MOBY).single().id
        tablet.marks.changeHighlight(grand, HighlightColour.Ochre, "Grander")
        tablet.places.keep(MOBY, at(0.6))
        tablet.syncs()
        phone.syncs()

        assertEquals(listOf("The sea"), phone.groupNames())
        assertEquals(listOf("Call me Ishmael.", "Towards thee I roll"), phone.bookmarks())
        assertEquals(listOf("Grander"), phone.highlights())
        assertEquals(mapOf("tablet" to 0.6), phone.othersPlaces())
        assertEquals(0.3, phone.database.places().place(MOBY)?.progression)
        // One file for the groups and one for each book, each as both devices now have it.
        assertEquals(3, synced.filesThere().size)
    }

    @Test
    fun `what's taken away on one device goes on the other`() = runTest {
        val phone = device("phone")
        val tablet = device("tablet")
        phone.places.keep(MOBY, at(0.1))
        phone.marks.bookmark(MOBY, at(0.1), "Call me Ishmael.")
        phone.marks.highlight(MOBY, at(0.2), HighlightColour.Sage, note = "Grand")
        phone.states.mark(listOf(MOBY), ReadingStatus.Finished)
        phone.states.favour(listOf(MOBY), favourite = true)
        phone.states.hide(listOf(TYPEE))
        phone.edits.save(listOf(EditEntity(MOBY, title = "Moby Dick")))
        val sea = phone.groups.make("Sea", parent = null)
        val whales = phone.groups.make("Whales", parent = sea)
        val isles = phone.groups.make("Isles", parent = null)
        phone.groups.add(whales, listOf(MOBY))
        phone.groups.add(isles, listOf(MOBY, TYPEE))
        phone.syncs()
        tablet.syncs()

        phone.now = 2_000L
        phone.marks.remove(phone.database.marks().bookmarkList(MOBY).map { it.id })
        phone.marks.removeHighlight(phone.database.marks().highlightList(MOBY).single().id)
        // Reading on takes the status marked by hand away.
        phone.places.keep(MOBY, at(0.4))
        phone.states.favour(listOf(MOBY), favourite = false)
        phone.states.unhide(TYPEE)
        phone.edits.save(listOf(EditEntity(MOBY)))
        phone.groups.delete(sea, withGroupsInside = true)
        phone.groups.remove(isles, listOf(TYPEE))
        phone.syncs()
        tablet.syncs()

        assertEquals(emptyList<String>(), tablet.bookmarks())
        assertEquals(emptyList<String>(), tablet.highlights())
        assertNull(tablet.status(MOBY))
        assertEquals(false, tablet.favourite(MOBY))
        assertEquals(false, tablet.hidden(TYPEE))
        assertNull(tablet.edit(MOBY))
        assertEquals(listOf("Isles"), tablet.groupNames())
        assertEquals(listOf("Isles" to MOBY), tablet.members())
    }

    @Test
    fun `clearing reading data clears what came before it on every device, not what came after`() =
        runTest {
            val phone = device("phone")
            val tablet = device("tablet")
            tablet.places.keep(MOBY, at(0.2))
            tablet.marks.bookmark(MOBY, at(0.1), "Call me Ishmael.")
            tablet.marks.highlight(MOBY, at(0.2), HighlightColour.Seal, note = "Before")
            tablet.states.mark(listOf(MOBY), ReadingStatus.Finished)
            tablet.syncs()
            phone.syncs()

            phone.now = 2_000L
            phone.readingData.clear(listOf(MOBY))
            tablet.now = 3_000L
            tablet.marks.bookmark(MOBY, at(0.9), "And I only am escaped alone")
            phone.syncs()
            tablet.syncs()
            phone.syncs()

            for (device in listOf(phone, tablet)) {
                assertEquals(listOf("And I only am escaped alone"), device.bookmarks())
                assertEquals(emptyList<String>(), device.highlights())
                assertNull(device.status(MOBY))
            }
            assertNull(tablet.places.of(MOBY))
            assertEquals(emptyMap<String, Double>(), phone.othersPlaces())
        }

    @Test
    fun `the newest change wins, and a tie goes the same way on both devices`() = runTest {
        val phone = device("phone")
        val tablet = device("tablet")
        phone.now = 2_000L
        phone.edits.save(listOf(EditEntity(MOBY, title = "Moby Dick")))
        tablet.now = 3_000L
        tablet.edits.save(listOf(EditEntity(MOBY, title = "The Whale")))
        // At once, to the millisecond: the device whose id comes later wins.
        phone.now = 4_000L
        tablet.now = 4_000L
        phone.edits.save(listOf(EditEntity(TYPEE, title = "Typee, the phone's")))
        tablet.edits.save(listOf(EditEntity(TYPEE, title = "Typee, the tablet's")))

        phone.syncs()
        tablet.syncs()
        phone.syncs()

        for (device in listOf(phone, tablet)) {
            assertEquals("The Whale", device.edit(MOBY)?.title)
            assertEquals("Typee, the tablet's", device.edit(TYPEE)?.title)
        }
    }

    @Test
    fun `a sync with nothing changed reads and writes nothing`() = runTest {
        val phone = device("phone")
        val tablet = device("tablet")
        phone.marks.bookmark(MOBY, at(0.1), "Call me Ishmael.")
        phone.groups.make("Sea", parent = null)
        phone.syncs()
        tablet.syncs()
        phone.syncs()
        val there = synced.filesThere()
        server.asked.clear()
        server.deleted.clear()

        phone.syncs()
        tablet.syncs()

        assertEquals(emptyList<String>(), server.asked)
        assertEquals(emptyList<String>(), server.deleted)
        assertEquals(there, synced.filesThere())

        val before = synced.filesThere().single { it.startsWith(MOBY) }
        phone.now = 2_000L
        phone.marks.bookmark(MOBY, at(0.2), "Some years ago")
        phone.syncs()
        tablet.syncs()

        // The phone takes its change together with the file it left there, which it takes away
        // once its new one is there; the tablet reads the new one alone.
        val after = synced.filesThere().single { it.startsWith(MOBY) }
        assertEquals(listOf(before, after).map { "$FOLDER/kendai/$it" }, server.asked)
        assertEquals(listOf("$FOLDER/kendai/$before"), server.deleted)
        assertEquals(listOf("Call me Ishmael.", "Some years ago"), tablet.bookmarks())
    }

    @Test
    fun `two devices that wrote at once leave two files, which the next sync takes together`() =
        runTest {
            val phone = device("phone")
            val one = bookFile(SyncedBookmark("one", 1, "laptop", excerpt = "One"))
            val two = bookFile(SyncedBookmark("two", 2, "tablet", excerpt = "Two"))
            synced.put(MOBY, BookFile.serializer(), one)
            synced.put(MOBY, BookFile.serializer(), two)

            phone.syncs()

            assertEquals(listOf("One", "Two"), phone.bookmarks())
            val kept = synced.bookThere()
            assertEquals(
                bookFile(*one.bookmarks.toTypedArray(), *two.bookmarks.toTypedArray()),
                kept,
            )
            // Named for what it holds, as written.
            val named = syncNameOf(MOBY, measureOf(BookFile.serializer(), kept).hash)
            assertEquals(setOf(named), synced.filesThere())
        }

    @Test
    fun `groups move inside each other, and two moves that make a loop leave none`() = runTest {
        val phone = device("phone")
        val tablet = device("tablet")
        val sea = phone.groups.make("Sea", parent = null)
        val whales = phone.groups.make("Whales", parent = null)
        val deep = phone.groups.make("Deep", parent = whales)
        phone.syncs()
        tablet.syncs()

        phone.now = 2_000L
        phone.groups.move(sea, parent = deep)
        tablet.now = 3_000L
        tablet.groups.move(whales, parent = sea)
        phone.syncs()
        tablet.syncs()
        phone.syncs()

        for (device in listOf(phone, tablet)) {
            // Whales, moved last, closed the loop: it goes to the top instead.
            assertNull(device.groupOf("Whales").parent)
            assertEquals(whales, device.groupOf("Deep").parent)
            assertEquals(deep, device.groupOf("Sea").parent)
        }
    }

    @Test
    fun `edited details sync, but a cover chosen stays on its device`() = runTest {
        val phone = device("phone")
        val tablet = device("tablet")
        phone.edits.save(listOf(EditEntity(MOBY, author = "Herman Melville", cover = "moby-1")))
        tablet.edits.save(listOf(EditEntity(TYPEE, cover = "typee-1")))
        phone.syncs()
        tablet.syncs()

        assertEquals(EditEntity(MOBY, author = "Herman Melville"), tablet.edit(MOBY)?.details)
        // Only its cover is edited, which stays here: there's nothing to sync.
        assertNull(phone.edit(TYPEE))

        tablet.now = 2_000L
        tablet.edits.save(listOf(EditEntity(TYPEE, title = "Typee", cover = "typee-1")))
        tablet.syncs()
        phone.syncs()

        assertEquals(EditEntity(TYPEE, title = "Typee"), phone.edit(TYPEE)?.details)
        assertEquals("typee-1", tablet.edit(TYPEE)?.cover)
    }

    @Test
    fun `stopping sync leaves what's here and what's there`() = runTest {
        val phone = device("phone")
        phone.marks.bookmark(MOBY, at(0.1), "Call me Ishmael.")
        phone.syncs()

        phone.sync.stop()
        phone.marks.bookmark(MOBY, at(0.2), "Some years ago")
        phone.sync.syncSoon().await()

        assertEquals(SyncState(), phone.sync.state.first())
        assertEquals(listOf("Call me Ishmael.", "Some years ago"), phone.bookmarks())
        assertEquals(1, synced.filesThere().size)
        assertEquals(emptyList<SyncFileEntity>(), phone.database.syncFiles().all())
    }

    @Test
    fun `a book read only on another device opens where it was left, and shows it, until it's read here`() =
        runTest {
            val phone = device("phone")
            val tablet = device("tablet")
            tablet.shelve(MOBY)
            phone.places.keep(MOBY, at(0.2))
            phone.syncs()
            tablet.syncs()

            assertEquals(0.2, tablet.places.of(MOBY)?.locations?.totalProgression)
            assertEquals(0.2 to 1_000L, tablet.shown())

            tablet.now = 2_000L
            tablet.places.keep(MOBY, at(0.5), opening = true)
            phone.now = 3_000L
            phone.places.keep(MOBY, at(0.7))
            phone.syncs()
            tablet.syncs()

            // Read here now, its own place counts: the phone's waits to be offered.
            assertEquals(0.5, tablet.places.of(MOBY)?.locations?.totalProgression)
            assertEquals(0.5 to 2_000L, tablet.shown())
            assertEquals(mapOf("phone" to 0.7), tablet.othersPlaces())
        }

    @Test
    fun `clearing reading data clears every device's, though none of it was this device's`() =
        runTest {
            val phone = device("phone")
            val tablet = device("tablet")
            phone.places.keep(MOBY, at(0.2))
            phone.marks.bookmark(MOBY, at(0.1), "Call me Ishmael.")
            phone.syncs()
            tablet.syncs()

            val tally = tablet.readingData.tallies.first().getValue(MOBY)
            assertEquals(1 to true, tally.bookmarks to tally.placed)

            tablet.now = 2_000L
            tablet.readingData.clear(listOf(MOBY))
            tablet.syncs()
            phone.syncs()

            for (device in listOf(phone, tablet)) {
                assertEquals(emptyList<String>(), device.bookmarks())
                assertNull(device.places.of(MOBY))
                assertNull(device.readingData.tallies.first()[MOBY])
            }
        }

    @Test
    fun `a cover changed alone doesn't make older details beat newer ones`() = runTest {
        val phone = device("phone")
        val tablet = device("tablet")
        phone.edits.save(listOf(EditEntity(MOBY, title = "Moby Dick")))
        phone.syncs()
        tablet.syncs()

        tablet.now = 2_000L
        tablet.edits.save(listOf(EditEntity(MOBY, title = "Moby-Dick")))
        tablet.syncs()
        phone.now = 3_000L
        phone.edits.save(listOf(EditEntity(MOBY, title = "Moby Dick", cover = "moby-3000")))
        phone.syncs()

        assertEquals("Moby-Dick", phone.edit(MOBY)?.title)
        assertEquals("moby-3000", phone.edit(MOBY)?.cover)
    }

    @Test
    fun `syncs asked for while one runs are all answered by one more`() = runTest {
        val phone = device("phone")
        phone.syncs()
        val kendai = "$FOLDER/kendai"
        val before = server.listed.count { it == kendai }

        val first = phone.sync.syncSoon()
        phone.sync.state.first { it.syncing }
        val more = List(3) { phone.sync.syncSoon() }
        (listOf(first) + more).awaitAll()

        assertEquals(before + 2, server.listed.count { it == kendai })
    }

    @Test
    fun `two syncs at once, each part-way through the other, still end in step`() = runTest {
        val waiting = CompletableDeferred<Unit>()
        val writing = CompletableDeferred<Unit>()
        val phoneFiles =
            object : FileSystem by server {
                override suspend fun create(path: String): Sink {
                    if (!waiting.isCompleted) {
                        waiting.complete(Unit)
                        writing.await()
                    }
                    return server.create(path)
                }
            }
        val phone = device("phone", phoneFiles)
        val tablet = device("tablet")
        phone.marks.bookmark(MOBY, at(0.1), "Call me Ishmael.")
        tablet.marks.bookmark(MOBY, at(0.2), "Some years ago")
        tablet.states.favour(listOf(MOBY), favourite = true)

        // The phone reads the folder, then waits to write while the tablet syncs whole.
        phone.sync.syncThrough(FOLDER)
        waiting.await()
        tablet.syncs()
        writing.complete(Unit)
        phone.sync.syncSoon().await()
        tablet.syncs()

        for (device in listOf(phone, tablet)) {
            assertEquals(listOf("Call me Ishmael.", "Some years ago"), device.bookmarks())
            assertTrue(device.favourite(MOBY))
        }
        assertEquals(1, synced.filesThere().count { it.startsWith(MOBY) })
    }

    @Test
    fun `a change made while a sync runs stays, and goes with the next`() = runTest {
        val tablet = device("tablet")
        tablet.marks.bookmark(MOBY, at(0.1), "Call me Ishmael.")
        tablet.syncs()
        lateinit var phone: SyncDevice
        var changing = true
        val phoneFiles =
            object : FileSystem by server {
                override suspend fun open(path: String): Source {
                    if (changing) {
                        changing = false
                        phone.marks.bookmark(MOBY, at(0.2), "Some years ago")
                    }
                    return server.open(path)
                }
            }
        phone = device("phone", phoneFiles)

        phone.syncs()
        tablet.syncs()

        assertEquals(listOf("Call me Ishmael.", "Some years ago"), phone.bookmarks())
        assertEquals(listOf("Call me Ishmael."), tablet.bookmarks())

        phone.syncs()
        tablet.syncs()

        assertEquals(listOf("Call me Ishmael.", "Some years ago"), tablet.bookmarks())
    }

    @Test
    fun `a file of a few megabytes syncs both ways, read and written a megabyte at a time`() =
        runTest {
            var writes = 0
            val files =
                object : FileSystem by server {
                    override suspend fun create(path: String): Sink {
                        val sink = server.create(path)
                        return object : Sink by sink {
                            override fun write(from: ByteArray, at: Int, length: Int) {
                                writes++
                                sink.write(from, at, length)
                            }
                        }
                    }
                }
            val phone = device("phone", files)
            val tablet = device("tablet", files)
            // A megabyte of note on each of five highlights.
            val notes = (1..5).map { "$it".repeat(MB) }
            notes.forEachIndexed { i, note ->
                phone.marks.highlight(MOBY, at(i / 10.0), HighlightColour.Sage, note)
            }
            phone.syncs()

            val size = server.bytesOf("$FOLDER/kendai/${synced.filesThere().single()}")!!.size
            assertTrue(size.toLong() in 5L * MB..LARGEST)
            assertTrue(writes > 1)

            tablet.syncs()
            tablet.marks.bookmark(MOBY, at(0.5), "Towards thee I roll")
            tablet.syncs()
            phone.syncs()

            for (device in listOf(phone, tablet)) {
                assertEquals(notes, device.highlights().sorted())
                assertEquals(listOf("Towards thee I roll"), device.bookmarks())
            }
            val books = server.opened.filter { MOBY in it.first }
            assertTrue(books.isNotEmpty() && books.all { it.second.reads > 1 })
            assertEquals(1, synced.filesThere().size)
        }

    @Test
    fun `two devices keep in step through a real SFTP server`() = runTest {
        val root = Files.createTempDirectory("sftp").toFile()
        File(root, FOLDER.removePrefix("/")).mkdir()
        val keys = KeyPairGenerator.getInstance("EC").apply { initialize(EC_BITS) }.genKeyPair()
        // Made afresh for each run, so it's never written down.
        val password = UUID.randomUUID().toString()
        val sshd =
            SshServer.setUpDefaultServer().apply {
                host = "127.0.0.1"
                port = 0
                keyPairProvider = KeyPairProvider.wrap(keys)
                passwordAuthenticator = PasswordAuthenticator { user, typed, _ ->
                    user == "sam" && typed == password
                }
                subsystemFactories = listOf(SftpSubsystemFactory())
                fileSystemFactory = VirtualFileSystemFactory(root.toPath())
                start()
            }
        val secrets =
            object : Secrets {
                override suspend fun read(serverId: String) = Secret(password = password)

                override suspend fun write(serverId: String, secret: Secret) = Unit

                override suspend fun forget(serverId: String) = Unit
            }
        val home =
            Server(
                id = "home",
                name = "Home",
                kind = Server.Kind.Sftp,
                host = "127.0.0.1",
                port = sshd.port,
                username = "sam",
                trustedKey = hostKeyOf(keys.public),
            )
        val phoneFiles = SftpFileSystem(home, secrets)
        val tabletFiles = SftpFileSystem(home, secrets)
        try {
            val phone = device("phone", phoneFiles)
            val tablet = device("tablet", tabletFiles)
            phone.marks.bookmark(MOBY, at(0.1), "Call me Ishmael.")
            // Notes making the file megabytes long: written, and read, in many requests.
            val notes = (1..3).map { "$it".repeat(MB) }
            notes.forEachIndexed { i, note ->
                phone.marks.highlight(MOBY, at(0.2 + i / 10.0), HighlightColour.Sage, note)
            }
            phone.syncs()
            tablet.states.mark(listOf(MOBY), ReadingStatus.Finished)
            tablet.syncs()
            phone.syncs()

            assertEquals(listOf("Call me Ishmael."), tablet.bookmarks())
            assertEquals(notes, tablet.highlights().sorted())
            assertEquals(ReadingStatus.Finished, phone.status(MOBY))
            // The book's one file, made whole under its own name, and nothing half-written.
            val there = File(root, "Books/kendai").list().orEmpty().toList()
            assertEquals(1, there.count { it.startsWith(MOBY) })
            assertTrue(there.none { it.endsWith(".part") })
        } finally {
            phoneFiles.close()
            tabletFiles.close()
            sshd.stop(true)
            root.deleteRecursively()
        }
    }

    private companion object {
        const val EC_BITS = 256
    }
}
