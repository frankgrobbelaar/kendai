package io.github.frankgrobbelaar.kendai.cleanup

import io.github.frankgrobbelaar.kendai.books.PageBox
import io.github.frankgrobbelaar.kendai.places.PagePlace
import io.github.frankgrobbelaar.kendai.places.PlaceMove
import io.github.frankgrobbelaar.kendai.places.boxes
import io.github.frankgrobbelaar.kendai.places.toLocator
import io.github.frankgrobbelaar.kendai.places.toPagePlace
import io.github.frankgrobbelaar.kendai.places.withBoxes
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
 * How a book's places move as [cleanup] cleaned it up: each to the page its page became. On a page
 * kept whole, as it was, a place keeps how far it was zoomed and where; on any other, it's the
 * page's top. A highlight goes with its words, drawn where they went on the first page made from
 * theirs that has them; one whose words the crop cut away is kept for its words and note, on the
 * first page made from theirs, but not drawn. A highlight on a page left out stays with the
 * original.
 */
class PageMoves(private val cleanup: Cleanup) : PlaceMove {
    private val map = PageMap(cleanup.made)

    override fun place(locator: Locator): Locator? {
        val place = locator.toPagePlace() ?: return locator
        val page = map.pageOf(place.page) ?: return null
        val made = cleanup.made[page]
        val moved =
            if (made.page == place.page && made.cut.whole) place.copy(page = page)
            else PagePlace(page)
        return moved.toLocator(map.count, locator.mediaType)
    }

    override fun highlight(locator: Locator): Locator? {
        val place = locator.toPagePlace() ?: return locator
        val pieces = cleanup.made.withIndex().filter { it.value.page == place.page }
        val first = pieces.firstOrNull() ?: return null
        val boxes = locator.boxes()
        val (page, drawn) =
            pieces.firstNotNullOfOrNull { (index, piece) ->
                placed(boxes, piece.cut)?.let { index to it }
            } ?: (first.index to emptyList())
        val moved = PagePlace(page).toLocator(map.count, locator.mediaType)
        val down = locator.locations.progression ?: 0.0
        val locations =
            moved.locations.copy(
                progression = locator.locations.progression,
                totalProgression = (page + down) / map.count,
            )
        return locator.copy(
            locations =
                if (cleanup.made[page].cut.whole) {
                    locations.copy(otherLocations = locator.locations.otherLocations)
                } else {
                    locations.withBoxes(drawn)
                }
        )
    }

    /** [boxes] on the piece [cut] from their page; null if none of them is on it. */
    private fun placed(boxes: List<PageBox>, cut: Cut): List<PageBox>? =
        boxes
            .mapNotNull { cut.place(Share(it.left, it.top, it.right, it.bottom)) }
            .map { PageBox(it.left, it.top, it.right, it.bottom) }
            .ifEmpty { null }
}
