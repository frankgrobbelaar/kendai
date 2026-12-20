@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.ui.reader

import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.ReadingTheme
import io.github.frankgrobbelaar.kendai.speech.PageInView
import io.github.frankgrobbelaar.kendai.speech.SpeechState
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.readium.navigator.common.OverflowController
import org.readium.navigator.web.fixedlayout.FixedWebDecorationLocation
import org.readium.navigator.web.fixedlayout.FixedWebGoLocation
import org.readium.navigator.web.fixedlayout.FixedWebRendition
import org.readium.navigator.web.fixedlayout.FixedWebRenditionController
import org.readium.navigator.web.fixedlayout.FixedWebSelectionLocation
import org.readium.r2.navigator.preferences.ReadingProgression
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Page as PageSide
import org.readium.r2.shared.publication.page
import org.readium.r2.shared.util.AbsoluteUrl
import org.readium.r2.shared.util.Url

/**
 * A fixed-layout book, as a picture book, a cookbook or a comic made as an EPUB: its pages shown
 * whole, as they were made, on the desk, one at a time or two side by side, with the bars and the
 * footer a reflowed book has. A tap in the middle brings the bars; taps at the sides and the volume
 * keys turn pages; and while the book is read aloud, it turns to the page each sentence is on.
 */
@Composable
internal fun FixedReading(
    state: ReaderUiState.Reading,
    rendition: Rendition.Fixed,
    actions: ReaderActions,
    leaving: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var barsShown by rememberSaveable { mutableStateOf(false) }
    val sheets = rememberReaderSheets(Sheet.None, Sheet::beside)
    val controller = rendition.state.controller
    val speech = (state.readAloud as? ReadAloudUi.On)?.speech
    val found = rememberFoundMark<Locator> { controller?.location }
    val place = rememberFixedPlace(controller, rendition)
    val turns = remember(controller, place) { controller?.let { FixedTurns(it, it, place) } }
    FixedEffects(state, controller, turns, place, found.words, barsShown, leaving, sheets, actions)
    // Once the book is read aloud, the page shows with the read-aloud bar under it.
    LaunchedEffect(speech != null) { if (speech != null) barsShown = false }
    val jumps =
        rememberFixedJumps(
            controller = controller,
            readingAloud = speech != null,
            canGoBack = state.jumps.latest != null,
            actions = actions,
            pages = rendition.pages,
            place = place,
        )
    val here by rememberBookmarksShown(controller, rendition, state.bookmarks)
    Box(modifier.fillMaxSize().background(state.desk)) {
        BoxWithConstraints(Modifier.fillMaxSize().besidePanel(sheets.panelOpen)) {
            // Two pages side by side on a wide screen, unless the reader chose.
            val twoPages = rendition.layout.twoPages ?: (maxWidth > maxHeight)
            LayOutPages(controller, twoPages, rendition.layout.rightToLeft, place)
            FixedPage(
                state = state,
                rendition = rendition,
                twoPages = twoPages,
                speech = speech,
                footShown = !barsShown,
                taps = remember { BarsToggle { barsShown = !barsShown } },
                turns = turns,
                jumps = jumps,
                actions = actions,
                onVoices = { sheets.show(Sheet.Voices) },
            )
            FixedBars(
                state = state,
                rightToLeft = rendition.rightToLeft,
                twoPages = twoPages,
                shown = barsShown,
                bookmarked = here.isNotEmpty(),
                actions = actions,
                onBack = onBack,
                panel = sheets.panel,
                onSheet = sheets::show,
                onSeek = jumps::seek,
                onBookmark = { toggleBookmark(here, controller, actions) },
                // Reading starts at the top of the page, or of the first of the two shown.
                readFrom = { controller?.location?.href?.let(::wholePage) },
            )
        }
        Box(sheets.focusWatch) {
            FixedSheets(sheets, state, actions, jumps, found, onPutAway = { barsShown = false })
        }
    }
    FurtherDialog(state.further, jumps::goTo, actions.answerFurther)
}

/**
 * What's open over a fixed-layout book's page, or beside it, of its [sheets]: going somewhere from
 * it with the [jumps], once the book is on the page to go somewhere in, puts it and the bars away,
 * with [onPutAway], unless it's beside the page; a find's words are marked with [found] once the
 * jump to their page is under way.
 */
