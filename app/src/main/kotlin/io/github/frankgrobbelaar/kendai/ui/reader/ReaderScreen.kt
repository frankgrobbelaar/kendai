@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.ui.reader

import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import io.github.frankgrobbelaar.kendai.Margins
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.ReadingFont
import io.github.frankgrobbelaar.kendai.ReadingTheme
import io.github.frankgrobbelaar.kendai.Spacing
import io.github.frankgrobbelaar.kendai.files.nameOf
import io.github.frankgrobbelaar.kendai.files.serverIdOf
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.speech.PageInView
import io.github.frankgrobbelaar.kendai.speech.SpeechState
import io.github.frankgrobbelaar.kendai.speech.VoiceChoice
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.reader.guide.GuideRoute
import io.github.frankgrobbelaar.kendai.ui.reader.pages.PagesRoute
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import org.readium.navigator.common.HyperlinkListener
import org.readium.navigator.common.InputListener
import org.readium.navigator.common.LinkContext
import org.readium.navigator.common.NavigationController
import org.readium.navigator.common.OverflowController
import org.readium.navigator.common.TapContext
import org.readium.navigator.common.TapEvent
import org.readium.navigator.common.TextAnchor
import org.readium.navigator.common.moveLeft
import org.readium.navigator.common.moveRight
import org.readium.navigator.web.reflowable.ReflowableWebDecorationLocation
import org.readium.navigator.web.reflowable.ReflowableWebGoLocation
import org.readium.navigator.web.reflowable.ReflowableWebRendition
import org.readium.navigator.web.reflowable.ReflowableWebRenditionController
import org.readium.navigator.web.reflowable.ReflowableWebRenditionState
import org.readium.r2.navigator.preferences.ReadingProgression
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.AbsoluteUrl
import org.readium.r2.shared.util.Url

/**
 * A book open in the reader: the file at [path], known by its [fingerprint], and by the [title] the
 * library shows it by, if it has one, while it opens; one just [cleaned] up says what that did.
 */
@Serializable
data class ReadBook(
    val fingerprint: String,
    val path: String,
    val title: String = "",
    val cleaned: Cleaned? = null,
) : NavKey {
    /** The file's name, for saying which book couldn't be opened. */
    val name: String
        get() = nameOf(path)

    /** Whether the book is fixed pages, as a PDF or a comic is, rather than reflowed text. */
    val hasPages: Boolean
        get() = BookFormat.of(name) in PAGED

    /** Whether the book is a plain-text guide, read in its own fixed-width layout. */
    val isGuide: Boolean
        get() = BookFormat.of(name) == BookFormat.Txt

    /** Whether the book's file is on a server, and is fetched to be read. */
    val onServer: Boolean
        get() = serverIdOf(path) != null
}

/**
 * The formats kendai's own page reader shows. Not in [ReadBook]'s companion: a serializable class's
 * companion holds its serializer, which has to stay public.
 */
private val PAGED =
    setOf(BookFormat.Pdf, BookFormat.Cbz, BookFormat.Cbr, BookFormat.Cb7, BookFormat.Cbt)

/** What the reader's screen asks for: moves are reported, choices are made. */
@Immutable
class ReaderActions(
    val onLocation: (Locator) -> Unit,
    /** Where a page that far through the book starts. */
    val locatorAt: (Double) -> Locator?,
    val setTheme: (ReadingTheme) -> Unit,
    val toggleNight: () -> Unit,
    val setFont: (ReadingFont) -> Unit,
    /** The text a size larger, or smaller for a negative step. */
    val stepSize: (Int) -> Unit,
    val setSpacing: (Spacing) -> Unit,
    val setMargins: (Margins) -> Unit,
    val setJustify: (Boolean) -> Unit,
    val setScroll: (Boolean) -> Unit,
    /** Two pages side by side in a fixed-layout book, or one. */
    val setTwoPages: (Boolean) -> Unit,
    val setRightToLeft: (Boolean) -> Unit,
    val readAloud: ReadAloudActions,
    /** Marks the page at a place, unless it's marked there already. */
    val bookmark: (Locator) -> Unit,
    /** Says what words the page marked at a place starts with, once they've been read off it. */
    val describeBookmark: (Locator, String) -> Unit,
    /**
     * Gives a fixed-layout book's page marked at a place the first words of its text, read from the
     * book, as the page can't be asked for them.
     */
    val describePage: (Locator) -> Unit,
    val bookmarks: BookmarkActions,
    val highlights: HighlightActions,
    val search: SearchActions,
    /** A jump is about to be made, from where the reader is. */
    val jumping: () -> Unit,
    /** Forgets the latest jump, saying where it started, for Back to go there; null if none. */
    val back: () -> Locator?,
    /** A jump or a Back got where it was going. */
    val arrived: () -> Unit,
    /** The reader went where another device got further, or stayed: it isn't offered again. */
    val answerFurther: () -> Unit = {},
    /** Where the screen is in its chapter's text, as the page says. */
    val onTextShown: (TextOnScreen) -> Unit = {},
)

/** What the reader asks of read-aloud. */
@Immutable
class ReadAloudActions(
    /** Starts reading from the page on the screen, if it's known. */
    val start: (PageInView?) -> Unit,
    val stop: () -> Unit,
    val playOrPause: () -> Unit,
    val previous: () -> Unit,
    val next: () -> Unit,
    val setSpeed: (Double) -> Unit,
    /** Pauses so many minutes from now, or not at all for null. */
    val sleepIn: (Int?) -> Unit,
    val choose: (VoiceChoice) -> Unit,
    val sample: (VoiceChoice) -> Unit,
    val stopSample: () -> Unit,
    val refreshVoices: () -> Unit,
    /** Holds the voice while the reader jumps somewhere else in the book. */
    val hold: () -> Unit,
    /** Reads on from the page the reader jumped to, if it's known. */
    val from: (PageInView?) -> Unit,
)

