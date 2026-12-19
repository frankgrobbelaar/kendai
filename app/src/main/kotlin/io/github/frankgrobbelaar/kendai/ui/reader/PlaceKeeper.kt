@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.ui.reader

import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.readium.navigator.web.reflowable.ReflowableWebGoLocation
import org.readium.navigator.web.reflowable.ReflowableWebLocation
import org.readium.navigator.web.reflowable.ReflowableWebRenditionController
import org.readium.navigator.web.reflowable.preferences.ReflowableWebPreferences
import org.readium.navigator.web.reflowable.resource.ReflowableWebViewport
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator

/**
 * The reader's place in the book [controller] shows: reported as they move, except while the book
 * is [leaving] and its page is resized, and kept as the book takes on new [preferences], and where
 * it [openedAt], while the reader is still there, as its page is laid out again.
 */
@Composable
internal fun rememberPlaceKeeper(
    controller: ReflowableWebRenditionController,
    preferences: ReflowableWebPreferences,
    leaving: Boolean,
    openedAt: Locator?,
    onLocation: (Locator, (Locator) -> Boolean) -> Unit,
): PlaceKeeper {
    val scope = rememberCoroutineScope()
    val screen = LocalView.current
    val keeper = remember(controller) { PlaceKeeper(controller, screen, scope, openedAt) }
    val report by rememberUpdatedState(onLocation)
    val isLeaving by rememberUpdatedState(leaving)
    LaunchedEffect(keeper) {
        keeper.reportMoves(
            leaving = { isLeaving },
            report = { place, shows -> report(place, shows) },
        )
    }
    LaunchedEffect(keeper, preferences) { keeper.show(preferences) }
    return keeper
}

/**
 * Keeps the reader at their place. Readium lays the page out again for a new font, size, spacing,
 * margins or layout, and as the page makes room for the read-aloud bar or a panel beside it, but
 * keeps its offset, which is elsewhere in the text then. So after such a change the reader is taken
 * back to their place, or to the sentence being read aloud, each time the page is laid out, until
 * it settles or they move on: their moves go through here, and touching the page counts as one. So
 * it is as the book opens: Readium goes to the reader's place as the page is first laid out, in a
 * font standing in for the reading font, and keeps that offset as the font comes and lays the page
 * out again.
 */
@Stable
internal class PlaceKeeper(
    private val controller: ReflowableWebRenditionController,
    /** The screen the page is on, which shows the sentence being read aloud. */
    private val screen: View,
    private val scope: CoroutineScope,
    /** Where the book opened, if the reader is still there, which the page is taken back to. */
    private val openedAt: Locator? = null,
) {
    /**
     * Where the reader last moved to, or where the book opened. Each new look's page starts a
     * little before it, so going by where the page starts instead would drift back through the
     * book, look after look.
     */
    private var place = openedAt ?: controller.location.toLocator()

    /**
     * Taking the reader back after a new look or size; while it's active, the page's moves aren't
     * theirs.
     */
    private var settling: Job? = null

    /**
     * Done once the page is first back at the reader's place, or sentence, as it's laid out again.
     * Until then the page is the place keeper's to move, so it's not turned to each sentence: that
     * would look like the page moving as it's laid out.
     */
    private var back: Deferred<Unit>? = null

    /** The sentence being read aloud, if any, which the page keeps to instead of the place. */
    private var sentence: Locator? = null

    /** Bringing the sentence being read aloud onto the screen. */
    private var following: Job? = null

    /** Says each time the page has settled back at the reader's place after a new look. */
    private val settled = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /**
     * Reports where the reader moves to, unless the book is [leaving]; the book's last screen
     * counts as read to its end, as a fixed-layout book's last page does. Laid out again, the
     * reader's screen can become the last, or stop being it, so their place is said again once the
     * page has settled back at it after a new look. Each place goes with whether a place is on the
     * screen there, as it is then.
     */
    suspend fun reportMoves(
        leaving: () -> Boolean,
        report: (Locator, (Locator) -> Boolean) -> Unit,
    ) = coroutineScope {
        launch(start = CoroutineStart.UNDISPATCHED) {
            settled.collect {
                if (!leaving()) {
                    report(place.readToTheEnd(last = !controller.canMoveForward), screenNow())
                }
            }
        }
        // Where the book opened is where the reader is, till they move.
        if (openedAt != null) settle(from = null)
        // Readium doesn't say when there comes to be a screen to move on to, or stops being one,
        // so it's asked again each time the page is laid out.
        snapshotFlow {
            controller.viewport
            controller.location to controller.canMoveForward
        }
            .collect { (location, more) ->
                if (settling?.isActive != true && !leaving()) {
                    place = location.toLocator()
                    report(place.readToTheEnd(last = !more), screenNow())
                }
            }
    }

    /** Shows the book with [preferences], taking the reader back to their place if it reflows. */
    fun show(preferences: ReflowableWebPreferences) {
        val before = controller.preferences
        if (before == preferences) return
        val from = controller.viewport
        controller.preferences = preferences
        // New colours leave the text where it is, and whatever is settling carries on.
        if (preferences.reflowsFrom(before)) settle(from)
    }

    /**
     * The page is about to be laid out again at another size, to make room for the read-aloud bar
     * or a panel beside it, or give it back: the reader stays at their place, or at the sentence
     * being read aloud, and where the page passes through meanwhile isn't said. Done once the page
     * is back there, or stays put.
     */
    fun resize(): Deferred<Unit> {
        following?.cancel()
        return settle(from = controller.viewport)
    }

    /**
     * Shows [sentence], the one being read aloud, and keeps to it if the page is laid out again;
     * null once reading stops. Unlike the reader's own moves, this leaves the page settling.
     */
    fun follow(sentence: Locator?) {
        this.sentence = sentence
        following?.cancel()
        if (sentence != null && back?.isActive != true) {
            following = scope.launch { controller.show(sentence, screen) }
        }
    }

    /** Makes a move the reader asked for, such as a page turn or a jump, which can be followed. */
    fun move(move: suspend ReflowableWebRenditionController.() -> Unit): Job {
        letGo()
        return scope.launch { controller.move() }
    }

    /**
     * The reader is moving on: the page is theirs again, wherever it goes, till the next sentence,
     * and laid out again it keeps to their place rather than the sentence they moved away from.
     */
    fun letGo() {
        sentence = null
        settling?.cancel()
        following?.cancel()
    }

    /**
     * Takes the reader back to the sentence being read aloud, or to their place, as the page moves
     * [from] what it showed while it's laid out again; or, with no [from], as the book opens, at
     * once, saying so, and then as the page moves. Done once it's first back, or doesn't move.
     */
    private fun settle(from: ReflowableWebViewport?): Deferred<Unit> {
        val back = CompletableDeferred<Unit>()
        this.back = back
        settling?.cancel()
        settling = scope.launch {
            try {
                val goBack: suspend ReflowableWebRenditionController.() -> Unit = {
                    val reading = sentence
                    if (reading != null) show(reading, screen)
                    else goTo(ReflowableWebGoLocation(place))
                    back.complete(Unit)
                }
                val shown =
                    from
                        ?: controller.run {
                            goBack()
                            settled.tryEmit(Unit)
                            viewport
                        }
                controller.keepPlace(shown, goBack)
                // A last step of the layout may have come as the page went back; one more look
                // costs nothing if the sentence is on the page, while going to the place would
                // hide it.
                sentence?.let { controller.show(it, screen) }
                settled.tryEmit(Unit)
            } finally {
                back.complete(Unit)
            }
        }
        return back
    }

    /** Whether a place is on the screen, as the screen is now. */
    private fun screenNow(): (Locator) -> Boolean {
        val viewport = controller.viewport
        val here = controller.location
        return { viewport.shows(it, here) }
    }
}