@Composable
private fun FixedSheets(
    sheets: ReaderSheets<Sheet>,
    state: ReaderUiState.Reading,
    actions: ReaderActions,
    jumps: FixedJumps,
    found: FoundMark<Locator>,
    onPutAway: () -> Unit,
) {
    // False until the book is on the page.
    fun goFromSheet(href: Url, landed: () -> Unit = {}): Boolean {
        val going = jumps.jump(href, landed)
        if (going) sheets.afterGoing(onPutAway)
        return going
    }
    Sheets(
        sheets = sheets,
        state = state,
        actions = actions,
        onGo = { item -> goFromSheet(item.href) },
        onBookmark = { bookmark -> goFromSheet(bookmark.locator.href) },
        onHighlight = { highlight -> goFromSheet(highlight.locator.href) },
        onFind = { find ->
            if (!goFromSheet(find.at.href, landed = found.goingTo(find.at))) found.clear()
        },
    )
}

/**
 * The reader's jumps in a fixed-layout book, which [controller] makes, launched in [scope], and
 * [actions] keeps for Back to undo, and [place] is told of, so a turn kept till the pages are laid
 * out doesn't turn on past one. After one, the voice reading the book aloud, if [readingAloud] says
 * it is, reads on from the top of the page.
 */
@Stable
private class FixedJumps(
    private val controller: FixedWebRenditionController?,
    private val scope: CoroutineScope,
    private val actions: ReaderActions,
    private val readingAloud: () -> Boolean,
    pages: List<Url>,
    private val place: FixedPlace,
) {
    /**
     * A link to another page is a jump too. Readium gives a link on either of two pages side by
     * side as the address the page it points to is served at, which is turned back into that page
     * of the book's [pages].
     */
    val links = LinkJumps(inBook = { pageServedAt(it, pages) }, jumpTo = ::jump)

    /**
     * Goes to the page at [href] as a jump Back can undo, and calls [landed] once it's there;
     * false, doing nothing, until Readium has the book on the page.
     */
    fun jump(href: Url, landed: () -> Unit = {}): Boolean {
        if (controller == null) return false
        actions.jumping()
        travel(controller, href, landed)
        return true
    }

    /** A jump [progression] of the way through the book, along the page bar. */
    fun seek(progression: Double) {
        actions.locatorAt(progression)?.let(::goTo)
    }

    /** A jump to the page [place] is on, as to where another of the user's devices got further. */
    fun goTo(place: Locator) {
        jump(place.href)
    }

    /** Goes back to the book's first page, as a jump Back undoes. */
    fun startAgain() = seek(0.0)

    /** Back to where the latest jump started, if there's one. */
    fun back() {
        if (controller == null) return
        val from = actions.back() ?: return
        travel(controller, from.href)
    }

    /**
     * Goes to the page at [href], and says it arrived once that's over, however it ends: even if it
     * never started, or Readium never finished it. Then it calls [landed].
     */
    private fun travel(
        controller: FixedWebRenditionController,
        href: Url,
        landed: () -> Unit = {},
    ) {
        place.jumped()
        val aloud = readingAloud()
        if (aloud) actions.readAloud.hold()
        scope
            .launch {
                withTimeoutOrNull(MOST_MOVE_MILLIS) {
                    controller.goTo(FixedWebGoLocation(href.removeFragment()))
                }
                controller.settle()
                if (aloud) actions.readAloud.from(wholePage(href))
            }
            .invokeOnCompletion {
                actions.arrived()
                landed()
            }
    }
}

/**
 * The reader's jumps through [controller], once Readium has the book on the page, among the book's
 * [pages], each told to [place]; Back undoes the latest while there's one to undo, as [canGoBack]
 * says.
 */
@Composable
private fun rememberFixedJumps(
    controller: FixedWebRenditionController?,
    readingAloud: Boolean,
    canGoBack: Boolean,
    actions: ReaderActions,
    pages: List<Url>,
    place: FixedPlace,
): FixedJumps {
    val scope = rememberCoroutineScope()
    val aloud by rememberUpdatedState(readingAloud)
    val jumps =
        remember(controller, actions, pages, place) {
            FixedJumps(controller, scope, actions, { aloud }, pages, place)
        }
    BackHandler(enabled = controller != null && canGoBack, onBack = jumps::back)
    return jumps
}

