package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.books.FetchFailure
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.ui.kit.EmptyState
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiTopBar
import io.github.frankgrobbelaar.kendai.ui.kit.ProgressLine
import io.github.frankgrobbelaar.kendai.ui.kit.RuleButton
import io.github.frankgrobbelaar.kendai.ui.kit.deviceWord
import io.github.frankgrobbelaar.kendai.ui.library.sizeLabel
import io.github.frankgrobbelaar.kendai.ui.servers.TryAgainOrEdit
import io.github.frankgrobbelaar.kendai.ui.servers.refusalOf
import io.github.frankgrobbelaar.kendai.ui.theme.WashiDark
import kotlinx.coroutines.delay

/**
 * A book on a server, [book]: fetched, or found kept from before, then read from its copy as a book
 * on the device is. While it's on its way, and if it can't be fetched, the screen says so. A guide
 * the reader can't read can be converted to UTF-8 ([onConvert]), if it's offered.
 */
@Composable
internal fun ServerBookRoute(
    book: ReadBook,
    onBack: () -> Unit,
    onEditServer: (Server) -> Unit,
    modifier: Modifier = Modifier,
    onConvert: (() -> Unit)? = null,
    viewModel: ServerBookViewModel = viewModel(factory = ServerBookViewModel.factory(book)),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    when (val shown = state) {
        is ServerBookUiState.Ready ->
            BookRoute(
                book = shown.book,
                onBack = onBack,
                modifier = modifier,
                onConvert = onConvert,
            )
        else ->
            ServerBookScreen(
                state = shown,
                comic = book.hasPages && BookFormat.of(book.name) != BookFormat.Pdf,
                onBack = onBack,
                onRetry = viewModel::retry,
                onEditServer = onEditServer,
                modifier = modifier,
            )
    }
}

/**
 * What [content] shows of a book on a server, [book], from its copy on the phone, fetched, or found
 * kept from before, as Clean up and Convert to UTF-8 have it: while it's on its way, and if it
 * can't be fetched, the screen says so, in kendai's own look, as the screen that takes over has.
 */
@Composable
internal fun WithServerCopy(
    book: ReadBook,
    onBack: () -> Unit,
    onEditServer: (Server) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ServerBookViewModel = viewModel(factory = ServerBookViewModel.factory(book)),
    content: @Composable (copy: ReadBook) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    when (val shown = state) {
        is ServerBookUiState.Ready -> content(shown.book)
        else ->
            Column(modifier.fillMaxSize()) {
                OnItsWayOrNot(shown, onBack, viewModel::retry, onEditServer)
            }
    }
}

/**
 * A server's book on its way, or why it couldn't be fetched, by its title and with the way back, in
 * the reading look, or a [comic]'s dark one, as the reader that takes over has.
 */
@Composable
internal fun ServerBookScreen(
    state: ServerBookUiState,
    comic: Boolean,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onEditServer: (Server) -> Unit,
    modifier: Modifier = Modifier,
) {
    BarIcons(darkPage = !state.eink && (comic || state.look.theme.isDark))
    // The same colours each time, so Material's theme doesn't compose everything under it again.
    val colors =
        remember(comic, state.look.theme, state.eink) {
            if (comic && !state.eink) WashiDark else readerColors(state.look.theme, state.eink)
        }
    ReaderTheme(colors) {
        Column(modifier.fillMaxSize().background(colors.background).safeDrawingPadding()) {
            OnItsWayOrNot(state, onBack, onRetry, onEditServer)
        }
    }
}

/** The book's title and the way back, over how far it's got on its way, or why it can't come. */
@Composable
private fun ColumnScope.OnItsWayOrNot(
    state: ServerBookUiState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onEditServer: (Server) -> Unit,
) {
    when (state) {
        is ServerBookUiState.Fetching -> {
            KendaiTopBar(title = state.title, onBack = onBack)
            OnItsWay(state, onCancel = onBack, modifier = Modifier.weight(1f))
            // Called off from its notification, it goes back, as its own Cancel does, showing how
            // far it got until it's gone.
            if (state.calledOff) {
                val back by rememberUpdatedState(onBack)
                LaunchedEffect(Unit) { back() }
            }
        }
        is ServerBookUiState.Failed -> {
            KendaiTopBar(title = state.title, onBack = onBack)
            NotFetched(state, onRetry, onEditServer, modifier = Modifier.weight(1f))
        }
        is ServerBookUiState.Ready -> Unit
    }
}

/**
 * How far the book has got on its way, from a second on, with Cancel: one that comes sooner shows
 * nothing but its title.
 */
