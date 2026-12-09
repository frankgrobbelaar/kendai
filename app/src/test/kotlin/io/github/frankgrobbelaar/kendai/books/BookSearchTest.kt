package io.github.frankgrobbelaar.kendai.books

import io.github.frankgrobbelaar.kendai.library.Samples
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.data.ReadException
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class BookSearchTest {
    @get:Rule val folder = TemporaryFolder()

    private suspend fun book(vararg chapters: String): Publication {
        val file = Samples.epub(File(folder.root, "Moby-Dick.epub"), chapters = chapters.toList())
        val opening = BookOpener(RuntimeEnvironment.getApplication()).open(file.path)
        return (opening as Opening.Ready).book
    }

    @Test
    fun `finds the words in each chapter, whatever their case and accents`() = runTest {
        val book = book("<p>Call me Ishmael.</p>", "<p>No, call me ISHMAËL, said he.</p>")

        val searched = BookSearch(book).find("ishmael").toList()

        assertEquals(listOf(0.5f, 1f), searched.map { it.done })
        val found = searched.flatMap { it.found }
        assertEquals(listOf(0, 1), found.map { it.chapter })
        assertEquals(book.readingOrder.map { it.url() }, found.map { it.locator.href })
        assertEquals(listOf("Ishmael", "ISHMAËL"), found.map { it.locator.text.highlight })
        val second = found[1]
        assertEquals(12, second.at)
        assertEquals("No, call me ", second.locator.text.before)
        assertEquals(", said he.", second.locator.text.after)
        assertEquals(12.0 / 29, second.locator.locations.progression!!, 1e-9)
        assertEquals(Snippet("No, call me ", "ISHMAËL", ", said he."), second.snippet)
        book.close()
    }

    @Test
    fun `a chapter without the words still says how far the search has got`() = runTest {
        val book = book("<p>Loomings.</p>", "<p>The Carpet-Bag.</p>")

        val searched = BookSearch(book).find("whale").toList()

        assertEquals(listOf(0.5f, 1f), searched.map { it.done })
        assertEquals(emptyList<Found>(), searched.flatMap { it.found })
        assertEquals(listOf(false, false), searched.map { it.full })
        book.close()
    }

    @Test
    fun `stops once it has found as many as it lists`() = runTest {
        val book = book("<p>A whale, a whale.</p>", "<p>A whale.</p>", "<p>A whale.</p>")

        val searched = BookSearch(book).find("whale", most = 2).toList()

        assertEquals(listOf(false, true), searched.map { it.full })
        assertEquals(listOf(2, 0), searched.map { it.found.size })
        // As far as the last find it lists, the end of the first chapter.
        assertEquals(1f / 3, searched.last().done)
        book.close()
    }

    @Test
    fun `stopping in a chapter, it says it got as far as the last find it lists`() = runTest {
        val book = book("<p>A whale, a whale, a whale.</p>")

        val searched = BookSearch(book).find("whale", most = 2).toList()

        assertEquals(listOf(2), searched.map { it.found.size })
        assertEquals(11f / 26, searched.single().done, 1e-6f)
        book.close()
    }

    @Test
    fun `a chapter that can't be read stops the search`() = runTest {
        val file =
            Samples.epub(
                File(folder.root, "Moby-Dick.epub"),
                chapters = listOf("<p>A whale.</p>", "<p>A whale.</p>"),
            )
        without(file, "OEBPS/text2.xhtml")
        val book =
            (BookOpener(RuntimeEnvironment.getApplication()).open(file.path) as Opening.Ready).book

        // What the first chapter found may or may not have reached the search page by then: the
        // chapters are read on another thread, and the failure doesn't wait for the page.
        val failure = runCatching { BookSearch(book).find("whale").toList() }.exceptionOrNull()

        assertTrue(failure is ReadException)
        book.close()
    }

    /** [file], a zip, without its entry [name], as a damaged book can be. */
    private fun without(file: File, name: String) {
        val kept =
            ZipFile(file).use { zip ->
                zip.entries()
                    .toList()
                    .filter { it.name != name }
                    .map {
                        it.name to zip.getInputStream(it).readBytes()
                    }
            }
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((entry, bytes) in kept) {
                zip.putNextEntry(ZipEntry(entry))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }

    @Test
    fun `just as many as it lists isn't too many`() = runTest {
        val book = book("<p>A whale, a whale.</p>", "<p>Loomings.</p>")

        val searched = BookSearch(book).find("whale", most = 2).toList()

        assertEquals(listOf(false, false), searched.map { it.full })
        assertEquals(1f, searched.last().done)
        book.close()
    }

    @Test
    fun `a snippet runs from the start of the sentence to its end`() {
        val text =
            "It was dark. The lantern swung by the door, and the garden was still. Nobody came."
        val at = text.indexOf("lantern")

        assertEquals(
            Snippet("The ", "lantern", " swung by the door, and the garden was still."),
            snippetOf(text, at until at + "lantern".length),
        )
    }

    @Test
    fun `a long sentence is cut at whole words, with an ellipsis`() {
        val before = (1..20).joinToString(" ") { word(it) }
        val after = (21..80).joinToString(" ") { word(it) }
        val text = "$before lantern $after"
        val at = text.indexOf("lantern")

        val snippet = snippetOf(text, at until at + "lantern".length)

        assertEquals("…" + (4..20).joinToString(" ") { word(it) } + " ", snippet.before)
        assertEquals(" " + (21..60).joinToString(" ") { word(it) } + "…", snippet.after)
    }

    /** A made-up word of its own for each [number]: w01, w02 and so on. */
    private fun word(number: Int) = "w" + number.toString().padStart(2, '0')

    @Test
    fun `japanese sentences end at their own full stops`() {
        val text = "吾輩は猫である。名前はまだ無い。どこで生れたかとんと見当がつかぬ。"
        val at = text.indexOf("名前")

        assertEquals(Snippet("", "名前", "はまだ無い。"), snippetOf(text, at until at + 2))
    }

    @Test
    fun `a chapter's text reads as the page does, and points back at the page's own`() {
        val body =
            Jsoup.parse("<body>\n  <p>The white\n   whale.</p><p>Next<br/>line</p></body>").body()

        val text = ChapterText.of(body)

        assertEquals("The white whale. Next line", text.text)
        assertEquals("\n  The white\n   whale.Nextline", text.raw)
        val quote = text.quoteOf(4..14)
        assertEquals("white\n   whale", quote.highlight)
        assertEquals("\n  The ", quote.before)
        assertEquals(".Nextline", quote.after)
    }

    @Test
    fun `quoted words are found among a chapter's letters, told apart by the text around them`() {
        val body =
            Jsoup.parse("<p>Call me Ishmael. Some years ago</p><p>Call me\n Ishmael, he said.</p>")
                .body()

        val text = ChapterText.of(body)

        assertEquals(6..12, text.lettersOf(quote("Call me ", "Ishmael", ". Some years")))
        assertEquals(32..38, text.lettersOf(quote("Call me ", "Ishmael", ", he said.")))
        assertEquals(null, text.lettersOf(quote("Call me ", "Queequeg", ".")))
    }

    @Test
    fun `quoted words are found as the page shows them, in capitals or without soft hyphens`() {
        val body =
            Jsoup.parse("<h1>Chapter 1. Loomings</h1><p>Call me Ish\u00ADmael. Some years</p>")
                .body()

        val text = ChapterText.of(body)

        // A heading the book's style shows in capitals, as the page quotes it.
        assertEquals(9..16, text.lettersOf(quote("CHAPTER 1. ", "LOOMINGS", "")))
        assertEquals(23..29, text.lettersOf(quote("Call me ", "Ishmael", ". Some years")))
    }

    private fun quote(before: String, words: String, after: String) =
        Locator.Text(before = before, highlight = words, after = after)

    @Test
    fun `a find quotes the words as the page has them, line breaks and all`() = runTest {
        val book =
            book(
                "<p>The white\n      whale swam,\nand a whale${SOFT_HYPHEN}like shadow.</p>" +
                    "<p>One</p><p>Two</p>"
            )

        val whale = BookSearch(book).find("white whale").toList().flatMap { it.found }.single()
        assertEquals("white\n      whale", whale.locator.text.highlight)
        assertEquals("The ", whale.locator.text.before)
        assertEquals(
            Snippet("The ", "white whale", " swam, and a whalelike shadow."),
            whale.snippet,
        )
        val across = BookSearch(book).find("one two").toList().flatMap { it.found }.single()
        assertEquals("OneTwo", across.locator.text.highlight)
        val split = BookSearch(book).find("whalelike").toList().flatMap { it.found }.single()
        assertEquals("whale${SOFT_HYPHEN}like", split.locator.text.highlight)
        book.close()
    }

    private companion object {
        val SOFT_HYPHEN = Char(0xAD)
    }
}
