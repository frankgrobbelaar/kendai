package io.github.frankgrobbelaar.kendai.ui.reader.pages

import android.graphics.Rect
import android.util.LruCache
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import io.github.frankgrobbelaar.kendai.books.PagedBook
import java.io.IOException

/** A page's picture: drawn, or one that can't be. */
@Immutable
internal sealed interface Picture {
    data class Ready(val image: ImageBitmap) : Picture

    /** The page couldn't be drawn: its picture is damaged, or its book closed under it. */
    data object Broken : Picture
}

/**
 * The pictures of a book's pages, drawn as they're shown. Whole pages are kept for a while, so
 * turning back to one doesn't draw it again; the sharp part of a zoomed page is drawn each time.
 */
@Stable
class PagePictures internal constructor(private val book: PagedBook) {
    private val kept =
        object : LruCache<Key, ImageBitmap>(KEPT_BYTES) {
            override fun sizeOf(key: Key, value: ImageBitmap): Int = value.width * value.height * 4
        }

    /** Whether a page has been drawn yet, or found it can't be: before then, the screen is bare. */
    var drawnOne by mutableStateOf(false)
        private set

    /**
     * The pages drawn so far that are wider than they're tall, as a comic's double page is, whose
     * shape isn't known till then.
     */
    var wide: Set<Int> by mutableStateOf(emptySet())
        private set

    /** Page [page] as big as fits in [box], if it's been drawn at that size and is still kept. */
    internal fun kept(page: Int, box: IntSize): ImageBitmap? = kept[Key(page, box)]

    /** Page [page], as big as fits in [box]. */
    internal suspend fun page(page: Int, box: IntSize): Picture {
        val key = Key(page, box)
        val image = kept[key] ?: drawn(page, box)?.also { kept.put(key, it) }
        if (image != null && image.width > image.height && page !in wide) wide = wide + page
        drawnOne = true
        return if (image != null) Picture.Ready(image) else Picture.Broken
    }

    private suspend fun drawn(page: Int, box: IntSize): ImageBitmap? =
        try {
            book.page(page, box.width, box.height)?.asImageBitmap()
        } catch (_: IOException) {
            null
        }

    /**
     * The [part] of page [page] drawn as if the whole page were [full] in size, or null if it can't
     * be drawn.
     */
    internal suspend fun part(page: Int, full: IntSize, part: IntRect): ImageBitmap? =
        try {
            book
                .part(
                    page,
                    full.width,
                    full.height,
                    Rect(part.left, part.top, part.right, part.bottom),
                )
                ?.asImageBitmap()
        } catch (_: IOException) {
            null
        }

    private data class Key(val page: Int, val box: IntSize)

    private companion object {
        /** About a dozen phone-sized pages. */
        const val KEPT_BYTES = 64 * 1024 * 1024
    }
}
