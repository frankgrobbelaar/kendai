@file:OptIn(ExperimentalReadiumApi::class, ExperimentalCoroutinesApi::class)

package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.navigator.common.Overflow
import org.readium.navigator.common.OverflowController
import org.readium.navigator.common.Selection
import org.readium.navigator.common.SelectionController
import org.readium.navigator.common.SelectionLocation
import org.readium.r2.navigator.preferences.Axis
import org.readium.r2.navigator.preferences.ReadingProgression
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.RobolectricTestRunner

/** The reader's page in a fixed-layout book, as Readium shows one page at a time, or two. */
@RunWith(RobolectricTestRunner::class)
class FixedPlaceTest {
    private val pages = (1..8).map { checkNotNull(Url("page-$it.xhtml")) }

    /** The cover alone, then two at a time. */
    private val place = FixedPlace(pages, spreads = listOf(0..0, 1..2, 3..4, 5..6, 7..7))

    private fun page(number: Int) = Locator(pages[number - 1], MediaType.XHTML)

    @Test
    fun `a page alone that comes to be shown with the one before it is still the reader's`() {
        place.moveTo(page(5), two = false)

        // Readium says it's at the first of the two.
        assertEquals(page(5), place.moveTo(page(4), two = true))
        assertEquals(page(5), place.at)
    }

    @Test
    fun `the screen shows the page Readium shows, and the one beside it in a spread`() {
        val spread = place.screenOf(page(4), two = true)
        assertTrue(spread(page(5)))
        assertFalse(spread(page(6)))

        val alone = place.screenOf(page(4), two = false)
        assertTrue(alone(page(4)))
        assertFalse(alone(page(5)))
    }

    @Test
    fun `turned on from two side by side, or shown alone, the reader is where Readium says`() {
        place.moveTo(page(5), two = false)
        place.moveTo(page(4), two = true)

        assertEquals(page(6), place.moveTo(page(6), two = true))
        assertEquals(page(7), place.moveTo(page(7), two = false))
        assertEquals(page(6), place.moveTo(page(6), two = false))
    }

    @Test
    fun `turns asked for while the pages are laid out anew wait for them, then turn one by one`() =
        runTest {
            val turned = mutableListOf<String>()
            val shown = TurnedPages(turned)
            val pages = TurnsOnceLaidOut(shown, shown, place)
            place.layingOut = true

            val forward = launch { pages.moveForward() }
            val backward = launch { pages.moveBackward() }
            runCurrent()
            assertEquals(emptyList<String>(), turned)

            place.layingOut = false
            Snapshot.sendApplyNotifications()
            forward.join()
            backward.join()
            assertEquals(listOf("forward", "backward"), turned)
        }

    @Test
    fun `a turn kept while the pages are laid out anew is let go if a jump comes meanwhile`() =
        runTest {
            val turned = mutableListOf<String>()
            val shown = TurnedPages(turned)
            val pages = TurnsOnceLaidOut(shown, shown, place)
            place.layingOut = true

            val forward = launch { pages.moveForward() }
            runCurrent()
            place.jumped()
            place.layingOut = false
            Snapshot.sendApplyNotifications()
            forward.join()

            assertEquals(emptyList<String>(), turned)
        }

    @Test
    fun `a turn asked for once the pages are laid out turns them at once`() = runTest {
        val turned = mutableListOf<String>()
        val shown = TurnedPages(turned)

        TurnsOnceLaidOut(shown, shown, place).moveForward()

        assertEquals(listOf("forward"), turned)
    }

    /**
     * Pages as Readium shows them, which keep each turn they're asked for in [turned], and drop one
     * asked for while another's under way, as Readium only tries for its lock.
     */
    private class TurnedPages(private val turned: MutableList<String>) :
        OverflowController, SelectionController<SelectionLocation> {
        override val overflow =
            object : Overflow {
                override val readingProgression = ReadingProgression.LTR
                override val scroll = false
                override val axis = Axis.HORIZONTAL
            }
        override val canMoveForward = true
        override val canMoveBackward = true

        private val turning = Mutex()

        override suspend fun moveForward() = turn("forward")

        override suspend fun moveBackward() = turn("backward")

        private suspend fun turn(way: String) {
            if (!turning.tryLock()) return
            try {
                turned += way
                delay(TURN_MILLIS)
            } finally {
                turning.unlock()
            }
        }

        override suspend fun currentSelection(): Selection<SelectionLocation>? = null

        override fun clearSelection() = Unit
    }

    private companion object {
        /** How long a turn takes, as Readium's pages slide. */
        const val TURN_MILLIS = 300L
    }
}
