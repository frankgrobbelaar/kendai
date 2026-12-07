@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.ui.reader

import android.view.View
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
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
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
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.speech.PageInView
import io.github.frankgrobbelaar.kendai.speech.SpeechState
import io.github.frankgrobbelaar.kendai.speech.VoiceChoice
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.reader.pages.PagesRoute
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import org.readium.navigator.common.Decoration
import org.readium.navigator.common.InputListener
import org.readium.navigator.common.OverflowController
import org.readium.navigator.common.TapContext
import org.readium.navigator.common.TapEvent
import org.readium.navigator.common.defaultInputListener
import org.readium.navigator.common.moveLeft
import org.readium.navigator.common.moveRight
import org.readium.navigator.web.reflowable.ReflowableWebDecorationLocation
import org.readium.navigator.web.reflowable.ReflowableWebGoLocation
import org.readium.navigator.web.reflowable.ReflowableWebRendition
import org.readium.navigator.web.reflowable.ReflowableWebRenditionController
import org.readium.navigator.web.reflowable.ReflowableWebRenditionState
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator

/** A book open in the reader: the file at [path], known by its [fingerprint]. */
@Serializable
data class ReadBook(val fingerprint: String, val path: String) : NavKey {
    /** The file's name, for saying which book couldn't be opened. */
    val name: String
        get() = nameOf(path)

    /** Whether the book is fixed pages, as a PDF or a comic is, rather than reflowed text. */
    val hasPages: Boolean
        get() = BookFormat.of(name) in PAGED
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

/** The reader for [book]: the page reader for a PDF or a comic, Readium's for the rest. */
@Composable
fun ReaderRoute(book: ReadBook, onBack: () -> Unit, modifier: Modifier = Modifier) {
    if (book.hasPages) {
        PagesRoute(book = book, onBack = onBack, modifier = modifier)
    } else {
        ReadiumRoute(book = book, onBack = onBack, modifier = modifier)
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
    val leaving =
        LocalNavAnimatedContentScope.current.transition.targetState == EnterExitState.PostExit
    val actions =
        remember(viewModel) {
            ReaderActions(
                onLocation = viewModel::onLocation,
                locatorAt = viewModel::locatorAt,
                setTheme = viewModel::setTheme,
                toggleNight = viewModel::toggleNight,
                setFont = viewModel::setFont,
                stepSize = viewModel::stepSize,
                setSpacing = viewModel::setSpacing,
                setMargins = viewModel::setMargins,
                setJustify = viewModel::setJustify,
                setScroll = viewModel::setScroll,
                setTwoPages = viewModel::setTwoPages,
                setRightToLeft = viewModel::setRightToLeft,
                readAloud =
                    ReadAloudActions(
                        start = viewModel::startReadingAloud,
                        stop = viewModel::stopReadingAloud,
                        playOrPause = viewModel::playOrPause,
                        previous = viewModel::previousSentence,
                        next = viewModel::nextSentence,
                        setSpeed = viewModel::setReadingSpeed,
                        sleepIn = viewModel::sleepIn,
                        choose = viewModel::chooseVoice,
                        sample = viewModel::sampleVoice,
                        stopSample = viewModel::stopSample,
                        refreshVoices = viewModel::refreshVoices,
                        hold = viewModel::holdReadingAloud,
                        from = viewModel::readAloudFrom,
                    ),
            )
        }
    ReaderScreen(
        state = state,
        actions = actions,
        leaving = leaving,
        onBack = onBack,
        modifier = modifier,
    )
}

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
        Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            when (state) {
                is ReaderUiState.Opening -> Unit
                is ReaderUiState.Failed -> Failed(state.why, state.name, onBack)
                is ReaderUiState.Reading -> Reading(state, actions, leaving, onBack)
            }
        }
    }
}