/**
 * The reader for [book]. One on a server is fetched first, and read from its copy; if it can't be,
 * the server can be edited ([onEditServer]). A guide kendai can't read, as UTF-16, can be converted
 * to UTF-8 ([onConvertGuide]). A book just cleaned up says what that did, over it.
 */
@Composable
fun ReaderRoute(
    book: ReadBook,
    onBack: () -> Unit,
    onEditServer: (Server) -> Unit,
    modifier: Modifier = Modifier,
    onConvertGuide: (() -> Unit)? = null,
) {
    Box(modifier.fillMaxSize()) {
        if (book.onServer) {
            ServerBookRoute(
                book = book,
                onBack = onBack,
                onEditServer = onEditServer,
                modifier = Modifier.fillMaxSize(),
                onConvert = onConvertGuide,
            )
        } else {
            BookRoute(
                book = book,
                onBack = onBack,
                modifier = Modifier.fillMaxSize(),
                onConvert = onConvertGuide,
            )
        }
        book.cleaned?.let {
            CleanedNotice(book.title, it, Modifier.align(Alignment.BottomCenter))
        }
    }
}

/**
 * The reader for [book], a file on the phone: the page reader for a PDF or a comic, the guide
 * reader for a plain-text guide, Readium's for the rest. A guide it can't read can be converted to
 * UTF-8 ([onConvert]), if it's offered.
 */
@Composable
internal fun BookRoute(
    book: ReadBook,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onConvert: (() -> Unit)? = null,
) {
    when {
        book.hasPages -> PagesRoute(book = book, onBack = onBack, modifier = modifier)
        book.isGuide ->
            GuideRoute(book = book, onBack = onBack, modifier = modifier, onConvert = onConvert)
        else -> ReadiumRoute(book = book, onBack = onBack, modifier = modifier)
    }
}

@Composable
private fun ReadiumRoute(
    book: ReadBook,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ReaderViewModel = viewModel(factory = ReaderViewModel.factory(book)),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // The place is saved before Android might close kendai in the background.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.saveNow() }
    // Readium's page is waited for only while the reader is on the screen.
    LifecycleStartEffect(viewModel) {
        viewModel.onScreen(true)
        onStopOrDispose { viewModel.onScreen(false) }
    }
    val leaving =
        LocalNavAnimatedContentScope.current.transition.targetState == EnterExitState.PostExit
    val actions = remember(viewModel) { viewModel.actions() }
    val reading = state as? ReaderUiState.Reading
    TapZonesOnce(
        reading = reading?.onPage == true,
        rightToLeft = reading?.rightToLeft == true,
        modifier = modifier,
    ) {
        ReaderScreen(state = state, actions = actions, leaving = leaving, onBack = onBack)
    }
}

/** What the reader's screen does, each by this view model. */
private fun ReaderViewModel.actions(): ReaderActions =
    ReaderActions(
        onLocation = ::onLocation,
        locatorAt = ::locatorAt,
        setTheme = ::setTheme,
        toggleNight = ::toggleNight,
        setFont = ::setFont,
        stepSize = ::stepSize,
        setSpacing = ::setSpacing,
        setMargins = ::setMargins,
        setJustify = ::setJustify,
        setScroll = ::setScroll,
        setTwoPages = ::setTwoPages,
        setRightToLeft = ::setRightToLeft,
        readAloud =
            ReadAloudActions(
                start = ::startReadingAloud,
                stop = ::stopReadingAloud,
                playOrPause = ::playOrPause,
                previous = ::previousSentence,
                next = ::nextSentence,
                setSpeed = ::setReadingSpeed,
                sleepIn = ::sleepIn,
                choose = ::chooseVoice,
                sample = ::sampleVoice,
                stopSample = ::stopSample,
                refreshVoices = ::refreshVoices,
                hold = ::holdReadingAloud,
                from = ::readAloudFrom,
            ),
        bookmark = bookmarks::add,
        describeBookmark = bookmarks::describe,
        describePage = bookmarks::describePage,
        bookmarks =
            BookmarkActions(
                rename = bookmarks::rename,
                remove = bookmarks::remove,
            ),
        highlights = highlights.actions,
        search = SearchActions(find = search::start, stop = search::stop),
        jumping = ::jumping,
        back = ::back,
        arrived = ::arrived,
        answerFurther = furtherOffer::answered,
        onTextShown = gauge::shown,
    )

/**
 * The reader, as on the design's read-a-book board: the page fills the screen with a slim footer; a
 * tap in the middle brings the bars, taps at the sides and the volume keys turn pages. While the
 * book is [leaving], fading back to the library, its page no longer reports moves.
 */
