@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.readium.navigator.common.OverflowController
import org.readium.navigator.common.SelectionController
import org.readium.navigator.common.SelectionLocation
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url

/**
 * The reader's place in a fixed-layout book of [pages], as Readium says where it is. With two pages
 * side by side, as [spreads] pairs them, Readium says it's at the first; so a reader whose page is
 * the other, as once their page alone came to be shown with the one beside it, as a panel beside
 * the pages closed, is still on theirs, and shown one at a time again, the pages go back to it.
 */
@Stable
internal class FixedPlace(private val pages: List<Url>, private val spreads: List<IntRange>) {
    /** Where the reader is, once Readium has said. */
    var at: Locator? = null
        private set

    /**
     * Whether the pages are being laid out anew, one or two at a time: where Readium says it is
     * meanwhile is the layout's, not the reader's.
     */
    var layingOut by mutableStateOf(false)

    /** How many jumps the reader has made, which turns kept till the pages are laid out go by. */
    var jumps = 0
        private set

    /** A jump: turns kept till the pages are laid out are let go, as they'd turn on past it. */
    fun jumped() {
        jumps++
    }

    /** Waits while the pages are laid out anew. */
    suspend fun laidOut() {
        snapshotFlow { layingOut }.first { !it }
    }

    /**
     * Where the reader is as Readium shows [location], with the page beside it if it shows [two]
     * side by side: where they were, if that's the page beside it; otherwise where Readium says.
     */
    fun moveTo(location: Locator, two: Boolean): Locator {
        val page = pageOf(location.href)
        val shown = shownWith(page, two)
        val beside = at?.takeIf { pageOf(it.href).let { kept -> kept != page && kept in shown } }
        return (beside ?: location).also { at = it }
    }

    /** Whether a place is on the screen as Readium shows [location], [two] pages side by side. */
    fun screenOf(location: Locator, two: Boolean): (Locator) -> Boolean {
        val shown = shownWith(pageOf(location.href), two)
        return { pageOf(it.href) in shown }
    }

    /** The pages on the screen with [page], [two] side by side or alone. */
    private fun shownWith(page: Int, two: Boolean): IntRange =
        spreads.takeIf { two }?.firstOrNull { page in it } ?: (page..page)

    private fun pageOf(href: Url): Int = pages.indexOfFirst { it.isEquivalent(href) }
}

/**
 * The pages Readium shows, turned by [pages] once [place] has them laid out, their text selected
 * through [selection]: Readium drops a turn asked for while it's taking the pages back to the
 * reader's page after laying them out anew, so one asked for meanwhile waits, and turns them as it
 * would have, after those kept before it, as Readium drops a turn asked for while another's under
 * way too. A jump made meanwhile lets them go, as they'd turn on past where it went.
 */
internal class TurnsOnceLaidOut<L : SelectionLocation>(
    private val pages: OverflowController,
    selection: SelectionController<L>,
    private val place: FixedPlace,
) : OverflowController by pages, SelectionController<L> by selection {
    /** The turns kept till the pages are laid out, which turn one at a time. */
    private val kept = Mutex()

    override suspend fun moveForward() = turn(pages::moveForward)

    override suspend fun moveBackward() = turn(pages::moveBackward)

    private suspend fun turn(move: suspend () -> Unit) {
        if (!place.layingOut) return move()
        val jumps = place.jumps
        place.laidOut()
        kept.withLock { if (place.jumps == jumps) move() }
    }
}
