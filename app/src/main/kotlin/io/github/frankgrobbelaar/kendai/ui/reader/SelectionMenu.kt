@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.ui.reader

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.getSystemService
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.places.HighlightColour
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import org.readium.navigator.web.fixedlayout.FixedWebRenditionController
import org.readium.navigator.web.reflowable.ReflowableWebRenditionController
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator

/**
 * Text selected on the page: its [words], where they are in the book, and their [box] on the
 * screen, in pixels from the window's corner.
 */
internal data class Selected(val words: String, val locator: Locator, val box: Rect)

/**
 * Whether text is selected on the page, as Android's action mode for it says. Readium's pages start
 * one as text is selected, and finish it as the selection goes; kendai shows its own menu instead
 * of Android's toolbar, which is left empty. The action mode has to start all the same: the page
 * drops a selection that has none.
 */
@Stable
internal class TextSelection : ActionMode.Callback {
    var selecting by mutableStateOf(false)
        private set

    /** Puts the menu away, as one of its choices was made. */
    fun done() {
        selecting = false
    }

    override fun onCreateActionMode(mode: ActionMode?, menu: Menu?): Boolean {
        selecting = true
        return true
    }

    override fun onPrepareActionMode(mode: ActionMode?, menu: Menu?): Boolean = false

    override fun onActionItemClicked(mode: ActionMode?, item: MenuItem?): Boolean = false

    override fun onDestroyActionMode(mode: ActionMode?) {
        selecting = false
    }
}

/**
 * What can be done with text selected on the page, as on the design's reading-tools board: a card
 * floating above the words, or below them where there's no room above, which highlights them in a
 * colour, notes them, looks them up in the device's dictionary, copies or shares them. [find] says
 * what's selected and where; Android doesn't tell the menu as the handles move the selection, so it
 * looks a few times a second, and is put away while the selection moves, as Android's own toolbar
 * is. Each choice puts the selection away by [onDone].
 */
@Composable
internal fun SelectionMenu(
    selection: TextSelection,
    find: suspend () -> Selected?,
    onHighlight: (Selected, HighlightColour) -> Unit,
    onNote: (Selected) -> Unit,
    onDone: () -> Unit,
) {
    var shown by remember { mutableStateOf<Selected?>(null) }
    val look by rememberUpdatedState(find)
    LaunchedEffect(selection.selecting) {
        shown = null
        if (!selection.selecting) return@LaunchedEffect
        var last: Selected? = null
        while (true) {
            val now = look()
            // Shown at once, put away while the selection moves, and back once it stays put.
            shown = now?.takeIf { last == null || it == last }
            last = now
            delay(LOOK_MILLIS)
        }
    }
    val selected = shown ?: return
    val context = LocalContext.current
    fun choose(choice: () -> Unit) {
        choice()
        selection.done()
        onDone()
    }
    NearSelection(selected.box) {
        SelectionCard(
            onHighlight = { colour -> choose { onHighlight(selected, colour) } },
            onNote = { choose { onNote(selected) } },
            onLookUp = { choose { lookUp(context, selected.words) } },
            onCopy = { choose { copy(context, selected.words) } },
            onShare = { choose { shareText(context, selected.words) } },
        )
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
 * The menu's card: the four colours to highlight in, then Note, Look up, Copy and Share. E-ink has
 * no colours, so there it highlights with one button, in seal, which shows as an underline.
 */
@Composable
internal fun SelectionCard(
    onHighlight: (HighlightColour) -> Unit,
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
                        onHighlight(HighlightColour.Seal)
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
                                    .semantics { contentDescription = description },
                            contentAlignment = Alignment.Center,
                        ) {
                            Swatch(colour, Modifier.size(26.dp))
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
            Modifier.weight(1f).height(52.dp).clickable(role = Role.Button, onClick = onClick),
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
 * The text selected on a reflowed page: Readium says what it is, and where in the book, while the
 * page that shows its chapter among the [screen]'s says where it is on the screen and how far
 * through the chapter it starts. Null if nothing is selected, or the page can't say.
 */
internal suspend fun ReflowableWebRenditionController.selected(screen: View): Selected? {
    val selection = currentSelection() ?: return null
    val onScreen = screen.selectionOnScreen(selection.location.href) ?: return null
    val locations = Locator.Locations(progression = onScreen.progression)
    return Selected(
        words = selection.text,
        locator = selection.location.toLocator().copy(locations = locations),
        box = onScreen.box,
    )
}

/**
 * The text selected on a fixed-layout page: what it is, its page, and where it is on the screen, as
 * Readium says, from the pages' corner, which [onScreen] takes to the window's. Null if nothing is
 * selected.
 */
internal suspend fun FixedWebRenditionController.selected(onScreen: (DpRect) -> Rect): Selected? {
    val selection = currentSelection() ?: return null
    // A page shows whole, so its highlights are listed from its start.
    val locations = Locator.Locations(progression = 0.0)
    return Selected(
        words = selection.text,
        locator = selection.location.toLocator().copy(locations = locations),
        box = onScreen(selection.rect),
    )
}

/**
 * Looks [words] up in the dictionary app the device has, handing them over as Android hands
 * selected text to other apps; Android asks which app if there are several. Says so if there's
 * none.
 */
private fun lookUp(context: Context, words: String) {
    val lookUp =
        Intent(Intent.ACTION_PROCESS_TEXT)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_PROCESS_TEXT, words)
            .putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
    try {
        context.startActivity(lookUp)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.reader_no_dictionary, Toast.LENGTH_LONG).show()
    }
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

/** How far the menu keeps from the screen's edges. */
private val MENU_MARGIN = 12.dp

/** The menu's widest, on a tablet. */
private val MENU_MOST_WIDTH = 400.dp

/** How far above the selection the menu floats. */
private val GAP_ABOVE = 8.dp

/** How far below the selection the menu goes, clear of the handles hanging under it. */
private val GAP_BELOW = 32.dp
