package io.github.frankgrobbelaar.kendai.ui.reader.guide

import androidx.activity.compose.BackHandler
import androidx.compose.animation.EnterExitState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.ReadingTheme
import io.github.frankgrobbelaar.kendai.TapSides
import io.github.frankgrobbelaar.kendai.books.GuideFound
import io.github.frankgrobbelaar.kendai.books.GuideSection
import io.github.frankgrobbelaar.kendai.books.OpenFailure
import io.github.frankgrobbelaar.kendai.places.GuidePlace
import io.github.frankgrobbelaar.kendai.places.toGuidePlace
import io.github.frankgrobbelaar.kendai.ui.kit.EmptyState
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiTopBar
import io.github.frankgrobbelaar.kendai.ui.kit.ProgressLine
import io.github.frankgrobbelaar.kendai.ui.kit.TOP_BAR_HEIGHT
import io.github.frankgrobbelaar.kendai.ui.reader.BackOffer
import io.github.frankgrobbelaar.kendai.ui.reader.BackTo
import io.github.frankgrobbelaar.kendai.ui.reader.BarIcons
import io.github.frankgrobbelaar.kendai.ui.reader.BarToggle
import io.github.frankgrobbelaar.kendai.ui.reader.BookmarkActions
import io.github.frankgrobbelaar.kendai.ui.reader.BookmarkButton
import io.github.frankgrobbelaar.kendai.ui.reader.BookmarkRow
import io.github.frankgrobbelaar.kendai.ui.reader.FoundRow
import io.github.frankgrobbelaar.kendai.ui.reader.FullRefreshes
import io.github.frankgrobbelaar.kendai.ui.reader.FurtherDialog
import io.github.frankgrobbelaar.kendai.ui.reader.KeepScreenOn
import io.github.frankgrobbelaar.kendai.ui.reader.NightButton
import io.github.frankgrobbelaar.kendai.ui.reader.PageBar
import io.github.frankgrobbelaar.kendai.ui.reader.PageKeys
import io.github.frankgrobbelaar.kendai.ui.reader.PageTurn
import io.github.frankgrobbelaar.kendai.ui.reader.PanelButton
import io.github.frankgrobbelaar.kendai.ui.reader.ReadAloudActions
import io.github.frankgrobbelaar.kendai.ui.reader.ReadAloudBar
import io.github.frankgrobbelaar.kendai.ui.reader.ReadAloudTroubleSheet
import io.github.frankgrobbelaar.kendai.ui.reader.ReadAloudUi
import io.github.frankgrobbelaar.kendai.ui.reader.ReadBook
import io.github.frankgrobbelaar.kendai.ui.reader.ReaderSheets
import io.github.frankgrobbelaar.kendai.ui.reader.ReaderTheme
import io.github.frankgrobbelaar.kendai.ui.reader.SHORT_WINDOW
import io.github.frankgrobbelaar.kendai.ui.reader.SearchActions
import io.github.frankgrobbelaar.kendai.ui.reader.SearchButton
import io.github.frankgrobbelaar.kendai.ui.reader.SearchPage
import io.github.frankgrobbelaar.kendai.ui.reader.TapZonesOnce
import io.github.frankgrobbelaar.kendai.ui.reader.VoiceSheet
import io.github.frankgrobbelaar.kendai.ui.reader.besidePanel
import io.github.frankgrobbelaar.kendai.ui.reader.compactBarIn
import io.github.frankgrobbelaar.kendai.ui.reader.isDark
import io.github.frankgrobbelaar.kendai.ui.reader.pageAt
import io.github.frankgrobbelaar.kendai.ui.reader.readerColors
import io.github.frankgrobbelaar.kendai.ui.reader.rememberFindsScroll
import io.github.frankgrobbelaar.kendai.ui.reader.rememberReaderSheets
import io.github.frankgrobbelaar.kendai.ui.reader.startAgainOffer
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge

@Composable
fun GuideRoute(
    book: ReadBook,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: GuideViewModel = viewModel(factory = GuideViewModel.factory(book)),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // The place is saved before Android might close kendai in the background.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.saveNow() }
    val leaving =
        LocalNavAnimatedContentScope.current.transition.targetState == EnterExitState.PostExit
    val actions =
        remember(viewModel) {
            GuideActions(
                onMove = viewModel::onMove,
                bookmark = viewModel::bookmark,
                bookmarks =
                    BookmarkActions(
                        rename = viewModel.bookmarks::rename,
                        remove = viewModel.bookmarks::remove,
                    ),
                jumped = viewModel::jumped,
                back = viewModel::back,
                answerFurther = viewModel.furtherOffer::answered,
                search =
                    SearchActions(find = viewModel.search::start, stop = viewModel.search::stop),
                toggleNight = viewModel::toggleNight,
                readAloud =
                    ReadAloudActions(
                        // From the line at the top of the screen, which the view model knows.
                        start = { viewModel.startReadingAloud() },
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
                        // The view model reads on from where the reader jumps, as it's told of
                        // each jump as it's made.
                        hold = {},
                        from = {},
                    ),
            )
        }
    // A guide reads left to right, as its lines do. Its bar and strip stay, so the zones keep
    // clear of them.
    TapZonesOnce(
        reading = state is GuideUiState.Reading,
        sides = (state as? GuideUiState.Reading)?.tapSides ?: TapSides.Sides,
        modifier = modifier,
        room = PaddingValues(top = TOP_BAR_HEIGHT, bottom = footStripRoom()),
    ) {
        GuideScreen(
            state = state,
            actions = actions,
            leaving = leaving,
            onBack = onBack,
        )
        val guide = state as? GuideUiState.Reading
        FullRefreshes(eink = guide?.eink == true, refresh = guide?.fullRefresh, page = guide?.line)
    }
}

/**
 * The guide reader, as on the design's game-guides boards: the guide's lines in IBM Plex Mono,
 * sized so its lines fit the width, under a bar with its sections, search and bookmark, and over a
 * strip saying how far through it is. A tap in the middle swaps the strip for the page bar; taps at
 * the sides and the volume keys turn a screen. A guide read aloud has the read-aloud bar under it
 * instead of the strip, as a book does. While the guide is [leaving], fading back to the library,
 * its moves are no longer reported.
 */
@Composable
fun GuideScreen(
    state: GuideUiState,
    actions: GuideActions,
    leaving: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BarIcons(darkPage = !state.eink && state.look.theme.isDark)
    // The same colours each time, so Material's theme doesn't compose everything under it again.
    val colors =
        remember(state.look.theme, state.eink) { readerColors(state.look.theme, state.eink) }
    ReaderTheme(colors) {
        val page = Modifier.fillMaxSize().background(colors.background)
        when (state) {
            is GuideUiState.Opening -> GuideOpening(state, onBack, modifier.then(page))
            is GuideUiState.Failed ->
                GuideFailed(state.why, state.title, onBack, modifier.then(page))
            is GuideUiState.Reading -> Reading(state, actions, leaving, onBack, modifier.then(page))
        }
    }
}

@Composable
private fun Reading(
    state: GuideUiState.Reading,
    actions: GuideActions,
    leaving: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var barShown by rememberSaveable { mutableStateOf(false) }
    val sheets = rememberReaderSheets(GuideSheet.None, GuideSheet::beside)
    val scroll = rememberGuideScroll(state.start, state.opened)
    val zoom = rememberGuideZoom(state.start.size, state.start.across)
    val follower = rememberGuideFollower(scroll, zoom, state.lines)
    var found by rememberFoundWords(scroll)
    GuideEffects(state, scroll, zoom, follower, barShown, leaving, sheets, actions)
    val jumps = rememberGuideJumps(scroll, zoom, state, actions)
    val onTap =
        remember(scroll) {
            { turn: PageTurn? -> if (turn == null) barShown = !barShown else scroll.turn(turn) }
        }
    Box(modifier) {
        BoxWithConstraints(Modifier.fillMaxSize().besidePanel(sheets.panelOpen)) {
            // In half of a phone's screen, beside a game, the guide keeps all the height it can.
            val short = maxHeight < SHORT_WINDOW
            val compactBar = compactBarIn(maxWidth, maxHeight)
            Column(Modifier.fillMaxSize()) {
                GuideTopBar(state, actions, sheets.panel, onBack, sheets::show)
                GuideText(
                    state = state,
                    scroll = scroll,
                    zoom = zoom,
                    follower = follower,
                    found = found,
                    jumps = jumps,
                    short = short,
                    footShown = barShown || state.readAloud is ReadAloudUi.On || !short,
                    onTap = onTap,
                    barActions = rememberBarActions(barShown, onTap),
                    modifier = Modifier.weight(1f),
                )
                GuideFoot(
                    state = state,
                    barShown = barShown,
                    short = short,
                    compactBar = compactBar,
                    zoom = zoom,
                    jumps = jumps,
                    actions = actions,
                    onHideBar = { barShown = false },
                    onVoices = { sheets.show(GuideSheet.Voices) },
                )
            }
        }
        Box(sheets.focusWatch) {
            ReadingSheets(sheets, state, actions, jumps, onMark = { found = it })
        }
    }
    FurtherDialog(state.further, jumps::jumpTo, actions.answerFurther, lines = true)
}