/** What's on top of the page, if anything. */
internal enum class Sheet {
    None,
    Contents,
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
    var sheet by rememberSaveable { mutableStateOf(Sheet.None) }
    val controller = rendition.state.controller
    // Once Readium has the book on the page.
    val keeper = controller?.let {
        rememberPlaceKeeper(it, rendition.preferences, leaving, actions.onLocation)
    }
    val speech = (state.readAloud as? ReadAloudUi.On)?.speech
    val screen = LocalView.current
    val pageOnScreen = suspend { controller?.pageInView(state.scrolling, screen) }
    ReaderEffects(state, controller, keeper, barsShown, leaving)
    // Once the book is read aloud, the page shows with the read-aloud bar under it.
    LaunchedEffect(speech != null) { if (speech != null) barsShown = false }
    // A jump the reader makes, after which the voice reads on from where they jumped to.
    val jump: (suspend ReflowableWebRenditionController.() -> Unit) -> Unit = { move ->
        val reading = speech != null
        if (keeper != null && reading) actions.readAloud.hold()
        keeper?.move {
            move()
            if (reading) actions.readAloud.from(pageOnScreen())
        }
    }
    Box(modifier.fillMaxSize()) {
        Page(
            state = state,
            rendition = rendition.state,
            keeper = keeper,
            speech = speech,
            footShown = !barsShown,
            taps = remember { BarsToggle { barsShown = !barsShown } },
            actions = actions.readAloud,
            onVoices = { sheet = Sheet.Voices },
        )
        ReflowedBars(
            state = state,
            shown = barsShown,
            actions = actions,
            onBack = onBack,
            onSheet = { sheet = it },
            onSeek = { progression ->
                actions.locatorAt(progression)?.let { target ->
                    jump { goTo(ReflowableWebGoLocation(target)) }
                }
            },
            pageOnScreen = pageOnScreen,
        )
    }
    Sheets(
        sheet = sheet,
        state = state,
        actions = actions,
        onGo = { item ->
            sheet = Sheet.None
            barsShown = false
            jump { goTo(item.href) }
        },
        onDismiss = { sheet = Sheet.None },
    )
}

/**
 * The bars over and under a reflowed book, while they're [shown], with the night theme's button and
 * the time left in the chapter. Read-aloud starts at the page [pageOnScreen] finds.
 */
