package io.github.frankgrobbelaar.kendai.sync

import io.github.frankgrobbelaar.kendai.files.FileSystem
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
            }
            // The tablet, whose clock is right, says a clock is wrong; the phone's own is ahead.
            assertEquals(SyncProblem.Ahead, tablet.sync.state.first().problem)
            assertNull(phone.sync.state.first().problem)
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
        assertEquals(SyncProblem.Ahead, laptop.sync.state.first().problem)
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
}