/**
 * What's under the guide: the page bar while it's [barShown], whose slider [jumps] elsewhere, as
 * far across as [zoom] has the guide; or while the guide is read aloud, the read-aloud bar, whose
 * voice opens the voices with [onVoices], [compactBar] if it should be; otherwise the strip, unless
 * the window is [short]. Starting to read aloud from the page bar puts it away ([onHideBar]), so
 * the guide shows with the read-aloud bar under it.
 */
@Composable
private fun GuideFoot(
    state: GuideUiState.Reading,
    barShown: Boolean,
    short: Boolean,
    compactBar: Boolean,
    zoom: GuideZoom,
    jumps: GuideJumps,
    actions: GuideActions,
    onHideBar: () -> Unit,
    onVoices: () -> Unit,
) {
    val speech = (state.readAloud as? ReadAloudUi.On)?.speech
    when {
        barShown ->
            GuideBar(
                state = state,
                onNight = actions.toggleNight,
                onSeek = { progression ->
                    // As far across as it is, as a scroll keeps it.
                    val line = pageAt(progression, state.total) - 1
                    jumps.jumpTo(GuidePlace(line, across = zoom.across))
                },
                onReadAloud = { on ->
                    if (on) {
                        onHideBar()
                        actions.readAloud.start(null)
                    } else {
                        actions.readAloud.stop()
                    }
                },
            )
        speech != null ->
            ReadAloudBar(
                speech = speech,
                actions = actions.readAloud,
                onVoices = onVoices,
                // The guide is over it, not under it, so it needn't make room for it.
                onHeight = {},
                compact = compactBar,
            )
        !short -> FootStrip(percent = state.percent, screenOn = state.screenOn)
    }
}

/**
 * What TalkBack offers on each of the guide's lines, as it can't tap the middle of the guide: to
 * show the page bar, or to hide it while it's [shown], as [onTap] in the middle does.
 */
@Composable
private fun rememberBarActions(
    shown: Boolean,
    onTap: (PageTurn?) -> Unit,
): ImmutableList<CustomAccessibilityAction> {
    val label = stringResource(if (shown) R.string.reader_hide_bar else R.string.reader_show_bar)
    return remember(label, onTap) {
        persistentListOf(
            CustomAccessibilityAction(label) {
                onTap(null)
                true
            }
        )
    }
}

/**
 * What's open over the guide, if anything, of its [sheets], or beside it. A section, bookmark or
 * find chosen in it closes it, unless it's beside the guide, and [jumps] there; a find's words go
 * to [onMark] to be marked, and come a third of the way down the screen, and across it.
 */
@Composable
private fun ReadingSheets(
    sheets: ReaderSheets<GuideSheet>,
    state: GuideUiState.Reading,
    actions: GuideActions,
    jumps: GuideJumps,
    onMark: (FoundWords) -> Unit,
) {
    fun go(place: GuidePlace) {
        sheets.afterGoing()
        jumps.jumpTo(place)
    }
    GuideSheets(
        sheets = sheets,
        state = state,
        actions = actions,
        onSection = { go(GuidePlace(it.line)) },
        onBookmark = { bookmark -> bookmark.locator.toGuidePlace()?.let(::go) },
        onFind = { find ->
            val at = find.at
            onMark(FoundWords(at.line, at.column, at.endLine, at.endColumn))
            sheets.afterGoing()
            jumps.jumpToWords(at)
        },
    )
}

