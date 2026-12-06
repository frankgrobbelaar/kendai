package io.github.frankgrobbelaar.kendai.ui.reader.pages

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.ReadingTheme
import io.github.frankgrobbelaar.kendai.places.Fit
import io.github.frankgrobbelaar.kendai.places.PagePlace
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiTopBar
import io.github.frankgrobbelaar.kendai.ui.reader.BarIcons
import io.github.frankgrobbelaar.kendai.ui.reader.BarToggle
import io.github.frankgrobbelaar.kendai.ui.reader.ContentsSheet
import io.github.frankgrobbelaar.kendai.ui.reader.FOOTER_ROOM
import io.github.frankgrobbelaar.kendai.ui.reader.Failed
import io.github.frankgrobbelaar.kendai.ui.reader.Footer
import io.github.frankgrobbelaar.kendai.ui.reader.ImmersiveBars
import io.github.frankgrobbelaar.kendai.ui.reader.PageBar
import io.github.frankgrobbelaar.kendai.ui.reader.PageKeys
import io.github.frankgrobbelaar.kendai.ui.reader.PageTurn
import io.github.frankgrobbelaar.kendai.ui.reader.ReadBook
import io.github.frankgrobbelaar.kendai.ui.reader.ReaderTheme
import io.github.frankgrobbelaar.kendai.ui.reader.desk
import io.github.frankgrobbelaar.kendai.ui.reader.isDark
import io.github.frankgrobbelaar.kendai.ui.reader.pageAt
import io.github.frankgrobbelaar.kendai.ui.reader.readerColors
import io.github.frankgrobbelaar.kendai.ui.theme.WashiDark
import io.github.frankgrobbelaar.kendai.ui.theme.WashiEink
import kotlin.math.roundToInt

@Composable
fun PagesRoute(
    book: ReadBook,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: PagesViewModel = viewModel(factory = PagesViewModel.factory(book)),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // The place is saved before Android might close kendai in the background.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.saveNow() }
    val leaving =
        LocalNavAnimatedContentScope.current.transition.targetState == EnterExitState.PostExit
    val actions =
        remember(viewModel) {
            PagesActions(
                onMove = viewModel::onMove,
                setFit = viewModel::setFit,
                setTwoPages = viewModel::setTwoPages,
                setRightToLeft = viewModel::setRightToLeft,
            )
        }
    PagesScreen(
        state = state,
        actions = actions,
        leaving = leaving,
        onBack = onBack,
        modifier = modifier,
    )
}

/**
 * The page reader, as on the design's PDF and comic boards: a PDF's pages on the desk, a comic's on
 * charcoal, with a slim footer; a tap in the middle brings the bars, taps at the sides and the
 * volume keys turn pages. While the book is [leaving], fading back to the library, its moves are no
 * longer reported.
 */
@Composable
fun PagesScreen(
    state: PagesUiState,
    actions: PagesActions,
    leaving: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val comic = state.kind == PagesKind.Comic
    BarIcons(darkPage = !state.eink && (comic || state.look.theme.isDark))
    // The same colours each time, so Material's theme doesn't compose everything under it again.
    val colors =
        remember(state.kind, state.look.theme, state.eink) {
            pagesColors(state.kind, state.look.theme, state.eink)
        }
    ReaderTheme(colors) {
        when (state) {
            is PagesUiState.Opening -> Box(modifier.fillMaxSize().background(deskOf(state)))
            is PagesUiState.Failed ->
                Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    Failed(state.why, state.name, onBack)
                }
            is PagesUiState.Reading ->
                Reading(state, actions, leaving, onBack, modifier.background(deskOf(state)))
        }
    }
}

