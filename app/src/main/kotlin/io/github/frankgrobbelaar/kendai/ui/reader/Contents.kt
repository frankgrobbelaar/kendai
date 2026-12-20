package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.runtime.Immutable
import io.github.frankgrobbelaar.kendai.places.startProgression
import io.github.frankgrobbelaar.kendai.speech.SpeechState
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
 * never comes to the end, so the book's [last] page is the end. A page split in two counts as half
 * read while its [firstHalf] alone shows, so a book whose last page is split ends at its second.
 */
fun Locator.readThrough(pages: Int, last: Boolean, firstHalf: Boolean = false): Locator {
    val page = locations.position ?: return this
    val shown = if (firstHalf) page - HALF else page.toDouble()
    val read = if (last) 1.0 else shown / pages.coerceAtLeast(1)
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
 * Where the screen is in its chapter's text, as the page showing it says, and where the places the
 * book's contents point to inside the chapter (`#scene-2`) are: each as how many letters, counting
 * anything but spaces, come before it in the chapter's body.
 */
@Immutable
data class TextOnScreen(
    /** Which of the book's resources the chapter is, in reading order. */
    val resource: Int,
    /** The letters before the first text on the screen. */
    val first: Int,
    /** The letters in the whole chapter. */
    val letters: Int,
    /** The letters before each place, by its id; a place the page doesn't have isn't here. */
    val places: Map<String, Int>,
    /** The letters up to the end of the last text on the screen. */
    val end: Int = first + 1,
    /**
     * How far through the chapter Readium said the screen was as the page said this; null if it
     * isn't known, as then this is where the screen is.
     */
    val at: Double? = null,
    /**
     * How far the file's first screen reaches, in letters, for words that aren't on the screen, as
     * a bookmark's or a highlight's aren't, so a screen's is taken; null for the screen itself,
     * which is the first if it starts the file.
     */
    val firstScreen: Int? = null,
)

/**
 * What a reflowed book's whereabouts go by besides its page ([of]): the reader's pace, learned as
 * they turn pages ([on]), and learned into the pace kept by [keep], as [learning] makes it from the
 * one kept, which readers open at once each learn into, and which it follows ([paceKept]); and
 * where the screen is in its chapter's text, as the page last said it ([shown]), after which
 * [onShown] tells where the reader is again, and how far a file's first screen is taken to reach
 * ([firstScreen]).
 */
class WhereaboutsGauge(
    now: () -> Long,
    private val keep: (learning: (kept: Double?) -> Double) -> Unit,
    private val onShown: () -> Unit,
) {
    private var pace = Pace()
    private val timer = PageTimer(now)
    /** Where the screen is in its chapter's text, as the page last said it. */
    var text: TextOnScreen? = null
        private set

    /**
     * How far a file's first screen reaches, in letters, as the last screen the page said that
     * didn't reach its file's end held ([firstScreenBy]); or about as far as a phone's, before one
     * has.
     */
    var firstScreen = FIRST_SCREEN_LETTERS
        private set

    /** How many times the voice had been skipped as the reader last came to a page. */
    private var skipsSeen = 0

    /** The pace is kept as [kept] now, by this reader or another open at once; null if not yet. */
    fun paceKept(kept: Double?) {
        kept?.let { pace = Pace(it) }
    }

    /**
     * Times the reader's [page], after [move], unless the voice reading the book aloud ([speech])
     * turned to it, as it does while it plays, or as it's skipped while it's paused.
     */
    fun on(page: Int, move: Move, speech: SpeechState?) {
        val skipped = speech != null && speech.skips != skipsSeen
        skipsSeen = speech?.skips ?: 0
        if (speech?.playing == true || skipped) return timer.lost()
        val seconds = timer.on(page, move) ?: return
        pace = pace.learned(seconds)
        keep { kept -> Pace.learnedFrom(kept, seconds) }
    }

    /** The page being read is lost track of, as on a jump: the next one is timed afresh. */
    fun lost() = timer.lost()

    /** The page says where its screen is in its chapter's [text]. */
    fun shown(text: TextOnScreen) {
        this.text = text
        firstScreenBy(text)?.let { firstScreen = it }
        onShown()
    }

    /** Where [location], on [page] of [pages], in [resource], is: [whereaboutsOf] [contents]. */
    fun of(
        location: Locator,
        page: Int,
        resource: Int,
        contents: List<ContentsItem>,
        pages: Pages,
    ) =
        whereaboutsOf(
            page = page,
            resource = resource,
            progression = location.locations.totalProgression ?: 0.0,
            contents = contents,
            pages = pages,
            pace = pace,
            text = text?.movedTo(location),
        )
}

/**
 * About as many letters as a phone's screen shows at the size books open at, a little fewer, so
 * words before a chapter's heading that a screen can't show with it stay in the chapter before: how
 * far a file's first screen is taken to reach until the page says how far one does.
 */
private const val FIRST_SCREEN_LETTERS = 800

/**
 * The text on the screen at [location]: this, if the page said it of that screen; else, as the page
 * hasn't said yet, or has no text to say of, as a picture's page, this moved on as far through the
 * chapter's letters as [location] is from where it was said.
 */
private fun TextOnScreen.movedTo(location: Locator): TextOnScreen {
    val here = location.locations.progression
    val there = at
    if (here == null || there == null || here == there) return this
    val moved = ((here - there) * letters).roundToInt()
    val last = (letters - 1).coerceAtLeast(0)
    return copy(
        first = (first + moved).coerceIn(0, last),
        end = (end + moved).coerceIn(1, letters.coerceAtLeast(1)),
        at = here,
    )
}

/**
 * The places the lines of [contents] point to inside their resources (`#scene-2`), by each
 * resource's address: its place in the reading order, and the places' ids.
 */
fun placesInside(contents: List<ContentsItem>): Map<Url, Pair<Int, List<String>>> =
    contents
        .filter { it.href.fragment != null }
        .groupBy { it.href.removeFragment() }
        .mapValues { (_, lines) ->
            lines.first().resource to lines.mapNotNull { it.href.fragment }.distinct()
        }

/**
 * Where page [page] of the book is, in [resource]: its chapter from [contents], and about how long
 * the rest of that chapter takes to read at [pace], till the next chapter in [resource] or else its
 * end. The lines that point inside [resource] (`#scene-2`) are placed by the [text] on the screen,
 * if it's that resource's.
 */
fun whereaboutsOf(
    page: Int,
    resource: Int,
    progression: Double,
    contents: List<ContentsItem>,
    pages: Pages,
    pace: Pace = Pace(),
    text: TextOnScreen? = null,
): Whereabouts {
    val shown = text?.takeIf { it.resource == resource && it.letters > 0 }
    val chapter = chapterOf(resource, contents, shown)
    // The screen's place in pages, as far through as its text is, and where the chapter ends.
    val here = shown?.let { pages.pageAt(it, it.first) } ?: page.toDouble()
    val end =
        shown?.let { pages.nextChapterStart(it, contents, after = chapter, here) }
            ?: pages.endOf(resource).toDouble()
    val left = (end - here - 1).coerceAtLeast(0.0)
    return Whereabouts(
        page = page,
        pages = pages.total,
        progression = progression,
        chapter = contents.getOrNull(chapter)?.title,
        contentsIndex = chapter.takeIf { it >= 0 },
        minutesLeft = ceil(left * pace.minutesPerPage).toInt(),
    )
}

/** How far through the book [letter] of the [shown] text is, in pages counting from 1. */
private fun Pages.pageAt(shown: TextOnScreen, letter: Int): Double {
    val start = startOf(shown.resource)
    return start + (endOf(shown.resource) - start) * letter.toDouble() / shown.letters
}

/**
 * Where the first line of [contents] after line [after] that starts past [here], in the [shown]
 * text's resource, starts, in pages through the book; null if the page has none.
 */
private fun Pages.nextChapterStart(
    shown: TextOnScreen,
    contents: List<ContentsItem>,
    after: Int,
    here: Double,
): Double? =
    contents.subList(after + 1, contents.size).firstNotNullOfOrNull { line ->
        val letter = line.placeIn(shown) ?: return@firstNotNullOfOrNull null
        pageAt(shown, letter).takeIf { it > here }
    }

/**
 * Where this line starts in the [shown] text, in letters: at its start, if it points at the start
 * of the text's resource, or where the page has the place it points to. Null for a line in another
 * resource, or a place the page doesn't have.
 */
private fun ContentsItem.placeIn(shown: TextOnScreen): Int? {
    if (resource != shown.resource) return null
    val id = href.fragment ?: return 0
    return shown.places[id]
}

/**
 * The chapter somewhere in [resource] is in, from [contents], if they say: where [text] is, if
 * that's known, as the screen's place is.
 */
fun chapterAt(resource: Int, contents: List<ContentsItem>, text: TextOnScreen? = null): String? =
    contents.getOrNull(chapterOf(resource, contents, shown = text))?.title

/**
 * Which line of [contents] somewhere in [resource] is in. Once the page has placed a line that
 * points inside the resource (`#scene-2`), by the [shown] text on the screen, it's the last line
 * the screen has reached, the deepest of those that start together. A screen that's reached none is
 * in the chapter before, as the end of a chapter split across files by size is; but the file's
 * first screen is in its first line if that's on it, as a chapter whose number comes before its
 * heading's place is, and so are words before the line on it. Till then, it's the resource's last
 * line that points at its start, else its first line. A resource without lines of its own is still
 * in the chapter before it.
 */
private fun chapterOf(resource: Int, contents: List<ContentsItem>, shown: TextOnScreen?): Int {
    val own = contents.indices.filter { contents[it].resource == resource }
    val before = contents.indexOfLast { it.resource < resource }
    val placed =
        shown
            ?.let { own.mapNotNull { line -> contents[line].placeIn(it)?.let { line to it } } }
            .orEmpty()
    val inside = placed.any { (line, _) -> contents[line].href.fragment != null }
    return when {
        own.isEmpty() -> before
        shown == null || !inside ->
            own.lastOrNull { contents[it].href.fragment == null } ?: own.first()
        else -> {
            val reached =
                placed
                    .filter { (_, letter) -> letter <= shown.first }
                    .maxWithOrNull(compareBy({ it.second }, { it.first }))
            // The file's first line, the deepest of those that start together, on its first screen.
            val firstScreen = shown.firstScreen ?: shown.end.takeIf { shown.first == 0 }
            val opening =
                placed.minWithOrNull(compareBy({ it.second }, { -it.first }))?.takeIf { (_, letter)
                    ->
                    firstScreen != null && letter < firstScreen
                }
            (reached ?: opening)?.first ?: before
        }
    }
}

private const val PERCENT = 100

/** Half a page. */
private const val HALF = 0.5
