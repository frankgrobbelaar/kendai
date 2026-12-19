package io.github.frankgrobbelaar.kendai.places

import androidx.room.Room
import io.github.frankgrobbelaar.kendai.library.LibraryDatabase
import io.github.frankgrobbelaar.kendai.library.ReadingStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class PlacesTest {
    private lateinit var database: LibraryDatabase
    private lateinit var places: Places
    private var now = 1_000L

    @Before
    fun openDatabase() {
        database =
            Room.inMemoryDatabaseBuilder(
                    RuntimeEnvironment.getApplication(),
                    LibraryDatabase::class.java,
                )
                .allowMainThreadQueries()
                .build()
        places = Places(database.places(), clock = { now })
    }

    @After
    fun closeDatabase() {
        database.close()
    }

    private val chapter41 =
        Locator(
            href = Url("OEBPS/ch41.xhtml")!!,
            mediaType = MediaType.XHTML,
            locations =
                Locator.Locations(progression = 0.4, position = 214, totalProgression = 0.35),
        )

    @Test
    fun `a book opens where it was left, wherever its file is`() = runTest {
        places.keep("fingerprint", chapter41)

        assertEquals(chapter41, places.of("fingerprint"))
        assertEquals(0.35, database.places().place("fingerprint")?.progression)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `each place kept from now on is said, for sync to send soon after`() = runTest {
        var said = 0
        backgroundScope.launch { places.kept.collect { said++ } }
        runCurrent()

        places.keep("fingerprint", chapter41)
        runCurrent()

        assertEquals(1, said)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `two screens on one page, the book opens again at the second, but syncs the first`() =
        runTest {
            var said = 0
            backgroundScope.launch { places.kept.collect { said++ } }
            places.keep("fingerprint", chapter41)
            runCurrent()

            now = 2_000L
            // A big font's next screen, on the same page of Readium's.
            val nextScreen =
                chapter41.copy(locations = chapter41.locations.copy(progression = 0.42))
            places.keep("fingerprint", nextScreen)
            runCurrent()

            assertEquals(nextScreen, places.of("fingerprint"))
            // Not reading on, so not said for sync, which sends the place as it was kept.
            assertEquals(1, said)
            assertEquals(
                PlaceEntity(
                    "fingerprint",
                    chapter41.toJSON().toString(),
                    0.35,
                    savedAt = 1_000L,
                    spot = nextScreen.toJSON().toString(),
                ),
                places.here("fingerprint"),
            )

            val next = chapter41.copy(locations = chapter41.locations.copy(position = 215))
            places.keep("fingerprint", next)
            runCurrent()

            assertEquals(2, said)
            assertEquals(2_000L, places.here("fingerprint")?.savedAt)
            assertNull(places.here("fingerprint")?.spot)
            assertEquals(next, places.of("fingerprint"))
        }

    @Test
    fun `where a book is laid out as it opens isn't kept, unless it's the book's first place here`() =
        runTest {
            val dao = database.places()
            fun place(position: Int, at: Long) =
                PlaceEntity(
                    "fingerprint",
                    chapter41
                        .copy(locations = chapter41.locations.copy(position = position))
                        .toJSON()
                        .toString(),
                    0.35,
                    at,
                )

            assertTrue(dao.keep(place(214, at = 1_000L), opening = true))
            assertFalse(dao.keep(place(213, at = 2_000L), opening = true))
            // Laid out on its page, it starts a little earlier in its chapter than it was left.
            val earlier = chapter41.copy(locations = chapter41.locations.copy(progression = 0.39))
            val laidOut = place(214, at = 2_000L).copy(locator = earlier.toJSON().toString())
            assertFalse(dao.keep(laidOut, opening = true))
            assertEquals(place(214, at = 1_000L), dao.place("fingerprint"))

            assertTrue(dao.keep(place(213, at = 3_000L)))
            assertEquals(3_000L, dao.place("fingerprint")?.savedAt)
        }

    @Test
    fun `a status marked by hand holds while the screen still shows the place kept before`() =
        runTest {
            places.keep("fingerprint", chapter41)
            database.states().mark(listOf("fingerprint"), ReadingStatus.Finished, now)

            // Laid out anew in a larger size, the screen starts a page before, showing it still.
            places.keep("fingerprint", chapter41.onPage(213)) { it.locations.position == 214 }
            assertEquals(ReadingStatus.Finished, database.places().marked("fingerprint"))
            assertEquals(213, places.of("fingerprint")?.locations?.position)

            places.keep("fingerprint", chapter41.onPage(216))
            assertNull(database.places().marked("fingerprint"))
        }

    private fun Locator.onPage(position: Int) =
        copy(locations = locations.copy(position = position))

    @Test
    fun `a book never opened has no place`() = runTest {
        assertNull(places.of("never-opened"))
    }

    @Test
    fun `a place that can't be read back opens the book at its start`() = runTest {
        database.places().keep(PlaceEntity("fingerprint", "{not json", 0.0, 0L))

        assertNull(places.of("fingerprint"))
    }

    @Test
    fun `a spot on the page that can't be read back opens the book at its place`() = runTest {
        database.places().keep(PlaceEntity("fingerprint", chapter41.toJSON().toString(), 0.35, 0L))
        database.openHelper.writableDatabase.execSQL("UPDATE places SET spot = '{not json'")

        assertEquals(chapter41, places.of("fingerprint"))
    }

    @Test
    fun `a place is on another page by its position, or by how far it is when neither has one`() {
        fun place(locator: Locator, progression: Double) =
            PlaceEntity("fingerprint", locator.toJSON().toString(), progression, 0L)
        fun at(position: Int, progression: Double) =
            chapter41.copy(
                locations = Locator.Locations(position = position, totalProgression = progression)
            )
        // A sentence read aloud, which says how far through its chapter it is, but not its page.
        fun sentence(progression: Double) =
            chapter41.copy(
                locations = Locator.Locations(progression = 0.5, totalProgression = progression)
            )

        // The same page, though how far through the book it is came out a little differently.
        assertEquals(true, place(at(214, 0.35), 0.35).samePageAs(place(at(214, 0.36), 0.36)))
        assertEquals(false, place(at(215, 0.35), 0.35).samePageAs(place(at(214, 0.35), 0.35)))
        assertEquals(true, place(sentence(0.5), 0.5).samePageAs(place(sentence(0.5), 0.5)))
        assertEquals(false, place(sentence(0.6), 0.6).samePageAs(place(sentence(0.5), 0.5)))
        // The book's last screen can start on the page the screen before it starts on.
        assertEquals(false, place(at(400, 1.0), 1.0).samePageAs(place(at(400, 0.99), 0.99)))
        // A page against a sentence, or against a page of another kind, as a PDF's place is in
        // the EPUB it became, can't be told apart, so it isn't another page, nor the same.
        assertNull(place(at(214, 0.4), 0.4).samePageAs(place(sentence(0.35), 0.35)))
        assertNull(place(sentence(0.4), 0.4).samePageAs(place(at(214, 0.35), 0.35)))
        val pdfPage = PagePlace(page = 49).toLocator(pages = 140, MediaType.PDF)
        assertNull(place(at(214, 0.35), 0.35).samePageAs(place(pdfPage, 0.35)))
    }

    @Test
    fun `a PDF's or a comic's layout is kept for each book`() = runTest {
        assertEquals(PageLayout(), places.pageLayoutOf("fingerprint"))
        val layout = PageLayout(fit = Fit.Page, twoPages = true, rightToLeft = false)

        places.setPageLayout("fingerprint", layout)

        assertEquals(layout, places.pageLayoutOf("fingerprint"))
        assertEquals(PageLayout(), places.pageLayoutOf("another"))
    }

    @Test
    fun `a cleaned-up book opens on the page its original's place went to, laid out the same`() =
        runTest {
            val layout = PageLayout(fit = Fit.Page, twoPages = false)
            places.keep("original", PagePlace(page = 4).toLocator(pages = 10, MediaType.PDF))
            places.setPageLayout("original", layout)
            val move =
                object : PlaceMove {
                    override fun place(locator: Locator) =
                        PagePlace(page = 1).toLocator(pages = 3, MediaType.PDF)

                    override fun highlight(locator: Locator) = null
                }

            places.carryOver(from = "original", to = "cleaned", move = move)

            assertEquals(PagePlace(page = 1), places.of("cleaned")?.toPagePlace())
            assertEquals(layout, places.pageLayoutOf("cleaned"))
        }

    @Test
    fun `a book whose details alone were written keeps its place and its pages' layout`() =
        runTest {
            val layout = PageLayout(fit = Fit.Page, twoPages = true, rightToLeft = true)
            places.keep("original", chapter41)
            places.setPageLayout("original", layout)

            places.carryOver(from = "original", to = "written", samePages = true)

            assertEquals(chapter41, places.of("written"))
            assertEquals(layout, places.pageLayoutOf("written"))
        }

    @Test
    fun `a converted book starts its pages' layout afresh`() = runTest {
        places.setPageLayout("original", PageLayout(fit = Fit.Page, twoPages = true))

        places.carryOver(from = "original", to = "converted")

        assertEquals(PageLayout(), places.pageLayoutOf("converted"))
    }

    @Test
    fun `pages or scrolling is kept for each book`() = runTest {
        assertNull(places.scrollOf("fingerprint"))

        places.setScroll("fingerprint", true)

        assertEquals(true, places.scrollOf("fingerprint"))
        assertNull(places.scrollOf("another"))
    }
}