@Composable
fun ReaderScreen(
    state: ReaderUiState,
    actions: ReaderActions,
    leaving: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BarIcons(darkPage = !state.eink && state.look.theme.isDark)
    ReaderTheme(readerColors(state.look.theme, state.eink)) {
        // The book's title and the way back show at once, over the page Readium is making ready,
        // until it's on the screen.
        val opening =
            when (state) {
                is ReaderUiState.Opening -> state.title
                is ReaderUiState.Reading -> state.title.takeUnless { state.onPage }
                is ReaderUiState.Failed -> null
            }
        val progress = (state as? ReaderUiState.Opening)?.progress
        val late = (state as? ReaderUiState.Reading)?.late == true
        Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            OpeningOver(opening, progress, late, state.eink, onBack) {
                when (state) {
                    is ReaderUiState.Opening -> Unit
                    is ReaderUiState.Failed -> Failed(state.why, state.title, state.name, onBack)
                    is ReaderUiState.Reading -> Reading(state, actions, leaving, onBack)
                }
            }
        }
    }
}

/** Readium's hold on the book's page, once it has the page on the screen. */
private val ReaderUiState.Reading.controller: OverflowController?
    get() =
        when (rendition) {
            is Rendition.Reflowed -> rendition.state.controller
            is Rendition.Fixed -> rendition.state.controller
        }

/** Whether Readium has the book's page on the screen: until it has, it can't say where it is. */
private val ReaderUiState.Reading.onPage: Boolean
    get() = controller != null

/** Whether Readium lays the book out right to left, so a tap on the left turns forward. */
private val ReaderUiState.Reading.rightToLeft: Boolean
    get() = controller?.overflow?.readingProgression == ReadingProgression.RTL

/**
 * What's on top of the page, if anything; or [beside] it, in a window wide enough for a panel
 * there.
 */
internal enum class Sheet(val beside: Boolean = false) {
    None,
    Contents(beside = true),
    /** The search, a page of its own over the book's. */
    Search(beside = true),
    Appearance,
    Voices,
}

@Composable
private fun Reading(
    state: ReaderUiState.Reading,
    actions: ReaderActions,
    leaving: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (state.screenOn) KeepScreenOn()
    when (val rendition = state.rendition) {
        is Rendition.Reflowed ->
            ReflowedReading(state, rendition, actions, leaving, onBack, modifier)
        is Rendition.Fixed -> FixedReading(state, rendition, actions, leaving, onBack, modifier)
    }
}

/** A book whose text Readium reflows in the reader's look, in pages or scrolling. */
@Composable
private fun ReflowedReading(
    state: ReaderUiState.Reading,
    rendition: Rendition.Reflowed,
    actions: ReaderActions,
    leaving: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var barsShown by rememberSaveable { mutableStateOf(false) }
    val sheets = rememberReaderSheets(Sheet.None, Sheet::beside)
    val controller = rendition.state.controller
    // Once Readium has the book on the page.
    val keeper = controller?.let {
        rememberPlaceKeeper(it, rendition.preferences, leaving, state.openedAt, actions.onLocation)
    }
    val speech = (state.readAloud as? ReadAloudUi.On)?.speech
    val screen = LocalView.current
    val pageOnScreen = suspend { controller?.pageInView(state.scrolling, screen) }
    val scope = rememberCoroutineScope()
    val found = rememberFoundMark<Locator> { controller?.location }
    ReaderEffects(state, controller, keeper, found.words, barsShown, leaving, sheets)
    ChapterOnScreen(controller, state.contents, actions.onTextShown)
    // Once the book is read aloud, the page shows with the read-aloud bar under it.
    LaunchedEffect(speech != null) { if (speech != null) barsShown = false }
    val jumps =
        rememberJumps(keeper, speech != null, state.jumps.latest != null, actions, pageOnScreen)
    val here by rememberBookmarksOnScreen(controller, state.bookmarks)
    // The panel narrows the page, which Readium lays out again elsewhere in the text.
    val panel = rememberPanelRoom(sheets.panelOpen) { keeper?.resize() }
    Box(modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize().besidePanel(panel)) {
            Page(
                state = state,
                rendition = rendition.state,
                keeper = keeper,
                speech = speech,
                footShown = !barsShown,
                taps = remember { BarsToggle { barsShown = !barsShown } },
                links = jumps.links,
                actions = actions,
                onVoices = { sheets.show(Sheet.Voices) },
                onBackTo = jumps::back,
                onStartAgain = { jumps.seek(0.0) },
            )
            ReflowedBars(
                state = state,
                shown = barsShown,
                bookmarked = here.isNotEmpty(),
                actions = actions,
                onBack = onBack,
                panel = sheets.panel,
                onSheet = sheets::show,
                onSeek = jumps::seek,
                onBookmark = { scope.toggleBookmark(here, controller, screen, actions) },
                pageOnScreen = pageOnScreen,
            )
        }
        Box(sheets.focusWatch) {
            ReflowedSheets(sheets, state, actions, jumps, found, onPutAway = { barsShown = false })
        }
    }
    FurtherDialog(state.further, jumps::goTo, actions.answerFurther)
}

/**
 * What's open over a reflowed book's page, or beside it, of its [sheets]: going somewhere from it
 * with the [jumps], once the book is on the page to go somewhere in, puts it and the bars away,
 * with [onPutAway], unless it's beside the page; a find's words are marked with [found] as the jump
 * there is under way.
 */
