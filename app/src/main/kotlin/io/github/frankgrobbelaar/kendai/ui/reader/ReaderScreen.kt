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
import androidx.compose.runtime.Stable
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import org.readium.navigator.common.Decoration
import org.readium.navigator.common.InputListener
import org.readium.navigator.common.TapContext
import org.readium.navigator.common.TapEvent
import org.readium.navigator.common.defaultInputListener
import org.readium.navigator.common.moveLeft
import org.readium.navigator.common.moveRight
import org.readium.navigator.web.reflowable.ReflowableWebDecorationLocation
import org.readium.navigator.web.reflowable.ReflowableWebGoLocation
import org.readium.navigator.web.reflowable.ReflowableWebRendition
import org.readium.navigator.web.reflowable.ReflowableWebRenditionController
import org.readium.navigator.web.reflowable.preferences.ReflowableWebPreferences
import org.readium.navigator.web.reflowable.resource.ReflowableWebViewport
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

    private companion object {
        val PAGED =
            setOf(BookFormat.Pdf, BookFormat.Cbz, BookFormat.Cbr, BookFormat.Cb7, BookFormat.Cbt)
    }
}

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
        ReflowedRoute(book = book, onBack = onBack, modifier = modifier)
    }
}

@Composable
private fun ReflowedRoute(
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
private enum class Sheet {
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
    var barsShown by rememberSaveable { mutableStateOf(false) }
    var sheet by rememberSaveable { mutableStateOf(Sheet.None) }
    val controller = state.rendition.controller
    // Once Readium has the book on the page.
    val keeper = controller?.let {
        rememberPlaceKeeper(it, state.preferences, leaving, actions.onLocation)
    }
    val speech = (state.readAloud as? ReadAloudUi.On)?.speech
    val screen = LocalView.current
    val pageOnScreen = suspend { controller?.pageInView(state.scrolling, screen) }
    val scope = rememberCoroutineScope()
    ReaderEffects(state, keeper, barsShown, leaving)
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
            keeper = keeper,
            speech = speech,
            footShown = !barsShown,
            taps = remember { BarsToggle { barsShown = !barsShown } },
            actions = actions.readAloud,
            onVoices = { sheet = Sheet.Voices },
        )
        Bars(
            state = state,
            shown = barsShown,
            onBack = onBack,
            onSheet = { sheet = it },
            onSeek = { progression ->
                actions.locatorAt(progression)?.let { target ->
                    jump { goTo(ReflowableWebGoLocation(target)) }
                }
            },
            onNight = actions.toggleNight,
            onReadAloud = { on ->
                if (on) scope.launch { actions.readAloud.start(pageOnScreen()) }
                else actions.readAloud.stop()
            },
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
 * The book's page, with what's at its foot while that's [footShown]. A tap that isn't a page turn
 * or a link goes to [taps]. While the book is read aloud, the page is above the read-aloud bar.
 * Making room for the bar, or giving it back, lays pages out again, which passes through others on
 * the way back to the reader's; so meanwhile a picture of the page as it was stands in. Scrolling
 * text stays where it is, showing a little less of itself or more.
 */
@Composable
private fun BoxScope.Page(
    state: ReaderUiState.Reading,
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
        state = state.rendition,
        // A tap or a swipe on the page is the reader's own move.
        modifier = Modifier.padding(bottom = room).onTouchDown(keeper) { keeper?.letGo() },
        windowInsets = pageInsets(readingAloud = room > 0.dp, scrolling = state.scrolling),
        inputListener = defaultInputListener(state.rendition.controller, fallbackListener = taps),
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
private class BarsToggle(private val toggle: () -> Unit) : InputListener {
    override fun onTap(event: TapEvent, context: TapContext) = toggle()
}

/**
 * What's at the foot of the page while the bars are away: the read-aloud bar while the book is read
 * aloud, saying the room it takes, otherwise the rail beside scrolling text or the footer under
 * pages.
 */
@Composable
private fun BoxScope.PageFoot(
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
private fun Sheets(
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
            AppearanceSheet(
                look = state.look,
                scroll = state.scroll,
                eink = state.eink,
                actions = actions,
                onDismiss = onDismiss,
            )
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

/** The bars over and under the page, while they're [shown]: fading in, or at once in e-ink. */
@Composable
private fun BoxScope.Bars(
    state: ReaderUiState.Reading,
    shown: Boolean,
    onBack: () -> Unit,
    onSheet: (Sheet) -> Unit,
    onSeek: (Double) -> Unit,
    onNight: () -> Unit,
    onReadAloud: (Boolean) -> Unit,
) {
    val enter = if (state.eink) EnterTransition.None else fadeIn()
    val exit = if (state.eink) ExitTransition.None else fadeOut()
    AnimatedVisibility(shown, Modifier.align(Alignment.TopCenter), enter, exit) {
        ReaderTopBar(
            title = state.title,
            chapter = state.whereabouts.chapter,
            onBack = onBack,
            onContents = { onSheet(Sheet.Contents) },
            onAppearance = { onSheet(Sheet.Appearance) },
        )
    }
    AnimatedVisibility(shown, Modifier.align(Alignment.BottomCenter), enter, exit) {
        PageBar(
            progression = state.whereabouts.progression,
            page = state.whereabouts.page,
            pages = state.whereabouts.pages,
            detail = timeLeftIn(state.whereabouts.minutesLeft),
            onSeek = onSeek,
        ) {
            BarToggle(
                icon = KendaiIcons.Resume,
                label = stringResource(R.string.read_aloud),
                on = state.readAloud is ReadAloudUi.Starting || state.readAloud is ReadAloudUi.On,
                onToggle = onReadAloud,
            )
            // E-ink is black and white whatever the theme.
            if (!state.eink) {
                NightButton(night = state.look.theme == ReadingTheme.Night, onClick = onNight)
            }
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
        controller = state.rendition.controller,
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
private const val READ_ALOUD = "read-aloud"

/**
 * The reader's place in the book [controller] shows: reported as they move, except while the book
 * is [leaving] and its page is resized, and kept as the book takes on new [preferences].
 */
@Composable
private fun rememberPlaceKeeper(
    controller: ReflowableWebRenditionController,
    preferences: ReflowableWebPreferences,
    leaving: Boolean,
    onLocation: (Locator) -> Unit,
): PlaceKeeper {
    val scope = rememberCoroutineScope()
    val screen = LocalView.current
    val keeper = remember(controller) { PlaceKeeper(controller, screen, scope) }
    val report by rememberUpdatedState(onLocation)
    val isLeaving by rememberUpdatedState(leaving)
    LaunchedEffect(keeper) { keeper.reportMoves(leaving = { isLeaving }, report = { report(it) }) }
    LaunchedEffect(keeper, preferences) { keeper.show(preferences) }
    return keeper
}

/**
 * Keeps the reader at their place. Readium lays the page out again for a new font, size, spacing,
 * margins or layout, and as the page makes room for the read-aloud bar, but keeps its offset, which
 * is elsewhere in the text then. So after such a change the reader is taken back to their place, or
 * to the sentence being read aloud, each time the page is laid out, until it settles or they move
 * on: their moves go through here, and touching the page counts as one.
 */
@Stable
private class PlaceKeeper(
    private val controller: ReflowableWebRenditionController,
    /** The screen the page is on, which shows the sentence being read aloud. */
    private val screen: View,
    private val scope: CoroutineScope,
) {
    /**
     * Where the reader last moved to. Each new look's page starts a little before it, so going by
     * where the page starts instead would drift back through the book, look after look.
     */
    private var place = controller.location

    /**
     * Taking the reader back after a new look or size; while it's active, the page's moves aren't
     * theirs.
     */
    private var settling: Job? = null

    /**
     * Done once the page is first back at the reader's place, or sentence, as it's laid out again.
     * Until then the page is the place keeper's to move, so it's not turned to each sentence: that
     * would look like the page moving as it's laid out.
     */
    private var back: Deferred<Unit>? = null

    /** The sentence being read aloud, if any, which the page keeps to instead of the place. */
    private var sentence: Locator? = null

    /** Bringing the sentence being read aloud onto the screen. */
    private var following: Job? = null

    /** Reports where the reader moves to, unless the book is [leaving]. */
    suspend fun reportMoves(leaving: () -> Boolean, report: (Locator) -> Unit) {
        snapshotFlow { controller.location }
            .collect {
                if (settling?.isActive != true && !leaving()) {
                    place = it
                    report(it.toLocator())
                }
            }
    }

    /** Shows the book with [preferences], taking the reader back to their place if it reflows. */
    fun show(preferences: ReflowableWebPreferences) {
        val before = controller.preferences
        if (before == preferences) return
        val from = controller.viewport
        controller.preferences = preferences
        // New colours leave the text where it is, and whatever is settling carries on.
        if (preferences.reflowsFrom(before)) settle(from)
    }

    /**
     * The page is about to be laid out again at another size, to make room for the read-aloud bar
     * or give it back: the reader stays at their place, or at the sentence being read aloud. Done
     * once the page is back there, or stays put.
     */
    fun resize(): Deferred<Unit> {
        following?.cancel()
        return settle(from = controller.viewport)
    }

    /**
     * Shows [sentence], the one being read aloud, and keeps to it if the page is laid out again;
     * null once reading stops. Unlike the reader's own moves, this leaves the page settling.
     */
    fun follow(sentence: Locator?) {
        this.sentence = sentence
        following?.cancel()
        if (sentence != null && back?.isActive != true) {
            following = scope.launch { controller.show(sentence, screen) }
        }
    }

    /** Makes a move the reader asked for, such as a page turn or a jump. */
    fun move(move: suspend ReflowableWebRenditionController.() -> Unit) {
        letGo()
        scope.launch { controller.move() }
    }

    /**
     * The reader is moving on: the page is theirs again, wherever it goes, till the next sentence,
     * and laid out again it keeps to their place rather than the sentence they moved away from.
     */
    fun letGo() {
        sentence = null
        settling?.cancel()
        following?.cancel()
    }

    /**
     * Takes the reader back to the sentence being read aloud, or to their place, as the page moves
     * [from] what it showed while it's laid out again. Done once it's first back, or doesn't move.
     */
    private fun settle(from: ReflowableWebViewport): Deferred<Unit> {
        val back = CompletableDeferred<Unit>()
        this.back = back
        settling?.cancel()
        settling = scope.launch {
            try {
                controller.keepPlace(from) {
                    val reading = sentence
                    if (reading != null) show(reading, screen) else goTo(place)
                    back.complete(Unit)
                }
                // A last step of the layout may have come as the page went back; one more look
                // costs nothing if the sentence is on the page, while going to the place would
                // hide it.
                sentence?.let { controller.show(it, screen) }
            } finally {
                back.complete(Unit)
            }
        }
        return back
    }
}

/**
 * Takes the reader back, by [goBack], each time the page moves [from] what it showed as it's laid
 * out again, until it stays put a moment: Readium can lay a page out more than once for one change,
 * as when a new font has loaded, and in steps, so each time it waits for the last. What the page
 * shows is watched rather than where it starts, which stays put at the start of a chapter.
 */
private suspend fun ReflowableWebRenditionController.keepPlace(
    from: ReflowableWebViewport,
    goBack: suspend ReflowableWebRenditionController.() -> Unit,
) {
    var here = from
    repeat(MOST_LAYOUTS) { layout ->
        val wait = if (layout == 0) FIRST_LAYOUT_MILLIS else SETTLE_MILLIS
        withTimeoutOrNull(wait) { snapshotFlow { viewport }.first { it != here } } ?: return
        stayPut()
        goBack()
        here = viewport
    }
}

/**
 * Shows [sentence] on the page. If the [screen] shows its chapter, the page turns or scrolls to it
 * at once, as for a page turn; if not, Readium's reader goes there, hiding the page until it has.
 */
private suspend fun ReflowableWebRenditionController.show(sentence: Locator, screen: View) {
    if (!screen.showSentence(sentence, scrolls = overflow.scroll)) {
        goTo(ReflowableWebGoLocation(sentence))
    }
}

/** Waits for the page to stay put a moment, as it does once it's laid out. */
private suspend fun ReflowableWebRenditionController.stayPut() {
    do {
        val now = viewport
        val moved =
            withTimeoutOrNull(STILL_MILLIS) { snapshotFlow { viewport }.first { it != now } }
    } while (moved != null)
}

/** Calls [onDown] as a finger touches down, before what's under it takes the touch. */
private fun Modifier.onTouchDown(key: Any?, onDown: () -> Unit): Modifier =
    pointerInput(key) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            onDown()
        }
    }

/** Left and right follow the screen, so in a right-to-left book left is forward. */
private suspend fun ReflowableWebRenditionController.turn(turn: PageTurn) =
    when (turn) {
        PageTurn.Forward -> moveForward()
        PageTurn.Backward -> moveBackward()
        PageTurn.Left -> moveLeft()
        PageTurn.Right -> moveRight()
    }

/**
 * How long a picture of the page may stand in for it while it's laid out again at another size, at
 * most, should taking the reader back take longer than it should.
 */
private const val MOST_PICTURE_MILLIS = 2_000L

/** How long the first layout after a new look may take: a long chapter in e-ink can be slow. */
private const val FIRST_LAYOUT_MILLIS = 3_000L

/** How long the page has to stay put to be laid out, between Readium's steps. */
private const val STILL_MILLIS = 200L

/** How long the page has to stay put, once the reader is back at their place, to be settled. */
private const val SETTLE_MILLIS = 1_000L

/** The most times one new look is laid out before kendai stops taking the reader back. */
private const val MOST_LAYOUTS = 4
