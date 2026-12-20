package io.github.frankgrobbelaar.kendai.books

/** A link on a PDF's page: where it's drawn there, and where it goes. */
sealed interface PageLink {
    val box: PageBox

    /**
     * A link to [page] of the same PDF, counting from 0: the [index]th of its page's links as
     * PDFium lists them, counting from 0 too, by which PDFBox finds where on [page] it goes.
     */
    data class ToPage(override val box: PageBox, val page: Int, val index: Int) : PageLink

    /** A link out of the PDF, to [uri], as a web page's address. */
    data class Out(override val box: PageBox, val uri: String) : PageLink
}

/**
 * The link PDFium found drawn in [box], the [index]th it lists on its page, to [page] of a PDF of
 * [pages], counting from 0, or else out of it to [uri]; null if it goes nowhere, or has no room on
 * the page to be tapped. A link reaching off the page is cut to it.
 */
internal fun pageLinkOf(
    box: PageBox?,
    page: Int?,
    uri: String?,
    pages: Int,
    index: Int,
): PageLink? {
    val onPage =
        box?.let {
                PageBox(
                    it.left.coerceIn(0f, 1f),
                    it.top.coerceIn(0f, 1f),
                    it.right.coerceIn(0f, 1f),
                    it.bottom.coerceIn(0f, 1f),
                )
            }
            ?.takeIf { it.right > it.left && it.bottom > it.top } ?: return null
    return when {
        page != null && page in 0 until pages -> PageLink.ToPage(onPage, page, index)
        !uri.isNullOrBlank() -> PageLink.Out(onPage, uri.trim())
        else -> null
    }
}