@Composable
private fun ReflowedSheets(
    sheets: ReaderSheets<Sheet>,
    state: ReaderUiState.Reading,
    actions: ReaderActions,
    jumps: ReflowedJumps,
    found: FoundMark<Locator>,
    onPutAway: () -> Unit,
) {
    // False until the book is on the page.
    fun goFromSheet(
        landed: () -> Unit = {},
        move: suspend ReflowableWebRenditionController.() -> Unit,
    ): Boolean {
        val going = jumps.jump(landed, move)
        if (going) sheets.afterGoing(onPutAway)
        return going
    }
    Sheets(
        sheets = sheets,
        state = state,
        actions = actions,
        onGo = { item -> goFromSheet { goTo(item.href) } },
        onBookmark = { goFromSheet { goTo(ReflowableWebGoLocation(it.locator)) } },
        // Readium finds the words on their page by their text, as it does the search's.
        onHighlight = { goFromSheet { goTo(goLocationOf(it.locator)) } },
        // The words are marked on their page, which Readium finds them on by their text, once the
        // jump there is under way.
        onFind = { find ->
            if (!goFromSheet(found.goingTo(find.at)) { goTo(goLocationOf(find.at)) }) found.clear()
        },
    )
}

/**
 * Where Readium goes for the words a search [found], or a highlight. Readium looks for the two
 * letters either side of where its anchor splits their quote, exactly, and tells the same two apart
 * elsewhere by the text around them. Split before the words, as Readium splits a quote, one would
 * be the text's before them, which the search reads with a space where the page may have none, as
 * between paragraphs; split after the words' first letter, both are theirs, as they are on the
 * page.
 */
private fun goLocationOf(found: Locator): ReflowableWebGoLocation {
    val words = found.text.highlight.orEmpty()
    return ReflowableWebGoLocation(found)
        .copy(
            textAnchor =
                TextAnchor(
                    textBefore = found.text.before.orEmpty() + words.take(1),
                    textAfter = words.drop(1) + found.text.after.orEmpty(),
                )
        )
}

/**
 * The reader's jumps in a reflowed book, made by [keeper], which [actions] keeps for Back to undo.
 * After one, the voice reading the book aloud, if [readingAloud] says it is, reads on from the page
 * [pageOnScreen] finds.
 */
@Stable
private class ReflowedJumps(
    private val keeper: PlaceKeeper?,
    private val actions: ReaderActions,
    private val readingAloud: () -> Boolean,
    private val pageOnScreen: suspend () -> PageInView?,
) {
    /** A link to elsewhere in the book is a jump too. */
    val links = LinkJumps { url -> jump { goTo(url) } }

    /**
     * Makes [move] as a jump Back can undo, and calls [landed] once it's over; false, doing
     * nothing, until Readium has the book on the page.
     */
    fun jump(
        landed: () -> Unit = {},
        move: suspend ReflowableWebRenditionController.() -> Unit,
    ): Boolean {
        if (keeper == null) return false
        actions.jumping()
        travel(keeper, landed, move)
        return true
    }

    /** A jump [progression] of the way through the book, along the page bar. */
    fun seek(progression: Double) {
        actions.locatorAt(progression)?.let(::goTo)
    }

    /** A jump to [place], as to where another of the user's devices got further. */
    fun goTo(place: Locator) {
        jump { goTo(ReflowableWebGoLocation(place)) }
    }

    /** Back to where the latest jump started, if there's one. */
    fun back() {
        if (keeper == null) return
        val from = actions.back() ?: return
        travel(keeper) { goTo(ReflowableWebGoLocation(from)) }
    }

    /**
     * Makes [move], and says it arrived once it's over, however it ends: even if it never started,
     * or Readium never finished it, so the next pages read count again. Then it calls [landed].
     */
    private fun travel(
        keeper: PlaceKeeper,
        landed: () -> Unit = {},
        move: suspend ReflowableWebRenditionController.() -> Unit,
    ) {
        val aloud = readingAloud()
        if (aloud) actions.readAloud.hold()
        keeper
            .move {
                withTimeoutOrNull(MOST_MOVE_MILLIS) { move() }
                settle()
                if (aloud) actions.readAloud.from(pageOnScreen())
            }
            .invokeOnCompletion {
                actions.arrived()
                landed()
            }
    }
}

/**
 * The reader's jumps through [keeper], once Readium has the book on the page; Back undoes the
 * latest while there's one to undo, as [canGoBack] says.
 */
@Composable
private fun rememberJumps(
    keeper: PlaceKeeper?,
    readingAloud: Boolean,
    canGoBack: Boolean,
    actions: ReaderActions,
    pageOnScreen: suspend () -> PageInView?,
): ReflowedJumps {
    val aloud by rememberUpdatedState(readingAloud)
    val page by rememberUpdatedState(pageOnScreen)
    val jumps = remember(keeper, actions) { ReflowedJumps(keeper, actions, { aloud }, { page() }) }
    BackHandler(enabled = keeper != null && canGoBack, onBack = jumps::back)
    return jumps
}

/** Which of the book's [bookmarks] are on the screen [controller] shows, as it moves. */
@Composable
private fun rememberBookmarksOnScreen(
    controller: ReflowableWebRenditionController?,
    bookmarks: List<BookmarkRow>,
): State<List<BookmarkRow>> =
    remember(controller, bookmarks) {
        derivedStateOf {
            if (controller == null) emptyList()
            else bookmarks.filter { controller.shows(it.locator) }
        }
    }

/**
 * Takes away the bookmarks [here] on the screen, if there are any; or else marks the page
 * [controller] shows at once, and then gives it the first words on the [screen], which take a
 * moment to read.
 */
private fun CoroutineScope.toggleBookmark(
    here: List<BookmarkRow>,
    controller: ReflowableWebRenditionController?,
    screen: View,
    actions: ReaderActions,
) {
    if (here.isNotEmpty()) {
        actions.bookmarks.remove(here.map { it.id })
    } else if (controller != null) {
        val location = controller.location
        val locator = location.toLocator()
        actions.bookmark(locator)
        launch { actions.describeBookmark(locator, screen.wordsOnScreen(location.href)) }
    }
}

