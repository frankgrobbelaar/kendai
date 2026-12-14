package io.github.frankgrobbelaar.kendai.cleanup

import io.github.frankgrobbelaar.kendai.places.PagePlace
import io.github.frankgrobbelaar.kendai.places.PlaceMove
import io.github.frankgrobbelaar.kendai.places.toLocator
import io.github.frankgrobbelaar.kendai.places.toPagePlace
import kotlin.math.abs
import org.readium.r2.shared.publication.Locator

/**
 * Which page of a cleaned-up book each of its original's pages became, from the pages it [made].
 */
class PageMap(private val made: List<Piece>) {
    /** How many pages the cleaned-up book has. */
    val count: Int
        get() = made.size

    /** Whether the original's [page] is in the cleaned-up book. */
    fun keeps(page: Int): Boolean = made.any { it.page == page }

    /**
     * The page, from 0, the original's [page] became: its first, if it was split; or, if it was
     * left out, the nearest that stayed, the one after it if two are as near. Null if none did.
     */
    fun pageOf(page: Int): Int? {
        val first = made.indexOfFirst { it.page == page }
        if (first >= 0) return first
        val nearest = made.minByOrNull { 2 * abs(it.page - page) + if (it.page > page) 0 else 1 }
        return nearest?.let(made::indexOf)
    }
}

/**
 * How a book's places move as [cleanup] cleaned it up: each to the page its page became. A page
 * whose words stay where they were, as it's neither straightened, cropped, split nor turned, keeps
 * how far it was zoomed and where, and its highlights where they're drawn on it; on any other page,
 * the place is the page's top, and a highlight is kept for its words and note, but not drawn, as
 * its words may have moved. A highlight on a page left out stays with the original.
 */
class PageMoves(private val cleanup: Cleanup) : PlaceMove {
    private val map = PageMap(cleanup.made)

    override fun place(locator: Locator): Locator? {
        val place = locator.toPagePlace() ?: return locator
        val page = map.pageOf(place.page) ?: return null
        val moved = if (unmoved(place.page)) place.copy(page = page) else PagePlace(page)
        return moved.toLocator(map.count, locator.mediaType)
    }

    override fun highlight(locator: Locator): Locator? {
        val place = locator.toPagePlace() ?: return locator
        if (!map.keeps(place.page)) return null
        val page = map.pageOf(place.page) ?: return null
        val moved = PagePlace(page).toLocator(map.count, locator.mediaType)
        val down = locator.locations.progression ?: 0.0
        return locator.copy(
            locations =
                moved.locations.copy(
                    progression = locator.locations.progression,
                    totalProgression = (page + down) / map.count,
                    otherLocations =
                        if (unmoved(place.page)) locator.locations.otherLocations else emptyMap(),
                )
        )
    }

    /** Whether what's on the original's [page] stays where it was on it. */
    private fun unmoved(page: Int): Boolean {
        val fixes = cleanup.fixes
        val turns = cleanup.pages.firstOrNull { it.page == page }?.turns ?: 0
        return !fixes.straighten &&
            !fixes.crop &&
            !fixes.split &&
            Math.floorMod(turns, QUARTERS) == 0
    }
}