/**
 * What the reader does around the guide: turns a screen with the page-turn buttons, and the volume
 * keys unless Settings says not to, except that they set the volume while the guide is read aloud;
 * of the [sheets], the search has the keys while it covers the guide, and a panel beside it the
 * arrows while it has the keys; keeps the screen on if Settings says to; follows the voice, through
 * [follower]; and says where the screen is, how far it's zoomed, and how far across, as it moves,
 * until the guide is [leaving].
 */
@Composable
private fun GuideEffects(
    state: GuideUiState.Reading,
    scroll: GuideScroll,
    zoom: GuideZoom,
    follower: GuideFollower,
    barShown: Boolean,
    leaving: Boolean,
    sheets: ReaderSheets<GuideSheet>,
    actions: GuideActions,
) {
    // The keys are the search's while it covers the guide, and the arrows a panel's beside it, as
    // the sections' filter, while it has the keys.
    if (!sheets.over(GuideSheet.Search)) {
        PageKeys(
            arrowsTurnPages = !barShown && !sheets.panelHasKeys,
            volumeTurnsPages = state.volumeKeysTurnPages,
            onTurn = scroll::turn,
        )
    }
    if (state.screenOn) KeepScreenOn()
    FollowTheVoice(state.voice, follower)
    // E-ink shows each screen at once: what's in between would only smear.
    val eink = state.eink
    SideEffect { scroll.instant = eink }
    LaunchedEffect(scroll, zoom, leaving, actions) {
        if (!leaving) {
            snapshotFlow {
                scroll.where()?.let {
                    it.place.copy(size = zoom.size, across = zoom.across) to it.shown
                }
            }
                .filterNotNull()
                .collect { (place, shown) -> actions.onMove(place, shown) }
        }
    }
}

/**
 * The guide's lines, fitted to the width or as [zoom] has them, with the way back after one of the
 * [jumps] over them, or, for a finished guide, the way to start again, and TalkBack's [barActions]
 * on each; a link jumps to its section, and words landing on a line from a jump land once it's set.
 * Words [found] are marked, and the sentence read aloud, which [follower] follows once a finger on
 * the guide is lifted, clear of the way back. The bottom of the window is kept clear unless the
 * [footShown] does that.
 */
@Composable
private fun GuideText(
    state: GuideUiState.Reading,
    scroll: GuideScroll,
    zoom: GuideZoom,
    follower: GuideFollower,
    found: FoundWords?,
    jumps: GuideJumps,
    short: Boolean,
    footShown: Boolean,
    onTap: (PageTurn?) -> Unit,
    barActions: ImmutableList<CustomAccessibilityAction>,
    modifier: Modifier = Modifier,
) {
    val onLink =
        remember(jumps) { { section: GuideSection -> jumps.jumpTo(GuidePlace(section.line)) } }
    val bottom =
        if (footShown) 0.dp
        else
            WindowInsets.safeDrawing
                .only(WindowInsetsSides.Bottom)
                .asPaddingValues()
                .calculateBottomPadding()
    val marked = state.marked
    val spoken =
        remember(marked) {
            marked?.let { FoundWords(it.line, it.column, it.endLine, it.endColumn) }
        }
    Box(
        modifier
            .fillMaxWidth()
            .touchedFor(follower)
            .guideTaps(scroll.list, zoom, state.eink, state.tapSides, onTap)
    ) {
        BoxWithConstraints(
            Modifier.fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .padding(top = if (short) 12.dp else 16.dp, bottom = bottom)
        ) {
            val layout = rememberGuideLayout(state.lines.index.columns, maxWidth, zoom.size)
            GuidePage(
                lines = state.lines,
                scroll = scroll,
                zoom = zoom,
                layout = layout,
                set = follower.set,
                eink = state.eink,
                found = found,
                spoken = spoken,
                landing = jumps.landing,
                onLink = onLink,
                onLanding = jumps::landed,
                actions = barActions,
                modifier = Modifier.fillMaxSize(),
            )
        }
        GuideBackTo(state, jumps, follower, bottom)
    }
}

