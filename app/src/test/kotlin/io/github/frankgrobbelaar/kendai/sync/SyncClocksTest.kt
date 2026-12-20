package io.github.frankgrobbelaar.kendai.sync

import io.github.frankgrobbelaar.kendai.files.FileSystem
import io.github.frankgrobbelaar.kendai.files.FileSystemException.Unwritable
import io.github.frankgrobbelaar.kendai.files.Sink
import io.github.frankgrobbelaar.kendai.library.ReadingStatus
import kotlinx.coroutines.flow.first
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
 * Devices whose clocks disagree, set back, behind or far ahead, still keep every change made after
 * what it replaces.
 */
@RunWith(RobolectricTestRunner::class)
class SyncClocksTest {
    private val synced = SyncDevices()
    private val server = synced.server

    private fun TestScope.device(id: String, files: FileSystem = server) =
        synced.device(this, id, files)

    @After fun closeDevices() = synced.close()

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
    fun `what a clock far ahead dated stays so, and what's changed after it elsewhere wins`() =
        runTest {
            val phone = device("phone")
            val tablet = device("tablet")
            phone.now = 3 * DAY
            phone.readingData.clear(listOf(MOBY))
            phone.states.mark(listOf(MOBY), ReadingStatus.Finished)
            phone.states.favour(listOf(MOBY), favourite = true)
            phone.syncs()
            tablet.syncs()

            // The tablet, whose clock is right, says a clock is wrong; the phone's own is ahead.
            assertTrue(tablet.sync.state.first().ahead)
            assertFalse(phone.sync.state.first().ahead)
            tablet.sync.saidAhead()

            tablet.marks.bookmark(MOBY, at(0.5), "Towards thee I roll")
            tablet.states.mark(listOf(MOBY), ReadingStatus.Reading)
            tablet.states.favour(listOf(MOBY), favourite = false)
            tablet.syncs()
            phone.syncs()
            tablet.now = 2_000L
            tablet.syncs()
            phone.syncs()

            for (device in listOf(phone, tablet)) {
                assertEquals(listOf("Towards thee I roll"), device.bookmarks())
                assertEquals(ReadingStatus.Reading, device.status(MOBY))
                assertFalse(device.favourite(MOBY))
                // Said as it came, and not again for what's changed after it.
                assertNull(device.sync.state.first().problem)
                assertFalse(device.sync.state.first().ahead)
            }
        }

    @Test
    fun `a device whose clock was far ahead takes what's changed after it elsewhere`() = runTest {
        val laptop = device("laptop")
        val tablet = device("tablet")
        laptop.now = 3 * DAY
        laptop.marks.bookmark(MOBY, at(0.1), "Call me Ishmael.")
        laptop.states.mark(listOf(MOBY), ReadingStatus.Finished)
        laptop.states.favour(listOf(MOBY), favourite = true)
        laptop.syncs()
        tablet.syncs()
        assertTrue(tablet.sync.state.first().ahead)
        tablet.sync.saidAhead()

        // The laptop's clock is put right, and the tablet changes what the laptop did.
        laptop.now = 2_000L
        tablet.marks.remove(tablet.database.marks().bookmarkList(MOBY).map { it.id })
        tablet.states.mark(listOf(MOBY), ReadingStatus.Reading)
        tablet.states.favour(listOf(MOBY), favourite = false)
        tablet.syncs()
        laptop.syncs()
        tablet.syncs()

        for (device in listOf(laptop, tablet)) {
            assertEquals(emptyList<String>(), device.bookmarks())
            assertEquals(ReadingStatus.Reading, device.status(MOBY))
            assertFalse(device.favourite(MOBY))
        }
        assertEquals(ReadingStatus.Reading, synced.bookThere().status?.status)
        // What's dated ahead of the laptop's clock now came after what it dated so itself.
        assertFalse(laptop.sync.state.first().ahead)
        assertFalse(tablet.sync.state.first().ahead)
    }

    @Test
    fun `changes that came dated far ahead are said till they have been, whatever syncs after`() =
        runTest {
            var readOnly = true
            val files =
                object : FileSystem by server {
                    override suspend fun create(path: String): Sink =
                        if (readOnly) throw Unwritable(path, Unwritable.Why.ReadOnly)
                        else server.create(path)
                }
            val laptop = device("laptop")
            val phone = device("phone", files)
            laptop.now = 3 * DAY
            laptop.states.mark(listOf(MOBY), ReadingStatus.Finished)
            laptop.syncs()
            phone.marks.bookmark(MOBY, at(0.1), "Call me Ishmael.")

            // What came is kept, then the sync fails as it writes, and the next fails too.
            phone.syncs()
            phone.syncs()

            assertEquals(ReadingStatus.Finished, phone.status(MOBY))
            assertEquals(SyncProblem.ReadOnly, phone.sync.state.first().problem)
            assertTrue(phone.sync.state.first().ahead)

            // A file it can't read, said first at every sync, doesn't hide it either.
            readOnly = false
            server.put("$FOLDER/kendai/$TYPEE.0123456789abcdef.json", "{not json".toByteArray())
            phone.syncs()

            assertEquals(SyncProblem.Unreadable(1), phone.sync.state.first().problem)
            assertTrue(phone.sync.state.first().ahead)

            // Once Settings › Sync has said it, it's said no more.
            phone.sync.saidAhead()
            phone.syncs()

            assertFalse(phone.sync.state.first().ahead)
        }

