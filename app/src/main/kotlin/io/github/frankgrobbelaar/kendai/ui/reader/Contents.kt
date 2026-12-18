package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.runtime.Immutable
import io.github.frankgrobbelaar.kendai.places.startProgression
import kotlin.math.ceil
import kotlin.math.roundToInt
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url

/**
 * A line of a book's contents: its title, how deep it sits, the page it starts on, and its link.
 */
@Immutable
data class ContentsItem(
    val title: String,
    val depth: Int,
    val page: Int,
    val href: Url,
    /** Which of the book's resources it's in, in reading order. */
    val resource: Int,
)

/** Where the reader is in the book, as the footer and bars say it. */
@Immutable
data class Whereabouts(
    val page: Int = 1,
    val pages: Int = 1,
    /** How far through the whole book, from 0 to 1. */
    val progression: Double = 0.0,
    /** The chapter it's in, from the book's contents, if they say. */
    val chapter: String? = null,
    /** Which line of the contents that is. */
    val contentsIndex: Int? = null,
    /** About how long the rest of the chapter takes to read. */
    val minutesLeft: Int = 0,
) {
    val percent: Int
        get() = (progression * PERCENT).roundToInt()

    /**
     * How far through the book the middle of the page is. A fixed-layout book's knob on the bar
     * sits there, as a comic's does, so letting it go where it is stays on the page: at the page's
     * end, where [progression] counts it as read, the knob would be at the next page's start.
     */
    val pageMiddle: Double
        get() = (page - HALF) / pages.coerceAtLeast(1)
}

/**
 * A book's pages, as Readium counts them (about a thousand characters each), by the resources of
 * its reading order: [positions] has each resource's.
 */
class Pages(private val positions: List<List<Locator>>) {
    private val all = positions.flatten()

    /** The first page of each resource, counting from 1. */
    private val starts = positions.runningFold(1) { start, pages -> start + pages.size }

    val total: Int = all.size.coerceAtLeast(1)

    fun startOf(resource: Int): Int = starts.getOrElse(resource) { 1 }

    /** The page after the last one of [resource]. */
    fun endOf(resource: Int): Int = starts.getOrElse(resource + 1) { total + 1 }

    /** The page a place [progression] of the way through [resource] is on, counting from 1. */
    fun pageIn(resource: Int, progression: Double): Int {
        val start = startOf(resource)
        val count = endOf(resource) - start
        if (count <= 0) return start.coerceAtMost(total)
        return start + (progression.coerceIn(0.0, 1.0) * count).toInt().coerceAtMost(count - 1)
    }

    /**
     * How far through the book, from 0 to 1, a place [progression] of the way through [resource]
     * is: finer than its page, which Readium counts as far through as the page's start.
     */
    fun progressionOf(resource: Int, progression: Double): Double {
        val before = startOf(resource) - 1
        val pages = endOf(resource) - startOf(resource)
        return ((before + progression.coerceIn(0.0, 1.0) * pages) / total).coerceIn(0.0, 1.0)
    }

    /**
     * Where a page that far through the book starts, from 0 to 1; null for a book without pages.
     */
    fun locatorAt(progression: Double): Locator? =
        if (all.isEmpty()) null else all[pageAt(progression, all.size) - 1]

    /**
     * The page [place] is on in this book, whose resources are [resources]: the last if it's read
     * to the end, as the last screen is; else the page it says, or, if it doesn't, as a sentence
     * read aloud doesn't, the page that far through its resource. Null if that can't be told.
     */
    fun pageOf(place: Locator, resources: List<Url>): Int? {
        val locations = place.locations
        if ((locations.totalProgression ?: 0.0) >= 1.0) return total
        locations.position?.let {
            return it
        }
        val resource = resources.indexOf(place.href.removeFragment())
        val progression = locations.progression
        return if (resource < 0 || progression == null) null else pageIn(resource, progression)
    }

    /**
     * [place], saying the page it's on ([pageOf]) if it doesn't, as a sentence read aloud doesn't.
     */
    fun paged(place: Locator, resources: List<Url>): Locator {
        if (place.locations.position != null) return place
        val page = pageOf(place, resources) ?: return place
        return place.copy(locations = place.locations.copy(position = page))
    }

