package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
