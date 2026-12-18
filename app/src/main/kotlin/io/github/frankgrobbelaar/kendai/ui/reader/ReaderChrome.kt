package io.github.frankgrobbelaar.kendai.ui.reader

import android.view.KeyEvent
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.github.frankgrobbelaar.kendai.MainActivity
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.books.OpenFailure
import io.github.frankgrobbelaar.kendai.ui.kit.EmptyState
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiTopBar
import io.github.frankgrobbelaar.kendai.ui.kit.ProgressLine
import io.github.frankgrobbelaar.kendai.ui.kit.RuleButton
import kotlinx.coroutines.delay

/**
 * The book's [page], and, while it's [opening], the book's title, over it ([OpeningBook]), with how
 * far it's got: the page Readium is making ready is hidden from screen readers too until then, so
 * they read only what shows. It's the same page throughout, so nothing on it is made again as the
 * title lifts.
 */
@Composable
internal fun OpeningOver(
    opening: String?,
    progress: Float?,
    late: Boolean,
    eink: Boolean,
    onBack: () -> Unit,
    page: @Composable () -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        val hidden = if (opening != null) Modifier.clearAndSetSemantics {} else Modifier
        Box(Modifier.fillMaxSize().then(hidden)) { page() }
        if (opening != null) OpeningBook(opening, progress, late, eink, onBack)
    }
}

/**
 * A book opening: its [title] and the way back at once, and, if it's still opening a moment later,
 * that it's getting ready, said by a screen reader as it comes, with how far converting it has got,
 * if it's being converted. It covers the page being made ready under it, taps and all. If Readium
 * is [late] with the page, as the reader tells, it says the book may be damaged, with Back, and
 * goes on waiting: Readium says nothing of a page it can't show.
 */
@Composable
internal fun OpeningBook(
    title: String,
    progress: Float?,
    late: Boolean,
    eink: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var waited by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(GETTING_READY_AFTER_MILLIS)
        waited = true
    }
    val colors = MaterialTheme.colorScheme
    Column(
        modifier
            .fillMaxSize()
            .background(colors.background)
            .pointerInput(Unit) {}
            .safeDrawingPadding()
    ) {
        KendaiTopBar(title = title, onBack = onBack)
        AnimatedVisibility(
            visible = waited,
            modifier = Modifier.fillMaxWidth().weight(1f),
            // A fade smears on e-ink.
            enter = if (eink) EnterTransition.None else fadeIn(tween(FADE_MILLIS)),
        ) {
            GettingReady(late, progress, onBack, Modifier.fillMaxSize())
        }
    }
}

/**
 * That a book is getting ready, said by a screen reader as it comes, with how far converting it has
 * got, if it's being converted ([progress]); or, if it's [late], that it's taking longer than it
 * should and may be damaged, said again, with Back.
 */
@Composable
private fun GettingReady(
    late: Boolean,
    progress: Float?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = modifier.padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            modifier =
                Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text =
                    stringResource(
                        if (late) R.string.reader_taking_long else R.string.reader_getting_ready
                    ),
                color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
            )
            if (late) {
                Text(
                    text = stringResource(R.string.reader_taking_long_body),
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
        if (late) {
            RuleButton(
                text = stringResource(R.string.back),
                onClick = onBack,
                modifier = Modifier.padding(top = 24.dp),
            )
        } else if (progress != null) {
            ProgressLine(
                fraction = progress,
                track = colors.outlineVariant,
                fill = colors.primary,
                modifier = Modifier.padding(top = 16.dp).width(160.dp),
            )
        }
    }
}

/**
 * How long a book can take to open before it says it's getting ready: an EPUB opens sooner, and
 * shows nothing but its title on the way.
 */
private const val GETTING_READY_AFTER_MILLIS = 300L

private const val FADE_MILLIS = 200

/**
 * A book that couldn't be opened, by its [title] in the library, saying why and naming its file,
 * [name], with the way back.
 */
@Composable
internal fun Failed(
    why: OpenFailure,
    title: String,
    name: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val (headline, body) =
        when (why) {
            OpenFailure.Missing ->
                stringResource(R.string.reader_missing_title) to
                    stringResource(R.string.reader_missing_body, name)
            OpenFailure.NotYet ->
                stringResource(R.string.reader_not_yet_title) to
                    stringResource(R.string.reader_not_yet_body)
            OpenFailure.Damaged ->
                stringResource(R.string.reader_damaged_title) to
                    stringResource(R.string.reader_damaged_body, name)
            OpenFailure.Locked ->
                stringResource(R.string.reader_locked_title) to
                    stringResource(R.string.reader_locked_body, name)
            OpenFailure.Password ->
                stringResource(R.string.reader_password_title) to
                    stringResource(R.string.reader_password_body, name)
            OpenFailure.NoSpace ->
                stringResource(R.string.reader_no_space_title) to
                    stringResource(R.string.reader_no_space_body, name)
            OpenFailure.TooBig ->
                stringResource(R.string.reader_too_big_title) to
                    stringResource(R.string.reader_too_big_body, name)
        }
    Column(modifier.fillMaxSize().safeDrawingPadding()) {
        KendaiTopBar(title = title, onBack = onBack)
        EmptyState(icon = KendaiIcons.Library, title = headline, body = body)
    }
}