@Composable
private fun Reading(
    state: PagesUiState.Reading,
    actions: PagesActions,
    leaving: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var barsShown by rememberSaveable { mutableStateOf(false) }
    var contentsOpen by rememberSaveable { mutableStateOf(false) }
    // A layout made anew, as when e-ink mode is turned on, starts where the reader is.
    val start = if (state.page == state.start.page) state.start else PagePlace(state.page)
    val mover: PageMover =
        if (state.scrolling) rememberScrollingPagesState(start)
        else rememberTurningPagesState(start.page)
    val onMove =
        remember(actions, leaving) {
            { place: PagePlace, showing: Int -> if (!leaving) actions.onMove(place, showing) }
        }
    val onTap =
        remember(mover) {
            { turn: PageTurn? -> if (turn == null) barsShown = !barsShown else mover.turn(turn) }
        }
    PageKeys(arrowsTurnPages = !barsShown, onTurn = mover::turn)
    ImmersiveBars(shown = barsShown || leaving)
    BoxWithConstraints(modifier.fillMaxSize()) {
        val twoPages = state.layout.twoPages ?: (maxWidth > maxHeight)
        Column(Modifier.fillMaxSize()) {
            Pages(state, mover, twoPages, onMove, onTap, Modifier.weight(1f).fillMaxWidth())
            // The footer keeps its strip at the foot, so it never covers a page.
            Box(
                Modifier.fillMaxWidth().height(FOOTER_ROOM),
                contentAlignment = Alignment.BottomCenter,
            ) {
                if (!barsShown)
                    Footer(page = state.page + 1, pages = state.pages, percent = state.percent)
            }
        }
        Bars(
            state = state,
            shown = barsShown,
            twoPages = twoPages,
            zoom = { mover.zoom },
            actions = actions,
            onBack = onBack,
            onContents = { contentsOpen = true },
            onSeek = { progression -> mover.goTo(pageAt(progression, state.pages) - 1) },
        )
    }
    if (contentsOpen) {
        PdfContents(
            state = state,
            onGo = { page ->
                contentsOpen = false
                barsShown = false
                mover.goTo(page)
            },
            onDismiss = { contentsOpen = false },
        )
    }
}

/** The pages, scrolling down the screen or turning, as [mover] moves them. */
@Composable
private fun Pages(
    state: PagesUiState.Reading,
    mover: PageMover,
    twoPages: Boolean,
    onMove: (place: PagePlace, showing: Int) -> Unit,
    onTap: (PageTurn?) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier.windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
    ) {
        when (mover) {
            is ScrollingPagesState ->
                ScrollingPages(
                    state = mover,
                    aspects = checkNotNull(state.aspects),
                    fit = state.fit,
                    twoPages = twoPages,
                    pictures = state.pictures,
                    shadows = !state.look.theme.isDark,
                    onMove = onMove,
                    onTap = onTap,
                )
            is TurningPagesState ->
                TurningPages(
                    state = mover,
                    pages = state.pages,
                    twoPages = twoPages,
                    rightToLeft = state.rightToLeft,
                    aspects = state.aspects,
                    pictures = state.pictures,
                    eink = state.eink,
                    comic = state.kind == PagesKind.Comic,
                    onMove = onMove,
                    onTap = onTap,
                )
        }
    }
}

