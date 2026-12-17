package io.github.frankgrobbelaar.kendai.sync

import androidx.room.Room
import io.github.frankgrobbelaar.kendai.MemoryStore
import io.github.frankgrobbelaar.kendai.books.OpenBooks
import io.github.frankgrobbelaar.kendai.files.Entry
import io.github.frankgrobbelaar.kendai.files.FakeServer
import io.github.frankgrobbelaar.kendai.files.FileSystem
import io.github.frankgrobbelaar.kendai.files.FileSystemException
import io.github.frankgrobbelaar.kendai.files.FileSystemException.Unwritable
import io.github.frankgrobbelaar.kendai.files.SftpFileSystem
import io.github.frankgrobbelaar.kendai.files.Sink
import io.github.frankgrobbelaar.kendai.files.Source
import io.github.frankgrobbelaar.kendai.files.hostKeyOf
import io.github.frankgrobbelaar.kendai.library.BookEntity
import io.github.frankgrobbelaar.kendai.library.BookFormat.Epub
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.library.BookStates
import io.github.frankgrobbelaar.kendai.library.CopyEntity
import io.github.frankgrobbelaar.kendai.library.Covers
import io.github.frankgrobbelaar.kendai.library.EditEntity
import io.github.frankgrobbelaar.kendai.library.Edits
import io.github.frankgrobbelaar.kendai.library.FolderEntity
import io.github.frankgrobbelaar.kendai.library.Groups
import io.github.frankgrobbelaar.kendai.library.LibraryDatabase
import io.github.frankgrobbelaar.kendai.library.ReadingStatus
import io.github.frankgrobbelaar.kendai.places.HighlightColour
import io.github.frankgrobbelaar.kendai.places.Marks
import io.github.frankgrobbelaar.kendai.places.Places
import io.github.frankgrobbelaar.kendai.places.ReadingData
import io.github.frankgrobbelaar.kendai.servers.Secret
import io.github.frankgrobbelaar.kendai.servers.Secrets
import io.github.frankgrobbelaar.kendai.servers.Server
import java.io.File
import java.nio.file.Files
import java.security.KeyPairGenerator
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.KSerializer
import org.apache.sshd.common.file.virtualfs.VirtualFileSystemFactory
import org.apache.sshd.common.keyprovider.KeyPairProvider
import org.apache.sshd.server.SshServer
import org.apache.sshd.server.auth.password.PasswordAuthenticator
import org.apache.sshd.sftp.server.SftpSubsystemFactory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Two devices, each with its own database, syncing through one folder on a server: what one
 * changes, the other takes, newest first, and nothing is lost on the way.
 */
@RunWith(RobolectricTestRunner::class)
class SyncTest {
    private val server = FakeServer().apply { folder(FOLDER) }
    private val devices = mutableListOf<Device>()
    private val covers = Files.createTempDirectory("covers").toFile()

