package io.github.frankgrobbelaar.kendai.ui.reader

import io.github.frankgrobbelaar.kendai.places.PlaceEntity
import io.github.frankgrobbelaar.kendai.sync.DeviceKind
import io.github.frankgrobbelaar.kendai.sync.Elsewhere
import io.github.frankgrobbelaar.kendai.sync.UserDevice
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * A book another device got further in offers to go there as it opens, once, and only while that
 * place is newer and on a later page than where this device left it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FurtherOfferTest {
    private val tablet = UserDevice("Galaxy Tab", DeviceKind.Tablet)
    private val elsewhere = MutableStateFlow<Elsewhere?>(null)
    private var offered: Further<Int>? = null
    private val offer = FurtherOffer<Int> { offered = it }

    /** Where this device left the book: on [page], kept [at] then. */
    private fun here(page: Int, at: Long) = PlaceEntity(BOOK, "$page", page / 1000.0, at)

    /** Where the tablet left the book: on [page], kept [at] then. */
    private fun tablet(page: Int, at: Long) = Elsewhere("$page", at, tablet, alike = false)

    /** Places, here pages, are their numbers; 0 is a place whose page can't be told. */
    private fun TestScope.watch(
        here: PlaceEntity?,
        offer: FurtherOffer<Int> = this@FurtherOfferTest.offer,
        shown: Int? = null,
    ) {
        offer.watch(backgroundScope, here, elsewhere, { it.toIntOrNull() }, shown) {
            it.takeIf { page -> page > 0 }
        }
        runCurrent()
    }

    @Test
    fun `a place newer and further on is offered, as soon as it comes`() = runTest {
        watch(here(180, at = 1_000L))
        offer.laidOut()

        assertNull(offered)

        elsewhere.value = tablet(214, at = 2_000L)
        runCurrent()

        assertEquals(Further(tablet, alike = false, there = 214, here = 180, to = 214), offered)
    }

    @Test
    fun `coming back, it's the page on the screen that's further from, not the place kept`() =
        runTest {
            // The screen went off and on again before the page turned to was kept.
            watch(here(180, at = 1_000L), shown = 181)
            offer.laidOut()

            elsewhere.value = tablet(181, at = 2_000L)
            runCurrent()

            assertNull(offered)

            elsewhere.value = tablet(214, at = 3_000L)
            runCurrent()

            assertEquals(Further(tablet, alike = false, there = 214, here = 181, to = 214), offered)
        }

    @Test
    fun `a place behind this device's, or older, isn't offered, nor any to a device with none`() =
        runTest {
            watch(here(180, at = 1_000L))
            offer.laidOut()

            elsewhere.value = tablet(150, at = 2_000L)
            runCurrent()

            assertNull(offered)

            elsewhere.value = tablet(214, at = 500L)
            runCurrent()

            assertNull(offered)

            elsewhere.value = tablet(180, at = 2_000L)
            runCurrent()

            assertNull(offered)

            // A book with no place here opens at the newest of the others' already.
            var offeredNone: Further<Int>? = null
            val none = FurtherOffer<Int> { offeredNone = it }
            watch(null, none)
            none.laidOut()
            elsewhere.value = tablet(250, at = 3_000L)
            runCurrent()

            assertNull(offeredNone)
        }

    @Test
    fun `a place whose page can't be told isn't offered, nor any if this device's can't be`() =
        runTest {
            watch(here(180, at = 1_000L))
            offer.laidOut()
            elsewhere.value = tablet(0, at = 2_000L)
            runCurrent()

            assertNull(offered)

            elsewhere.value = tablet(214, at = 3_000L)
            runCurrent()

            assertEquals(214, offered?.there)

            var offeredUntold: Further<Int>? = null
            val untold = FurtherOffer<Int> { offeredUntold = it }
            watch(here(0, at = 1_000L), untold)
            untold.laidOut()
            runCurrent()

            assertNull(offeredUntold)
        }

    @Test
    fun `what's synced already is offered once the book is on the page`() = runTest {
        elsewhere.value = tablet(214, at = 2_000L)
        watch(here(180, at = 1_000L))

        assertNull(offered)

        offer.laidOut()

        assertEquals(214, offered?.there)
    }

    @Test
    fun `an offer that comes once the reader has read on here isn't made`() = runTest {
        watch(here(180, at = 1_000L))
        offer.laidOut()
        offer.readOn()

        elsewhere.value = tablet(214, at = 2_000L)
        runCurrent()

        assertNull(offered)
    }

    @Test
    fun `staying, going there or reading on ends the offer, and nothing later makes it again`() =
        runTest {
            elsewhere.value = tablet(214, at = 2_000L)
            watch(here(180, at = 1_000L))
            offer.laidOut()
            offer.answered()

            assertNull(offered)

            elsewhere.value = tablet(250, at = 3_000L)
            runCurrent()
            offer.laidOut()

            assertNull(offered)
        }

    @Test
    fun `watched again as kendai comes back, it offers anew, but never a place answered`() =
        runTest {
            elsewhere.value = tablet(214, at = 2_000L)
            watch(here(180, at = 1_000L))
            offer.laidOut()
            offer.answered()

            watch(here(180, at = 1_000L))

            assertNull(offered)

            elsewhere.value = tablet(250, at = 3_000L)
            runCurrent()

            assertEquals(250, offered?.there)

            // Read on here meanwhile, this device's place is the newer.
            watch(here(260, at = 4_000L))

            assertNull(offered)
        }

    private companion object {
        const val BOOK = "0000000000000000000000000000000a"
    }
}
