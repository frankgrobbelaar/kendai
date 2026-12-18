package io.github.frankgrobbelaar.kendai.ui.reader.guide

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.frankgrobbelaar.kendai.MainActivity
import io.github.frankgrobbelaar.kendai.TestKendaiApplication
import io.github.frankgrobbelaar.kendai.books.GuideFound
import io.github.frankgrobbelaar.kendai.books.Guides
import io.github.frankgrobbelaar.kendai.books.SampleGuides
import io.github.frankgrobbelaar.kendai.places.GuidePlace
import io.github.frankgrobbelaar.kendai.ui.reader.BookmarkActions
import io.github.frankgrobbelaar.kendai.ui.reader.ReadAloudActions
import io.github.frankgrobbelaar.kendai.ui.reader.ReadBook
import io.github.frankgrobbelaar.kendai.ui.reader.SearchActions
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import io.github.frankgrobbelaar.kendai.ui.waitForText
import java.io.File
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.robolectric.RuntimeEnvironment

/**
 * What the tests of the guide reader's screen share: a guide [open] on the screen, in a window as
 * wide as [window], and [search]ed; the Starfall walkthrough's [lines]; and a guide of long lines.
 */
open class GuideScreenTesting {
    @get:Rule val compose = createComposeRule()

    protected val app = RuntimeEnvironment.getApplication() as TestKendaiApplication
    private val readers = ViewModelStore()
    protected val lines = SampleGuides.starfall().lines()
    protected val total = lines.size

    /** How wide the window is: the screen's width, unless a test narrows it. */
    protected var window by mutableStateOf(Dp.Unspecified)

    /** Android's Back, once a guide is [open]. */
    protected lateinit var back: OnBackPressedDispatcher

    @After
    fun leave() {
        readers.clear()
    }