    /** A device with its own database and clock, syncing through the folder on [files]. */
    private inner class Device(val id: String, scope: TestScope, files: FileSystem) {
        var now = 1_000L
        private var ids = 0
        private val clock = { now }
        val database =
            Room.inMemoryDatabaseBuilder(
                    RuntimeEnvironment.getApplication(),
                    LibraryDatabase::class.java,
                )
                .allowMainThreadQueries()
                .build()
        val places = Places(database.places(), clock = clock)
        val marks = Marks(database.marks(), clock = clock, newId = { "$id-${++ids}" })
        val states = BookStates(database.states(), clock = clock)
        val edits = Edits(database.edits(), Covers(File(covers, id)), clock = clock)
        val groups = Groups(database.groups(), newId = { "$id-${++ids}" }, clock = clock)
        val readingData = ReadingData(database.readingData(), OpenBooks(), clock = clock)
        val sync =
            Sync(
                SyncSettings(MemoryStore(), newId = { id }),
                database,
                files,
                scope.backgroundScope,
                io = StandardTestDispatcher(scope.testScheduler),
                clock = clock,
            )

        suspend fun syncs() {
            if (sync.state.first().folder == null) sync.syncThrough(FOLDER)
            sync.syncSoon().await()
        }

        suspend fun bookmarks(book: String = MOBY) =
            database.marks().bookmarkList(book).map { it.excerpt }.sorted()

        suspend fun highlights(book: String = MOBY) =
            database.marks().highlightList(book).filterNot { it.removed }.map { it.note }

        suspend fun status(book: String) =
            database.syncedBooks().statuses(listOf(book)).singleOrNull()?.status

        suspend fun favourite(book: String) =
            database.syncedBooks().favourites(listOf(book)).isNotEmpty()

        suspend fun hidden(book: String) = database.syncedBooks().hidden(listOf(book)).isNotEmpty()

        suspend fun edit(book: String) = database.edits().editsOf(listOf(book)).singleOrNull()

        suspend fun groupNames() = database.groups().groups().first().map { it.name }.sorted()

        suspend fun groupOf(name: String) =
            database.groups().groups().first().single { it.name == name }

        /** Which books are in which groups, by the groups' names. */
        suspend fun members(): List<Pair<String, String>> {
            val names = database.groups().groups().first().associate { it.id to it.name }
            return database.groups().members().first().map {
                names.getValue(it.groupId) to it.fingerprint
            }
        }

        /** Where the other devices left [book], by their ids. */
        suspend fun othersPlaces(book: String = MOBY) =
            database.syncedBooks().devicePlaces(listOf(book)).associate {
                it.device to it.progression
            }

        /** Puts the book [fingerprint] in the library, with a file in its folder. */
        suspend fun shelve(fingerprint: String) {
            val library = database.library()
            library.changeFolders(gone = emptyList(), added = listOf(FolderEntity(FOLDER, 1)))
            library.putBook(
                BookEntity(
                    fingerprint,
                    "Moby-Dick",
                    "",
                    "",
                    null,
                    Epub,
                    BookKind.Book,
                    1,
                    1,
                    false,
                    "",
                ),
                authors = emptyList(),
            )
            library.putCopy(CopyEntity("$FOLDER/Moby-Dick.epub", fingerprint, FOLDER, 1, 1))
        }

        /** How far through the library says [book] is, and when it was read so far. */
        suspend fun shown(book: String = MOBY): Pair<Double?, Long?> {
            val shown = database.library().books().first().single { it.book.fingerprint == book }
            return shown.progression to shown.readAt
        }
    }

    private fun TestScope.device(id: String, files: FileSystem = server) =
        Device(id, this, files).also { devices += it }

    @After
    fun closeDatabases() {
        devices.forEach { it.database.close() }
        covers.deleteRecursively()
    }

    /** The files in the kendai folder, by name. */
    private fun filesThere() =
        server.paths
            .filter { it.startsWith("$FOLDER/kendai/") }
            .map { it.removePrefix("$FOLDER/kendai/") }
            .toSet()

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
        assertEquals(3, filesThere().size)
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
        assertEquals(SyncState(FOLDER, lastSynced = 5_000L), phone.sync.state.first())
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
        val there = filesThere()
        server.asked.clear()
        server.deleted.clear()

        phone.syncs()
        tablet.syncs()

        assertEquals(emptyList<String>(), server.asked)
        assertEquals(emptyList<String>(), server.deleted)
        assertEquals(there, filesThere())

        val before = filesThere().single { it.startsWith(MOBY) }
        phone.now = 2_000L
        phone.marks.bookmark(MOBY, at(0.2), "Some years ago")
        phone.syncs()
        tablet.syncs()