/**
 * Whether [locator] is on the screen: in a chapter it shows, where [onScreen] says. The screen
 * starts where Readium's location ([here]) says, when that's in the chapter, and holds as much of
 * it as the viewport says a screen does: the viewport can lag behind a page turned back in a book
 * read right to left, and the location doesn't.
 */
internal fun ReflowableWebViewport.shows(locator: Locator, here: ReflowableWebLocation): Boolean {
    val range =
        progressions.entries.firstOrNull { it.key.isEquivalent(locator.href) }?.value
            ?: return false
    val screen = range.endInclusive.value - range.start.value
    val start =
        here.progression.value.takeIf { here.href.isEquivalent(locator.href) } ?: range.start.value
    return onScreen(locator.locations.progression ?: 0.0, start, start + screen)
}

/**
 * Takes the reader back, by [goBack], each time the page moves [from] what it showed as it's laid
 * out again, until it stays put a moment: Readium can lay a page out more than once for one change,
 * as when a new font has loaded, and in steps, so each time it waits for the last. What the page
 * shows is watched rather than where it starts, which stays put at the start of a chapter.
 */
private suspend fun ReflowableWebRenditionController.keepPlace(
    from: ReflowableWebViewport,
    goBack: suspend ReflowableWebRenditionController.() -> Unit,
) {
    var here = from
    repeat(MOST_LAYOUTS) { layout ->
        val wait = if (layout == 0) FIRST_LAYOUT_MILLIS else SETTLE_MILLIS
        withTimeoutOrNull(wait) { snapshotFlow { viewport }.first { it != here } } ?: return
        stayPut()
        goBack()
        here = viewport
    }
}

/**
 * Shows [sentence] on the page. If the [screen] shows its chapter, the page turns or scrolls to it
 * at once, as for a page turn; if not, Readium's reader goes there, hiding the page until it has.
 */
private suspend fun ReflowableWebRenditionController.show(sentence: Locator, screen: View) {
    if (!screen.showSentence(sentence, scrolls = overflow.scroll)) {
        goTo(ReflowableWebGoLocation(sentence))
    }
}

/** Waits for the page to stay put a moment, as it does once it's laid out. */
private suspend fun ReflowableWebRenditionController.stayPut() {
    do {
        val now = viewport
        val moved =
            withTimeoutOrNull(STILL_MILLIS) { snapshotFlow { viewport }.first { it != now } }
    } while (moved != null)
}

/** How long the first layout after a new look may take: a long chapter in e-ink can be slow. */
private const val FIRST_LAYOUT_MILLIS = 3_000L

/** How long the page has to stay put to be laid out, between Readium's steps. */
private const val STILL_MILLIS = 200L

/** How long the page has to stay put, once the reader is back at their place, to be settled. */
private const val SETTLE_MILLIS = 1_000L

/** The most times one new look is laid out before kendai stops taking the reader back. */
private const val MOST_LAYOUTS = 4
