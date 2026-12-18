@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.ui.reader

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.getSystemService
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.places.Highlight
import io.github.frankgrobbelaar.kendai.places.HighlightColour
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.readium.navigator.common.Selection
import org.readium.navigator.web.fixedlayout.FixedWebRenditionController
import org.readium.navigator.web.fixedlayout.FixedWebSelectionLocation
import org.readium.navigator.web.reflowable.ReflowableWebRenditionController
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator

/**
 * Text selected on the page: where it is in the book, with its words, which neither start nor end
 * with a space; the [letters] of its chapter's text it takes, counting anything but spaces, if
 * that's known; and the [highlight] it is, or lies within, if any.
 */
data class Selected(
    val locator: Locator,
    val letters: IntRange?,
    val highlight: Highlight? = null,
) {
    val words: String
        get() = locator.text.highlight.orEmpty()
}

/**
 * Whether text is selected on the page, as Android's action mode for it says. Readium's pages start
 * one as text is selected, and finish it as the selection goes; kendai shows its own menu instead
 * of Android's toolbar, which is left empty. The action mode has to start all the same: the page
 * drops a selection that has none. When it ends, by its [clock], says how long taps are held.
 */
@Stable
internal class TextSelection(private val clock: () -> Long = SystemClock::uptimeMillis) :
    ActionMode.Callback {
    var selecting by mutableStateOf(false)
        private set

    private var endedAt: Long? = null

    /**
     * Whether a tap on the page only puts the selection away, rather than turning it, bringing the
     * bars or opening a highlight: while text is selected, and a moment after, as the tap that puts
     * the selection away can arrive once it's gone.
     */
    val holdsTaps: Boolean
        get() = selecting || endedAt?.let { clock() - it < HOLD_MILLIS } == true

    /**
     * Puts the menu away, as the selection's put away from the page, and holds taps a moment more,
     * as its action mode ends a moment after.
     */
    fun done() {
        if (!selecting) return
        selecting = false
        endedAt = clock()
    }

    override fun onCreateActionMode(mode: ActionMode?, menu: Menu?): Boolean {
        selecting = true
        return true
    }

    override fun onPrepareActionMode(mode: ActionMode?, menu: Menu?): Boolean = false

    override fun onActionItemClicked(mode: ActionMode?, item: MenuItem?): Boolean = false

    override fun onDestroyActionMode(mode: ActionMode?) {
        selecting = false
        endedAt = clock()
    }
}

/**
 * The text selected on the page as the menu sees it each time it looks: where it is on the screen,
 * its [box], in pixels from the window's corner, and [what] it is, enough to tell it from other
 * text selected in its place. A handle can change the selection without moving its box, moving
 * along a line inside it.
 */
internal data class SelectionLook<out S>(val box: Rect, val what: S)

/**
 * What can be done with text selected on the page, while it's [selecting], as on the design's
 * reading-tools board: a card floating above the words, or below them where there's no room above,
 * which highlights them in a colour, notes them, looks them up in the device's dictionary, copies
 * or shares them. Android doesn't tell the menu as the handles move the selection, so while
 * kendai's on the screen it looks at the selection, by [lookAt], a few times a second, and is put
 * away while the selection moves or changes, as Android's own toolbar is. What's selected is read
 * by [find], from what the menu saw, as the menu shows, which says the colour of the highlight the
 * words are, or lie within; or else as a choice is made. A choice puts the menu away at once, while
 * the selection stays, holding taps and Back, until the choice is made; then the selection's put
 * away by [onDone], as it is once it's gone from the screen.
 */
@Composable
internal fun <S> SelectionMenu(
    selecting: Boolean,
    lookAt: suspend () -> SelectionLook<S>?,
    find: suspend (S) -> Selected?,
    onHighlight: (Selected, HighlightColour) -> Unit,
    onNote: (Selected) -> Unit,
    onDone: () -> Unit,
) {
    var seen by remember { mutableStateOf<SelectionLook<S>?>(null) }
    var found by remember { mutableStateOf<Selected?>(null) }
    var choosing by remember { mutableStateOf(false) }
    val look by rememberUpdatedState(lookAt)
    val read by rememberUpdatedState(find)
    val done by rememberUpdatedState(onDone)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val looking = selecting && !choosing
    LaunchedEffect(looking, lifecycle) {
        seen = null
        if (!looking) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            follow(look) { seen = it }
            done()
        }
    }
    LaunchedEffect(seen) {
        found = null
        found = seen?.let { read(it.what) }
    }
    // Put away at once as a choice is made or the selection's put away, not a frame later.
    val shown = seen?.takeIf { looking } ?: return
    fun choose(choice: suspend (Selected) -> Unit) {
        val ready = found
        choosing = true
        scope.launch {
            try {
                val words = ready ?: read(shown.what)
                if (words != null) choice(words) else unread(context)
            } finally {
                choosing = false
                done()
            }
        }
    }
    NearSelection(shown.box) {
        SelectionCard(
            chosen = found?.highlight?.colour,
            onHighlight = { colour ->
                // E-ink's one Highlight keeps the colour of the highlight the words are in.
                choose { onHighlight(it, colour ?: it.highlight?.colour ?: HighlightColour.Seal) }
            },
            onNote = { choose(onNote) },
            onLookUp = { choose { lookUp(context, it.words) } },
            onCopy = { choose { copy(context, it.words) } },
            onShare = { choose { shareText(context, it.words) } },
        )
    }
}

