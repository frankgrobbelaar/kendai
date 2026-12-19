@file:OptIn(ExperimentalReadiumApi::class)

package io.github.frankgrobbelaar.kendai.ui

import io.github.frankgrobbelaar.kendai.library.Samples
import io.github.frankgrobbelaar.kendai.savedSoon
import java.io.File
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.pow
import kotlin.random.Random
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.ExperimentalReadiumApi
import org.robolectric.RobolectricTestRunner

/** Where the reader is in a book, as the bars and the footer say it. */
@RunWith(RobolectricTestRunner::class)
class ReaderWhereaboutsTest : ReaderTests() {
    @Test
    fun `the time left in a chapter comes at the reader's own pace, learned as they read`() =
        readingTest {
            var time = 0L
            // Readium counts a chapter's pages from its size squeezed in the book, so its words
            // can't repeat.
            val words =
                Random(1).let { random ->
                    List(2_000) { List(6) { 'a' + random.nextInt(26) }.joinToString("") }
                }
            val book =
                Samples.epub(
                    File(folder.root, "Moby-Dick.epub"),
                    chapters = listOf("<p>${words.joinToString(" ")}</p>"),
                )
            val reader = reader(book, now = { time })
            val pages = reader.reading().whereabouts.pages
            val start = checkNotNull(reader.locatorAt(0.0))
            // At an average reader's 36 s a page, the rest of the chapter after its first page.
            reader.onLocation(start.onPage(1))
            assertTrue(pages > 8)
            assertEquals(ceil((pages - 1) * 0.6).toInt(), reading(reader).whereabouts.minutesLeft)

            // The page next to where the book opened, said at once, is where it's laid out, and
            // the next is where timing starts; the five after it are read at 72 s each.
            reader.onLocation(start.onPage(2))
            reader.onLocation(start.onPage(3))
            for (page in 4..8) {
                time += 72_000L
                reader.onLocation(start.onPage(page))
            }

            val learned = 36.0 + 36.0 * (1 - 0.9.pow(5))
            assertEquals(
                ceil((pages - 8) * learned / 60).toInt(),
                reading(reader).whereabouts.minutesLeft,
            )
            // Kept for the next book.
            savedSoon { settings.readingPace.first()?.let { abs(it - learned) < 1e-9 } == true }
        }
}
