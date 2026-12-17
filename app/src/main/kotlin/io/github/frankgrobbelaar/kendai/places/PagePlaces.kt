package io.github.frankgrobbelaar.kendai.places

import io.github.frankgrobbelaar.kendai.books.PageBox
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType

/** What a page is fitted to at its own size, before it's zoomed. */
enum class Fit {
    Width,
    Page,
}

/** How a PDF's or a comic's pages are shown, as chosen for the book. */
data class PageLayout(
    val fit: Fit = Fit.Width,
    /** Two pages side by side; null leaves it to the window, two on a wide one. */
    val twoPages: Boolean? = null,
    /** Pages turn right to left, as manga's do; null leaves it to the book. */
    val rightToLeft: Boolean? = null,
)

/** Where a PDF or a comic was left: the page, and how far it was zoomed into where on it. */
data class PagePlace(
    /** The page at the top of the screen, or the one shown, counting from 0. */
    val page: Int,
    /** How far it's zoomed in: 1 shows it at the size its fit gives it. */
    val zoom: Float = 1f,
    /** How far across the zoomed pages the screen's left edge is, from 0 to 1. */
    val x: Float = 0f,
    /** How far down the page the screen's top edge is, from 0 to 1. */
    val y: Float = 0f,
)

/**
 * The place as Readium's locator, in a book of [pages] pages: the page as Readium's PDF locators
 * give it, with the zoom and the spot beside it. How far through the book counts the page as read.
 */
fun PagePlace.toLocator(pages: Int, mediaType: MediaType): Locator =
    Locator(
        href = PAGES,
        mediaType = mediaType,
        locations =
            Locator.Locations(
                fragments = listOf("$PAGE${page + 1}"),
                position = page + 1,
                totalProgression = (page + 1).toDouble() / pages.coerceAtLeast(1),
                otherLocations =
                    mapOf(ZOOM to zoom.toDouble(), X to x.toDouble(), Y to y.toDouble()),
            ),
    )

/** The page place a locator saved by [toLocator] holds, or null if it holds none. */
fun Locator.toPagePlace(): PagePlace? {
    val page =
        locations.position
            ?: locations.fragments.firstNotNullOfOrNull { it.removePrefix(PAGE).toIntOrNull() }
            ?: return null
    fun number(key: String, default: Float, range: ClosedFloatingPointRange<Float>): Float =
        (locations.otherLocations[key] as? Number)
            ?.toFloat()
            ?.takeIf { it.isFinite() }
            ?.coerceIn(range) ?: default
    return PagePlace(
        page = (page - 1).coerceAtLeast(0),
        zoom = number(ZOOM, default = 1f, range = 1f..MAX_ZOOM),
        x = number(X, default = 0f, range = 0f..1f),
        y = number(Y, default = 0f, range = 0f..1f),
    )
}

/**
 * The page a place on a PDF's or a comic's page is on, as its address in the book, which its page
 * locator ([toLocator]) says by a fragment: "pages#page=3". Null for a place in a book.
 */
fun Locator.pageAddress(): String? = pageNumber()?.let { "$PAGES#$PAGE$it" }

/**
 * The page a place on a PDF's or a comic's page is on, counting from 1, as its page locator
 * ([toLocator]) says; null for a place in a book.
 */
fun Locator.pageNumber(): Int? = if (href == PAGES) toPagePlace()?.let { it.page + 1 } else null

/**
 * How far through its book the place starts, from 0 to 1, if it says: a page's place, as
 * [toLocator] gives it, says how far through the book its page ends, and how far down the page the
 * screen's top edge is.
 */
fun Locator.startProgression(): Double? {
    val progression = locations.totalProgression ?: return null
    val page = locations.position
    if (href != PAGES || page == null || page < 1) return progression
    val down = (locations.otherLocations[Y] as? Number)?.toDouble()?.takeIf { it in 0.0..1.0 }
    return progression * (page - 1 + (down ?: 0.0)) / page
}

/**
 * Where a highlight's words are drawn on its page, [boxes], kept in its place's locations instead
 * of the zoom and the spot on the page a place has, so the page draws them without reading its text
 * again; with none, they aren't drawn.
 */
fun Locator.Locations.withBoxes(boxes: List<PageBox>): Locator.Locations =
    copy(
        otherLocations =
            if (boxes.isEmpty()) emptyMap()
            else
                mapOf(
                    BOXES to
                        boxes
                            .flatMap { listOf(it.left, it.top, it.right, it.bottom) }
                            .map(Float::toDouble)
                )
    )

/**
 * Where the words a highlight's place holds are drawn on its page, as [withBoxes] keeps them; none
 * if it doesn't say.
 */
fun Locator.boxes(): List<PageBox> {
    val sides = locations.otherLocations[BOXES] as? List<*> ?: return emptyList()
    val numbers = sides.map { (it as? Number)?.toFloat() ?: return emptyList() }
    return numbers
        .chunked(SIDES)
        .filter { it.size == SIDES }
        .map { (left, top, right, bottom) -> PageBox(left, top, right, bottom) }
}

/** The most a page zooms in, five times its size. */
const val MAX_ZOOM = 5f

private val PAGES = checkNotNull(Url("pages"))
private const val PAGE = "page="
private const val ZOOM = "zoom"
private const val X = "x"
private const val Y = "y"

/** What a highlight's place keeps where its words are drawn under, a box's sides at a time. */
private const val BOXES = "boxes"
private const val SIDES = 4