/**
 * Follows the selection as [lookAt] sees it, a few times a second, and [shows] it: at once, then
 * not while it moves or changes, and again once it stays put. Returns once it's gone from the
 * screen, as it has when its page has, as another chapter or page takes its place: seen there, and
 * then not there twice running.
 */
private suspend fun <S> follow(
    lookAt: suspend () -> SelectionLook<S>?,
    shows: (SelectionLook<S>?) -> Unit,
) {
    var last: SelectionLook<S>? = null
    var seen = false
    while (true) {
        val now = lookAt()
        if (seen && now == null && last == null) return
        shows(now?.takeIf { it == last || last == null })
        seen = seen || now != null
        last = now
        delay(LOOK_MILLIS)
    }
}

/**
 * Lays [menu] out above or below the selection in [box], in pixels from the window's corner, as
 * [menuPlace] says, within the screen's safe area; or not at all while the selection is off the
 * screen.
 */
@Composable
private fun NearSelection(box: Rect, menu: @Composable () -> Unit) {
    var corner by remember { mutableStateOf<Offset?>(null) }
    val insets = WindowInsets.safeDrawing
    Layout(content = menu, modifier = Modifier.onPlaced { corner = it.positionInWindow() }) {
        measurables,
        constraints ->
        val margin = MENU_MARGIN.roundToPx()
        val width = minOf(constraints.maxWidth - 2 * margin, MENU_MOST_WIDTH.roundToPx())
        val card = measurables.single().measure(Constraints.fixedWidth(width.coerceAtLeast(0)))
        layout(constraints.maxWidth, constraints.maxHeight) {
            val from = corner ?: return@layout
            val selection = box.translate(-from)
            val area =
                IntRect(
                    left = maxOf(margin, insets.getLeft(this@Layout, layoutDirection)),
                    top = insets.getTop(this@Layout) + margin,
                    right =
                        constraints.maxWidth -
                            maxOf(margin, insets.getRight(this@Layout, layoutDirection)),
                    bottom = constraints.maxHeight - insets.getBottom(this@Layout) - margin,
                )
            val screen =
                Rect(0f, 0f, constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
            if (!selection.overlaps(screen)) return@layout
            val above = GAP_ABOVE.roundToPx()
            val below = GAP_BELOW.roundToPx()
            card.place(menuPlace(selection, IntSize(card.width, card.height), area, above, below))
        }
    }
}

/**
 * Where the selection's menu goes: above the [selection], [above] clear of it, if it fits in
 * [area]; or else below it, [below] clear of it, past the handles Android hangs under it; or, if it
 * fits neither, at the edge of [area] on the side with more room. Across, it's centred on the
 * selection, as far as [area] lets it be. All in pixels, the [menu]'s top-left corner too.
 */
internal fun menuPlace(
    selection: Rect,
    menu: IntSize,
    area: IntRect,
    above: Int,
    below: Int,
): IntOffset {
    val left =
        (selection.center.x - menu.width / 2f)
            .roundToInt()
            .coerceIn(area.left, maxOf(area.left, area.right - menu.width))
    val over = selection.top.roundToInt() - above - menu.height
    val under = selection.bottom.roundToInt() + below
    val top =
        when {
            over >= area.top -> over
            under + menu.height <= area.bottom -> under
            selection.top - area.top >= area.bottom - selection.bottom -> area.top
            else -> area.bottom - menu.height
        }
    return IntOffset(left, top)
}

/**
 * The menu's card: the four colours to highlight in, the [chosen] one ringed, as the colour of the
 * highlight the words are already; then Note, Look up, Copy and Share. E-ink has no colours, so
 * there it highlights with one button, which leaves the colour to the menu, as the words may not
 * have been read yet.
 */
@Composable
internal fun SelectionCard(
    chosen: HighlightColour?,
    onHighlight: (HighlightColour?) -> Unit,
    onNote: () -> Unit,
    onLookUp: () -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val eink = Washi.eink
    val label = stringResource(R.string.reader_selection)
    // A surface, so a touch between its buttons stays off the page under it.
    Surface(
        modifier = modifier.semantics { paneTitle = label },
        shape = WashiCorners.Tile,
        color = colors.surfaceContainer,
        border = BorderStroke(Washi.ruleWidth, colors.outlineVariant),
        shadowElevation = if (eink) 0.dp else 8.dp,
    ) {
        Column(Modifier.padding(horizontal = 6.dp, vertical = 4.dp)) {
            if (eink) {
                Row {
                    MenuAction(null, stringResource(R.string.reader_highlight)) {
                        onHighlight(null)
                    }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.reader_highlight),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.weight(1f).padding(start = 6.dp),
                    )
                    for (colour in HighlightColour.entries) {
                        val description = stringResource(colour.highlightLabel)
                        Box(
                            modifier =
                                Modifier.size(48.dp)
                                    .clickable(role = Role.Button) { onHighlight(colour) }
                                    .semantics {
                                        contentDescription = description
                                        if (chosen != null) selected = colour == chosen
                                    },
                            contentAlignment = Alignment.Center,
                        ) {
                            RingedSwatch(colour, ringed = colour == chosen, size = 26.dp)
                        }
                    }
                }
            }
            Box(
                Modifier.padding(horizontal = 6.dp)
                    .fillMaxWidth()
                    .height(Washi.ruleWidth)
                    .background(colors.outlineVariant)
            )
            Row {
                MenuAction(KendaiIcons.Note, stringResource(R.string.reader_note), onNote)
                // An open book, for the dictionary.
                MenuAction(KendaiIcons.Library, stringResource(R.string.reader_look_up), onLookUp)
                MenuAction(KendaiIcons.Copy, stringResource(R.string.reader_copy), onCopy)
                MenuAction(KendaiIcons.Share, stringResource(R.string.reader_share), onShare)
            }
        }
    }
}

