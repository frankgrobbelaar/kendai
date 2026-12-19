@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalView
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import org.readium.navigator.web.reflowable.ReflowableWebRenditionController
import org.readium.r2.shared.ExperimentalReadiumApi

/**
 * Tells [onText] where the screen is in its chapter's text, and where the places the lines of
 * [contents] point to inside that chapter are, as the page [controller] shows says
 * ([textOnScreen]), each time it moves and then stays put a moment, as it does once a page has
 * turned or scrolling has stopped, with how far through the chapter Readium said the screen was: a
 * chapter holding several of the contents' lines is in the one the page has reached. A chapter
 * without such lines isn't asked about.
 */
@Composable
internal fun ChapterOnScreen(
    controller: ReflowableWebRenditionController?,
    contents: List<ContentsItem>,
    onText: (TextOnScreen) -> Unit,
) {
    val screen = LocalView.current
    val report by rememberUpdatedState(onText)
    val inside = remember(contents) { placesInside(contents) }
    LaunchedEffect(controller, inside) {
        if (controller == null || inside.isEmpty()) return@LaunchedEffect
        snapshotFlow { controller.location }
            .collectLatest { location ->
                val href = location.href.removeFragment()
                val (resource, ids) = inside[href] ?: return@collectLatest
                delay(STILL_MILLIS)
                val at = location.progression.value
                screen.textOnScreen(href, resource, ids)?.let { report(it.copy(at = at)) }
            }
    }
}

/** How long the page stays put before it's asked: a page turn's slide is over by then. */
private const val STILL_MILLIS = 300L
