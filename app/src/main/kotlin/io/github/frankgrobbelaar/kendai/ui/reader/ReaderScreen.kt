@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.ui.reader

import android.view.KeyEvent
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.union
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import io.github.frankgrobbelaar.kendai.MainActivity
import io.github.frankgrobbelaar.kendai.Margins
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.ReadingFont
import io.github.frankgrobbelaar.kendai.ReadingTheme
import io.github.frankgrobbelaar.kendai.Spacing
import io.github.frankgrobbelaar.kendai.books.OpenFailure
import io.github.frankgrobbelaar.kendai.files.nameOf
import io.github.frankgrobbelaar.kendai.ui.kit.EmptyState
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiTopBar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import org.readium.navigator.common.InputListener
import org.readium.navigator.common.TapContext
import org.readium.navigator.common.TapEvent
import org.readium.navigator.common.defaultInputListener
import org.readium.navigator.common.moveLeft
import org.readium.navigator.common.moveRight
import org.readium.navigator.web.reflowable.ReflowableWebGoLocation
import org.readium.navigator.web.reflowable.ReflowableWebLocation
import org.readium.navigator.web.reflowable.ReflowableWebRendition
import org.readium.navigator.web.reflowable.ReflowableWebRenditionController
import org.readium.navigator.web.reflowable.preferences.ReflowableWebPreferences
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator

/** A book open in the reader: the file at [path], known by its [fingerprint]. */
@Serializable
data class ReadBook(val fingerprint: String, val path: String) : NavKey {
    /** The file's name, for saying which book couldn't be opened. */
    val name: String
        get() = nameOf(path)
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
)

@Composable
fun ReaderRoute(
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
    MaterialTheme(colorScheme = readerColors(state.look.theme, state.eink)) {
        Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            when (state) {
                is ReaderUiState.Opening -> Unit
                is ReaderUiState.Failed -> Failed(state, onBack)
                is ReaderUiState.Reading -> Reading(state, actions, leaving, onBack)
            }
        }
    }
}

@Composable
private fun Failed(state: ReaderUiState.Failed, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val (title, body) =
        when (state.why) {
            OpenFailure.Missing ->
                stringResource(R.string.reader_missing_title) to
                    stringResource(R.string.reader_missing_body, state.name)
            OpenFailure.NotYet ->
                stringResource(R.string.reader_not_yet_title) to
                    stringResource(R.string.reader_not_yet_body)
            OpenFailure.Damaged ->
                stringResource(R.string.reader_damaged_title) to
                    stringResource(R.string.reader_damaged_body, state.name)
            OpenFailure.Locked ->
                stringResource(R.string.reader_locked_title) to
                    stringResource(R.string.reader_locked_body, state.name)
        }
    Column(modifier.fillMaxSize().safeDrawingPadding()) {
        KendaiTopBar(title = state.name, onBack = onBack)
        EmptyState(icon = KendaiIcons.Library, title = title, body = body)
    }
}

/** What's on top of the page, if anything. */
private enum class Sheet {
    None,
    Contents,
    Appearance,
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
    ReaderEffects(keeper, barsShown, leaving)
    val toggleBars = remember {
        object : InputListener {
            override fun onTap(event: TapEvent, context: TapContext) {
                barsShown = !barsShown
            }
        }
    }
    Box(modifier.fillMaxSize()) {
        ReflowableWebRendition(
            state = state.rendition,
            // A tap or a swipe on the page is the reader's own move.
            modifier = Modifier.onTouchDown(keeper) { keeper?.stopSettling() },
            // Pages keep room at the foot for the footer; scrolling runs under the rail.
            windowInsets =
                if (state.scrolling) WindowInsets.displayCutout
                else WindowInsets.displayCutout.union(WindowInsets(bottom = FOOTER_ROOM)),
            inputListener = defaultInputListener(controller, fallbackListener = toggleBars),
        )
        if (!barsShown) {
            if (state.scrolling) {
                ScrollRail(state.whereabouts.progression, Modifier.align(Alignment.CenterEnd))
            } else {
                Footer(state.whereabouts, Modifier.align(Alignment.BottomCenter))
            }
        }
        Bars(
            state = state,
            shown = barsShown,
            onBack = onBack,
            onSheet = { sheet = it },
            onSeek = { progression ->
                val target = actions.locatorAt(progression)
                if (target != null) keeper?.move { goTo(ReflowableWebGoLocation(target)) }
            },
            onNight = actions.toggleNight,
        )
    }
    Sheets(
        sheet = sheet,
        state = state,
        actions = actions,
        onGo = { item ->
            sheet = Sheet.None
            barsShown = false
            keeper?.move { goTo(item.href) }
        },
        onDismiss = { sheet = Sheet.None },
    )
}