    @Test
    fun `a place read on from another device's comes after it, though the clock is a year behind`() =
        runTest {
            val tablet = device("tablet")
            val reader = device("reader")
            val phone = device("phone")
            tablet.now = 400 * DAY
            phone.now = 400 * DAY
            reader.now = 35 * DAY
            tablet.places.keep(MOBY, at(0.3))
            tablet.syncs()

            // The e-reader reads on from where the tablet left the book.
            reader.syncs()
            reader.places.keep(MOBY, at(0.6))
            reader.syncs()
            phone.syncs()

            assertEquals(0.6, phone.database.places().placeAnywhere(MOBY)?.progression)

            reader.places.keep(MOBY, at(0.7))
            reader.syncs()
            phone.syncs()

            assertEquals(0.7, phone.database.places().placeAnywhere(MOBY)?.progression)
        }

    @Test
    fun `a place read on from one a clock far ahead kept comes after it`() = runTest {
        val laptop = device("laptop")
        val tablet = device("tablet")
        val phone = device("phone")
        laptop.now = 3 * DAY
        laptop.places.keep(MOBY, at(0.3))
        laptop.now = 2_000L
        laptop.places.keep(MOBY, at(0.4))
        laptop.syncs()

        // Put right, the laptop's clock still left its places days ahead: the tablet reads on.
        tablet.syncs()
        tablet.places.keep(MOBY, at(0.5))
        tablet.syncs()
        phone.syncs()

        assertEquals(0.5, phone.database.places().placeAnywhere(MOBY)?.progression)
    }

    @Test
    fun `a file dated past 2100, as one made to win forever is, is left alone, and said`() =
        runTest {
            val phone = device("phone")
            val forever = SyncedStatus(Long.MAX_VALUE, "laptop", status = ReadingStatus.Finished)
            val wins =
                synced.put(
                    MOBY,
                    BookFile.serializer(),
                    BookFile(SYNC_VERSION, MOBY, status = forever),
                )
            val loop =
                listOf(
                    SyncedGroup("a", LATEST_STAMP + 1, "laptop", name = "A", parent = "b"),
                    SyncedGroup("b", LATEST_STAMP + 1, "laptop", name = "B", parent = "a"),
                )
            val looped =
                synced.put(GROUPS, GroupsFile.serializer(), GroupsFile(SYNC_VERSION, groups = loop))
            val last = BookFile(SYNC_VERSION, TYPEE, favourite = SyncedFlag(LATEST_STAMP, "laptop"))
            synced.put(TYPEE, BookFile.serializer(), last)
            phone.states.mark(listOf(MOBY), ReadingStatus.Reading)

            phone.syncs()

            assertEquals(SyncProblem.Unreadable(2), phone.sync.state.first().problem)
            assertTrue(server.paths.containsAll(listOf(wins, looped)))
            assertEquals(ReadingStatus.Reading, phone.status(MOBY))
            assertEquals(emptyList<String>(), phone.groupNames())
            // Dated as 2100 starts, it's taken.
            assertTrue(phone.favourite(TYPEE))
        }

    @Test
    fun `changes here dated past 2100 aren't written, nor what they'd replace taken away`() =
        runTest {
            val phone = device("phone")
            val bookmark = SyncedBookmark("b", 1_000L, "laptop", excerpt = "Call me Ishmael.")
            val there = synced.put(MOBY, BookFile.serializer(), bookFile(bookmark))
            // The phone's clock is set past 2100.
            phone.now = LATEST_STAMP + DAY
            phone.states.mark(listOf(MOBY), ReadingStatus.Finished)

            phone.syncs()

            assertEquals(SyncProblem.TooLate, phone.sync.state.first().problem)
            assertEquals(listOf("Call me Ishmael."), phone.bookmarks())
            assertEquals(setOf(there.substringAfterLast('/')), synced.filesThere())

            phone.syncs()

            assertEquals(SyncProblem.TooLate, phone.sync.state.first().problem)
            assertEquals(setOf(there.substringAfterLast('/')), synced.filesThere())
        }

    @Test
    fun `a book read after one a clock far ahead read elsewhere comes first, and stays so`() =
        runTest {
            val laptop = device("laptop")
            val phone = device("phone")
            phone.shelve(MOBY)
            phone.shelve(TYPEE, "Typee")
            laptop.now = 300 * DAY
            laptop.places.keep(MOBY, at(0.3))
            laptop.syncs()
            phone.now = 2_000L
            phone.syncs()

            phone.now = 3_000L
            phone.places.keep(TYPEE, at(0.1))
            // Moby-Dick's file changes again, its place as it was.
            laptop.marks.bookmark(MOBY, at(0.3), "Call me Ishmael.")
            laptop.syncs()
            phone.now = 4_000L
            phone.syncs()

            assertEquals(2_000L, phone.shown(MOBY).second)
            assertEquals(3_000L, phone.shown(TYPEE).second)
        }

