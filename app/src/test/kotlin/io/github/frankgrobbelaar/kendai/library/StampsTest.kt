package io.github.frankgrobbelaar.kendai.library

import androidx.room.Room
import io.github.frankgrobbelaar.kendai.books.OpenBooks
import io.github.frankgrobbelaar.kendai.places.DevicePlaceEntity
import io.github.frankgrobbelaar.kendai.places.HighlightColour
import io.github.frankgrobbelaar.kendai.places.Marks
import io.github.frankgrobbelaar.kendai.places.Places
import io.github.frankgrobbelaar.kendai.places.ReadingData
import java.nio.file.Files
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Each change kendai makes is stamped after what it replaces, as sync keeps the latest: whatever
 * this device's clock says, and however far ahead another device's ran.
 */
@RunWith(RobolectricTestRunner::class)
class StampsTest {
    private var now = 1_000L
    private val clock = { now }
    private val covers = Files.createTempDirectory("covers").toFile()
    private val database =
        Room.inMemoryDatabaseBuilder(
                RuntimeEnvironment.getApplication(),
                LibraryDatabase::class.java,
            )
            .allowMainThreadQueries()
            .build()
    private val synced = database.syncedBooks()
    private val places = Places(database.places(), clock = clock)
    private val marks = Marks(database.marks(), clock = clock)
    private val states = BookStates(database.states(), clock = clock)
    private val edits = Edits(database.edits(), Covers(covers), clock = clock)
    private val groups = Groups(database.groups(), clock = clock)
    private val readingData = ReadingData(database.readingData(), OpenBooks(), clock = clock)

    @After
    fun closeDatabase() {
        database.close()
        covers.deleteRecursively()
    }

    @Test
    fun `a change made with the clock set back comes after what it replaces`() = runTest {
        places.keep(MOBY, at(0.1))
        marks.bookmark(MOBY, at(0.1))
        marks.highlight(MOBY, at(0.2), HighlightColour.Sage)
        states.mark(listOf(MOBY), ReadingStatus.Finished)
        edits.save(listOf(EditEntity(MOBY, title = "Moby Dick")))
        val sea = groups.make("Sea", parent = null)
        groups.add(sea, listOf(MOBY))

        now = 500L
        // On another page, as one on the same page keeps when the place was kept; read on to, it
        // takes the status marked by hand away, then.
        places.keep(MOBY, at(0.2))
        marks.name(synced.bookmarks(listOf(MOBY)).single().id, "Ishmael")
        marks.changeHighlight(
            synced.highlights(listOf(MOBY)).single().id,
            HighlightColour.Seal,
            note = "",
        )
        states.mark(listOf(MOBY), ReadingStatus.Finished)
        edits.save(listOf(EditEntity(MOBY, title = "Moby-Dick")))
        groups.rename(sea, "The sea")
        groups.remove(sea, listOf(MOBY))

        assertEquals(1_001L, synced.places(listOf(MOBY)).single().savedAt)
        assertEquals(1_001L, synced.bookmarks(listOf(MOBY)).single().changedAt)
        assertEquals(1_001L, synced.highlights(listOf(MOBY)).single().changedAt)
        // After the mark taken away as the place moved on, at 1_001.
        assertEquals(1_002L, synced.statuses(listOf(MOBY)).single().setAt)
        assertEquals(1_001L, synced.edits(listOf(MOBY)).single().changedAt)
        assertEquals(1_001L, database.groups().groups().first().single().changedAt)
        assertEquals(1_001L, database.syncedGroups().removals().single().at)
    }

    @Test
    fun `what's made again comes after it was taken away, however far ahead that was`() = runTest {
        val ahead = 5_000L
        synced.putRemovals(
            listOf(Removed.Favourite, Removed.Hidden, Removed.Status, Removed.Edits).map {
                RemovalEntity(it, MOBY, MOBY, ahead, device = "tablet")
            }
        )
        val sea = groups.make("Sea", parent = null)
        database
            .syncedGroups()
            .putRemovals(
                listOf(RemovalEntity(Removed.Member, memberKey(sea, MOBY), MOBY, ahead, "tablet"))
            )

        states.favour(listOf(MOBY), favourite = true)
        states.hide(listOf(MOBY))
        states.mark(listOf(MOBY), ReadingStatus.Finished)
        edits.save(listOf(EditEntity(MOBY, title = "Moby Dick")))
        groups.add(sea, listOf(MOBY))

        assertEquals(ahead + 1, synced.favourites(listOf(MOBY)).single().changedAt)
        assertEquals(ahead + 1, synced.hidden(listOf(MOBY)).single().changedAt)
        assertEquals(ahead + 1, synced.statuses(listOf(MOBY)).single().setAt)
        assertEquals(ahead + 1, synced.edits(listOf(MOBY)).single().changedAt)
        assertEquals(ahead + 1, database.groups().members().first().single().changedAt)
    }