/** The sheet that's open over the page, if any: the contents, or the appearance. */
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
                contents = state.contents,
                whereabouts = state.whereabouts,
                onGo = onGo,
                onDismiss = onDismiss,
            )
        Sheet.Appearance ->
            AppearanceSheet(
                look = state.look,
                scroll = state.scroll,
                eink = state.eink,
                actions = actions,
                onDismiss = onDismiss,
            )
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
            whereabouts = state.whereabouts,
            night = state.look.theme == ReadingTheme.Night,
            onSeek = onSeek,
            onNight = onNight.takeUnless { state.eink },
        )
    }
}

/**
 * What the reader does around the page: turns pages with the volume keys and page-turn buttons, and
 * hides Android's bars with its own, bringing them back as the book is left.
 */
@Composable
private fun ReaderEffects(keeper: PlaceKeeper?, barsShown: Boolean, leaving: Boolean) {
    PageKeys(keeper, arrowsTurnPages = !barsShown)
    ImmersiveBars(shown = barsShown || leaving)
}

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
    val keeper = remember(controller) { PlaceKeeper(controller, scope) }
    val report by rememberUpdatedState(onLocation)
    val isLeaving by rememberUpdatedState(leaving)
    LaunchedEffect(keeper) { keeper.reportMoves(leaving = { isLeaving }, report = { report(it) }) }
    LaunchedEffect(keeper, preferences) { keeper.show(preferences) }
    return keeper
}

/**
 * Keeps the reader at their place. Readium lays the page out again for a new font, size, spacing,
 * margins or layout but keeps its offset, which is elsewhere in the text then. So after such a
 * change the reader is taken back to their place each time the page is laid out, until it settles
 * or they move on: their moves go through here, and touching the page counts as one.
 */
@Stable
private class PlaceKeeper(
    private val controller: ReflowableWebRenditionController,
    private val scope: CoroutineScope,
) {
    /**
     * Where the reader last moved to. Each new look's page starts a little before it, so going by
     * where the page starts instead would drift back through the book, look after look.
     */
    private var place = controller.location

    /**
     * Taking the reader back after a new look; while it's active, the page's moves aren't theirs.
     */
    private var settling: Job? = null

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
        val from = controller.location
        controller.preferences = preferences
        // New colours leave the text where it is, and whatever is settling carries on.
        if (!preferences.reflowsFrom(before)) return
        settling?.cancel()
        settling = scope.launch { controller.keepPlace(place, from) }
    }

    /** Makes a move the reader asked for, such as a page turn or a jump. */
    fun move(move: suspend ReflowableWebRenditionController.() -> Unit) {
        stopSettling()
        scope.launch { controller.move() }
    }

    /** The reader is moving on: the page is theirs again, wherever it goes. */
    fun stopSettling() {
        settling?.cancel()
    }
}

/**
 * Takes the reader back to [place] each time the page moves [from] where it was as it's laid out
 * again, until it stays put a moment: Readium can lay a page out more than once for one change, as
 * when a new font has loaded.
 */
private suspend fun ReflowableWebRenditionController.keepPlace(
    place: ReflowableWebLocation,
    from: ReflowableWebLocation,
) {
    var here = from
    repeat(MOST_LAYOUTS) { layout ->
        val wait = if (layout == 0) FIRST_LAYOUT_MILLIS else SETTLE_MILLIS
        withTimeoutOrNull(wait) { snapshotFlow { location }.first { it != here } } ?: return
        goTo(place)
        here = location
    }
}

/** Calls [onDown] as a finger touches down, before what's under it takes the touch. */
private fun Modifier.onTouchDown(key: Any?, onDown: () -> Unit): Modifier =
    pointerInput(key) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            onDown()
        }
    }