/**
 * The bars over and under a reflowed book, while they're [shown], with the night theme's button and
 * the time left in the chapter. Read-aloud starts at the page [pageOnScreen] finds.
 */
@Composable
private fun BoxScope.ReflowedBars(
    state: ReaderUiState.Reading,
    shown: Boolean,
    bookmarked: Boolean,
    actions: ReaderActions,
    onBack: () -> Unit,
    panel: Sheet,
    onSheet: (Sheet) -> Unit,
    onSeek: (Double) -> Unit,
    onBookmark: () -> Unit,
    pageOnScreen: suspend () -> PageInView?,
) {
    val scope = rememberCoroutineScope()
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
            if (on) scope.launch { actions.readAloud.start(pageOnScreen()) }
            else actions.readAloud.stop()
        },
        detail = timeLeftIn(state.whereabouts.minutesLeft),
    ) {
        // E-ink is black and white whatever the theme.
        if (!state.eink) {
            NightButton(
                night = state.look.theme == ReadingTheme.Night,
                onClick = actions.toggleNight,
            )
        }
    }
}

/**
 * The book's page, with what's at its foot while that's [footShown], the way back after a jump, or
 * to the start of a book that opened at its end, and what text selected on it can be done with. A
 * tap that isn't a page turn, a link or on a highlight goes to [taps]; a link goes to [links].
 * While the book is read aloud, the page is above the read-aloud bar. Making room for the bar, or
 * giving it back, lays pages out again, which passes through others on the way back to the
 * reader's; so meanwhile a picture of the page as it was stands in. Scrolling text stays where it
 * is, showing a little less of itself or more.
 */
@Composable
private fun BoxWithConstraintsScope.Page(
    state: ReaderUiState.Reading,
    rendition: ReflowableWebRenditionState,
    keeper: PlaceKeeper?,
    speech: SpeechState?,
    footShown: Boolean,
    taps: BarsToggle,
    links: HyperlinkListener,
    actions: ReaderActions,
    onVoices: () -> Unit,
    onBackTo: () -> Unit,
    onStartAgain: () -> Unit,
) {
    var barHeight by remember { mutableStateOf(0.dp) }
    val wanted = if (speech != null) barHeight else 0.dp
    var room by remember { mutableStateOf(0.dp) }
    var picture by remember { mutableStateOf<PagePicture?>(null) }
    val screen = LocalView.current
    val kept = keptBars()
    val highlighter = rememberHighlighter(rendition.controller, taps, links)
    LaunchedEffect(keeper, wanted, state.scrolling) {
        if (wanted == room) return@LaunchedEffect
        val pages = keeper?.takeUnless { state.scrolling }
        picture = pages?.let { screen.pictureOfPage() }
        room = wanted
        try {
            pages?.let {
                withTimeoutOrNull(MOST_PICTURE_MILLIS) {
                    it.resize().await()
                    screen.pageDrawn()
                }
            }
        } finally {
            picture = null
        }
    }
    ReflowableWebRendition(
        state = rendition,
        // A tap or a swipe on the page is the reader's own move.
        modifier =
            Modifier.padding(bottom = room)
                .ownTouches(keeper, turned = !state.scrolling, eink = state.eink, screen = screen)
                .pageActions(pageActionLabels(), { keeper?.move { turn(it) } }, taps.toggle)
                .then(highlighter.taps.placing),
        windowInsets = pageInsets(readingAloud = room > 0.dp, scrolling = state.scrolling, kept),
        inputListener = highlighter.taps,
        hyperlinkListener = highlighter.taps,
        decorationListener = highlighter.taps,
        textSelectionActionModeCallback = highlighter.selection,
    )
    picture?.let { PageAsItWas(it) }
    if (footShown) {
        PageFoot(
            state = state,
            speech = speech,
            actions = actions.readAloud,
            onVoices = onVoices,
            onReadAloudRoom = { barHeight = it },
        )
    }
    val offer = backOfferOf(state.jumps.latest?.fromPage, state.startAgain, state.further)
    BackTo(
        offer = offer.takeIf { footShown },
        eink = state.eink,
        foot = footRoom(readAloud = room, scrolling = state.scrolling, kept),
        kept = kept,
        onBack = onBackTo,
        onStartAgain = onStartAgain,
    )
    SelectionTools(highlighter, state, actions.highlights, lookAt = { screen.selectionLook() }) {
        rendition.controller?.selected(screen)
    }
}

/**
 * How much of the screen's foot is taken: the read-aloud bar's [readAloud] room while the book is
 * read aloud, or the footer's while pages turn; scrolling text runs under the footer. The bars
 * Android [kept] under them, if any, are the rest.
 */
@Composable
private fun footRoom(readAloud: Dp, scrolling: Boolean, kept: WindowInsets): Dp =
    when {
        readAloud > 0.dp -> readAloud
        scrolling -> kept.asPaddingValues().calculateBottomPadding()
        else -> footerRoom(kept)
    }

/**
 * The way back the [offer] gives, if any: to page N, where the latest jump started, or to the start
 * of a book that opened at its end; floating over the page above what's at its [foot], clear of the
 * bars Android [kept] beside it.
 */