    /**
     * [guide], the Starfall walkthrough unless it's another, open in the guide reader, on an e-ink
     * screen if [eink], with the app laid out in the language's [direction]; the reader, which
     * opened it. Each place the screen says it's at goes to [onMove], and each jump to [onJump],
     * with the line it's to, which read-aloud reads on from; [restoration] can turn the phone. The
     * guide's lines are read through [guides]. The screen shows what the reader says, as [shown]
     * has it: a test can say more, as that it's read aloud. The keys that turn it go to [keysTo],
     * as they go to kendai's activity.
     */
    protected fun open(
        guide: String = SampleGuides.starfall(),
        eink: Boolean = false,
        direction: LayoutDirection = LayoutDirection.Ltr,
        onMove: (GuidePlace) -> Unit = {},
        restoration: StateRestorationTester? = null,
        guides: Guides = app.container.guides,
        onJump: (GuidePlace, GuideFound?, Int) -> Unit = { _, _, _ -> },
        shown: (GuideUiState.Reading) -> GuideUiState.Reading = { it },
        keysTo: MainActivity? = null,
    ): GuideViewModel {
        val file = SampleGuides.write(File(app.root, "Guide.txt"), guide)
        val container = app.container
        val factory = viewModelFactory {
            initializer {
                GuideViewModel(
                    book = ReadBook(fingerprint = "guide", path = file.path),
                    guides = guides,
                    places = container.places,
                    marks = container.marks,
                    settings = container.settings,
                    einkScreen = eink,
                    appScope = container.scope,
                    readAloud = container.readAloud,
                    savedState = SavedStateHandle(),
                )
            }
        }
        val reader = ViewModelProvider.create(readers, factory)[GuideViewModel::class]
        val content: @Composable () -> Unit = {
            back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            KendaiTheme {
                CompositionLocalProvider(
                    LocalLayoutDirection provides direction,
                    LocalActivity provides (keysTo ?: LocalActivity.current),
                ) {
                    val state by reader.state.collectAsState()
                    val actions = remember(reader) { actionsOf(reader, onMove, onJump) }
                    GuideScreen(
                        state = (state as? GuideUiState.Reading)?.let(shown) ?: state,
                        actions = actions,
                        leaving = false,
                        onBack = {},
                        modifier = Modifier.width(window),
                    )
                }
            }
        }
        if (restoration == null) compose.setContent(content) else restoration.setContent(content)
        // Open, at whichever line it was left.
        compose.waitUntil(timeoutMillis = OPENING_MILLIS) {
            compose
                .onAllNodesWithText(" of ${guide.lines().size}", substring = true)
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        return reader
    }

    /**
     * Searches the guide for [words], until the find on line [line], counting from 0, is listed.
     */
    protected fun search(words: String, line: Int) {
        compose.onNodeWithContentDescription("Search").performClick()
        compose.onNodeWithContentDescription("Search the guide").performTextInput(words)
        compose.onNodeWithContentDescription("Search the guide").performImeAction()
        compose.waitForText("line ${line + 1}")
    }

    /** How the text of [node], a line of the guide, is laid out. */
    protected fun layoutOf(node: SemanticsNode): TextLayoutResult {
        val laidOut = mutableListOf<TextLayoutResult>()
        assertTrue(
            node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(laidOut) == true
        )
        return laidOut.single()
    }

    /**
     * Two fingers spread apart across [focus], the middle of the node unless it's elsewhere,
     * zooming in on it [by] that much, threefold unless it's another, over [millis].
     */
    protected fun TouchInjectionScope.spread(
        focus: Offset = center,
        by: Int = SPREAD,
        millis: Long = PINCH_MILLIS,
    ) {
        val from = Offset(SPREAD_FROM, 0f)
        val to = from * by.toFloat()
        pinch(
            start0 = focus - from,
            end0 = focus - to,
            start1 = focus + from,
            end1 = focus + to,
            durationMillis = millis,
        )
    }

    companion object {
        /** How long a guide, or its lines, can take to read. */
        const val OPENING_MILLIS = 10_000L

        /** How long a pinch takes. */
        const val PINCH_MILLIS = 400L

        /** How far across a line a pinch zooms in on it, towards the left. */
        const val NEAR_LEFT = 0.15f

        const val SPREAD_FROM = 15f
        const val SPREAD = 3

        /** Row [row] of a guide of lines 80 letters wide. */
        fun wideRow(row: Int): String = "Row ${row.toString().padStart(2, '0')} " + ".".repeat(73)

        /** The line of [WRAPPED_GUIDE] with a needle in it. */
        const val NEEDLE = 150

        /** Line [line] of [WRAPPED_GUIDE], 400 letters long, which wraps onto four rows. */
        fun longLine(line: Int): String {
            val words = if (line == NEEDLE) "a needle" else "hay"
            return "Line $line holds $words. ".padEnd(LONG_LINE, '.')
        }

        /** A guide whose lines are longer than the widest a guide is set, so they wrap. */
        val WRAPPED_GUIDE = (0 until NEEDLE * 2).joinToString("\n", transform = ::longLine)

        const val LONG_LINE = 400
    }
}

/**
 * What the guide reader's screen asks [reader] for, as the route connects them, and each place it
 * says it's at to [onMove] as well, and each jump to [onJump].
 */
private fun actionsOf(
    reader: GuideViewModel,
    onMove: (GuidePlace) -> Unit,
    onJump: (GuidePlace, GuideFound?, Int) -> Unit,
) =
    GuideActions(
        onMove = { place, shown ->
            onMove(place)
            reader.onMove(place, shown)
        },
        bookmark = reader::bookmark,
        bookmarks =
            BookmarkActions(rename = reader.bookmarks::rename, remove = reader.bookmarks::remove),
        jumped = { to, found, line ->
            onJump(to, found, line)
            reader.jumped(to, found, line)
        },
        back = reader::back,
        search = SearchActions(find = reader.search::start, stop = reader.search::stop),
        toggleNight = reader::toggleNight,
        readAloud =
            ReadAloudActions(
                start = { reader.startReadingAloud() },
                stop = reader::stopReadingAloud,
                playOrPause = reader::playOrPause,
                previous = reader::previousSentence,
                next = reader::nextSentence,
                setSpeed = reader::setReadingSpeed,
                sleepIn = reader::sleepIn,
                choose = reader::chooseVoice,
                sample = reader::sampleVoice,
                stopSample = reader::stopSample,
                refreshVoices = reader::refreshVoices,
                hold = {},
                from = {},
            ),
    )
