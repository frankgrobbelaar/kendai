package io.github.frankgrobbelaar.kendai.ui.reader.pages

import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import io.github.frankgrobbelaar.kendai.books.PageLink
import io.github.frankgrobbelaar.kendai.books.PdfText
import java.io.IOException

/**
 * The links on a [pdf]'s pages, read as the pages are shown, and kept for a while, as their
 * pictures are; a comic, which has no [pdf], has none.
 */
@Stable
class PageLinks internal constructor(private val pdf: PdfText?) {
    private val kept = LruCache<Int, List<PageLink>>(KEPT_PAGES)

    /** Page [page]'s links, if they've been read and are still kept. */
    internal fun kept(page: Int): List<PageLink>? = if (pdf == null) emptyList() else kept[page]

    /** Page [page]'s links; none on a page PDFium can't open, or once the PDF is closed. */
    internal suspend fun of(page: Int): List<PageLink> {
        kept(page)?.let {
            return it
        }
        val links =
            try {
                pdf?.readText(page) { it.links }
            } catch (_: IOException) {
                null
            }
        return links?.also { kept.put(page, it) }.orEmpty()
    }

    private companion object {
        /** Far more pages than are ever on the screen at once. */
        const val KEPT_PAGES = 64
    }
}

/** Page [page]'s [links], once they're read. */
@Composable
internal fun rememberLinks(links: PageLinks, page: Int): State<List<PageLink>> {
    val state = remember(links, page) { mutableStateOf(links.kept(page).orEmpty()) }
    LaunchedEffect(state) { state.value = links.of(page) }
    return state
}
