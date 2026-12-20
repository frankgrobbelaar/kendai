package io.github.frankgrobbelaar.kendai.ui.reader.pages

import android.graphics.Bitmap
import android.graphics.Rect
import androidx.compose.ui.test.junit4.v2.createComposeRule
import io.github.frankgrobbelaar.kendai.ReadingLook
import io.github.frankgrobbelaar.kendai.books.OutlineEntry
import io.github.frankgrobbelaar.kendai.books.PagedBook
import io.github.frankgrobbelaar.kendai.places.PageLayout
import io.github.frankgrobbelaar.kendai.places.PagePlace
import io.github.frankgrobbelaar.kendai.ui.reader.BookmarkActions
import io.github.frankgrobbelaar.kendai.ui.reader.HighlightActions
import io.github.frankgrobbelaar.kendai.ui.reader.ReadAloudActions
import io.github.frankgrobbelaar.kendai.ui.reader.ReadAloudUi
import io.github.frankgrobbelaar.kendai.ui.reader.SearchActions
import kotlinx.collections.immutable.persistentListOf
import org.junit.Rule

/**
 * What the tests of the page reader's screen share: the screen's rule, its actions, which keep what
 * they're asked to do, and a comic and a PDF of three plain pages.
 */
open class PagesScreenHarness {
    @get:Rule val compose = createComposeRule()

    /** The pages the reader jumped to, in order. */
    protected val jumps = mutableListOf<Int>()

    protected fun pdf(readAloud: ReadAloudUi? = null) =
        comic().copy(kind = PagesKind.Pdf, readAloud = readAloud)

    protected fun comic(screenOn: Boolean = false) =
        PagesUiState.Reading(
            title = "Nemo",
            kind = PagesKind.Comic,
            pages = 3,
            aspects = null,
            outline = persistentListOf(),
            start = PagePlace(page = 0),
            opened = 1,
            shown = 0..0,
            layout = PageLayout(),
            bookRightToLeft = false,
            pictures = PagePictures(Blank),
            look = ReadingLook(),
            eink = false,
            screenOn = screenOn,
        )

    /** What the read-aloud controls were asked to do. */
    protected val readAloud = mutableListOf<String>()

    /** Whether a PDF was set to scroll, or to turn pages, in order. */
    protected val scrolls = mutableListOf<Boolean>()

    /** Whether wide pages were split in halves, or shown whole, in order. */
    protected val splits = mutableListOf<Boolean>()

    /** Where the pages said they were, in order. */
    protected val moves = mutableListOf<PagePlace>()

    /** The pages each move said were showing. */
    protected val showings = mutableListOf<IntRange>()

    /** What was highlighted, recoloured or noted, and which highlights were taken away. */
    protected val highlighted = mutableListOf<String>()

    protected val actions =
        PagesActions(
            unlock = {},
            onMove = { place, showing, _ ->
                moves += place
                showings += showing
            },
            setFit = {},
            setScroll = { scrolls += it },
            setTwoPages = {},
            setSplitWide = { splits += it },
            setRightToLeft = {},
            bookmark = {},
            bookmarks = BookmarkActions(rename = { _, _ -> }, remove = {}),
            highlights =
                HighlightActions(
                    add = { selected, colour, note ->
                        highlighted += "${selected.words} in $colour, noted $note"
                    },
                    edit = { id, colour, note -> highlighted += "$id in $colour, noted $note" },
                    remove = { highlighted += "remove $it" },
                    draft = { null },
                    around = { null },
                    lettersOf = { null },
                    export = { "" },
                    save = { false },
                ),
            jumped = { page, _ -> jumps += page },
            back = { null },
            search = SearchActions(find = {}, stop = {}),
            readAloud =
                ReadAloudActions(
                    start = { readAloud += "start" },
                    stop = { readAloud += "stop" },
                    playOrPause = { readAloud += "play or pause" },
                    previous = {},
                    next = {},
                    setSpeed = {},
                    sleepIn = {},
                    choose = {},
                    sample = {},
                    stopSample = {},
                    refreshVoices = {},
                    hold = {},
                    from = {},
                ),
        )

    /** A comic of three plain pages. */
    private object Blank : PagedBook {
        override val title: String? = null
        override val pageCount = 3
        override val aspects: List<Float>? = null
        override val outline = emptyList<OutlineEntry>()
        override val rightToLeft: Boolean? = null

        override suspend fun page(index: Int, maxWidth: Int, maxHeight: Int): Bitmap =
            Bitmap.createBitmap(PAGE_WIDTH, PAGE_HEIGHT, Bitmap.Config.ARGB_8888)

        override suspend fun part(index: Int, width: Int, height: Int, part: Rect): Bitmap =
            page(index, width, height)

        override suspend fun close() = Unit
    }

    protected companion object {
        const val PAGE_WIDTH = 70
        const val PAGE_HEIGHT = 100

        /** Longer than a double tap takes. */
        const val DOUBLE_TAP_MILLIS = 500L

        /** Where across the screen a tap turns the page on. */
        const val RIGHT_SIDE = 0.9f
    }
}
