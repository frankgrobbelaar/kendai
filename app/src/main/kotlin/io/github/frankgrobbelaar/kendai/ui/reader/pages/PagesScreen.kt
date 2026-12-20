package io.github.frankgrobbelaar.kendai.ui.reader.pages

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.ReadingTheme
import io.github.frankgrobbelaar.kendai.TapSides
import io.github.frankgrobbelaar.kendai.books.PageBox
import io.github.frankgrobbelaar.kendai.books.PageLink
import io.github.frankgrobbelaar.kendai.books.PageSpot
import io.github.frankgrobbelaar.kendai.books.PdfFound
import io.github.frankgrobbelaar.kendai.places.Fit
import io.github.frankgrobbelaar.kendai.places.PagePlace
import io.github.frankgrobbelaar.kendai.places.boxes
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiTopBar
import io.github.frankgrobbelaar.kendai.ui.reader.BackTo
import io.github.frankgrobbelaar.kendai.ui.reader.BarIcons
import io.github.frankgrobbelaar.kendai.ui.reader.BarToggle
import io.github.frankgrobbelaar.kendai.ui.reader.BookmarkActions
import io.github.frankgrobbelaar.kendai.ui.reader.BookmarkButton
import io.github.frankgrobbelaar.kendai.ui.reader.BookmarksList
import io.github.frankgrobbelaar.kendai.ui.reader.ContentsSheet
import io.github.frankgrobbelaar.kendai.ui.reader.ExportHighlights
import io.github.frankgrobbelaar.kendai.ui.reader.Failed
import io.github.frankgrobbelaar.kendai.ui.reader.Footer
import io.github.frankgrobbelaar.kendai.ui.reader.FullRefreshes
import io.github.frankgrobbelaar.kendai.ui.reader.FurtherDialog
import io.github.frankgrobbelaar.kendai.ui.reader.HighlightRow
import io.github.frankgrobbelaar.kendai.ui.reader.HighlightsList
import io.github.frankgrobbelaar.kendai.ui.reader.ImmersiveBars
import io.github.frankgrobbelaar.kendai.ui.reader.KeepScreenOn
import io.github.frankgrobbelaar.kendai.ui.reader.NoteSheetFor
import io.github.frankgrobbelaar.kendai.ui.reader.Noting
import io.github.frankgrobbelaar.kendai.ui.reader.OpeningBook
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
import io.github.frankgrobbelaar.kendai.ui.reader.SearchActions
import io.github.frankgrobbelaar.kendai.ui.reader.SearchButton
import io.github.frankgrobbelaar.kendai.ui.reader.SearchPage
import io.github.frankgrobbelaar.kendai.ui.reader.TapZonesOnce
import io.github.frankgrobbelaar.kendai.ui.reader.VoiceSheet
import io.github.frankgrobbelaar.kendai.ui.reader.backOfferOf
import io.github.frankgrobbelaar.kendai.ui.reader.besidePanel
import io.github.frankgrobbelaar.kendai.ui.reader.compactBarIn
import io.github.frankgrobbelaar.kendai.ui.reader.desk
import io.github.frankgrobbelaar.kendai.ui.reader.directionAndPages
import io.github.frankgrobbelaar.kendai.ui.reader.isDark
import io.github.frankgrobbelaar.kendai.ui.reader.keptBars
import io.github.frankgrobbelaar.kendai.ui.reader.pageAt
import io.github.frankgrobbelaar.kendai.ui.reader.pagesFootRoom
import io.github.frankgrobbelaar.kendai.ui.reader.readerColors
import io.github.frankgrobbelaar.kendai.ui.reader.rememberFindsScroll
import io.github.frankgrobbelaar.kendai.ui.reader.rememberReaderSheets
import io.github.frankgrobbelaar.kendai.ui.theme.WashiDark
import io.github.frankgrobbelaar.kendai.ui.theme.WashiEink
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Composable
fun PagesRoute(
    book: ReadBook,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: PagesViewModel = viewModel(factory = PagesViewModel.factory(book)),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // The place is saved before Android might close kendai in the background, and what a PDF
    // holds to say where its links go is let go.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        viewModel.saveNow()
        viewModel.releaseLinks()
    }
    val leaving =
        LocalNavAnimatedContentScope.current.transition.targetState == EnterExitState.PostExit
    val actions =
        remember(viewModel) {
            PagesActions(
                unlock = viewModel::unlock,
                onMove = viewModel::onMove,
                setFit = viewModel.layout::setFit,
                setScroll = viewModel.layout::setScroll,
                setTwoPages = viewModel.layout::setTwoPages,
                setSplitWide = viewModel.layout::setSplitWide,
                setRightToLeft = viewModel.layout::setRightToLeft,
                bookmark = viewModel::bookmark,
                bookmarks =
                    BookmarkActions(
                        rename = viewModel.bookmarks::rename,
                        remove = viewModel.bookmarks::remove,
                    ),
                highlights = viewModel.highlights.actions,
                jumped = viewModel::jumped,
                back = viewModel::back,
                answerFurther = viewModel.furtherOffer::answered,
                search =
                    SearchActions(find = viewModel.search::start, stop = viewModel.search::stop),
                readAloud =
                    ReadAloudActions(
                        // From the page being read, which the view model knows.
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
    val reading = state as? PagesUiState.Reading
    TapZonesOnce(
        // Not before the first page is drawn, or the card would be over a bare screen.
        reading = reading?.pictures?.drawnOne == true,
        rightToLeft = reading?.rightToLeft == true,
        sides = reading?.tapSides ?: TapSides.Sides,
        modifier = modifier,
    ) {
        PagesScreen(state = state, actions = actions, leaving = leaving, onBack = onBack)
        FullRefreshes(every = reading?.takeIf { it.eink }?.fullRefresh?.pages, page = reading?.page)
    }
}

/**
 * The page reader, as on the design's PDF and comic boards: a PDF's pages on the desk, a comic's on
 * charcoal, with a slim footer; a tap in the middle brings the bars, taps at the sides and the
 * volume keys turn pages. A PDF read aloud has the read-aloud bar under its pages instead of the
 * footer, as a book does. While the book is [leaving], fading back to the library, its moves are no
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
            is PagesUiState.Opening ->
                Box(modifier.fillMaxSize().background(deskOf(state))) {
                    // A comic read through first, as a solid RAR is, can take a while.
                    state.listed?.let { OpeningBook(state.title, it, false, state.eink, onBack) }
                }
            is PagesUiState.Failed ->
                Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    Failed(state.why, state.title, state.name, onBack)
                }
            is PagesUiState.Password ->
                Box(modifier.fillMaxSize().background(deskOf(state))) {
                    PasswordSheet(
                        name = state.name,
                        wrong = state.wrong,
                        trying = state.trying,
                        onOpen = actions.unlock,
                        onBack = onBack,
                    )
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
    val sheets = rememberReaderSheets(PagesSheet.None, PagesSheet::beside)
    val mover = rememberPageMover(state)
    var barHeight by remember { mutableStateOf(0.dp) }
    val foot = pagesFootRoom(readAloud = state.readAloud is ReadAloudUi.On, barHeight, keptBars())
    PagesEffects(state, mover, barsShown, leaving, sheets)
    val jumps = rememberPageJumps(mover, actions, canGoBack = state.jumps.latest != null)
    val found = rememberFoundOnPage(mover, state.texts, jumps)
    val highlighter = rememberPageHighlighter(state.texts, pdf = state.kind == PagesKind.Pdf)
    // The pages show with the read-aloud bar under them, as it starts.
    fun startReadingAloud() {
        barsShown = false
        actions.readAloud.start(null)
    }
    Box(modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize().besidePanel(sheets.panelOpen)) {
            val twoPages = state.layout.twoPages ?: (maxWidth > maxHeight)
            Column(Modifier.fillMaxSize()) {
                Pages(
                    state = state,
                    mover = mover,
                    twoPages = twoPages,
                    found = found.words,
                    leaving = leaving,
                    actions = actions,
                    jumps = jumps,
                    highlighter = highlighter,
                    onToggleBars = { barsShown = !barsShown },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
                // The pages keep the room at their foot whether what's there shows or not, so it
                // never covers a page.
                Spacer(Modifier.height(foot))
            }
            PagesFoot(
                state = state,
                barsShown = barsShown,
                foot = foot,
                jumps = jumps,
                actions = actions.readAloud,
                onVoices = { sheets.show(PagesSheet.Voices) },
                onReadAloudRoom = { barHeight = it },
            )
            Bars(
                state = state,
                shown = barsShown,
                twoPages = twoPages,
                zoom = { mover.zoom },
                actions = actions,
                onBack = onBack,
                panel = sheets.panel,
                onSheet = sheets::show,
                onSeek = { progression -> jumps.jumpTo(pageAt(progression, state.pages) - 1) },
                onReadAloud = ::startReadingAloud,
            )
            if (highlighter != null) PageHighlighting(highlighter, state, actions.highlights)
        }
        Box(sheets.focusWatch) {
            PagesSheets(sheets, state, actions, jumps, found, onPutAway = { barsShown = false })
        }
    }
    FurtherDialog(state.further, { jumps.jumpTo(it.page) }, actions.answerFurther)
}

/**
 * What moves the pages: scrolling them down the screen, or turning them, as [state] has them. A
 * layout made anew, as when e-ink mode is turned on, starts where the reader is; pages made anew
 * for another opening of the book, once Android stopped kendai in the background, start where it
 * opened.
 */
@Composable
private fun rememberPageMover(state: PagesUiState.Reading): PageMover {
    val start = if (state.page == state.start.page) state.start else PagePlace(state.page)
    return if (state.scrolling) rememberScrollingPagesState(start, state.opened)
    else rememberTurningPagesState(start.page, state.opened)
}

/**
 * What the reader does around the pages: turns them with the page-turn buttons, and the volume keys
 * unless Settings says not to, except that they set the volume while the PDF is read aloud; of the
 * [sheets], the search has the keys while it covers the pages, and a panel beside them the arrows
 * while it has the keys; hides Android's bars with its own, bringing them back as the book is left;
 * keeps the screen on if Settings says to; and follows the voice, going to each sentence it moves
 * to as it starts. Each move is followed once, kept as the screen is made anew, so the pages don't
 * go back to the sentence after the reader has moved on, as when the phone turns; and a move made
 * while kendai was out of sight is followed as it comes back.
 */
@Composable
private fun PagesEffects(
    state: PagesUiState.Reading,
    mover: PageMover,
    barsShown: Boolean,
    leaving: Boolean,
    sheets: ReaderSheets<PagesSheet>,
) {
    // The keys are the search's while it covers the pages, and the arrows a panel's beside them
    // while it has the keys.
    if (!sheets.over(PagesSheet.Search)) {
        PageKeys(
            arrowsTurnPages = !barsShown && !sheets.panelHasKeys,
            volumeTurnsPages = state.volumeKeysTurnPages,
            onTurn = mover::turn,
        )
    }
    ImmersiveBars(shown = barsShown || leaving)
    if (state.screenOn) KeepScreenOn()
    var followed by rememberSaveable { mutableIntStateOf(0) }
    val voice = state.voice
    LaunchedEffect(mover, voice) {
        if (voice != null && voice.move != followed) {
            mover.follow(voice.sentence.page, voice.sentence.boxes)
            followed = voice.move
        }
    }
}

/**
 * What's at the foot of the pages, in the [foot] of room they keep there: while the bars are away,
 * the footer, or while the PDF is read aloud, the read-aloud bar, compact if the window is, saying
 * the room it takes with [onReadAloudRoom]; and floating over the pages, the way back after a jump,
 * or to the start of a book that opened at its end. All of them keep clear of the bars Android
 * keeps, if any.
 */
@Composable
private fun BoxWithConstraintsScope.PagesFoot(
    state: PagesUiState.Reading,
    barsShown: Boolean,
    foot: Dp,
    jumps: PageJumps,
    actions: ReadAloudActions,
    onVoices: () -> Unit,
    onReadAloudRoom: (Dp) -> Unit,
) {
    val speech = (state.readAloud as? ReadAloudUi.On)?.speech
    val kept = keptBars()
    when {
        barsShown -> Unit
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
        else ->
            Footer(
                page = state.page + 1,
                pages = state.pages,
                percent = state.percent,
                modifier =
                    Modifier.align(Alignment.BottomCenter)
                        .windowInsetsPadding(kept.only(WindowInsetsSides.Bottom)),
            )
    }
    BackTo(
        offer =
            backOfferOf(state.jumps.latest?.fromPage, state.startAgain, state.further).takeIf {
                !barsShown
            },
        eink = state.eink,
        foot = foot,
        kept = kept,
        onBack = jumps::back,
        onStartAgain = { jumps.jumpTo(0) },
    )
}

/**
 * What's open over the pages: nothing, the contents, the search, or the voices to read aloud; or
 * [beside] them, in a window wide enough for a panel there.
 */
private enum class PagesSheet(val beside: Boolean = false) {
    None,
    Contents(beside = true),
    Search(beside = true),
    Voices,
}

/**
 * What's open over the pages, if anything, of their [sheets]: the contents, bookmarks and
 * highlights, a PDF's search, which is a page of its own over the book's, or the voices to read it
 * aloud in; or why it can't be read aloud. The contents and the search open in the panel beside the
 * pages, in a window wide enough. What's chosen in them [jumps] to its page, with the words drawn
 * there to have in view, a highlight's, or the [found] words; going puts what's open and the bars
 * away, with [onPutAway], unless it's beside the pages.
 */
@Composable
private fun PagesSheets(
    sheets: ReaderSheets<PagesSheet>,
    state: PagesUiState.Reading,
    actions: PagesActions,
    jumps: PageJumps,
    found: FoundOnPage,
    onPutAway: () -> Unit,
) {
    val finds = rememberFindsScroll(state.search.words)
    val onDismiss = sheets::close
    // To a page counting from 0.
    fun go(page: Int, words: PageBox? = null) {
        sheets.afterGoing(onPutAway)
        jumps.jumpTo(page, words = words)
    }
    when (sheets.open) {
        PagesSheet.None -> Unit
        PagesSheet.Contents ->
            PageContents(
                state = state,
                actions = actions,
                beside = sheets.beside,
                onGo = { go(it) },
                onHighlight = { go(it.page - 1, it.locator.boxes().firstOrNull()) },
                onDismiss = onDismiss,
            )
        PagesSheet.Search ->
            SearchPage(
                search = state.search,
                actions = actions.search,
                finds = finds,
                onGo = {
                    sheets.afterGoing(onPutAway)
                    found.goTo(it.at)
                },
                onClose = onDismiss,
                beside = sheets.beside,
            )
        PagesSheet.Voices ->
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
 * The words found in a PDF that the reader goes to with [jumps], once [texts] has said where
 * they're drawn, marked until their page has come onto the screen, as [mover] moves the pages, and
 * then left it. A page too short to be the one across the middle of the screen, as the last can be,
 * goes the same way. The mark stays as the phone turns.
 */
@Composable
private fun rememberFoundOnPage(mover: PageMover, texts: PageTexts, jumps: PageJumps): FoundOnPage {
    val mark = rememberSaveable(saver = FoundSaver) { mutableStateOf<FoundWords?>(null) }
    val scope = rememberCoroutineScope()
    val words = mark.value
    LaunchedEffect(words, mover) {
        if (words != null) {
            snapshotFlow { mover.onScreen()?.contains(words.page) == true }
                .dropWhile { !it }
                .first { !it }
            mark.value = null
        }
    }
    return remember(mark, scope, texts, jumps) { FoundOnPage(mark, scope, texts, jumps) }
}

/** The words a search found that the reader goes to, and those marked on their page, [words]. */
@Stable
private class FoundOnPage(
    private val mark: MutableState<FoundWords?>,
    private val scope: CoroutineScope,
    private val texts: PageTexts,
    private val jumps: PageJumps,
) {
    val words: FoundWords? by mark

    /**
     * Goes to [found]'s page, its words marked and in view, once PDFium says where they're drawn.
     */
    fun goTo(found: PdfFound) {
        scope.launch {
            val boxes = texts.boxesOf(found)
            mark.value = FoundWords(found.page, boxes)
            jumps.jumpTo(found.page, found, boxes.firstOrNull())
        }
    }
}

/** Keeps the words marked by their page and where they're drawn on it, a box's sides at a time. */
private val FoundSaver =
    Saver<MutableState<FoundWords?>, List<Float>>(
        save = { mark ->
            mark.value?.let { found ->
                listOf(found.page.toFloat()) +
                    found.boxes.flatMap { listOf(it.left, it.top, it.right, it.bottom) }
            }
        },
        restore = { kept ->
            val boxes =
                kept.drop(1).chunked(SIDES).map { (left, top, right, bottom) ->
                    PageBox(left, top, right, bottom)
                }
            mutableStateOf(FoundWords(kept.first().toInt(), boxes))
        },
    )

/** A box's sides. */
private const val SIDES = 4

/** The reader's jumps to a page, counting from 0, which [mover] makes and [actions] keeps. */
@Stable
private class PageJumps(private val mover: PageMover, private val actions: PagesActions) {
    /** The link being followed, while it waits to be told where on its page it goes. */
    private var following: Job? = null

    /**
     * Jumps to [page], with the [words] drawn there in view, as a search's find's or a highlight's,
     * and the find it was, if a search [found] it.
     */
    fun jumpTo(page: Int, found: PdfFound? = null, words: PageBox? = null) {
        actions.jumped(page, found)
        mover.goTo(page, words)
    }

    /**
     * Follows [link], on page [from], to its page, where on it [links] say it goes, if they can say
     * soon, and to its half, if it's split: a jump, which Back undoes. A link tapped while one
     * waits is let be, as it's most often the same one tapped again.
     */
    fun follow(
        from: Int,
        link: PageLink.ToPage,
        links: PageLinks,
        scope: CoroutineScope,
        rightToLeft: Boolean,
    ) {
        if (following?.isActive == true) return
        following = scope.launch {
            val spot = links.spotOf(from, link, scope)
            jumpTo(link.page, words = spot?.let { landing(it, rightToLeft) })
        }
    }

    /** Back to the place the latest jump started, if there's one. */
    fun back() {
        val from = actions.back() ?: return
        mover.goTo(from)
    }
}

/**
 * Where on its page a link's [spot] is, as words to bring into view: a point, at the page's start
 * across if the spot doesn't say, its left, or its right in a book read [rightToLeft], and at its
 * top if it doesn't say how far down.
 */
private fun landing(spot: PageSpot, rightToLeft: Boolean): PageBox {
    val across = spot.across ?: if (rightToLeft) 1f else 0f
    val down = spot.down ?: 0f
    return PageBox(across, down, across, down)
}

/** The reader's jumps, through [mover]; Back undoes the latest while [canGoBack]. */
@Composable
private fun rememberPageJumps(
    mover: PageMover,
    actions: PagesActions,
    canGoBack: Boolean,
): PageJumps {
    val jumps = remember(mover, actions) { PageJumps(mover, actions) }
    BackHandler(enabled = canGoBack, onBack = jumps::back)
    return jumps
}

/**
 * The pages, scrolling down the screen or turning, as [mover] moves them, with the reader's
 * highlights, the words [found] that the reader went to, the sentence read aloud and the words
 * selected marked on them. Their moves are told to [actions] until the book is [leaving]. A tap at
 * a side turns the page, one in the middle shows or hides the bars with [onToggleBars], and one on
 * a link to a page is one of the reader's [jumps]; but while words are selected, a tap only puts
 * them away. A tap on a highlight opens its note, as the PDF's [highlighter] has it.
 */
@Composable
private fun Pages(
    state: PagesUiState.Reading,
    mover: PageMover,
    twoPages: Boolean,
    found: FoundWords?,
    leaving: Boolean,
    actions: PagesActions,
    jumps: PageJumps,
    highlighter: PageHighlighter?,
    onToggleBars: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val selection = highlighter?.selection
    val onMove =
        remember(actions, leaving) {
            { place: PagePlace, showing: IntRange, firstHalf: Boolean ->
                if (!leaving) actions.onMove(place, showing, firstHalf)
            }
        }
    val onTap =
        remember(mover, onToggleBars, selection) {
            { turn: PageTurn? ->
                when {
                    selection?.selecting == true -> selection.putAway()
                    turn == null -> onToggleBars()
                    else -> mover.turn(turn)
                }
            }
        }
    // A link to a page is a jump, which Back undoes, to where on the page it goes, if it says.
    val scope = rememberCoroutineScope()
    val links = state.links
    val rightToLeft = state.rightToLeft
    val onLink =
        remember(jumps, links, scope, rightToLeft) {
            { from: Int, link: PageLink.ToPage ->
                jumps.follow(from, link, links, scope, rightToLeft)
            }
        }
    val onHighlight: (id: String) -> Unit = remember(highlighter) { { highlighter?.openNote(it) } }
    val overlay =
        PageOverlay(
            marks = PageMarks(found, state.marked, state.pageHighlights, selection?.words),
            links = state.links,
            selection = selection,
            onLink = onLink,
            onHighlight = onHighlight,
        )
    // Clear of the camera at the side, as of the bars Android keeps.
    val around =
        WindowInsets.displayCutout
            .only(WindowInsetsSides.Horizontal)
            .union(keptBars().only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
    Box(modifier.windowInsetsPadding(around)) {
        // The pages lie left to right whatever language the phone is in; a book read right to
        // left lays them out the other way itself.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            MovingPages(state, mover, twoPages, overlay, onMove, onTap)
        }
    }
}

/**
 * The pages scrolling down the screen or turning, as [mover] moves them, two side by side if
 * [twoPages], with what's over them as their [overlay] has it. Their moves go to [onMove], and taps
 * on them to [onTap].
 */
@Composable
private fun MovingPages(
    state: PagesUiState.Reading,
    mover: PageMover,
    twoPages: Boolean,
    overlay: PageOverlay,
    onMove: (place: PagePlace, showing: IntRange, firstHalf: Boolean) -> Unit,
    onTap: (PageTurn?) -> Unit,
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
                sides = state.tapSides,
                overlay = overlay,
                // Rows of pages scroll whole: there are no halves.
                onMove = { place, showing -> onMove(place, showing, false) },
                onTap = onTap,
            )
        is TurningPagesState ->
            TurningPages(
                state = mover,
                pages = state.pages,
                twoPages = twoPages,
                split = state.splitWide,
                rightToLeft = state.rightToLeft,
                aspects = state.aspects,
                pictures = state.pictures,
                eink = state.eink,
                comic = state.kind == PagesKind.Comic,
                sides = state.tapSides,
                overlay = overlay,
                onMove = onMove,
                onTap = onTap,
            )
    }
}

/**
 * The bars over and under the pages, while they're [shown]: fading in, or at once in e-ink, the
 * contents' and the search's buttons saying while they're the [panel] beside the pages. A PDF's
 * starts reading aloud, as a book's does, with [onReadAloud].
 */
@Composable
private fun BoxScope.Bars(
    state: PagesUiState.Reading,
    shown: Boolean,
    twoPages: Boolean,
    zoom: () -> Float,
    actions: PagesActions,
    onBack: () -> Unit,
    panel: PagesSheet,
    onSheet: (PagesSheet) -> Unit,
    onSeek: (Double) -> Unit,
    onReadAloud: () -> Unit,
) {
    val enter = if (state.eink) EnterTransition.None else fadeIn()
    val exit = if (state.eink) ExitTransition.None else fadeOut()
    AnimatedVisibility(shown, Modifier.align(Alignment.TopCenter), enter, exit) {
        PagesTopBar(state, actions, panel, onBack, onSheet)
    }
    AnimatedVisibility(shown, Modifier.align(Alignment.BottomCenter), enter, exit) {
        PageBar(
            progression = state.progression,
            page = state.page + 1,
            pages = state.pages,
            detail = detailOf(state, twoPages, zoom()),
            screenOn = state.screenOn,
            onSeek = onSeek,
        ) {
            PageTools(state, twoPages, actions, onReadAloud)
        }
    }
}

/**
 * The page bar's toggles: a PDF's read-aloud, which starts with [onReadAloud], scrolling and fit to
 * width, or a comic's right to left; [twoPages]; and, while pages turn one by one, a wide page's
 * halves in turn.
 */
@Composable
private fun PageTools(
    state: PagesUiState.Reading,
    twoPages: Boolean,
    actions: PagesActions,
    onReadAloud: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (state.kind == PagesKind.Pdf) {
            BarToggle(
                icon = KendaiIcons.Resume,
                label = stringResource(R.string.read_aloud),
                on = state.readAloud is ReadAloudUi.Starting || state.readAloud is ReadAloudUi.On,
                onToggle = { on -> if (on) onReadAloud() else actions.readAloud.stop() },
            )
            // In e-ink every page turns.
            if (!state.eink) {
                BarToggle(
                    icon = KendaiIcons.Scrolling,
                    label = stringResource(R.string.reader_scrolling),
                    on = state.scrolling,
                    onToggle = actions.setScroll,
                )
            }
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
        // A wide page's halves in turn, where pages turn one by one.
        if (!twoPages && !state.scrolling) {
            BarToggle(
                icon = KendaiIcons.SplitPages,
                label = stringResource(R.string.reader_split_pages),
                on = state.splitWide,
                onToggle = actions.setSplitWide,
            )
        }
    }
}

/**
 * The bar over the pages, with the contents and a PDF's search, which hide again while they're the
 * [panel] beside the pages, and the bookmark, which is filled in while a page on the screen has
 * one, and takes it away again.
 */
@Composable
private fun PagesTopBar(
    state: PagesUiState.Reading,
    actions: PagesActions,
    panel: PagesSheet,
    onBack: () -> Unit,
    onSheet: (PagesSheet) -> Unit,
    modifier: Modifier = Modifier,
) {
    KendaiTopBar(
        title = state.title,
        subtitle = stringResource(R.string.reader_page, state.page + 1, state.pages),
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
            open = panel == PagesSheet.Contents,
            label = stringResource(R.string.reader_contents),
            hideLabel = stringResource(R.string.reader_hide_contents),
            onClick = { onSheet(PagesSheet.Contents) },
        )
        // A comic has no text to search.
        if (state.kind == PagesKind.Pdf) {
            SearchButton(
                open = panel == PagesSheet.Search,
                onClick = { onSheet(PagesSheet.Search) },
            )
        }
        BookmarkButton(
            bookmarked = state.here.isNotEmpty(),
            onClick = {
                if (state.here.isEmpty()) actions.bookmark()
                else actions.bookmarks.remove(state.here)
            },
        )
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
        directionAndPages(state.rightToLeft, twoPages)
    }

/**
 * A PDF's contents, as on the design's long-PDF and reading-tools boards: its pages, its outline,
 * its bookmarks and its highlights, which export from the sheet's header; or a comic's bookmarks.
 * [onGo] goes to a page, counting from 0, and [onHighlight] to a highlight. A highlight's Edit
 * opens its note sheet over this one.
 */
@Composable
private fun PageContents(
    state: PagesUiState.Reading,
    actions: PagesActions,
    beside: Boolean,
    onGo: (Int) -> Unit,
    onHighlight: (HighlightRow) -> Unit,
    onDismiss: () -> Unit,
) {
    val tabs =
        if (state.kind == PagesKind.Pdf) ContentsTab.entries else listOf(ContentsTab.Bookmarks)
    // The id of the highlight whose note is open, from its Edit.
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    ContentsSheet(
        title = state.title,
        detail = pluralStringResource(R.plurals.reader_pages, state.pages, state.pages),
        tabs = tabs.map { stringResource(it.title) },
        onDismiss = onDismiss,
        beside = beside,
        action = { tab ->
            if (tabs[tab] == ContentsTab.Highlights) {
                ExportHighlights(
                    title = state.title,
                    enabled = !state.highlights.isNullOrEmpty(),
                    export = actions.highlights.export,
                    save = actions.highlights.save,
                )
            }
        },
    ) { tab ->
        when (tabs[tab]) {
            ContentsTab.Pages ->
                PageGrid(
                    aspects = checkNotNull(state.aspects),
                    current = state.page,
                    pictures = state.pictures,
                    onGo = onGo,
                )
            ContentsTab.Outline ->
                OutlineList(outline = state.outline, current = state.page, onGo = onGo)
            ContentsTab.Bookmarks ->
                BookmarksList(
                    bookmarks = state.bookmarks,
                    actions = actions.bookmarks,
                    onGo = { onGo(it.page - 1) },
                )
            ContentsTab.Highlights ->
                HighlightsList(
                    highlights = state.highlights,
                    onGo = onHighlight,
                    onEdit = { editing = it.id },
                    onRemove = { actions.highlights.remove(it.id) },
                )
        }
    }
    NoteSheetFor(
        noting = editing?.let(Noting::Highlighted),
        highlights = state.highlights.orEmpty(),
        actions = actions.highlights,
        onDismiss = { editing = null },
    )
}

/** The tabs of a PDF's contents, each with its [title]; a comic's has only its bookmarks. */
private enum class ContentsTab(val title: Int) {
    Pages(R.string.reader_pages_tab),
    Outline(R.string.reader_outline_tab),
    Bookmarks(R.string.reader_bookmarks_tab),
    Highlights(R.string.reader_highlights_tab),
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
