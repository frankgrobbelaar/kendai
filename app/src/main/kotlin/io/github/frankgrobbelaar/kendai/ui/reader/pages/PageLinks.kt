package io.github.frankgrobbelaar.kendai.ui.reader.pages

import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import io.github.frankgrobbelaar.kendai.books.PageLink
import io.github.frankgrobbelaar.kendai.books.PageSpot
import io.github.frankgrobbelaar.kendai.books.PdfText
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The links on a [pdf]'s pages, read as the pages are shown, and kept for a while, as their
 * pictures are; a comic, which has no [pdf], has none.
 */
@Stable
class PageLinks internal constructor(private val pdf: PdfText?) {
    private val kept = LruCache<Int, List<PageLink>>(KEPT_PAGES)

    /** Where a link goes, while it's being read: they're read one at a time. */
    private var reading: Deferred<PageSpot?>? = null

    /** Page [page]'s links, if they've been read and are still kept. */
    internal fun kept(page: Int): List<PageLink>? = if (pdf == null) emptyList() else kept[page]

    /**
     * Page [page]'s links; none on a page PDFium can't open, or once the PDF is closed. A page with
     * links to other pages has the PDF made ready to say where they go ([PdfText.readyLinks]), each
     * time it's shown.
     */
    internal suspend fun of(page: Int): List<PageLink> {
        val links = kept(page) ?: read(page)
        if (links.any { it is PageLink.ToPage }) pdf?.readyLinks()
        return links
    }

    /** Page [page]'s links, read from the PDF and kept. */
    private suspend fun read(page: Int): List<PageLink> {
        val links =
            try {
                pdf?.readText(page) { it.links }
            } catch (_: IOException) {
                null
            }
        return links?.also { kept.put(page, it) }.orEmpty()
    }

    /**
     * Where on its page [link], on page [from], goes, if the PDF says, and that's read before the
     * reader has waited [SPOT_MILLIS] for it. It's read in [scope], apart from the wait, as reading
     * it can't be stopped, and a spot read after that is let go. While one is being read, no other
     * is asked for, and there's none.
     */
    internal suspend fun spotOf(
        from: Int,
        link: PageLink.ToPage,
        scope: CoroutineScope,
    ): PageSpot? {
        if (reading?.isActive == true) return null
        val spot = scope.async { pdf?.spotOf(from, link.index, link.page) }
        reading = spot
        return withTimeoutOrNull(SPOT_MILLIS) { spot.await() }
    }

    private companion object {
        /** Far more pages than are ever on the screen at once. */
        const val KEPT_PAGES = 64

        /** How long a link waits to be told where on its page it goes, before going to its top. */
        const val SPOT_MILLIS = 1_000L
    }
}

/** Page [page]'s [links], once they're read. */
@Composable
internal fun rememberLinks(links: PageLinks, page: Int): State<List<PageLink>> {
    val state = remember(links, page) { mutableStateOf(links.kept(page).orEmpty()) }
    LaunchedEffect(state) { state.value = links.of(page) }
    return state
}