/** The volume keys and an e-ink reader's page-turn buttons turn pages while the book is open. */
@Composable
private fun PageKeys(keeper: PlaceKeeper?, arrowsTurnPages: Boolean) {
    val activity = LocalActivity.current as? MainActivity ?: return
    val arrows by rememberUpdatedState(arrowsTurnPages)
    DisposableEffect(activity, keeper) {
        activity.pageKeys = handler@{ event ->
            val pageTurn = pageTurnOf(event.keyCode, arrows) ?: return@handler false
            if (keeper != null && event.action == KeyEvent.ACTION_DOWN) {
                keeper.move { turn(pageTurn) }
            }
            // The key's release too, so the volume doesn't change.
            true
        }
        onDispose { activity.pageKeys = null }
    }
}

/** A page turn: through the book, or across the screen the way an arrow key points. */
private enum class PageTurn {
    Forward,
    Backward,
    Left,
    Right,
}

/** The page turn a key makes, if any; the arrow keys only turn pages when [arrows] do. */
private fun pageTurnOf(keyCode: Int, arrows: Boolean): PageTurn? =
    when (keyCode) {
        KeyEvent.KEYCODE_VOLUME_DOWN,
        KeyEvent.KEYCODE_PAGE_DOWN -> PageTurn.Forward
        KeyEvent.KEYCODE_VOLUME_UP,
        KeyEvent.KEYCODE_PAGE_UP -> PageTurn.Backward
        KeyEvent.KEYCODE_DPAD_RIGHT -> PageTurn.Right.takeIf { arrows }
        KeyEvent.KEYCODE_DPAD_LEFT -> PageTurn.Left.takeIf { arrows }
        else -> null
    }

/** Left and right follow the screen, so in a right-to-left book left is forward. */
private suspend fun ReflowableWebRenditionController.turn(turn: PageTurn) =
    when (turn) {
        PageTurn.Forward -> moveForward()
        PageTurn.Backward -> moveBackward()
        PageTurn.Left -> moveLeft()
        PageTurn.Right -> moveRight()
    }

/** Android's bars come and go with the reader's own. */
@Composable
private fun ImmersiveBars(shown: Boolean) {
    val window = LocalActivity.current?.window ?: return
    val view = LocalView.current
    DisposableEffect(window, view, shown) {
        val bars = WindowCompat.getInsetsController(window, view)
        val behaviorBefore = bars.systemBarsBehavior
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (shown) {
            bars.show(WindowInsetsCompat.Type.systemBars())
        } else {
            bars.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            bars.show(WindowInsetsCompat.Type.systemBars())
            bars.systemBarsBehavior = behaviorBefore
        }
    }
}

/** The icons in Android's bars suit the page under them, light or dark, as long as it's shown. */
@Composable
private fun BarIcons(darkPage: Boolean) {
    val window = LocalActivity.current?.window ?: return
    val view = LocalView.current
    DisposableEffect(window, view, darkPage) {
        val bars = WindowCompat.getInsetsController(window, view)
        val lightStatusBefore = bars.isAppearanceLightStatusBars
        val lightNavigationBefore = bars.isAppearanceLightNavigationBars
        bars.isAppearanceLightStatusBars = !darkPage
        bars.isAppearanceLightNavigationBars = !darkPage
        onDispose {
            bars.isAppearanceLightStatusBars = lightStatusBefore
            bars.isAppearanceLightNavigationBars = lightNavigationBefore
        }
    }
}

/** The slim footer under the page: "Page 214 of 612 · 35%". */
@Composable
private fun Footer(whereabouts: Whereabouts, modifier: Modifier = Modifier) {
    Text(
        text =
            stringResource(
                R.string.reader_page_percent,
                whereabouts.page,
                whereabouts.pages,
                whereabouts.percent,
            ),
        style = MaterialTheme.typography.bodySmall.copy(fontSize = FOOTER_TEXT),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(bottom = 14.dp),
    )
}

/** How long the first layout after a new look may take: a long chapter in e-ink can be slow. */
private const val FIRST_LAYOUT_MILLIS = 3_000L

/** How long the page has to stay put, once the reader is back at their place, to be settled. */
private const val SETTLE_MILLIS = 1_000L

/** The most times one new look is laid out before kendai stops taking the reader back. */
private const val MOST_LAYOUTS = 4

private val FOOTER_ROOM = 36.dp
private val FOOTER_TEXT = 12.sp