/**
 * An e-ink reader's page-turn buttons turn pages while the book is open, the volume keys do while
 * [volumeTurnsPages], and the arrow keys while [arrowsTurnPages].
 */
@Composable
internal fun PageKeys(
    arrowsTurnPages: Boolean,
    volumeTurnsPages: Boolean,
    onTurn: (PageTurn) -> Unit,
) {
    val activity = LocalActivity.current as? MainActivity ?: return
    val arrows by rememberUpdatedState(arrowsTurnPages)
    val volume by rememberUpdatedState(volumeTurnsPages)
    val turn by rememberUpdatedState(onTurn)
    DisposableEffect(activity) {
        activity.pageKeys = handler@{ event ->
            val pageTurn = pageTurnOf(event.keyCode, arrows, volume) ?: return@handler false
            if (event.action == KeyEvent.ACTION_DOWN) turn(pageTurn)
            // The key's release too, so the volume doesn't change.
            true
        }
        onDispose { activity.pageKeys = null }
    }
}

/** The screen stays on while this is shown: while a book Settings keeps it on for is open. */
@Composable
internal fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}

/** A page turn: through the book, or across the screen the way an arrow key or a tap points. */
internal enum class PageTurn {
    Forward,
    Backward,
    Left,
    Right,
}

/**
 * The page turn a key makes, if any; the arrow keys only turn pages when [arrows] do, and the
 * volume keys when [volume] does.
 */
private fun pageTurnOf(keyCode: Int, arrows: Boolean, volume: Boolean): PageTurn? =
    when (keyCode) {
        KeyEvent.KEYCODE_PAGE_DOWN -> PageTurn.Forward
        KeyEvent.KEYCODE_PAGE_UP -> PageTurn.Backward
        KeyEvent.KEYCODE_VOLUME_DOWN -> PageTurn.Forward.takeIf { volume }
        KeyEvent.KEYCODE_VOLUME_UP -> PageTurn.Backward.takeIf { volume }
        KeyEvent.KEYCODE_DPAD_RIGHT -> PageTurn.Right.takeIf { arrows }
        KeyEvent.KEYCODE_DPAD_LEFT -> PageTurn.Left.takeIf { arrows }
        else -> null
    }

/** Android's bars come and go with the reader's own. */
@Composable
internal fun ImmersiveBars(shown: Boolean) {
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
internal fun BarIcons(darkPage: Boolean) {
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
internal fun Footer(page: Int, pages: Int, percent: Int, modifier: Modifier = Modifier) {
    Text(
        text = stringResource(R.string.reader_page_percent, page, pages, percent),
        style =
            MaterialTheme.typography.bodySmall.copy(
                fontSize = FOOTER_TEXT,
                lineHeight = FOOTER_LINE,
            ),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        // One line, which [FOOTER_ROOM] keeps room for: at the largest font it's cut, not wrapped.
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.padding(bottom = 14.dp),
    )
}

/**
 * The room the footer keeps at the foot of the page: its line, which grows with the font's size,
 * and the 20 dp of padding round it.
 */
internal val FOOTER_ROOM: Dp
    @Composable
    @ReadOnlyComposable
    get() = 20.dp + with(LocalDensity.current) { FOOTER_LINE.toDp() }

/** The share of the page's width at either side where a tap turns the page, in every reader. */
internal const val SIDE_SHARE = 0.3f

/**
 * A window shorter than this, as half a phone's screen beside a game, is short: a guide has no
 * strip at its foot there, and the read-aloud bar is compact.
 */
internal val SHORT_WINDOW = 480.dp
private val FOOTER_TEXT = 12.sp

private val FOOTER_LINE = 16.sp

/**
 * The reader's own [colors] around [content]. Text and icons that don't say otherwise take the
 * scheme's ink, as they would on its background, rather than the library's around the reader, which
 * would be dark on a dark page.
 */
@Composable
internal fun ReaderTheme(colors: ColorScheme, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors) {
        CompositionLocalProvider(LocalContentColor provides colors.onBackground, content = content)
    }
}