@Composable
internal fun BoxScope.BackTo(
    offer: BackOffer?,
    eink: Boolean,
    foot: Dp,
    kept: WindowInsets,
    onBack: () -> Unit,
    onStartAgain: () -> Unit,
) {
    BackChip(
        offer = offer,
        eink = eink,
        onBack = onBack,
        onStartAgain = onStartAgain,
        modifier =
            Modifier.align(Alignment.BottomStart)
                .windowInsetsPadding(
                    WindowInsets.displayCutout.union(kept).only(WindowInsetsSides.Horizontal)
                )
                .padding(start = 16.dp, bottom = foot + 12.dp),
    )
}

/**
 * The page as it was, in [picture], standing in for it while it's laid out again. Touches go
 * through to the page, which is the reader's again once they move.
 */
@Composable
private fun BoxScope.PageAsItWas(picture: PagePicture) {
    Box(Modifier.matchParentSize().background(MaterialTheme.colorScheme.background)) {
        Image(picture.image, contentDescription = null, modifier = Modifier.offset { picture.at })
    }
}

/**
 * The room the page keeps clear for what's on it: the footer under pages, and the bars Android
 * [kept] around it. Scrolling runs under the rail; and while the book is read aloud, the page is
 * above the read-aloud bar, rather than kept clear of it, as Readium keeps as much room at the top
 * of a page as at its foot.
 */
@Composable
private fun pageInsets(
    readingAloud: Boolean,
    scrolling: Boolean,
    kept: WindowInsets,
): WindowInsets {
    val around =
        WindowInsets.displayCutout.union(
            kept.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
        )
    val under = kept.only(WindowInsetsSides.Bottom)
    return when {
        readingAloud -> around
        scrolling -> around.union(under)
        else -> around.union(WindowInsets(bottom = FOOTER_ROOM).add(under))
    }
}

/** Brings the bars or puts them away, for a tap on the page that isn't a page turn or a link. */
internal class BarsToggle(val toggle: () -> Unit) : InputListener {
    override fun onTap(event: TapEvent, context: TapContext) = toggle()
}

/**
 * What's at the foot of the page while the bars are away: the read-aloud bar while the book is read
 * aloud, compact if the window is, saying the room it takes, otherwise the rail beside scrolling
 * text or the footer under pages; over the bars Android keeps, if any.
 */
@Composable
internal fun BoxWithConstraintsScope.PageFoot(
    state: ReaderUiState.Reading,
    speech: SpeechState?,
    actions: ReadAloudActions,
    onVoices: () -> Unit,
    onReadAloudRoom: (Dp) -> Unit,
) {
    val kept = keptBars()
    when {
        speech != null ->
            ReadAloudBar(
                speech = speech,
                actions = actions,
                onVoices = onVoices,
                onHeight = onReadAloudRoom,
                compact = compactBarIn(maxWidth, maxHeight),
                modifier = Modifier.align(Alignment.BottomCenter),
                kept = kept,
            )
        state.scrolling ->
            ScrollRail(state.whereabouts.progression, Modifier.align(Alignment.CenterEnd))
        else ->
            Footer(
                page = state.whereabouts.page,
                pages = state.whereabouts.pages,
                percent = state.whereabouts.percent,
                modifier =
                    Modifier.align(Alignment.BottomCenter)
                        .windowInsetsPadding(kept.only(WindowInsetsSides.Bottom)),
            )
    }
}

/**
 * The sheet that's open over the page, if any, of the [sheets]: the contents, bookmarks and
 * highlights, the search, the appearance or the voices; or why the book can't be read aloud. The
 * contents and the search open in the panel beside the page, in a window wide enough.
 */
@Composable
internal fun Sheets(
    sheets: ReaderSheets<Sheet>,
    state: ReaderUiState.Reading,
    actions: ReaderActions,
    onGo: (ContentsItem) -> Unit,
    onBookmark: (BookmarkRow) -> Unit,
    onHighlight: (HighlightRow) -> Unit,
    onFind: (FoundRow<Locator>) -> Unit,
) {
    val finds = rememberFindsScroll(state.search.words)
    val onDismiss = sheets::close
    when (sheets.open) {
        Sheet.None -> Unit
        Sheet.Search ->
            SearchPage(
                search = state.search,
                actions = actions.search,
                finds = finds,
                onGo = onFind,
                onClose = onDismiss,
                beside = sheets.beside,
            )
        Sheet.Contents ->
            BookContents(state, actions, sheets.beside, onGo, onBookmark, onHighlight, onDismiss)
        Sheet.Appearance ->
            (state.rendition as? Rendition.Reflowed)?.let { reflowed ->
                AppearanceSheet(
                    look = state.look,
                    scroll = reflowed.scroll,
                    eink = state.eink,
                    actions = actions,
                    onDismiss = onDismiss,
                )
            }
        Sheet.Voices ->
            when (val readAloud = state.readAloud) {
                is ReadAloudUi.On ->
                    VoiceSheet(readAloud.speech, actions = actions.readAloud, onDismiss = onDismiss)
                // The voices go with reading aloud, so they don't open again the next time.
                else -> LaunchedEffect(onDismiss) { onDismiss() }
            }
    }
    (state.readAloud as? ReadAloudUi.CantStart)?.let {
        ReadAloudTroubleSheet(it.why, onDismiss = actions.readAloud.stop)
    }
}

/**
 * The contents sheet, as on the design's reading-tools board: the book's contents, its bookmarks
 * and its highlights, which go where [onGo], [onBookmark] and [onHighlight] say, and export from
 * the sheet's header. A highlight's Edit opens its note sheet over this one.
 */