        // The phone takes its change together with the file it left there, which it takes away
        // once its new one is there; the tablet reads the new one alone.
        val after = filesThere().single { it.startsWith(MOBY) }
        assertEquals(listOf(before, after).map { "$FOLDER/kendai/$it" }, server.asked)
        assertEquals(listOf("$FOLDER/kendai/$before"), server.deleted)
        assertEquals(listOf("Call me Ishmael.", "Some years ago"), tablet.bookmarks())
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
        assertEquals(1, filesThere().count { it.startsWith(MOBY) })

        server.remove(newer)
        phone.syncs()

        assertEquals(SyncProblem.Unreadable(1), phone.sync.state.first().problem)
        assertTrue(broken in server.paths)
    }

    @Test
    fun `two devices that wrote at once leave two files, which the next sync takes together`() =
        runTest {
            val phone = device("phone")
            val one = bookFile(SyncedBookmark("one", 1, "laptop", excerpt = "One"))
            val two = bookFile(SyncedBookmark("two", 2, "tablet", excerpt = "Two"))
            for (file in listOf(one, two)) {
                val bytes = bytesOf(BookFile.serializer(), file)
                server.put("$FOLDER/kendai/${syncNameOf(MOBY, bytes)}", bytes)
            }

            phone.syncs()

            assertEquals(listOf("One", "Two"), phone.bookmarks())
            val left = filesThere().single()
            val kept = server.bytesOf("$FOLDER/kendai/$left")!!
            assertEquals(
                Read.Fine(bookFile(*one.bookmarks.toTypedArray(), *two.bookmarks.toTypedArray())),
                readOf(BookFile.serializer(), kept),
            )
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
    fun `a sync cut short leaves no file half-written, and clears what it left next time`() =
        runTest {
            val phone = device("phone")
            phone.marks.bookmark(MOBY, at(0.1), "Call me Ishmael.")
            server.writeDrops += 10L

            phone.syncs()

            assertEquals(SyncProblem.NoAnswer, phone.sync.state.first().problem)
            assertEquals(listOf(true), filesThere().map { it.endsWith(".phone.part") })

            phone.syncs()

            assertNull(phone.sync.state.first().problem)
            assertEquals(1, filesThere().size)
            assertTrue(filesThere().single().startsWith(MOBY))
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
        assertEquals(1, filesThere().size)
        assertEquals(emptyList<SyncFileEntity>(), phone.database.syncFiles().all())
    }

    private fun bookFile(vararg bookmarks: SyncedBookmark) =
        BookFile(SYNC_VERSION, MOBY, bookmarks = bookmarks.sortedBy { it.id })

    /** Puts [file] in the kendai folder as the file of [key], as another device would. */
    private fun <T> put(key: String, serializer: KSerializer<T>, file: T): String {
        val bytes = bytesOf(serializer, file)
        return "$FOLDER/kendai/${syncNameOf(key, bytes)}".also { server.put(it, bytes) }
    }

    /** What the one file of [key] in the kendai folder holds. */
    private fun bookThere(key: String = MOBY): BookFile {
        val name = filesThere().single { it.startsWith(key) }
        val read = readOf(BookFile.serializer(), server.bytesOf("$FOLDER/kendai/$name")!!)
        return (read as Read.Fine).file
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
    fun `a clock set back, or one behind, still lets what's changed since win`() = runTest {
        val phone = device("phone")
        val tablet = device("tablet")
        phone.now = 5_000L
        phone.places.keep(MOBY, at(0.2))
        phone.states.hide(listOf(TYPEE))
        phone.syncs()
        tablet.syncs()

        // The phone's clock is set back, and the tablet's was behind all along.
        phone.now = 1_000L
        phone.places.keep(MOBY, at(0.4))
        tablet.states.unhide(TYPEE)
        phone.syncs()
        tablet.syncs()
        phone.syncs()

        assertEquals(mapOf("phone" to 0.4), tablet.othersPlaces())
        assertFalse(phone.hidden(TYPEE))
        assertFalse(tablet.hidden(TYPEE))
    }

    @Test
    fun `what's dated far ahead is taken as changed a day from now, and said`() = runTest {
        val phone = device("phone")
        val forever = SyncedStatus(Long.MAX_VALUE, "laptop", status = ReadingStatus.Finished)
        put(MOBY, BookFile.serializer(), BookFile(SYNC_VERSION, MOBY, status = forever))
        val loop =
            listOf(
                SyncedGroup("a", Long.MAX_VALUE, "laptop", name = "A", parent = "b"),
                SyncedGroup("b", Long.MAX_VALUE, "laptop", name = "B", parent = "a"),
            )
        put(GROUPS, GroupsFile.serializer(), GroupsFile(SYNC_VERSION, groups = loop))

        phone.syncs()

        assertEquals(SyncProblem.Ahead(2), phone.sync.state.first().problem)
        val day = 24L * 60 * 60 * 1000
        assertEquals(
            1_000L + day,
            phone.database.syncedBooks().statuses(listOf(MOBY)).single().setAt,
        )
        // A loop of groups so dated still leaves none.
        assertNull(phone.groupOf("B").parent)
        assertEquals("b", phone.groupOf("A").parent)

        phone.states.mark(listOf(MOBY), ReadingStatus.Reading)
        phone.syncs()

        // Marked again here, after it, it's newer.
        assertEquals(ReadingStatus.Reading, phone.status(MOBY))
        assertEquals(ReadingStatus.Reading, bookThere().status?.status)
        assertNull(phone.sync.state.first().problem)
    }

    @Test
    fun `where this device left a book stays its own, whatever a file says of it`() = runTest {
        val phone = device("phone")
        phone.places.keep(MOBY, at(0.2))
        val later = SyncedPlace("phone", 2_000L, "{}", 0.9)
        put(MOBY, BookFile.serializer(), BookFile(SYNC_VERSION, MOBY, places = listOf(later)))

        phone.syncs()

        assertEquals(0.2, phone.database.places().place(MOBY)?.progression)
        assertEquals(listOf(0.2), bookThere().places.map { it.progression })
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
    fun `files too big, or the server won't let go, are left alone, and the rest sync`() = runTest {
        val big = "$FOLDER/kendai/$TYPEE.0123456789abcdef.json"
        server.put(big, ByteArray(5 * 1024 * 1024) { ' '.code.toByte() })
        val omoo = BookFile(SYNC_VERSION, OMOO, favourite = SyncedFlag(1, "laptop"))
        val locked = put(OMOO, BookFile.serializer(), omoo)
        server.unreadable[locked] = FileSystemException.AccessDenied(locked)
        val stuck = put(MOBY, BookFile.serializer(), bookFile(SyncedBookmark("one", 1, "laptop")))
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
        assertEquals(2, filesThere().count { it.startsWith(MOBY) })
        assertEquals(2, phone.bookmarks().size)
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
        assertEquals(1, filesThere().size)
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
        assertEquals(1, filesThere().count { it.startsWith(MOBY) })
    }

    @Test
    fun `a change made while a sync runs stays, and goes with the next`() = runTest {
        val tablet = device("tablet")
        tablet.marks.bookmark(MOBY, at(0.1), "Call me Ishmael.")
        tablet.syncs()
        lateinit var phone: Device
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
            phone.syncs()
            tablet.states.mark(listOf(MOBY), ReadingStatus.Finished)
            tablet.syncs()
            phone.syncs()

            assertEquals(listOf("Call me Ishmael."), tablet.bookmarks())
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

    private fun at(through: Double) =
        Locator(
            href = Url("OEBPS/ch1.xhtml")!!,
            mediaType = MediaType.XHTML,
            locations = Locator.Locations(progression = through, totalProgression = through),
        )

    private companion object {
        const val FOLDER = "/Books"
        const val EC_BITS = 256
        const val MOBY = "0000000000000000000000000000000a"
        const val TYPEE = "0000000000000000000000000000000b"
        const val OMOO = "0000000000000000000000000000000c"
    }
}