/**
 * Takes away the bookmarks [here] on the pages shown, if there are any; or else marks the page
 * [controller] shows, the first of two side by side, at once, and then gives it the first words of
 * its text, if it has any, which take a moment to read: a page that's a picture is known by its
 * number.
 */
private fun toggleBookmark(
    here: List<BookmarkRow>,
    controller: FixedWebRenditionController?,
    actions: ReaderActions,
) {
    if (here.isNotEmpty()) {
        actions.bookmarks.remove(here.map { it.id })
    } else if (controller != null) {
        val locator = controller.location.toLocator()
        actions.bookmark(locator)
        actions.describePage(locator)
    }
}

/**
 * Which of the book's [bookmarks] are on the pages [controller] shows, as they turn: the one it
 * says it's at, and the one beside it when two are side by side.
 */
@Composable
private fun rememberBookmarksShown(
    controller: FixedWebRenditionController?,
    rendition: Rendition.Fixed,
    bookmarks: List<BookmarkRow>,
): State<List<BookmarkRow>> {
    val spreads = rememberSpreads(controller, rendition)
    return remember(controller, rendition.pages, spreads, bookmarks) {
        derivedStateOf {
            val at = controller?.location?.href ?: return@derivedStateOf emptyList()
            val page = rendition.pages.indexOfFirst { it.isEquivalent(at) }
            val shown =
                spreads.takeIf { controller.settings.spreads }?.firstOrNull { page in it }
                    ?: page..page
            val hrefs = shown.mapNotNull { rendition.pages.getOrNull(it) }
            bookmarks.filter { bookmark -> hrefs.any { it.isEquivalent(bookmark.locator.href) } }
        }
    }
}

/** How [rendition]'s pages are paired when two are side by side, as [controller] turns them. */
@Composable
private fun rememberSpreads(
    controller: FixedWebRenditionController?,
    rendition: Rendition.Fixed,
): List<IntRange> {
    val rightToLeft = controller?.settings?.readingProgression == ReadingProgression.RTL
    return remember(rendition.sides, rightToLeft) { spreadsOf(rendition.sides, rightToLeft) }
}

/** The reader's place among [rendition]'s pages, as [controller] shows them. */
@Composable
private fun rememberFixedPlace(
    controller: FixedWebRenditionController?,
    rendition: Rendition.Fixed,
): FixedPlace {
    val spreads = rememberSpreads(controller, rendition)
    return remember(rendition.pages, spreads) { FixedPlace(rendition.pages, spreads) }
}

/**
 * Which of a fixed-layout book's pages, counting from 0, are shown together when two are side by
 * side, as Readium pairs them: two at a time from the start, but a page the book puts on the
 * [sides] where a pair begins starts a new one, one put where a pair ends ends it, and one in the
 * centre is shown alone. A pair begins on the left, or on the right in a book read [rightToLeft].
 */
internal fun spreadsOf(sides: List<PageSide?>, rightToLeft: Boolean): List<IntRange> {
    val begins = if (rightToLeft) PageSide.RIGHT else PageSide.LEFT
    val spreads = mutableListOf<IntRange>()
    var waiting: Int? = null
    for ((page, side) in sides.withIndex()) {
        val first = waiting
        waiting = null
        when {
            side == PageSide.CENTER || side == begins -> {
                if (first != null) spreads += first..first
                if (side == begins) waiting = page else spreads += page..page
            }
            side != null -> spreads += (first ?: page)..page
            first == null -> waiting = page
            else -> spreads += first..page
        }
    }
    waiting?.let { spreads += it..it }
    return spreads
}

/**
 * The book's [readingOrder], each page alone where two are side by side, as [spreadsOf] pairs them
 * in a book read [rightToLeft], told to Readium to go in the centre: Readium keeps a page alone on
 * its own side of the spine, an empty page beside it, but shows one in the centre in the middle, as
 * a comic's is. The pages it pairs stay paired, as a page alone flushes the one before it either
 * way.
 */
internal fun centringAlone(readingOrder: List<Link>, rightToLeft: Boolean): List<Link> {
    val alone =
        spreadsOf(readingOrder.map { it.properties.page }, rightToLeft)
            .filter { it.first == it.last }
            .mapTo(mutableSetOf()) { it.first }
    return readingOrder.mapIndexed { page, link ->
        if (page in alone && link.properties.page != PageSide.CENTER) {
            link.copy(properties = link.properties.add(mapOf(PAGE_SIDE to PageSide.CENTER.value)))
        } else {
            link
        }
    }
}