@Composable
private fun BoxScope.ReflowedBars(
    state: ReaderUiState.Reading,
    shown: Boolean,
    actions: ReaderActions,
    onBack: () -> Unit,
    onSheet: (Sheet) -> Unit,
    onSeek: (Double) -> Unit,
    pageOnScreen: suspend () -> PageInView?,
) {
    val scope = rememberCoroutineScope()
    Bars(
        state = state,
        shown = shown,
        onBack = onBack,
        onSheet = onSheet,
        onSeek = onSeek,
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
 * The book's page, with what's at its foot while that's [footShown]. A tap that isn't a page turn
 * or a link goes to [taps]. While the book is read aloud, the page is above the read-aloud bar.
 * Making room for the bar, or giving it back, lays pages out again, which passes through others on
 * the way back to the reader's; so meanwhile a picture of the page as it was stands in. Scrolling
 * text stays where it is, showing a little less of itself or more.
 */
@Composable
private fun BoxScope.Page(
    state: ReaderUiState.Reading,
    rendition: ReflowableWebRenditionState,
    keeper: PlaceKeeper?,
    speech: SpeechState?,
    footShown: Boolean,
    taps: InputListener,
    actions: ReadAloudActions,
    onVoices: () -> Unit,
) {
    var barHeight by remember { mutableStateOf(0.dp) }
    val wanted = if (speech != null) barHeight else 0.dp
    var room by remember { mutableStateOf(0.dp) }
    var picture by remember { mutableStateOf<PagePicture?>(null) }
    val screen = LocalView.current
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
        modifier = Modifier.padding(bottom = room).onTouchDown(keeper) { keeper?.letGo() },
        windowInsets = pageInsets(readingAloud = room > 0.dp, scrolling = state.scrolling),
        inputListener = defaultInputListener(rendition.controller, fallbackListener = taps),
    )
    picture?.let { PageAsItWas(it) }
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
 * The room the page keeps clear for what's on it: the footer under pages. Scrolling runs under the
 * rail; and while the book is read aloud, the page is above the read-aloud bar, rather than kept
 * clear of it, as Readium keeps as much room at the top of a page as at its foot.
 */
@Composable
private fun pageInsets(readingAloud: Boolean, scrolling: Boolean): WindowInsets =
    if (readingAloud || scrolling) WindowInsets.displayCutout
    else WindowInsets.displayCutout.union(WindowInsets(bottom = FOOTER_ROOM))

/** Brings the bars or puts them away, for a tap on the page that isn't a page turn or a link. */
internal class BarsToggle(private val toggle: () -> Unit) : InputListener {
    override fun onTap(event: TapEvent, context: TapContext) = toggle()
}

/**
 * What's at the foot of the page while the bars are away: the read-aloud bar while the book is read
 * aloud, saying the room it takes, otherwise the rail beside scrolling text or the footer under
 * pages.
 */
@Composable
internal fun BoxScope.PageFoot(
    state: ReaderUiState.Reading,
    speech: SpeechState?,
    actions: ReadAloudActions,
    onVoices: () -> Unit,
    onReadAloudRoom: (Dp) -> Unit,
) {
    when {
        speech != null ->
            ReadAloudBar(
                speech = speech,
                actions = actions,
                onVoices = onVoices,
                onHeight = onReadAloudRoom,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        state.scrolling ->
            ScrollRail(state.whereabouts.progression, Modifier.align(Alignment.CenterEnd))
        else ->
            Footer(
                page = state.whereabouts.page,
                pages = state.whereabouts.pages,
                percent = state.whereabouts.percent,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
    }
}

/**
 * The sheet that's open over the page, if any: the contents, the appearance or the voices; or why
 * the book can't be read aloud.
 */
@Composable
internal fun Sheets(
    sheet: Sheet,
    state: ReaderUiState.Reading,
    actions: ReaderActions,
    onGo: (ContentsItem) -> Unit,
    onDismiss: () -> Unit,
) {
    when (sheet) {
        Sheet.None -> Unit
        Sheet.Contents ->
            ContentsSheet(
                title = state.title,
                pages = state.whereabouts.pages,
                tabs = listOf(stringResource(R.string.reader_contents)),
                onDismiss = onDismiss,
            ) {
                ContentsList(
                    contents = state.contents,
                    whereabouts = state.whereabouts,
                    onGo = onGo,
                )
            }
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
 * The bars over and under the page, while they're [shown]: fading in, or at once in e-ink. The bar
 * under the page says the page with a [detail], and has read-aloud's button and the book's own
 * [buttons]. A fixed-layout book's pages keep their look, so it has no Appearance sheet.
 */
@Composable
internal fun BoxScope.Bars(
    state: ReaderUiState.Reading,
    shown: Boolean,
    onBack: () -> Unit,
    onSheet: (Sheet) -> Unit,
    onSeek: (Double) -> Unit,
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
            onBack = onBack,
            onContents = { onSheet(Sheet.Contents) },
            onAppearance =
                { onSheet(Sheet.Appearance) }.takeIf { state.rendition is Rendition.Reflowed },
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
 * What the reader does around the page: turns pages with the volume keys and page-turn buttons,
 * except that the volume keys set the volume while the book is read aloud; follows the voice
 * reading it; and hides Android's bars with its own, bringing them back as the book is left.
 */
@Composable
private fun ReaderEffects(
    state: ReaderUiState.Reading,
    controller: ReflowableWebRenditionController?,
    keeper: PlaceKeeper?,
    barsShown: Boolean,
    leaving: Boolean,
) {
    val sentence = (state.readAloud as? ReadAloudUi.On)?.speech?.sentence
    PageKeys(arrowsTurnPages = !barsShown, volumeTurnsPages = sentence == null) { pageTurn ->
        keeper?.move { turn(pageTurn) }
    }
    ImmersiveBars(shown = barsShown || leaving)
    FollowTheVoice(
        controller = controller,
        keeper = keeper,
        sentence = sentence,
        style = sentenceMark(state.look.theme, state.eink),
    )
}

/**
 * The page follows the voice: the [sentence] being read aloud is marked in [style], and the page
 * turns to it as each one starts. Nothing is marked once the book isn't read aloud.
 */
@Composable
private fun FollowTheVoice(
    controller: ReflowableWebRenditionController?,
    keeper: PlaceKeeper?,
    sentence: Locator?,
    style: Decoration.Style,
) {
    // Until Readium has the book on the page.
    if (controller == null || keeper == null) return
    LaunchedEffect(controller, sentence, style) {
        val location = sentence?.let { ReflowableWebDecorationLocation(it) }
        controller.decorations =
            if (location == null) persistentMapOf()
            else
                persistentMapOf(
                    READ_ALOUD to
                        persistentListOf(Decoration(Decoration.Id(READ_ALOUD), location, style))
                )
    }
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

/** The name of read-aloud's decoration, marking the sentence being read. */
internal const val READ_ALOUD = "read-aloud"

/** Left and right follow the screen, so in a right-to-left book left is forward. */
internal suspend fun OverflowController.turn(turn: PageTurn) =
    when (turn) {
        PageTurn.Forward -> moveForward()
        PageTurn.Backward -> moveBackward()
        PageTurn.Left -> moveLeft()
        PageTurn.Right -> moveRight()
    }

/** Calls [onDown] as a finger touches down, before what's under it takes the touch. */
private fun Modifier.onTouchDown(key: Any?, onDown: () -> Unit): Modifier =
    pointerInput(key) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            onDown()
        }
    }

/**
 * How long a picture of the page may stand in for it while it's laid out again at another size, at
 * most, should taking the reader back take longer than it should.
 */
private const val MOST_PICTURE_MILLIS = 2_000L