/**
 * The way back after the latest of the guide's [jumps], to the line it started from, or for a
 * finished guide the way to start again, floating over the guide above the [bottom] of the window
 * it keeps clear. It tells the [follower] how much of the screen's foot it covers, so the sentence
 * read aloud is kept clear of it.
 */
@Composable
private fun BoxScope.GuideBackTo(
    state: GuideUiState.Reading,
    jumps: GuideJumps,
    follower: GuideFollower,
    bottom: Dp,
) {
    val from = state.jumps.latest?.from
    val offer =
        from?.let { BackOffer.ToLine(state.lines.index.sectionAt(it.line)?.code, it.line + 1) }
            ?: startAgainOffer(state.startAgain, state.further)
    // The way back's height, with the room under it, from the foot of the window.
    var chip by remember { mutableIntStateOf(0) }
    val under = with(LocalDensity.current) { bottom.roundToPx() }
    SideEffect { follower.covered = if (offer != null) chip - under else 0 }
    BackTo(
        offer = offer,
        eink = state.eink,
        foot = 4.dp + bottom,
        // The guide keeps Android's bars on the screen.
        kept = WindowInsets.systemBars,
        onBack = jumps::back,
        onStartAgain = jumps::startAgain,
        modifier = Modifier.onSizeChanged { chip = it.height },
    )
}

/**
 * A guide opening: the bar over it, with its title and the way back, which stops it opening. After
 * a moment it says it's opening; the first time, a guide is read through, which takes a while if
 * it's long, and once that says how far it's got, so does the guide, and, if what it finds can be
 * kept, that it does only this once.
 */