/**
 * The book's pages on the desk, [twoPages] side by side or not, above what's at their foot, which
 * shows while that's [footShown]: the footer, or the read-aloud bar while the book is read aloud;
 * the way back after a jump, or to the start of a book that opened at its end; and what text
 * selected on them can be done with. A tap that isn't a page turn, a link or on a highlight goes to
 * [taps]; a link goes to the [jumps]. The pages are turned by [turns], once they're laid out.
 */
@Composable
private fun BoxWithConstraintsScope.FixedPage(
    state: ReaderUiState.Reading,
    rendition: Rendition.Fixed,
    twoPages: Boolean,
    speech: SpeechState?,
    footShown: Boolean,
    taps: BarsToggle,
    turns: FixedTurns?,
    jumps: FixedJumps,
    actions: ReaderActions,
    onVoices: () -> Unit,
) {
    var barHeight by remember { mutableStateOf(0.dp) }
    val controller = rendition.state.controller
    val highlighter = rememberHighlighter(turns, taps, jumps.links, state.tapSides)
    val kept = keptBars()
    val foot = pagesFootRoom(readAloud = speech != null, barHeight, kept)
    FixedPages(state, rendition, twoPages, kept, foot, highlighter, taps, turns)
    if (footShown) {
        PageFoot(
            state = state,
            speech = speech,
            actions = actions.readAloud,
            onVoices = onVoices,
            onReadAloudRoom = { barHeight = it },
        )
    }
    BackTo(
        offer =
            backOfferOf(state.jumps.latest?.fromPage, state.startAgain, state.further).takeIf {
                footShown
            },
        eink = state.eink,
        foot = foot,
        kept = kept,
        onBack = jumps::back,
        onStartAgain = jumps::startAgain,
    )
    val pageTaps = highlighter.taps
    SelectionTools(
        highlighter = highlighter,
        state = state,
        actions = actions.highlights,
        lookAt = { controller?.selectionLook(pageTaps::onScreen) },
        find = { it.selected(pageTaps, actions.highlights.lettersOf) },
    )
}

/**
 * The [rendition]'s pages as Readium shows them, [twoPages] side by side or not, clear of the bars
 * Android [kept] and of the [foot]: a tap at a side, or TalkBack's actions, turns them, by [turns],
 * and in e-ink a swipe does at once; a tap that isn't a page turn, a link or on a highlight goes to
 * [taps], and the [highlighter] takes the rest.
 */