/** One of the menu's choices: its [icon] over its [label]. */
@Composable
private fun RowScope.MenuAction(icon: ImageVector?, label: String, onClick: () -> Unit) {
    Column(
        modifier =
            Modifier.weight(1f)
                .heightIn(min = 52.dp)
                .clickable(role = Role.Button, onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (icon != null) Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
        Text(text = label, style = MaterialTheme.typography.labelMedium)
    }
}

/** A round dab of the highlight's [colour], ringed in its darker edge. */
@Composable
internal fun Swatch(colour: HighlightColour, modifier: Modifier = Modifier) {
    Box(modifier.background(colour.soft(), CircleShape).border(1.dp, colour.edge, CircleShape))
}

/**
 * A [Swatch] of [colour], [size] across, [ringed] clear of it while it's the colour chosen, as the
 * design has it.
 */
@Composable
internal fun RingedSwatch(
    colour: HighlightColour,
    ringed: Boolean,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val ring = if (ringed) MaterialTheme.colorScheme.onSurface else Color.Transparent
    Box(modifier.size(size + RING * 2).border(2.dp, ring, CircleShape).padding(RING)) {
        Swatch(colour, Modifier.size(size))
    }
}

/**
 * The text selected on a reflowed page: Readium says what it is, and where in the book, while the
 * page that shows its chapter among the [screen]'s says the letters of the chapter's text it takes,
 * and so how far through the chapter it starts. Null if nothing is selected, or the page can't say.
 * Readium reads through the chapter's text to say, so it's asked once a choice needs it, not as the
 * selection moves.
 */
internal suspend fun ReflowableWebRenditionController.selected(screen: View): Selected? {
    val selection = withTimeoutOrNull(MOST_SELECTION_MILLIS) { currentSelection() } ?: return null
    val inChapter = screen.selectionInChapter(selection.location.href) ?: return null
    val locations = Locator.Locations(progression = inChapter.progression)
    val locator = selection.location.toLocator().copy(locations = locations).trimmed()
    return locator?.let { Selected(it, inChapter.letters) }
}

/**
 * The text selected on a fixed-layout page as the menu sees it: where it is on the screen, from the
 * pages' corner, which [onScreen] takes to the window's, and what it is, as Readium says, which is
 * what's read once the menu shows. Readium's pages are in frames kendai can't look into, so it's
 * asked, which it answers quickly, as a page has little text. It's asked one question at a time:
 * its answers come back on another thread to a list of questions that thread and Android's main one
 * both change unguarded, so two at once can lose one, which it then waits for in vain.
 */
internal suspend fun FixedWebRenditionController.selectionLook(
    onScreen: (DpRect) -> Rect
): SelectionLook<Selection<FixedWebSelectionLocation>>? =
    withTimeoutOrNull(MOST_LOOK_MILLIS) { currentSelection() }
        ?.let { SelectionLook(onScreen(it.rect), it) }

/**
 * The text selected on a fixed-layout page, as Readium told the menu: what it is and its page; how
 * far down the page it starts, as the [taps] on it say, to list the page's highlights in order; and
 * the letters of the page's text it takes, which [lettersOf] finds in the book. Null if it's only
 * spaces.
 */
internal suspend fun Selection<FixedWebSelectionLocation>.selected(
    taps: PageTaps,
    lettersOf: suspend (Locator) -> IntRange?,
): Selected? {
    val locations = Locator.Locations(progression = taps.downThePage(rect))
    val locator = location.toLocator().copy(locations = locations).trimmed() ?: return null
    return Selected(locator, lettersOf(locator))
}

/**
 * These words as they're kept: Chromium selects them with the spaces and line breaks around them,
 * which go to the text before and after them, so the page still finds them by their quote. Null if
 * there are none but spaces.
 */
internal fun Locator.trimmed(): Locator? {
    val words = text.highlight.orEmpty()
    val start = words.indexOfFirst { !it.isWhitespace() }
    if (start < 0) return null
    val end = words.indexOfLast { !it.isWhitespace() } + 1
    val before = words.substring(0, start)
    val after = words.substring(end)
    return copy(
        text =
            Locator.Text(
                before = text.before?.plus(before) ?: before.ifEmpty { null },
                highlight = words.substring(start, end),
                after = text.after?.let { after + it } ?: after.ifEmpty { null },
            )
    )
}

/**
 * Looks [words] up in the dictionary app the device has, handing them over as Android hands
 * selected text to other apps, a few hundred letters at most; Android asks which app if there are
 * several. Says so if there's none.
 */
private fun lookUp(context: Context, words: String) {
    val lookUp =
        Intent(Intent.ACTION_PROCESS_TEXT)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_PROCESS_TEXT, words.cutShort(MOST_LOOK_UP_LETTERS))
            .putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
    try {
        context.startActivity(lookUp)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.reader_no_dictionary, Toast.LENGTH_LONG).show()
    }
}

