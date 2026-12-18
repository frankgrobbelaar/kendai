package io.github.frankgrobbelaar.kendai.sync

import io.github.frankgrobbelaar.kendai.places.locatorOf
import io.github.frankgrobbelaar.kendai.ui.reader.Further
import io.github.frankgrobbelaar.kendai.ui.reader.FurtherOffer
import kotlin.math.roundToInt
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.robolectric.RobolectricTestRunner

/**
 * A book the tablet got further in, opened on the phone, offers to go there once the sync opening
 * it starts brings that in; but not once the reader has read on here, whose place is then the
 * newer.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class FurtherSyncTest {
    private val synced = SyncDevices()
    private var offered: Further<Locator>? = null
    private val offer = FurtherOffer<Locator> { offered = it }

    /** What the phone's sync says of where other devices left the book, set by hand. */
    private val elsewhere = MutableStateFlow<Elsewhere?>(null)

    @After fun closeDevices() = synced.close()

    /** Pages are each a thousandth of the book. */
    private fun pageOf(place: Locator) =
        ((place.locations.totalProgression ?: 0.0) * PAGES).roundToInt()

    /**
     * The phone, left on page 180, and the tablet, which then read on to page 214, both synced
     * since; then the phone opens the book, before it has synced again.
     */
    private suspend fun TestScope.openedOnThePhone(): SyncDevice {
        val phone = synced.device(this, "phone")
        val tablet = synced.device(this, "tablet")
        tablet.named = UserDevice("Galaxy Tab", DeviceKind.Tablet)
        phone.places.keep(MOBY, at(0.180))
        phone.syncs()
        tablet.syncs()
        tablet.now = 2_000L
        tablet.places.keep(MOBY, at(0.214))
        tablet.syncs()
        elsewhere.value = phone.sync.elsewhere(MOBY).first()
        offer.watch(
            backgroundScope,
            phone.places.here(MOBY),
            elsewhere,
            ::locatorOf,
            pageOf = ::pageOf,
        )
        phone.now = 3_000L
        phone.places.keep(MOBY, at(0.180), opening = true)
        offer.laidOut()
        runCurrent()
        return phone
    }

    @Test
    fun `the tablet's place is offered once the sync the book opening starts brings it in`() =
        runTest {
            val phone = openedOnThePhone()

            assertNull(offered)

            phone.syncs()
            elsewhere.value = phone.sync.elsewhere(MOBY).first()
            runCurrent()

            val further = offered!!
            assertEquals(UserDevice("Galaxy Tab", DeviceKind.Tablet), further.device)
            assertEquals(214 to 180, further.there to further.here)
        }

    @Test
    fun `stayed here and closed, the book offers the tablet's place again as it opens again`() =
        runTest {
            val phone = openedOnThePhone()
            phone.syncs()
            elsewhere.value = phone.sync.elsewhere(MOBY).first()
            runCurrent()
            offer.answered()

            // Saved as it closes, on the page it opened on.
            phone.now = 4_000L
            phone.places.keep(MOBY, at(0.180))
            var again: Further<Locator>? = null
            val reopened = FurtherOffer<Locator> { again = it }
            reopened.watch(
                backgroundScope,
                phone.places.here(MOBY),
                elsewhere,
                ::locatorOf,
                pageOf = ::pageOf,
            )
            reopened.laidOut()
            runCurrent()

            assertEquals(214 to 180, again?.let { it.there to it.here })
        }

    @Test
    fun `reading on before the sync brings the tablet's place in makes this one the newer`() =
        runTest {
            val phone = openedOnThePhone()

            phone.now = 3_500L
            phone.places.keep(MOBY, at(0.181))
            offer.readOn()
            phone.syncs()
            elsewhere.value = phone.sync.elsewhere(MOBY).first()
            runCurrent()

            assertNull(offered)
            val tablets = elsewhere.value!!
            assertEquals(2_000L, tablets.savedAt)
            assertTrue(phone.places.here(MOBY)!!.savedAt > tablets.savedAt)
            assertEquals(0.181, phone.places.of(MOBY)?.locations?.totalProgression)
        }

    private companion object {
        const val PAGES = 1000
    }
}