@Composable
private fun FixedPages(
    state: ReaderUiState.Reading,
    rendition: Rendition.Fixed,
    twoPages: Boolean,
    kept: WindowInsets,
    foot: Dp,
    highlighter: Highlighter,
    taps: BarsToggle,
    turns: FixedTurns?,
) {
    val scope = rememberCoroutineScope()
    val screen = LocalView.current
    val controller = rendition.state.controller
    // Laid out again, Readium leaves the pages it has shown where they were, so after one page or
    // two side by side, or a new direction, those pages would show at the places of others: the
    // pages are shown afresh as Readium lays them out. Until it has the book on the page, it lays
    // them out as asked.
    val laidOut = controller?.settings
    key(
        laidOut?.readingProgression?.let { it == ReadingProgression.RTL } ?: rendition.rightToLeft,
        laidOut?.spreads ?: twoPages,
    ) {
        FixedWebRendition(
            state = rendition.state,
            // Readium centres the pages in all the room it has, whatever it's asked to keep clear,
            // so the room kept for the camera at the side, as for a comic, for the bars Android
            // keeps and for the foot is left out of it.
            modifier =
                Modifier.windowInsetsPadding(
                        WindowInsets.displayCutout
                            .only(WindowInsetsSides.Horizontal)
                            .union(kept.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    )
                    .padding(bottom = foot)
                    .einkSwipes(state.eink, screen, turns, scope)
                    .pageActions(pageActionLabels(), { turns?.turnIn(scope, it) }, taps.toggle)
                    .then(highlighter.taps.placing),
            backgroundColor = state.desk,
            windowInsets = WindowInsets(),
            inputListener = highlighter.taps,
            hyperlinkListener = highlighter.taps,
            decorationListener = highlighter.taps,
            textSelectionActionModeCallback = highlighter.selection,
        )
    }
}

/**
 * The bars over and under the pages, while they're [shown], with the buttons a comic has: right to
 * left, and [twoPages] side by side. The bookmark is filled in while a page shown is [bookmarked],
 * and the contents and the search hide again while they're the [panel] beside the pages. Read-aloud
 * starts at the page [readFrom] gives.
 */
@Composable
private fun BoxScope.FixedBars(
    state: ReaderUiState.Reading,
    rightToLeft: Boolean,
    twoPages: Boolean,
    shown: Boolean,
    bookmarked: Boolean,
    actions: ReaderActions,
    onBack: () -> Unit,
    panel: Sheet,
    onSheet: (Sheet) -> Unit,
    onSeek: (Double) -> Unit,
    onBookmark: () -> Unit,
    readFrom: () -> PageInView?,
) {
    Bars(
        state = state,
        shown = shown,
        bookmarked = bookmarked,
        onBack = onBack,
        panel = panel,
        onSheet = onSheet,
        onSeek = onSeek,
        onBookmark = onBookmark,
        onReadAloud = { on ->
            if (on) actions.readAloud.start(readFrom()) else actions.readAloud.stop()
        },
        detail = directionAndPages(rightToLeft, twoPages),
    ) {
        BarToggle(
            icon = KendaiIcons.RightToLeft,
            label = stringResource(R.string.reader_right_to_left),
            on = rightToLeft,
            onToggle = actions.setRightToLeft,
        )
        BarToggle(
            icon = KendaiIcons.TwoPages,
            label = stringResource(R.string.reader_two_pages),
            on = twoPages,
            onToggle = actions.setTwoPages,
        )
    }
}

/**
 * What the reader does around the pages: turns them by [turns] with the page-turn buttons, and the
 * volume keys unless Settings says not to, except that they set the volume while the book is read
 * aloud; of the [sheets], the search has the keys while it covers the pages, and a panel beside
 * them the arrows while it has the keys. Says where the reader is as they move, by their [place],
 * unless the book is [leaving]; marks the highlights, the sentence being read aloud and the words
 * [found] that the reader went to; follows the voice; and hides Android's bars with its own,
 * bringing them back as the book is left.
 */
@Composable
private fun FixedEffects(
    state: ReaderUiState.Reading,
    controller: FixedWebRenditionController?,
    turns: FixedTurns?,
    place: FixedPlace,
    found: Locator?,
    barsShown: Boolean,
    leaving: Boolean,
    sheets: ReaderSheets<Sheet>,
    actions: ReaderActions,
) {
    val sentence = (state.readAloud as? ReadAloudUi.On)?.speech?.sentence
    val scope = rememberCoroutineScope()
    if (!sheets.over(Sheet.Search)) {
        PageKeys(
            arrowsTurnPages = !barsShown && !sheets.panelHasKeys,
            volumeTurnsPages = state.volumeTurnsPages && sentence == null,
        ) { turn ->
            turns?.let { scope.launch { it.turn(turn) } }
        }
    }
    ImmersiveBars(shown = barsShown || leaving)
    // Once Readium has the book on the page.
    controller?.let {
        ReportMoves(it, place, state.whereabouts.pages, leaving, actions.onLocation)
        FollowTheVoiceOnPages(it, state.highlights.orEmpty(), sentence, found, state.eink)
    }
}

/**
 * Reports where the reader is in the book of [pages] pages [controller] shows, their [place], as
 * they move, except while the book is [leaving] or the pages are laid out anew.
 */
@Composable
private fun ReportMoves(
    controller: FixedWebRenditionController,
    place: FixedPlace,
    pages: Int,
    leaving: Boolean,
    onLocation: (Locator, (Locator) -> Boolean) -> Unit,
) {
    val report by rememberUpdatedState(onLocation)
    val isLeaving by rememberUpdatedState(leaving)
    LaunchedEffect(controller, place, pages) {
        snapshotFlow { Triple(controller.location, controller.canMoveForward, place.layingOut) }
            .collect { (location, more, layingOut) ->
                if (layingOut || isLeaving) return@collect
                val here = location.toLocator()
                val two = controller.settings.spreads
                val at = place.moveTo(here, two)
                report(at.readThrough(pages, last = !more), place.screenOf(here, two))
            }
    }
}

/**
 * The pages follow the voice: the [sentence] being read aloud is marked, as are the book's
 * [highlights] and the words [found] that the reader went to, black in [eink], and the book turns
 * to the sentence's page as each one starts.
 */
@Composable
private fun FollowTheVoiceOnPages(
    controller: FixedWebRenditionController,
    highlights: List<HighlightRow>,
    sentence: Locator?,
    found: Locator?,
    eink: Boolean,
) {
    LaunchedEffect(controller, highlights, sentence, found, eink) {
        // The pages keep their own colours, light as a rule, so the marks are the light looks'.
        controller.decorations =
            marksOn(highlights, sentence, found, ReadingTheme.Paper, eink) {
                FixedWebDecorationLocation(it)
            }
    }
    LaunchedEffect(controller, sentence) {
        // Going to a page that's shown already leaves it be.
        sentence?.let { controller.goTo(FixedWebGoLocation(it.href.removeFragment())) }
    }
}

/**
 * Shows the pages [twoPages] side by side or one at a time, turning right to left if [rightToLeft]
 * says so, or as the book says for null, staying at the reader's [place]; the same layout as before
 * leaves them be.
 */
@Composable
private fun LayOutPages(
    controller: FixedWebRenditionController?,
    twoPages: Boolean,
    rightToLeft: Boolean?,
    place: FixedPlace,
) {
    LaunchedEffect(controller, twoPages, rightToLeft, place) {
        val pages = controller ?: return@LaunchedEffect
        val wanted = fixedPreferencesOf(twoPages, rightToLeft)
        if (pages.preferences == wanted) return@LaunchedEffect
        // Readium keeps to the left of two pages shown, the later one when they turn right to
        // left, so it's taken back to the reader's page: the one shown, or the one of two side by
        // side that they're on. Where it is meanwhile is the layout's.
        val shown = place.at?.href ?: pages.location.href
        place.layingOut = true
        try {
            pages.preferences = wanted
            pages.goTo(FixedWebGoLocation(shown))
        } finally {
            place.layingOut = false
        }
    }
}

/**
 * The page of [pages], the book's reading order, served at [url], if that's where Readium serves
 * the book's pages. As when Readium finds a page itself, the address need only be the page's
 * written another way, and what follows the page's own address goes.
 */
internal fun pageServedAt(url: AbsoluteUrl, pages: List<Url>): Url? {
    if (url.host != BOOK_HOST) return null
    val href = BOOK_ROOT.relativize(url).removeQuery().removeFragment()
    return pages.firstOrNull { it.isEquivalent(href) }
}

/** What the pages lie on: the theme's desk, or white in e-ink. */
private val ReaderUiState.Reading.desk: Color
    get() = if (eink) Color.White else look.theme.desk

/** A fixed-layout page, which shows whole: read aloud, it's read from its top. */
private fun wholePage(href: Url) = PageInView(href, start = 0.0, end = 1.0, scrolls = false)

/** A fixed-layout book's pages, turned once they're laid out. */
private typealias FixedTurns = TurnsOnceLaidOut<FixedWebSelectionLocation>

/** What Readium calls the side of the spine a page goes on, among a link's properties. */
private const val PAGE_SIDE = "page"

/** Where Readium serves the book's own files to its pages. */
private const val BOOK_HOST = "readium_package"
private val BOOK_ROOT = checkNotNull(AbsoluteUrl("https://$BOOK_HOST/"))

/**
 * In [eink], where pages don't slide, a swipe turns [pages] at once, in [scope], rather than
 * Readium's pager dragging them across, unless the page on the [screen] is zoomed in and can pan
 * the way the finger heads.
 */
private fun Modifier.einkSwipes(
    eink: Boolean,
    screen: View,
    pages: OverflowController?,
    scope: CoroutineScope,
): Modifier =
    if (eink) swipesTurnAtOnce(pages, screen::pagePans) { pages?.turnIn(scope, it) } else this

/** Turns the pages as TalkBack asks, which has no coroutine of its own to turn them in. */
private fun OverflowController.turnIn(scope: CoroutineScope, move: PageTurn) {
    scope.launch { turn(move) }
}