/** Says the words selected couldn't be read, as when the page didn't say in time. */
private fun unread(context: Context) {
    Toast.makeText(context, R.string.reader_selection_unread, Toast.LENGTH_LONG).show()
}

/** Copies [words]. Android 13 and later say so themselves; before that, kendai does. */
private fun copy(context: Context, words: String) {
    val clipboard = context.getSystemService<ClipboardManager>() ?: return
    clipboard.setPrimaryClip(
        ClipData.newPlainText(context.getString(R.string.reader_selection), words)
    )
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        Toast.makeText(context, R.string.reader_copied, Toast.LENGTH_SHORT).show()
    }
}

/** How often the menu looks at the selection while there is one. */
private const val LOOK_MILLIS = 250L

/**
 * The most of the words selected that are looked up: enough for a phrase, and far less than Android
 * can hand another app.
 */
private const val MOST_LOOK_UP_LETTERS = 500

/**
 * How long Readium may take to say what's selected on a reflowed page: it reads through the
 * chapter's text, which in a book that's one long chapter takes a moment.
 */
private const val MOST_SELECTION_MILLIS = 3_000L

/**
 * How long Readium may take to say what's selected on a fixed-layout page, whose text is little: an
 * answer it loses holds the menu up no longer.
 */
private const val MOST_LOOK_MILLIS = 1_000L

/**
 * How long after text stops being selected a tap only puts it away: the tap that put it away may
 * reach kendai a moment after.
 */
private const val HOLD_MILLIS = 400L

/** How far the ring around the chosen colour is from it. */
private val RING = 4.dp

/** How far the menu keeps from the screen's edges. */
private val MENU_MARGIN = 12.dp

/** The menu's widest, on a tablet. */
private val MENU_MOST_WIDTH = 400.dp

/** How far above the selection the menu floats. */
private val GAP_ABOVE = 8.dp

/** How far below the selection the menu goes, clear of the handles hanging under it. */
private val GAP_BELOW = 32.dp