    @Test
    fun `what's taken away comes after it was made, however far ahead that was`() = runTest {
        now = 5_000L
        marks.bookmark(MOBY, at(0.1))
        states.favour(listOf(MOBY), favourite = true)
        states.hide(listOf(MOBY))
        val sea = groups.make("Sea", parent = null)
        groups.add(sea, listOf(MOBY))

        now = 1_000L
        marks.remove(synced.bookmarks(listOf(MOBY)).map { it.id })
        states.favour(listOf(MOBY), favourite = false)
        states.unhide(MOBY)
        groups.delete(sea, withGroupsInside = false)

        assertEquals(
            listOf(5_001L, 5_001L, 5_001L),
            synced.removals(listOf(MOBY)).map { it.at },
        )
        assertEquals(5_001L, database.syncedGroups().removals().single().at)
    }

    @Test
    fun `what's new in a book comes after its reading data was cleared`() = runTest {
        synced.putRemovals(
            listOf(RemovalEntity(Removed.ReadingData, MOBY, MOBY, at = 5_000L, device = "tablet"))
        )

        places.keep(MOBY, at(0.3))
        marks.bookmark(MOBY, at(0.3))
        marks.highlight(MOBY, at(0.3), HighlightColour.Sage)
        states.mark(listOf(MOBY), ReadingStatus.Finished)

        assertEquals(5_001L, synced.places(listOf(MOBY)).single().savedAt)
        assertEquals(5_001L, synced.bookmarks(listOf(MOBY)).single().changedAt)
        assertEquals(5_001L, synced.highlights(listOf(MOBY)).single().changedAt)
        assertEquals(5_001L, synced.statuses(listOf(MOBY)).single().setAt)
    }

    @Test
    fun `clearing reading data comes after all it clears, on every device`() = runTest {
        places.keep(MOBY, at(0.3))
        synced.putDevicePlaces(listOf(DevicePlaceEntity(MOBY, "tablet", "{}", 0.6, 9_000L)))

        readingData.clear(listOf(MOBY))

        val cleared = synced.removals(listOf(MOBY)).single { it.kind == Removed.ReadingData }
        assertEquals(9_001L, cleared.at)
    }

    @Test
    fun `a change after one dated as late as can be doesn't wrap round to the first moment`() {
        assertEquals(Long.MAX_VALUE, stampAfter(1_000L, Long.MAX_VALUE))
        assertEquals(Long.MAX_VALUE, momentAfter(Long.MAX_VALUE))
        assertEquals(1_001L, stampAfter(1_000L, null, 1_000L))
    }

    @Test
    fun `changing only the cover keeps when the details changed`() = runTest {
        edits.save(listOf(EditEntity(MOBY, title = "Moby Dick")))

        now = 2_000L
        edits.save(listOf(EditEntity(MOBY, title = "Moby Dick", cover = "$MOBY-2000")))
        assertEquals(1_000L, synced.edits(listOf(MOBY)).single().changedAt)

        now = 3_000L
        edits.save(listOf(EditEntity(MOBY, cover = "$MOBY-2000")))
        // The details went, so that goes everywhere; the cover stays here.
        val removal = synced.removals(listOf(MOBY)).single()
        assertEquals(Removed.Edits to 3_000L, removal.kind to removal.at)
        assertEquals("$MOBY-2000", synced.edits(listOf(MOBY)).single().cover)

        now = 4_000L
        edits.save(listOf(EditEntity(MOBY)))
        // Taking the cover alone away says nothing more to sync.
        assertEquals(3_000L, synced.removals(listOf(MOBY)).single().at)
        assertEquals(emptyList<EditEntity>(), synced.edits(listOf(MOBY)))
    }

    private fun at(through: Double) =
        Locator(
            href = Url("OEBPS/ch1.xhtml")!!,
            mediaType = MediaType.XHTML,
            locations = Locator.Locations(progression = through, totalProgression = through),
        )

    private companion object {
        const val MOBY = "0000000000000000000000000000000a"
    }
}