/** The bars over and under the pages, while they're [shown]: fading in, or at once in e-ink. */
@Composable
private fun BoxScope.Bars(
    state: PagesUiState.Reading,
    shown: Boolean,
    twoPages: Boolean,
    zoom: () -> Float,
    actions: PagesActions,
    onBack: () -> Unit,
    onContents: () -> Unit,
    onSeek: (Double) -> Unit,
) {
    val enter = if (state.eink) EnterTransition.None else fadeIn()
    val exit = if (state.eink) ExitTransition.None else fadeOut()
    AnimatedVisibility(shown, Modifier.align(Alignment.TopCenter), enter, exit) {
        KendaiTopBar(
            title = state.title,
            subtitle = stringResource(R.string.reader_page, state.page + 1, state.pages),
            onBack = onBack,
            modifier =
                Modifier.background(MaterialTheme.colorScheme.background)
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(
                            WindowInsetsSides.Top + WindowInsetsSides.Horizontal
                        )
                    ),
        ) {
            // A PDF has its pages and its outline to go to; a comic only its pages.
            if (state.kind == PagesKind.Pdf) {
                IconButton(onClick = onContents) {
                    Icon(
                        KendaiIcons.Contents,
                        contentDescription = stringResource(R.string.reader_contents),
                    )
                }
            }
        }
    }
    AnimatedVisibility(shown, Modifier.align(Alignment.BottomCenter), enter, exit) {
        PageBar(
            progression = state.progression,
            page = state.page + 1,
            pages = state.pages,
            detail = detailOf(state, twoPages, zoom()),
            onSeek = onSeek,
        ) {
            if (state.kind == PagesKind.Pdf) {
                // A page turned whole fits the screen, as in e-ink.
                if (state.scrolling) {
                    BarToggle(
                        icon = KendaiIcons.FitWidth,
                        label = stringResource(R.string.reader_fit_width),
                        on = state.fit == Fit.Width,
                        onToggle = { actions.setFit(if (it) Fit.Width else Fit.Page) },
                    )
                }
            } else {
                BarToggle(
                    icon = KendaiIcons.RightToLeft,
                    label = stringResource(R.string.reader_right_to_left),
                    on = state.rightToLeft,
                    onToggle = actions.setRightToLeft,
                )
            }
            BarToggle(
                icon = KendaiIcons.TwoPages,
                label = stringResource(R.string.reader_two_pages),
                on = twoPages,
                onToggle = actions.setTwoPages,
            )
        }
    }
}

/** What's said under the page: "Fit to width · 140%", or "Left to right · one page". */
@Composable
private fun detailOf(state: PagesUiState.Reading, twoPages: Boolean, zoom: Float): String =
    if (state.kind == PagesKind.Pdf) {
        val fit =
            stringResource(
                if (state.fit == Fit.Width) R.string.reader_fit_width else R.string.reader_fit_page
            )
        stringResource(R.string.reader_fit_zoom, fit, (zoom * PERCENT).roundToInt())
    } else {
        stringResource(
            R.string.reader_direction_pages,
            stringResource(
                if (state.rightToLeft) R.string.reader_right_to_left
                else R.string.reader_left_to_right
            ),
            stringResource(
                if (twoPages) R.string.reader_two_pages_shown else R.string.reader_one_page_shown
            ),
        )
    }

/** A PDF's contents, as on the design's long-PDF board: its pages, and its outline. */
@Composable
private fun PdfContents(state: PagesUiState.Reading, onGo: (Int) -> Unit, onDismiss: () -> Unit) {
    ContentsSheet(
        title = state.title,
        pages = state.pages,
        tabs =
            listOf(
                stringResource(R.string.reader_pages_tab),
                stringResource(R.string.reader_outline_tab),
            ),
        onDismiss = onDismiss,
    ) { tab ->
        if (tab == 0) {
            PageGrid(
                aspects = checkNotNull(state.aspects),
                current = state.page,
                pictures = state.pictures,
                onGo = onGo,
            )
        } else {
            OutlineList(outline = state.outline, current = state.page, onGo = onGo)
        }
    }
}

/**
 * The bars and sheets: a comic's are charcoal, a PDF's in the reading theme, e-ink's black on
 * white.
 */
private fun pagesColors(kind: PagesKind, theme: ReadingTheme, eink: Boolean): ColorScheme =
    when {
        eink -> WashiEink
        kind == PagesKind.Comic -> WashiDark
        else -> readerColors(theme, eink = false)
    }

/** What the pages lie on: the theme's desk for a PDF, charcoal for a comic, white in e-ink. */
private fun deskOf(state: PagesUiState): Color =
    when {
        state.eink -> Color.White
        state.kind == PagesKind.Comic -> WashiDark.background
        else -> state.look.theme.desk
    }

private const val PERCENT = 100