@Composable
private fun GuideOpening(
    state: GuideUiState.Opening,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var slow by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(SLOW_OPEN_MILLIS)
        slow = true
    }
    val colors = MaterialTheme.colorScheme
    Column(modifier) {
        KendaiTopBar(
            title = state.title,
            onBack = onBack,
            modifier =
                Modifier.windowInsetsPadding(
                    WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Top + WindowInsetsSides.Horizontal
                    )
                ),
        )
        if (slow) {
            val done = state.done
            Column(
                Modifier.fillMaxSize().padding(horizontal = 40.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    if (done == null) stringResource(R.string.reader_guide_opening)
                    else stringResource(R.string.reader_guide_reading, (done * PERCENT).toInt()),
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (done != null) {
                    ProgressLine(
                        fraction = done,
                        track = colors.outlineVariant,
                        fill = colors.primary,
                    )
                    if (state.keeping) {
                        Text(
                            stringResource(R.string.reader_guide_reading_once),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}

/**
 * A guide that couldn't be opened, saying why, as a guide, under its [title], with the way back.
 */
@Composable
private fun GuideFailed(
    why: OpenFailure,
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val (heading, body) =
        when (why) {
            OpenFailure.Missing ->
                R.string.reader_guide_missing_title to R.string.reader_guide_missing_body
            OpenFailure.TooBig ->
                R.string.reader_guide_too_big_title to R.string.reader_guide_too_big_body
            OpenFailure.NoSpace ->
                R.string.reader_guide_no_space_title to R.string.reader_guide_no_space_body
            // Nothing else stops a guide opening but its not being one.
            OpenFailure.Damaged,
            OpenFailure.NotYet,
            OpenFailure.Locked,
            OpenFailure.Password ->
                R.string.reader_guide_damaged_title to R.string.reader_guide_damaged_body
        }
    Column(modifier.safeDrawingPadding()) {
        KendaiTopBar(title = title, onBack = onBack)
        EmptyState(
            icon = KendaiIcons.Library,
            title = stringResource(heading),
            body = stringResource(body, title),
        )
    }
}

/**
 * The bar over the guide, with its section and line, as "WLK03 · line 1,482 of 9,610", its sections
 * and its search, which hide again while they're the [panel] beside the guide, and the bookmark,
 * which is filled in while a line on the screen has one, and takes it away again.
 */
@Composable
private fun GuideTopBar(
    state: GuideUiState.Reading,
    actions: GuideActions,
    panel: GuideSheet,
    onBack: () -> Unit,
    onSheet: (GuideSheet) -> Unit,
    modifier: Modifier = Modifier,
) {
    val section = state.section
    val where = section?.code ?: section?.title
    KendaiTopBar(
        title = state.title,
        subtitle =
            if (where != null) {
                stringResource(R.string.reader_section_line_of, where, state.line + 1, state.total)
            } else {
                stringResource(R.string.reader_line_of, state.line + 1, state.total)
            },
        onBack = onBack,
        modifier =
            modifier
                .background(MaterialTheme.colorScheme.background)
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Top + WindowInsetsSides.Horizontal
                    )
                ),
    ) {
        PanelButton(
            icon = KendaiIcons.Contents,
            open = panel == GuideSheet.Sections,
            label = stringResource(R.string.reader_sections),
            hideLabel = stringResource(R.string.reader_hide_sections),
            onClick = { onSheet(GuideSheet.Sections) },
        )
        SearchButton(open = panel == GuideSheet.Search, onClick = { onSheet(GuideSheet.Search) })
        BookmarkButton(
            bookmarked = state.here.isNotEmpty(),
            onClick = {
                if (state.here.isEmpty()) actions.bookmark()
                else actions.bookmarks.remove(state.here)
            },
            bookmarkLabel = stringResource(R.string.reader_bookmark_line),
            removeLabel = stringResource(R.string.reader_unbookmark_line),
        )
    }
}

/**
 * The page bar under the guide, for a tap in its middle: how far through it, which can be dragged
 * to go elsewhere, the line, and the section, with read-aloud, which [onReadAloud] starts and
 * stops, and the night button, unless in e-ink.
 */
@Composable
private fun GuideBar(
    state: GuideUiState.Reading,
    onNight: () -> Unit,
    onSeek: (Double) -> Unit,
    onReadAloud: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val percent = stringResource(R.string.reader_percent, state.percent)
    PageBar(
        progression = state.progression,
        page = state.line + 1,
        pages = state.total,
        detail = listOfNotNull(state.section?.title, percent).joinToString(" · "),
        screenOn = state.screenOn,
        onSeek = onSeek,
        modifier = modifier,
        countsLines = true,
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

/**
 * The strip under the guide, as on the design's guide board: how far through it, and whether the
 * screen stays on.
 */
@Composable
private fun FootStrip(percent: Int, screenOn: Boolean, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val rule = colors.outlineVariant
    val width = Washi.ruleWidth
    val small = MaterialTheme.typography.bodySmall
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .background(colors.background)
                .drawBehind { drawLine(rule, Offset.Zero, Offset(size.width, 0f), width.toPx()) }
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal
                    )
                )
                .padding(start = 20.dp, end = 20.dp, top = STRIP_TOP, bottom = STRIP_BOTTOM),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = stringResource(R.string.reader_percent, percent),
            style = small,
            fontWeight = FontWeight.Bold,
            color = colors.onSurface,
        )
        if (screenOn) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    KendaiIcons.ScreenOn,
                    contentDescription = null,
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = stringResource(R.string.reader_screen_on),
                    style = small,
                    color = colors.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * What's open over the guide: nothing, its sections and bookmarks, the search, or the voices to
 * read it aloud in.
 */
private enum class GuideSheet(val beside: Boolean = false) {
    None,
    Sections(beside = true),
    Search(beside = true),
    Voices,
}

/**
 * What's open over the guide, if anything, of its [sheets]: its sections and bookmarks, the search,
 * which is a page of its own over the guide, or the voices to read it aloud in; or why it can't be
 * read aloud. The sections and the search open in the panel beside the guide, in a window wide
 * enough.
 */
@Composable
private fun GuideSheets(
    sheets: ReaderSheets<GuideSheet>,
    state: GuideUiState.Reading,
    actions: GuideActions,
    onSection: (GuideSection) -> Unit,
    onBookmark: (BookmarkRow) -> Unit,
    onFind: (FoundRow<GuideFound>) -> Unit,
) {
    val finds = rememberFindsScroll(state.search.words)
    val onDismiss = sheets::close
    when (sheets.open) {
        GuideSheet.None -> Unit
        GuideSheet.Sections ->
            GuideContents(
                state = state,
                bookmarks = actions.bookmarks,
                beside = sheets.beside,
                onSection = onSection,
                onBookmark = onBookmark,
                onDismiss = onDismiss,
            )
        GuideSheet.Search ->
            SearchPage(
                search = state.search,
                actions = actions.search,
                finds = finds,
                onGo = onFind,
                onClose = onDismiss,
                beside = sheets.beside,
                fieldLabel = stringResource(R.string.reader_search_guide),
                closeLabel = stringResource(R.string.reader_search_guide_close),
                guide = true,
                searched =
                    pluralStringResource(R.plurals.reader_lines_searched, state.total, state.total),
                item = { found, onGo -> GuideFoundItem(found, onGo) },
            )
        GuideSheet.Voices ->
            when (val readAloud = state.readAloud) {
                is ReadAloudUi.On ->
                    VoiceSheet(readAloud.speech, actions = actions.readAloud, onDismiss = onDismiss)
                // The voices go with reading aloud, so they don't open again the next time.
                else -> LaunchedEffect(onDismiss) { onDismiss() }
            }
    }
    (state.readAloud as? ReadAloudUi.CantStart)?.let {
        ReadAloudTroubleSheet(
            it.why,
            onDismiss = actions.readAloud.stop,
            nothingToRead = stringResource(R.string.read_aloud_nothing_guide_body),
        )
    }
}

/**
 * The words found that the reader goes to, marked until their line has come onto the screen, as
 * [scroll] moves the guide, and then left it. The mark stays as the phone turns.
 */
@Composable
private fun rememberFoundWords(scroll: GuideScroll): MutableState<FoundWords?> {
    val found =
        rememberSaveable(stateSaver = FoundWords.saver) { mutableStateOf<FoundWords?>(null) }
    val words = found.value
    LaunchedEffect(words, scroll) {
        if (words != null) {
            snapshotFlow { scroll.isShowing(words.line) }.dropWhile { !it }.first { !it }
            found.value = null
        }
    }
    return found
}

/**
 * The reader's jumps to a place, which [scroll] and [zoom] make and [actions] keeps, in a guide of
 * [lines]. Each says where the top of the screen lands, so one that goes nowhere isn't kept.
 */
@Stable
private class GuideJumps(
    private val scroll: GuideScroll,
    private val zoom: GuideZoom,
    private val lines: GuideLines,
    private val actions: GuideActions,
) {
    /** Words found that the latest jump is bringing onto the screen, until their line is set. */
    var landing by mutableStateOf<Landing?>(null)
        private set

    /**
     * Jumps to [place], bringing it [fromTop] pixels down the screen, and panning as far across as
     * it says: to the guide's left edge for a section, a link to one, or a bookmark; or to words a
     * search [found].
     */
    fun jumpTo(place: GuidePlace, fromTop: Int = 0, found: GuideFound? = null) {
        landing = null
        actions.jumped(scroll.topWith(place, fromTop), found, place.line)
        scroll.goTo(place, fromTop)
        zoom.panTo(place.across)
    }

    /**
     * Jumps to words a search [found]: the row of the line they're on comes a third of the way down
     * the screen, under the rows before it, however many those take, and the words a third of the
     * way across it, as far as the guide pans. A line on the screen is set already, so the jump is
     * made as they land there ([landed]), where it has them. Otherwise, until it's set, where they
     * are is reckoned from how many letters a row holds, which wrapping between words can leave a
     * row or so short for every dozen, and marks that take no room can take past the line's end, so
     * no further down it than keeps its start on the screen, rather than the lines after it.
     */
    fun jumpToWords(found: GuideFound) {
        val line = found.line
        val column = found.column
        val layout = zoom.layout
        val fromTop = scroll.height / FIND_AT
        if (layout == null) {
            jumpTo(GuidePlace(line), fromTop, found)
            return
        }
        val fromLeft = layout.screen / FIND_AT.toFloat()
        val read = lines.kept(line) != null
        val shown = read && scroll.isShowing(line)
        if (!shown) {
            // A line not read yet is a row tall until it is.
            val row = if (read) minOf(layout.rowOf(column), fromTop / layout.rowHeight) else 0
            val place = GuidePlace(line, row.toFloat(), layout.acrossTo(column, fromLeft))
            jumpTo(place, fromTop, found)
        }
        landing = Landing(line, column, fromTop, fromLeft, jumped = !shown, found = found)
    }

    /**
     * The line words are [landing] on is [set]: the row they're really on comes where it was to,
     * and where their letters are drawn as far across, as far as the guide pans. That's where they
     * are in a line of words running one way, and in Hebrew, say, among English, where the first
     * letter is drawn at the right of its words, as they run right to left.
     */
    fun landed(landing: Landing, set: TextLayoutResult) {
        if (landing != this.landing) return
        this.landing = null
        val layout = zoom.layout ?: return
        // An empty line is set as a space.
        val at = landing.column.coerceIn(0, set.layoutInput.text.length - 1)
        val row = set.getLineForOffset(at)
        val left = layout.start + set.getBoundingBox(at).left
        val place =
            GuidePlace(
                landing.line,
                down = set.getLineTop(row) / layout.rowHeight,
                across = layout.acrossAt(left, landing.fromLeft),
            )
        if (!landing.jumped) {
            actions.jumped(scroll.topWith(place, landing.fromTop), landing.found, landing.line)
        }
        scroll.goTo(place, landing.fromTop)
        zoom.panTo(place.across)
    }

    /** Words [landing] that haven't landed yet don't, as the reader has moved on. */
    fun letGo(landing: Landing) {
        if (landing == this.landing) this.landing = null
    }

    /** Back to the guide's first line, at its left edge, as a jump Back undoes. */
    fun startAgain() = jumpTo(GuidePlace(line = 0))

    /** Back to the place the latest jump started, if there's one, as far across as it was. */
    fun back() {
        val from = actions.back() ?: return
        landing = null
        scroll.goTo(from)
        zoom.panTo(from.across)
    }
}

/**
 * The reader's jumps in the guide being read, as [state] has it, through [scroll] and [zoom]; Back
 * undoes the latest while there's one.
 */
@Composable
private fun rememberGuideJumps(
    scroll: GuideScroll,
    zoom: GuideZoom,
    state: GuideUiState.Reading,
    actions: GuideActions,
): GuideJumps {
    val lines = state.lines
    val jumps = remember(scroll, zoom, lines, actions) { GuideJumps(scroll, zoom, lines, actions) }
    BackHandler(enabled = state.jumps.latest != null, onBack = jumps::back)
    // Words that haven't landed by the time their line has been on the screen and left it, as when
    // it's read too late, or the reader turns or drags the guide meanwhile, don't land: they'd pull
    // the screen back to them.
    val landing = jumps.landing
    LaunchedEffect(jumps, landing) {
        if (landing != null) {
            merge(
                    snapshotFlow { scroll.isShowing(landing.line) }
                        .dropWhile { !it }
                        .filter { !it },
                    snapshotFlow { scroll.list.isScrollInProgress }.filter { it },
                )
                .first()
            jumps.letGo(landing)
        }
    }
    return jumps
}

/** Found words come this share of the way down the screen, and across it, zoomed in. */
private const val FIND_AT = 3

/** How long a guide takes to open before it says how far it's got reading it through. */
private const val SLOW_OPEN_MILLIS = 300L
private const val PERCENT = 100

/** The room the strip under the guide takes past Android's bars: a line of its words, padded. */
@Composable
private fun footStripRoom(): Dp =
    STRIP_TOP +
        STRIP_BOTTOM +
        with(LocalDensity.current) { MaterialTheme.typography.bodySmall.lineHeight.toDp() }

/** The strip's padding above and below its line. */
private val STRIP_TOP = 14.dp
private val STRIP_BOTTOM = 18.dp
