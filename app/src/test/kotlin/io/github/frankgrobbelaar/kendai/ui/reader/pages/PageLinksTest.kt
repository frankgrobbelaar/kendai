package io.github.frankgrobbelaar.kendai.ui.reader.pages

import io.github.frankgrobbelaar.kendai.books.FakePdf
import io.github.frankgrobbelaar.kendai.books.PageBox
import io.github.frankgrobbelaar.kendai.books.PageLink
import io.github.frankgrobbelaar.kendai.books.PageSpot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class PageLinksTest {
    private val link = PageLink.ToPage(PageBox(0.1f, 0.1f, 0.9f, 0.2f), page = 2, index = 0)

    @Test
    fun `a page's links are read once, without its text, and kept`() = runTest {
        val pdf = FakePdf(List(3) { emptyList() }, links = mapOf(0 to listOf(link)))
        val links = PageLinks(pdf)

        assertNull(links.kept(0))
        assertEquals(listOf(link), links.of(0))
        assertEquals(listOf(link), links.kept(0))
        assertEquals(listOf(link), links.of(0))
        assertEquals(listOf(0), pdf.reads)
        assertEquals(emptyList<Int>(), pdf.texts)
    }

    @Test
    fun `a page with a link to another gets the PDF ready to say where it goes, each time it's shown`() =
        runTest {
            val pdf = FakePdf(List(3) { emptyList() }, links = mapOf(0 to listOf(link)))
            val links = PageLinks(pdf)

            links.of(1)
            assertEquals(0, pdf.readied)
            links.of(0)
            links.of(0)
            assertEquals(2, pdf.readied)
        }

    @Test
    fun `a spot slow to read is waited for a second, and no other is asked for till it's read`() =
        runTest {
            val gate = CompletableDeferred<Unit>()
            val spot = PageSpot(across = null, down = 0.5f)
            val pdf = FakePdf(List(3) { emptyList() }, spots = mapOf((0 to 0) to spot))
            // As PDFBox reads, which the wait running out doesn't stop.
            pdf.beforeSpot = { withContext(NonCancellable) { gate.await() } }
            val links = PageLinks(pdf)

            assertNull(links.spotOf(0, link, backgroundScope))
            assertEquals(1_000L, currentTime)
            // While it's still being read, there's none at once, and it isn't asked for again.
            assertNull(links.spotOf(0, link, backgroundScope))
            assertEquals(1_000L, currentTime)
            assertEquals(1, pdf.spotsAsked)
            gate.complete(Unit)
            runCurrent()
            assertEquals(spot, links.spotOf(0, link, backgroundScope))
            assertEquals(2, pdf.spotsAsked)
        }

    @Test
    fun `a page PDFium can't open has no links, nor has a closed PDF or a comic`() = runTest {
        val pdf =
            FakePdf(List(3) { emptyList() }, broken = setOf(1), links = mapOf(0 to listOf(link)))
        val links = PageLinks(pdf)

        assertEquals(emptyList<PageLink>(), links.of(1))
        pdf.close()
        assertEquals(emptyList<PageLink>(), links.of(0))
        assertEquals(emptyList<PageLink>(), PageLinks(null).kept(0))
        assertEquals(emptyList<PageLink>(), PageLinks(null).of(0))
    }
}