@Composable
private fun BookContents(
    state: ReaderUiState.Reading,
    actions: ReaderActions,
    beside: Boolean,
    onGo: (ContentsItem) -> Unit,
    onBookmark: (BookmarkRow) -> Unit,
    onHighlight: (HighlightRow) -> Unit,
    onDismiss: () -> Unit,
) {
    // The id of the highlight whose note is open, from its Edit.
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    val pages = state.whereabouts.pages
    ContentsSheet(
        title = state.title,
        detail = pluralStringResource(R.plurals.reader_pages, pages, pages),
        tabs =
            listOf(
                stringResource(R.string.reader_contents),
                stringResource(R.string.reader_bookmarks_tab),
                stringResource(R.string.reader_highlights_tab),
            ),
        onDismiss = onDismiss,
        beside = beside,
        action = { tab ->
            if (tab == HIGHLIGHTS_TAB) {
                ExportHighlights(
                    title = state.title,
                    enabled = !state.highlights.isNullOrEmpty(),
                    export = actions.highlights.export,
                    save = actions.highlights.save,
                )
            }
        },
    ) { tab ->
        when (tab) {
            0 -> ContentsList(state.contents, state.whereabouts, onGo = onGo)
            HIGHLIGHTS_TAB ->
                HighlightsList(
                    highlights = state.highlights,
                    onGo = onHighlight,
                    onEdit = { editing = it.id },
                    onRemove = { actions.highlights.remove(it.id) },
                )
            else -> BookmarksList(state.bookmarks, actions.bookmarks, onGo = onBookmark)
        }
    }
    NoteSheetFor(
        noting = editing?.let(Noting::Highlighted),
        highlights = state.highlights.orEmpty(),
        actions = actions.highlights,
        onDismiss = { editing = null },
    )
}

/**
 * The bars over and under the page, while they're [shown]: fading in, or at once in e-ink. The bar
 * over the page has the contents and the search, which hide again while they're the [panel] beside
 * the page, and the bookmark, filled in while the page is [bookmarked]; the bar under it says the
 * page with a [detail], and has read-aloud's button and the book's own [buttons]. A fixed-layout
 * book's pages keep their look, so it has no Appearance sheet.
 */
@Composable
internal fun BoxScope.Bars(
    state: ReaderUiState.Reading,
    shown: Boolean,
    bookmarked: Boolean,
    onBack: () -> Unit,
    panel: Sheet,
    onSheet: (Sheet) -> Unit,
    onSeek: (Double) -> Unit,
    onBookmark: () -> Unit,
    onReadAloud: (Boolean) -> Unit,
    detail: String,
    buttons: @Composable RowScope.() -> Unit,
) {
    val enter = if (state.eink) EnterTransition.None else fadeIn()
    val exit = if (state.eink) ExitTransition.None else fadeOut()
    AnimatedVisibility(shown, Modifier.align(Alignment.TopCenter), enter, exit) {
        ReaderTopBar(
            title = state.title,
            chapter = state.whereabouts.chapter,
            bookmarked = bookmarked,
            onBack = onBack,
            onContents = { onSheet(Sheet.Contents) },
            onSearch = { onSheet(Sheet.Search) },
            onBookmark = onBookmark,
            onAppearance =
                { onSheet(Sheet.Appearance) }.takeIf { state.rendition is Rendition.Reflowed },
            contentsOpen = panel == Sheet.Contents,
            searchOpen = panel == Sheet.Search,
        )
    }
    AnimatedVisibility(shown, Modifier.align(Alignment.BottomCenter), enter, exit) {
        PageBar(
            progression =
                if (state.rendition is Rendition.Fixed) state.whereabouts.pageMiddle
                else state.whereabouts.progression,
            page = state.whereabouts.page,
            pages = state.whereabouts.pages,
            detail = detail,
            screenOn = state.screenOn,
            onSeek = onSeek,
        ) {
            BarToggle(
                icon = KendaiIcons.Resume,
                label = stringResource(R.string.read_aloud),
                on = state.readAloud is ReadAloudUi.Starting || state.readAloud is ReadAloudUi.On,
                onToggle = onReadAloud,
            )
            buttons()
        }
    }
}

/**
 * What the reader does around the page: turns pages with the page-turn buttons, and the volume keys
 * unless Settings says not to, except that they set the volume while the book is read aloud; of the
 * [sheets], the search has the keys while it covers the page, and a panel beside it the arrows
 * while it has the keys. Marks the highlights, the sentence being read aloud and the words [found]
 * that the reader went to; follows the voice; and hides Android's bars with its own, bringing them
 * back as the book is left.
 */
@Composable
private fun ReaderEffects(
    state: ReaderUiState.Reading,
    controller: ReflowableWebRenditionController?,
    keeper: PlaceKeeper?,
    found: Locator?,
    barsShown: Boolean,
    leaving: Boolean,
    sheets: ReaderSheets<Sheet>,
) {
    val sentence = (state.readAloud as? ReadAloudUi.On)?.speech?.sentence
    if (!sheets.over(Sheet.Search)) {
        PageKeys(
            arrowsTurnPages = !barsShown && !sheets.panelHasKeys,
            volumeTurnsPages = state.volumeTurnsPages && sentence == null,
        ) { pageTurn ->
            keeper?.move { turn(pageTurn) }
        }
    }
    ImmersiveBars(shown = barsShown || leaving)
    // Until Readium has the book on the page.
    if (controller == null || keeper == null) return
    val theme = state.look.theme
    val highlights = state.highlights.orEmpty()
    LaunchedEffect(controller, highlights, sentence, found, theme, state.eink) {
        controller.decorations =
            marksOn(highlights, sentence, found, theme, state.eink) {
                ReflowableWebDecorationLocation(it)
            }
    }
    // The page follows the voice, turning to each sentence as it starts.
    LaunchedEffect(keeper, sentence) { keeper.follow(sentence) }
}

