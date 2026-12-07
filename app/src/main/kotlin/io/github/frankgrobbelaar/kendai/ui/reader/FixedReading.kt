@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.ReadingTheme
import io.github.frankgrobbelaar.kendai.speech.PageInView
import io.github.frankgrobbelaar.kendai.speech.SpeechState
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.launch
import org.readium.navigator.common.Decoration
import org.readium.navigator.common.HyperlinkListener
import org.readium.navigator.common.InputListener
import org.readium.navigator.common.LinkContext
import org.readium.navigator.common.NavigationController
import org.readium.navigator.common.defaultHyperlinkListener
import org.readium.navigator.common.defaultInputListener
import org.readium.navigator.web.fixedlayout.FixedWebDecorationLocation
import org.readium.navigator.web.fixedlayout.FixedWebGoLocation
import org.readium.navigator.web.fixedlayout.FixedWebLocation
import org.readium.navigator.web.fixedlayout.FixedWebRendition
import org.readium.navigator.web.fixedlayout.FixedWebRenditionController
import org.readium.r2.navigator.preferences.ReadingProgression
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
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
    var sheet by rememberSaveable { mutableStateOf(Sheet.None) }
    val controller = rendition.state.controller
    val speech = (state.readAloud as? ReadAloudUi.On)?.speech
    val scope = rememberCoroutineScope()
    FixedEffects(state, controller, barsShown, leaving, actions.onLocation)
    // Once the book is read aloud, the page shows with the read-aloud bar under it.
    LaunchedEffect(speech != null) { if (speech != null) barsShown = false }
    // A jump the reader makes, after which the voice reads on from the page they jumped to.
    val jump: (Url) -> Unit = { href ->
        val reading = speech != null
        if (controller != null) {
            if (reading) actions.readAloud.hold()
            scope.launch {
                controller.goTo(FixedWebGoLocation(href.removeFragment()))
                if (reading) actions.readAloud.from(wholePage(href))
            }
        }
    }
    BoxWithConstraints(modifier.fillMaxSize().background(state.desk)) {
        // Two pages side by side on a wide screen, unless the reader chose.
        val twoPages = rendition.layout.twoPages ?: (maxWidth > maxHeight)
        LayOutPages(controller, twoPages, rendition.layout.rightToLeft)
        FixedPage(
            state = state,
            rendition = rendition,
            twoPages = twoPages,
            speech = speech,
            footShown = !barsShown,
            taps = remember { BarsToggle { barsShown = !barsShown } },
            actions = actions.readAloud,
            onVoices = { sheet = Sheet.Voices },
        )
        FixedBars(
            state = state,
            rightToLeft = rendition.rightToLeft,
            twoPages = twoPages,
            shown = barsShown,
            actions = actions,
            onBack = onBack,
            onSheet = { sheet = it },
            onSeek = { progression -> actions.locatorAt(progression)?.let { jump(it.href) } },
            // Reading starts at the top of the page, or of the first of the two shown.
            readFrom = { controller?.location?.href?.let(::wholePage) },
        )
    }
    Sheets(
        sheet = sheet,
        state = state,
        actions = actions,
        onGo = { item ->
            sheet = Sheet.None
            barsShown = false
            jump(item.href)
        },
        onDismiss = { sheet = Sheet.None },
    )
}

/**
 * The book's pages on the desk, [twoPages] side by side or not, above what's at their foot, which
 * shows while that's [footShown]: the footer, or the read-aloud bar while the book is read aloud. A
 * tap that isn't a page turn or a link goes to [taps].
 */
@Composable
private fun BoxScope.FixedPage(
    state: ReaderUiState.Reading,
    rendition: Rendition.Fixed,
    twoPages: Boolean,
    speech: SpeechState?,
    footShown: Boolean,
    taps: InputListener,
    actions: ReadAloudActions,
    onVoices: () -> Unit,
) {
    var barHeight by remember { mutableStateOf(0.dp) }
    // The footer's room stays until the read-aloud bar has said its own, so the pages move once.
    val foot = if (speech != null) maxOf(barHeight, FOOTER_ROOM) else FOOTER_ROOM
    // Laid out again, Readium leaves the pages it has shown where they were, so after one page or
    // two side by side, or a new direction, those pages would show at the places of others: the
    // pages are shown afresh as Readium lays them out. Until it has the book on the page, it lays
    // them out as asked.
    val laidOut = rendition.state.controller?.settings
    key(
        laidOut?.readingProgression?.let { it == ReadingProgression.RTL } ?: rendition.rightToLeft,
        laidOut?.spreads ?: twoPages,
    ) {
        FixedWebRendition(
            state = rendition.state,
            // Readium centres the pages in all the room it has, whatever it's asked to keep clear,
            // so the room kept for the camera at the side, as for a comic, and for the foot is
            // left out of it.
            modifier =
                Modifier.windowInsetsPadding(
                        WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)
                    )
                    .padding(bottom = foot),
            backgroundColor = state.desk,
            windowInsets = WindowInsets(),
            inputListener =
                defaultInputListener(rendition.state.controller, fallbackListener = taps),
            hyperlinkListener = pageLinks(rendition.state.controller, rendition.pages),
        )
    }
    if (footShown) {
        PageFoot(
            state = state,
            speech = speech,
            actions = actions,
            onVoices = onVoices,
            onReadAloudRoom = { barHeight = it },
        )
    }
}