    @Test
    fun `a book read once a clock that was far ahead is put back comes first`() = runTest {
        val phone = device("phone")
        phone.shelve(MOBY)
        phone.shelve(TYPEE, "Typee")
        phone.now = 300 * DAY
        phone.places.keep(MOBY, at(0.3))
        phone.states.mark(listOf(MOBY), ReadingStatus.Finished)

        phone.now = 2_000L
        phone.places.keep(TYPEE, at(0.1))

        // Read, then marked, which came after it, as it did.
        assertEquals(1_998L, phone.shown(MOBY).second)
        assertEquals(2_000L, phone.shown(TYPEE).second)
        val marked = phone.database.syncedBooks().statuses(listOf(MOBY)).single()
        assertEquals(1_999L, marked.seenAt)
    }

    @Test
    fun `books read while a clock was far ahead keep their order once it's put back`() = runTest {
        val phone = device("phone")
        phone.shelve(MOBY)
        phone.shelve(TYPEE, "Typee")
        phone.shelve(OMOO, "Omoo")
        phone.places.keep(OMOO, at(0.1))
        phone.now = 300 * DAY
        phone.places.keep(MOBY, at(0.3))
        phone.now = 300 * DAY + HOUR
        phone.places.keep(TYPEE, at(0.2))
        phone.now = 300 * DAY + 2 * HOUR
        phone.states.mark(listOf(TYPEE), ReadingStatus.Finished)

        phone.now = 10 * DAY
        phone.states.mark(listOf(OMOO), ReadingStatus.Finished)

        // Just after Omoo was read, an hour apart, as they were read; then Omoo marked.
        assertEquals(1_001L, phone.shown(MOBY).second)
        assertEquals(1_001L + HOUR, phone.shown(TYPEE).second)
        val marked = phone.database.syncedBooks().statuses(listOf(TYPEE, OMOO))
        assertEquals(
            listOf(1_001L + 2 * HOUR, 10 * DAY),
            marked.sortedBy { it.fingerprint }.map { it.seenAt },
        )
    }

    @Test
    fun `books read over longer than a clock was put back by stay after the book read before`() =
        runTest {
            val phone = device("phone")
            phone.shelve(MOBY)
            phone.shelve(TYPEE, "Typee")
            phone.shelve(OMOO, "Omoo")
            phone.places.keep(OMOO, at(0.1))
            phone.now = 300 * DAY
            phone.places.keep(MOBY, at(0.3))
            phone.now = 300 * DAY + 10 * HOUR
            phone.places.keep(TYPEE, at(0.2))

            // Put back to an hour after Omoo was read: less than the ten between the others.
            phone.now = 1_000L + HOUR
            phone.states.mark(listOf(OMOO), ReadingStatus.Finished)

            // Between them, in the order they were read, closer together.
            assertEquals(1_000L, phone.shown(OMOO).second)
            assertEquals(1_001L, phone.shown(MOBY).second)
            assertEquals(1_000L + HOUR - 1, phone.shown(TYPEE).second)
            val marked = phone.database.syncedBooks().statuses(listOf(OMOO)).single()
            assertEquals(1_000L + HOUR, marked.seenAt)
        }

    @Test
    fun `a book read elsewhere after a clock far ahead is put back comes before those it read`() =
        runTest {
            val laptop = device("laptop")
            val phone = device("phone")
            phone.shelve(MOBY)
            phone.shelve(TYPEE, "Typee")
            phone.shelve(OMOO, "Omoo")
            phone.places.keep(OMOO, at(0.1))
            phone.now = 300 * DAY
            phone.places.keep(MOBY, at(0.3))
            phone.now = 300 * DAY + HOUR
            phone.places.keep(TYPEE, at(0.2))

            phone.now = 10 * DAY
            laptop.now = 10 * DAY - MINUTE
            laptop.places.keep(TYPHOON, at(0.4))
            laptop.syncs()
            phone.shelve(TYPHOON, "Typhoon")
            phone.syncs()

            assertEquals(10 * DAY - MINUTE, phone.shown(TYPHOON).second)
            assertEquals(1_001L + HOUR, phone.shown(TYPEE).second)
            assertEquals(1_001L, phone.shown(MOBY).second)
        }

    @Test
    fun `where this device left a book stays its own, whatever a file says of it`() = runTest {
        val phone = device("phone")
        phone.places.keep(MOBY, at(0.2))
        val later = SyncedPlace("phone", 2_000L, "{}", 0.9)
        synced.put(
            MOBY,
            BookFile.serializer(),
            BookFile(SYNC_VERSION, MOBY, places = listOf(later)),
        )

        phone.syncs()

        assertEquals(0.2, phone.database.places().place(MOBY)?.progression)
        assertEquals(listOf(0.2), synced.bookThere().places.map { it.progression })
    }

    private companion object {
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE

        /** A fourth book, Typhoon. */
        const val TYPHOON = "0000000000000000000000000000000d"
    }
}