/** The page on the [screen], for read-aloud to start at; null until Readium has laid it out. */
private suspend fun ReflowableWebRenditionController.pageInView(
    scrolls: Boolean,
    screen: View,
): PageInView? {
    val href = viewport.readingOrder.firstOrNull() ?: return null
    val range = viewport.progressions[href] ?: return null
    val (start, end) = range.start.value to range.endInclusive.value
    // A right-to-left book counts from the right, so its range runs backwards.
    return PageInView(
        href = href,
        start = minOf(start, end),
        end = maxOf(start, end),
        scrolls = scrolls,
        firstLetter = screen.firstLetterOnScreen(href),
    )
}

/** Left and right follow the screen, so in a right-to-left book left is forward. */
internal suspend fun OverflowController.turn(turn: PageTurn) =
    when (turn) {
        PageTurn.Forward -> moveForward()
        PageTurn.Backward -> moveBackward()
        PageTurn.Left -> moveLeft()
        PageTurn.Right -> moveRight()
    }

/**
 * The reader's own touches on the page. As a finger touches down, before what's under it takes the
 * touch, the [keeper] lets go of the place it keeps; and once every finger is up, a page of
 * [turned] pages is settled on a [screen], should Readium have left it between two
 * ([PageSettling]), as scrolling text rests anywhere.
 */
private fun Modifier.ownTouches(
    keeper: PlaceKeeper?,
    turned: Boolean,
    eink: Boolean,
    screen: View,
): Modifier =
    pointerInput(keeper, turned, eink, screen) {
        coroutineScope {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                keeper?.letGo()
                if (turned) {
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                    } while (event.changes.any { it.pressed })
                    launch { PageSettling.settle(screen, eink) }
                }
            }
        }
    }

/**
 * How long a picture of the page may stand in for it while it's laid out again at another size, at
 * most, should taking the reader back take longer than it should.
 */
private const val MOST_PICTURE_MILLIS = 2_000L

/**
 * Follows a link to elsewhere in the book by [jumpTo], as a jump Back can undo. Links out of the
 * book go nowhere, as kendai never goes online, unless [inBook] finds them in it after all.
 */
internal class LinkJumps(
    private val inBook: (AbsoluteUrl) -> Url? = { null },
    private val jumpTo: (Url) -> Unit,
) : HyperlinkListener {
    override fun onReadingOrderLinkActivated(url: Url, context: LinkContext?) = jumpTo(url)

    override fun onNonLinearLinkActivated(url: Url, context: LinkContext?) = Unit

    override fun onExternalLinkActivated(url: AbsoluteUrl, context: LinkContext?) {
        inBook(url)?.let(jumpTo)
    }
}

/**
 * Waits for the page to stay put a moment after a move, as Readium says where it is a moment after
 * it gets there; but no longer than a slow page takes.
 */
internal suspend fun NavigationController<*, *>.settle() {
    withTimeoutOrNull(MOST_SETTLE_MILLIS) {
        do {
            val here = location
            val moved =
                withTimeoutOrNull(STILL_MILLIS) { snapshotFlow { location }.first { it != here } }
        } while (moved != null)
    }
}

/**
 * Whether [locator] is on the screen: in a chapter it shows, where [onScreen] says. The screen
 * starts where Readium's location says, when that's in the chapter, and holds as much of it as
 * Readium's viewport says a screen does: the viewport can lag behind a page turned back in a book
 * read right to left, and the location doesn't.
 */
private fun ReflowableWebRenditionController.shows(locator: Locator): Boolean {
    val range =
        viewport.progressions.entries.firstOrNull { it.key.isEquivalent(locator.href) }?.value
            ?: return false
    val screen = range.endInclusive.value - range.start.value
    val here = location
    val start =
        here.progression.value.takeIf { here.href.isEquivalent(locator.href) } ?: range.start.value
    return onScreen(locator.locations.progression ?: 0.0, start, start + screen)
}

/**
 * Whether a place [at] in a chapter is on a screen of it that starts at [start] and runs to where
 * the next one starts, [end]: from the start, up to but not at the end, or at it if that's the
 * chapter's end. Readium runs a right-to-left chapter's screens backwards, from the larger to the
 * smaller, and its first screen down to 0. A place a few pixels either side of where a screen
 * starts, as Readium says pages turned to are, is on that screen.
 */
internal fun onScreen(at: Double, start: Double, end: Double): Boolean {
    val edge = abs(end - start) * EDGE_OF_SCREEN
    return if (start <= end) at >= start - edge && (at < end - edge || end >= 1.0)
    else at <= start + edge && (at > end + edge || end <= 0.0)
}

/** How much of a screen a place can be off its start and still be on it, as pixels round. */
private const val EDGE_OF_SCREEN = 0.01

/** Which of the contents sheet's tabs lists the highlights. */
internal const val HIGHLIGHTS_TAB = 2

/** How long the page has to stay put after a move to have got there. */
private const val STILL_MILLIS = 300L

/** How long a move may take to settle, at most, before the page counts as there. */
private const val MOST_SETTLE_MILLIS = 3_000L

/**
 * How long Readium may take to go somewhere, at most: it never gets to a chapter it can't lay out.
 */
internal const val MOST_MOVE_MILLIS = 10_000L
