package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.places.PlaceEntity
import io.github.frankgrobbelaar.kendai.sync.DeviceKind
import io.github.frankgrobbelaar.kendai.sync.Elsewhere
import io.github.frankgrobbelaar.kendai.sync.UserDevice
import io.github.frankgrobbelaar.kendai.ui.kit.InkButton
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiDialog
import io.github.frankgrobbelaar.kendai.ui.kit.LinkButton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * Another of the user's devices got further in the book open, as it's offered: to [there], the page
 * or line it got to, from [here], this device's, going [to] it; on the [device] it was read on, as
 * it last said it is, if it has, which is [alike] this one if it's the same kind of device.
 */
@Immutable
data class Further<T>(
    val device: UserDevice?,
    val alike: Boolean,
    val there: Int,
    val here: Int,
    val to: T,
)

/**
 * Offers a reader where another of the user's devices got further in a book, as the book opens:
 * while this device has a place of its own in it, and another device's is newer and on a later
 * page, or line. What's synced already is offered once the reader says where the book opened
 * ([movedTo]), as it's on the page then, and what the sync opening it starts brings in, as it
 * comes. Each change is said by [onOffer], till the reader answers ([answered]) or reads on here,
 * and not again till the book opens again, so an offer that comes late doesn't stop the reader
 * mid-page.
 */
class FurtherOffer<T : Any>(private val onOffer: (Further<T>?) -> Unit) {
    private var watching: Job? = null
    private var done = false

    /** The page, or line, the book opened on, once the reader has said. */
    private var openedOn: Int? = null

    /** What's offered, once the book's on the page. */
    private var further: Further<T>? = null

    /**
     * Watches, in [scope], for a place [elsewhere] newer than [here], this device's as the book
     * opened, and further on: [placeOf] reads a place, as JSON, as the reader goes to it, and
     * [pageOf] says what page, or line, that is, if that can be told; nothing's offered if not.
     */
    fun watch(
        scope: CoroutineScope,
        here: PlaceEntity?,
        elsewhere: Flow<Elsewhere?>,
        placeOf: (String) -> T?,
        pageOf: (T) -> Int?,
    ) {
        if (here == null) return
        val herePage = placeOf(here.locator)?.let(pageOf) ?: return
        watching = scope.launch {
            elsewhere.collect { other ->
                further =
                    other
                        ?.takeIf { it.savedAt > here.savedAt }
                        ?.let { newer ->
                            val to = placeOf(newer.locator)
                            val there = to?.let(pageOf)
                            if (to == null || there == null || there <= herePage) null
                            else Further(newer.device, newer.alike, there, herePage, to)
                        }
                if (openedOn != null && !done) onOffer(further)
            }
        }
    }

    /**
     * The reader is on [page], or line: the first says where the book opened, and any other that
     * they read on.
     */
    fun movedTo(page: Int) {
        val opened = openedOn
        if (opened == null) {
            openedOn = page
            if (!done) onOffer(further)
        } else if (page != opened && !done) {
            answered()
        }
    }

    /** The reader went there, or stayed: it isn't offered again till the book opens again. */
    fun answered() {
        done = true
        watching?.cancel()
        onOffer(null)
    }
}

/**
 * Offers to go where another of the user's devices got [further] in the book, if it did, as on
 * board 10.2: "Your tablet got further", where each is, then Stay here and Go to page 214, or to a
 * line in a guide ([lines]). Going there ([onGo]) or staying answers it ([onAnswer]).
 */
@Composable
internal fun <T> FurtherDialog(
    further: Further<T>?,
    onGo: (to: T) -> Unit,
    onAnswer: () -> Unit,
    modifier: Modifier = Modifier,
    lines: Boolean = false,
) {
    if (further == null) return
    val go = if (lines) R.string.reader_further_go_line else R.string.reader_further_go_page
    KendaiDialog(
        title = furtherTitle(further),
        onDismiss = onAnswer,
        modifier = modifier,
        buttons = {
            LinkButton(text = stringResource(R.string.reader_further_stay), onClick = onAnswer)
            InkButton(
                text = stringResource(go, further.there),
                onClick = {
                    onGo(further.to)
                    onAnswer()
                },
            )
        },
    ) {
        Text(text = furtherBody(further, lines), style = MaterialTheme.typography.bodyMedium)
    }
}

/** "Your tablet got further", "Your other phone got further", or "Another device got further". */
@Composable
private fun furtherTitle(further: Further<*>): String =
    stringResource(
        when (further.device?.kind) {
            DeviceKind.Phone ->
                if (further.alike) R.string.reader_further_other_phone
                else R.string.reader_further_phone
            DeviceKind.Tablet ->
                if (further.alike) R.string.reader_further_other_tablet
                else R.string.reader_further_tablet
            DeviceKind.EReader ->
                if (further.alike) R.string.reader_further_other_ereader
                else R.string.reader_further_ereader
            null -> R.string.reader_further_device
        }
    )

/** "On the Galaxy Tab you're on page 214. Here you're on page 180.", or on a line. */
@Composable
private fun furtherBody(further: Further<*>, lines: Boolean): String {
    val name = further.device?.name
    return when {
        name == null && lines ->
            stringResource(R.string.reader_further_somewhere_line, further.there, further.here)
        name == null ->
            stringResource(R.string.reader_further_somewhere_page, further.there, further.here)
        lines -> stringResource(R.string.reader_further_line, name, further.there, further.here)
        else -> stringResource(R.string.reader_further_page, name, further.there, further.here)
    }
}