@Composable
private fun OnItsWay(
    state: ServerBookUiState.Fetching,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Kept as the screen turns, so how far it's got doesn't vanish for a second.
    var waited by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(SHOWN_AFTER_MILLIS)
        waited = true
    }
    AnimatedVisibility(
        visible = waited,
        modifier = modifier.fillMaxWidth(),
        // A fade smears on e-ink.
        enter = if (state.eink) EnterTransition.None else fadeIn(tween(FADE_MILLIS)),
    ) {
        HowFar(state, onCancel, Modifier.fillMaxSize())
    }
}

/**
 * That the book's being got from its server, said by a screen reader as it comes, and how far it's
 * got, in bytes and as a share, once its size is known.
 */
@Composable
private fun HowFar(
    state: ServerBookUiState.Fetching,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = modifier.padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.fetch_getting, state.server),
            color = colors.onSurfaceVariant,
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        val size = state.size
        if (size != null) {
            val fraction = if (size == 0L) 1f else state.done.toFloat() / size
            // Not a live region: the bytes change all the time.
            Text(
                text =
                    stringResource(
                        R.string.fetch_progress,
                        sizeLabel(state.done),
                        sizeLabel(size),
                        (fraction * PERCENT).toInt(),
                    ),
                color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 4.dp),
            )
            ProgressLine(
                fraction = fraction,
                track = colors.outlineVariant,
                fill = colors.primary,
                modifier = Modifier.padding(top = 16.dp).width(160.dp),
            )
        }
        RuleButton(
            text = stringResource(R.string.cancel),
            onClick = onCancel,
            modifier = Modifier.padding(top = 24.dp),
        )
    }
}

/**
 * Why the book couldn't be fetched, a server out of reach in board 10.3's words, and a server that
 * turned kendai away in Settings', with Try again where that might help and Edit server where the
 * server's details might.
 */
@Composable
private fun NotFetched(
    state: ServerBookUiState.Failed,
    onRetry: () -> Unit,
    onEditServer: (Server) -> Unit,
    modifier: Modifier = Modifier,
) {
    val server = state.server
    val (title, body) = wordsFor(state.why, server, state.name)
    val retry = onRetry.takeIf { state.why in RETRIED }
    val edit = server?.takeIf { state.why in EDITED }?.let { { onEditServer(it) } }
    EmptyState(
        icon = iconFor(state.why),
        title = title,
        body = body,
        modifier = modifier,
        iconTint = MaterialTheme.colorScheme.primary,
        action = if (retry == null && edit == null) null else ({ TryAgainOrEdit(retry, edit) }),
    )
}

@Composable
@ReadOnlyComposable
private fun iconFor(why: FetchFailure): ImageVector =
    when (why) {
        FetchFailure.OutOfReach -> KendaiIcons.NasOff
        FetchFailure.Gone,
        FetchFailure.Unreadable,
        FetchFailure.NoRoom -> KendaiIcons.Library
        else -> KendaiIcons.Nas
    }

/** The headline and the words for [why] the book, [name], couldn't be fetched from [server]. */
@Composable
internal fun wordsFor(why: FetchFailure, server: Server?, name: String): Pair<String, String> {
    val on = server?.name.orEmpty()
    return when (why) {
        FetchFailure.OutOfReach ->
            stringResource(R.string.fetch_out_of_reach_title, on) to
                stringResource(R.string.fetch_out_of_reach_body)
        FetchFailure.Gone ->
            stringResource(R.string.fetch_gone_title, on) to
                stringResource(R.string.fetch_gone_body, name, on)
        FetchFailure.ServerGone ->
            stringResource(R.string.fetch_server_gone_title) to
                stringResource(R.string.fetch_server_gone_body, name)
        FetchFailure.KeyChanged ->
            stringResource(R.string.key_changed_title, on) to
                stringResource(R.string.key_changed_body)
        FetchFailure.NoRoom ->
            stringResource(R.string.reader_no_space_title) to
                stringResource(R.string.fetch_no_room_body, name, on, deviceWord())
        else -> stringResource(R.string.fetch_refused_title, on) to refusalOf(why, server, name)
    }
}

/** What Try again might mend: the network, a read that failed, or room made meanwhile. */
internal val RETRIED = setOf(FetchFailure.OutOfReach, FetchFailure.Unreadable, FetchFailure.NoRoom)

/**
 * What editing the server might mend: where it is, as it's out of reach, or how kendai signs in or
 * trusts it.
 */
internal val EDITED =
    FetchFailure.entries.toSet() -
        setOf(
            FetchFailure.Gone,
            FetchFailure.ServerGone,
            FetchFailure.Unreadable,
            FetchFailure.NoRoom,
        )

/** How long a book can take to come before it says how far it's got. */
private const val SHOWN_AFTER_MILLIS = 1_000L

private const val FADE_MILLIS = 200

private const val PERCENT = 100