    /**
     * Where [saved] is in this book, whose resources are [resources]: there, if it's in one of
     * them, or as far through this book if it was kept in another, as a book converted from a PDF
     * is given the PDF's place.
     */
    fun placeOf(saved: Locator, resources: List<Url>): Locator? =
        if (saved.href.removeFragment() in resources) saved
        else saved.startProgression()?.let(::locatorAt)
}

/** The page that far through a book of [pages] pages, from 0 to 1, counting pages from 1. */
fun pageAt(progression: Double, pages: Int): Int =
    (progression.coerceIn(0.0, 1.0) * pages).toInt().coerceAtMost(pages - 1).coerceAtLeast(0) + 1

/**
 * This place in a fixed-layout book of [pages] pages, saying how far through the book its page
 * counts as read, as a comic's does. Readium counts the spreads before the one shown instead, which
 * never comes to the end, so the book's [last] page is the end.
 */
fun Locator.readThrough(pages: Int, last: Boolean): Locator {
    val page = locations.position ?: return this
    val read = if (last) 1.0 else page.toDouble() / pages.coerceAtLeast(1)
    return copy(locations = locations.copy(totalProgression = read.coerceIn(0.0, 1.0)))
}

/**
 * This place in a reflowed book, counted as read to the end if it's on the book's [last] screen:
 * Readium counts a screen as far through the book as its start, which never comes to the end.
 */
fun Locator.readToTheEnd(last: Boolean): Locator =
    if (last) copy(locations = locations.copy(totalProgression = 1.0)) else this

/** Whether this place, as the readers report it, is at the end of its book but not its start. */
val Locator.atTheEnd: Boolean
    get() = (locations.totalProgression ?: 0.0) >= 1.0 && (locations.position ?: 1) > 1

/**
 * The book's contents, deepest last, each line with the page it starts on. Each line's resource is
 * looked up, not searched for, as a document can have hundreds of chapters and lines.
 */
fun contentsOf(toc: List<Link>, readingOrder: List<Link>, pages: Pages): List<ContentsItem> {
    val resources = mutableMapOf<Url, Int>()
    readingOrder.forEachIndexed { i, link -> resources.putIfAbsent(link.url().removeFragment(), i) }
    val items = mutableListOf<ContentsItem>()
    fun add(links: List<Link>, depth: Int) {
        for (link in links) {
            val href = link.url()
            val resource = resources[href.removeFragment()] ?: -1
            val title = link.title?.trim().orEmpty()
            if (title.isNotEmpty() && resource >= 0) {
                items += ContentsItem(title, depth, pages.startOf(resource), href, resource)
            }
            add(link.children, depth + 1)
        }
    }
    add(toc, depth = 0)
    return items
}

/**
 * Where page [page] of the book is, in [resource]: its chapter from [contents], and about how long
 * the rest of that resource takes to read.
 */
fun whereaboutsOf(
    page: Int,
    resource: Int,
    progression: Double,
    contents: List<ContentsItem>,
    pages: Pages,
): Whereabouts {
    val chapter = chapterOf(resource, contents)
    val left = (pages.endOf(resource) - page - 1).coerceAtLeast(0)
    return Whereabouts(
        page = page,
        pages = pages.total,
        progression = progression,
        chapter = contents.getOrNull(chapter)?.title,
        contentsIndex = chapter.takeIf { it >= 0 },
        minutesLeft = ceil(left * MINUTES_PER_PAGE).toInt(),
    )
}

/** The chapter somewhere in [resource] is in, from [contents], if they say. */
fun chapterAt(resource: Int, contents: List<ContentsItem>): String? =
    contents.getOrNull(chapterOf(resource, contents))?.title

/**
 * Which line of [contents] somewhere in [resource] is in. Where a line with a fragment (`#scene-2`)
 * starts within its resource isn't known, so a resource's chapter is its last line that points at
 * its start, else its first line; a resource without lines of its own is still in the chapter
 * before it.
 */
private fun chapterOf(resource: Int, contents: List<ContentsItem>): Int {
    val own = contents.indices.filter { contents[it].resource == resource }
    if (own.isEmpty()) return contents.indexOfLast { it.resource < resource }
    return own.lastOrNull { contents[it].href.fragment == null } ?: own.first()
}

/**
 * About how long one of Readium's pages takes to read: a thousand-odd bytes of a book's HTML hold
 * around 140 words, read at about 230 a minute.
 */
private const val MINUTES_PER_PAGE = 0.6
private const val PERCENT = 100

/** Half a page. */
private const val HALF = 0.5