/**
 * The bars over and under the pages, while they're [shown], with the buttons a comic has: right to
 * left, and [twoPages] side by side. Read-aloud starts at the page [readFrom] gives.
 */
@Composable
private fun BoxScope.FixedBars(
    state: ReaderUiState.Reading,
    rightToLeft: Boolean,
    twoPages: Boolean,
    shown: Boolean,
    actions: ReaderActions,
    onBack: () -> Unit,
    onSheet: (Sheet) -> Unit,
    onSeek: (Double) -> Unit,
    readFrom: () -> PageInView?,
) {
    Bars(
        state = state,
        shown = shown,
        onBack = onBack,
        onSheet = onSheet,
        onSeek = onSeek,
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
 * What the reader does around the pages: turns them with the volume keys and page-turn buttons,
 * except that the volume keys set the volume while the book is read aloud; says where the reader is
 * as they move, unless the book is [leaving]; follows the voice; and hides Android's bars with its
 * own, bringing them back as the book is left.
 */
@Composable
private fun FixedEffects(
    state: ReaderUiState.Reading,
    controller: FixedWebRenditionController?,
    barsShown: Boolean,
    leaving: Boolean,
    onLocation: (Locator) -> Unit,
) {
    val sentence = (state.readAloud as? ReadAloudUi.On)?.speech?.sentence
    val scope = rememberCoroutineScope()
    PageKeys(arrowsTurnPages = !barsShown, volumeTurnsPages = sentence == null) { turn ->
        controller?.let { scope.launch { it.turn(turn) } }
    }
    ImmersiveBars(shown = barsShown || leaving)
    // Once Readium has the book on the page.
    controller?.let {
        ReportMoves(it, state.whereabouts.pages, leaving, onLocation)
        // The pages keep their own colours, light as a rule, so the mark is the light looks' one.
        FollowTheVoiceOnPages(it, sentence, sentenceMark(ReadingTheme.Paper, state.eink))
    }
}

/**
 * Reports where the reader is in the book of [pages] pages [controller] shows, as they move, except
 * while the book is [leaving].
 */
@Composable
private fun ReportMoves(
    controller: FixedWebRenditionController,
    pages: Int,
    leaving: Boolean,
    onLocation: (Locator) -> Unit,
) {
    val report by rememberUpdatedState(onLocation)
    val isLeaving by rememberUpdatedState(leaving)
    LaunchedEffect(controller, pages) {
        snapshotFlow { controller.location to controller.canMoveForward }
            .collect { (location, more) ->
                if (!isLeaving) report(location.toLocator().readThrough(pages, last = !more))
            }
    }
}

/**
 * The pages follow the voice: the [sentence] being read aloud is marked in [style], and the book
 * turns to its page as each one starts. Nothing is marked once the book isn't read aloud.
 */
@Composable
private fun FollowTheVoiceOnPages(
    controller: FixedWebRenditionController,
    sentence: Locator?,
    style: Decoration.Style,
) {
    LaunchedEffect(controller, sentence, style) {
        val location = sentence?.let { FixedWebDecorationLocation(it) }
        controller.decorations =
            if (location == null) persistentMapOf()
            else
                persistentMapOf(
                    READ_ALOUD to
                        persistentListOf(Decoration(Decoration.Id(READ_ALOUD), location, style))
                )
        // Going to a page that's shown already leaves it be.
        sentence?.let { controller.goTo(FixedWebGoLocation(it.href.removeFragment())) }
    }
}

/**
 * Shows the pages [twoPages] side by side or one at a time, turning right to left if [rightToLeft]
 * says so, or as the book says for null, staying at the page shown; the same layout as before
 * leaves them be.
 */
@Composable
private fun LayOutPages(
    controller: FixedWebRenditionController?,
    twoPages: Boolean,
    rightToLeft: Boolean?,
) {
    LaunchedEffect(controller, twoPages, rightToLeft) {
        val pages = controller ?: return@LaunchedEffect
        val wanted = fixedPreferencesOf(twoPages, rightToLeft)
        if (pages.preferences == wanted) return@LaunchedEffect
        // Readium keeps to the left of two pages shown, the later one when they turn right to
        // left, so it's taken back to the page that was shown, the earlier one.
        val shown = pages.location.href
        pages.preferences = wanted
        pages.goTo(FixedWebGoLocation(shown))
    }
}

/**
 * Follows the links on the pages to others. Readium gives a link on either of two pages side by
 * side as the address the page it points to is served at, which is turned back into that page of
 * [pages], the book's reading order.
 */
@Composable
private fun pageLinks(
    controller: FixedWebRenditionController?,
    pages: ImmutableList<Url>,
): HyperlinkListener {
    val scope = rememberCoroutineScope()
    val served: NavigationController<FixedWebLocation, *>.(AbsoluteUrl, LinkContext?) -> Unit =
        remember(scope, pages) {
            { url, _ -> pageServedAt(url, pages)?.let { scope.launch { goTo(it) } } }
        }
    return defaultHyperlinkListener(controller, onExternalLinkActivated = served)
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

/** Where Readium serves the book's own files to its pages. */
private const val BOOK_HOST = "readium_package"
private val BOOK_ROOT = checkNotNull(AbsoluteUrl("https://$BOOK_HOST/"))
