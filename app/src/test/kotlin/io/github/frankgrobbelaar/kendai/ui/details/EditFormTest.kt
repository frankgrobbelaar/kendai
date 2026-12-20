package io.github.frankgrobbelaar.kendai.ui.details

import io.github.frankgrobbelaar.kendai.cleanup.NewCover
import io.github.frankgrobbelaar.kendai.cleanup.NewDetails
import io.github.frankgrobbelaar.kendai.cleanup.NewSeries
import io.github.frankgrobbelaar.kendai.files.serverLocation
import io.github.frankgrobbelaar.kendai.library.About
import io.github.frankgrobbelaar.kendai.library.BookEntity
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.BookKind
import io.github.frankgrobbelaar.kendai.library.EditEntity
import io.github.frankgrobbelaar.kendai.library.ShelvedBook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Edit details' form: what it changes in kendai, and what it writes into the books' files. */
class EditFormTest {
    private fun book(
        fingerprint: String,
        title: String,
        format: BookFormat = BookFormat.Epub,
        author: String = "Arthur Conan Doyle",
        series: String = "",
        number: String = "",
        path: String = "/storage/emulated/0/Books/$fingerprint.${format.name.lowercase()}",
        edit: EditEntity? = null,
        authors: List<String> = listOf(author),
    ) =
        EditedBook(
            ShelvedBook(
                BookEntity(
                    fingerprint = fingerprint,
                    title = title,
                    author = author,
                    series = series,
                    seriesIndex = number.toDoubleOrNull(),
                    format = format,
                    kind = format.kind,
                    size = 1,
                    addedAt = 1,
                    hasCover = true,
                    excerpt = "",
                    seriesNumber = number,
                ),
                path,
            ),
            edit,
            authors,
        )

    private fun formOf(vararg books: EditedBook, about: About? = null) =
        EditForm(books.toList(), EditFields.of(books.toList(), about), about = about)

    private val study = book("study", "A Study in Scarlet")
    private val sign = book("sign", "The Sign of the Four", author = "A. C. Doyle")
    private val hound = book("hound", "The Hound of the Baskervilles")

    @Test
    fun `one book's fields start as it's edited so far, and its file says`() {
        val edited =
            book("study", "A Study in Scarlet", edit = EditEntity("study", title = "Study"))

        val fields = EditFields.of(listOf(edited), About("A first case.", "en"))

        assertEquals("Study", fields.title)
        assertEquals("Arthur Conan Doyle", fields.author)
        assertEquals("A first case.", fields.description)
        assertEquals("en", fields.language)
        assertEquals(BookKind.Book, fields.kind)
    }

    @Test
    fun `a field typed is kept in kendai, tidied, unless it's what the file says`() {
        val form = formOf(study)

        val typed =
            form.copy(typed = form.typed.copy(title = "  A Study   in Pink ", series = "Holmes"))
        val edit = typed.editsAfter().single()

        assertEquals("A Study in Pink", edit.title)
        assertEquals("Holmes", edit.series)
        assertEquals(null, edit.author)
        assertTrue(typed.changed)

        val back = form.copy(typed = form.typed.copy(title = "A Study in Scarlet"))
        assertFalse(back.changed)
    }

    @Test
    fun `a field emptied goes back to what the file says`() {
        val edited =
            book(
                "study",
                "A Study in Scarlet",
                edit = EditEntity("study", title = "Study", series = "Holmes"),
            )
        val form = formOf(edited)

        val emptied = form.copy(typed = form.typed.copy(title = "", series = " "))
        val edit = emptied.editsAfter().single()

        assertEquals(null, edit.title)
        assertEquals(null, edit.series)
        assertTrue(emptied.changed)
    }

    @Test
    fun `a series emptied is taken away in kendai, and not written into the file`() {
        val form = formOf(book("study", "A Study in Scarlet", series = "Holmes", number = "1"))

        val emptied = form.copy(typed = form.typed.copy(series = ""))
        val edit = emptied.editsAfter().single()

        assertEquals("", edit.series)
        assertTrue(emptied.changed)
        assertEquals("", edit.seriesNumber)
        // Written into the file, there's nothing of it to write.
        val writing = emptied.copy(typed = emptied.typed.copy(write = true))
        assertTrue(writing.written().isEmpty())
        // Typing the file's series again takes the edit away.
        val retyped = formOf(book("study", "A Study in Scarlet", series = "Holmes", edit = edit))
        assertEquals(
            null,
            retyped
                .copy(typed = retyped.typed.copy(series = "Holmes"))
                .editsAfter()
                .single()
                .series,
        )
    }

    @Test
    fun `several books keep what they differ in, unless something's typed`() {
        val form = formOf(study, sign)

        assertEquals("", form.start.author)
        assertEquals(BookKind.Book, form.start.kind)

        val edits = form.copy(typed = form.typed.copy(series = "Sherlock Holmes")).editsAfter()

        assertEquals(listOf(null, null), edits.map { it.author })
        assertEquals(listOf("Sherlock Holmes", "Sherlock Holmes"), edits.map { it.series })
        assertEquals(listOf(null, null), edits.map { it.seriesNumber })

        val authored = form.copy(typed = form.typed.copy(author = "Arthur Conan Doyle"))
        // The first is by that author already.
        assertEquals(listOf(null, "Arthur Conan Doyle"), authored.editsAfter().map { it.author })
    }

    @Test
    fun `several books in a series are numbered in order from 1, as they're moved`() {
        val form = formOf(study, sign, hound)
        val numbered =
            form.copy(
                typed =
                    form.typed.copy(
                        series = "Holmes",
                        numbered = true,
                        order = listOf("study", "hound", "sign"),
                    )
            )

        assertEquals(listOf(study, hound, sign), numbered.ordered)
        assertEquals(
            mapOf("study" to "1", "sign" to "3", "hound" to "2"),
            numbered.editsAfter().associate { it.fingerprint to it.seriesNumber },
        )

        // Numbering is for a series typed or shared, and only when asked for.
        assertFalse(form.copy(typed = form.typed.copy(numbered = true)).numbered)
    }

    @Test
    fun `a kind chosen for several books changes those of another kind`() {
        val comic = book("watchmen", "Watchmen", BookFormat.Cbz)
        val form = formOf(study, comic)

        assertEquals(null, form.start.kind)
        val edits = form.copy(typed = form.typed.copy(kind = BookKind.Comic)).editsAfter()

        assertEquals(listOf(BookKind.Comic, null), edits.map { it.kind })
    }

    @Test
    fun `a language or description as the file has them is no edit`() {
        val about = About("A first case.", "en")
        val form = formOf(study, about = about)

        val typed =
            form.copy(typed = form.typed.copy(language = "fr", description = "A first case."))
        val edit = typed.editsAfter().single()

        assertEquals("fr", edit.language)
        assertEquals(null, edit.description)
    }

    @Test
    fun `a cover picked is kept by the name it's given, and the own cover lets it go`() {
        val edited =
            book("study", "A Study in Scarlet", edit = EditEntity("study", cover = "study-1"))
        val form = formOf(edited)

        val page = form.copy(typed = form.typed.copy(cover = CoverPick.Page(2)))
        assertEquals("study-2", page.editsAfter(cover = "study-2").single().cover)

        val kept = form.copy(typed = form.typed.copy(title = "Study"))
        assertEquals("study-1", kept.editsAfter().single().cover)

        val own = form.copy(typed = form.typed.copy(cover = CoverPick.Own))
        assertEquals(null, own.editsAfter().single().cover)
    }

    @Test
    fun `the details written are as far as each format has room for them`() {
        val epub = book("epub", "Emma", series = "Austen", number = "1")
        val fb2 = book("fb2", "Persuasion", BookFormat.Fb2)
        val pdf = book("pdf", "Sanditon", BookFormat.Pdf)
        val cbz = book("cbz", "Emma, the comic", BookFormat.Cbz)
        val cbr = book("cbr", "Emma, the other comic", BookFormat.Cbr)
        val server = book("nas", "Lady Susan", path = serverLocation("nas", "/Books/Susan.epub"))
        val form = formOf(epub, fb2, pdf, cbz, cbr, server)

        assertEquals(listOf(epub, fb2, pdf, cbz), form.writable)

        val typed =
            form.copy(
                typed =
                    form.typed.copy(
                        author = "Jane Austen",
                        series = "Austen",
                        numbered = true,
                        order = listOf("cbz", "epub", "fb2", "pdf", "cbr", "nas"),
                    )
            )
        val written = typed.written()

        assertEquals(
            NewDetails(
                author = "Jane Austen",
                series = NewSeries(number = "2"),
                others = emptyList(),
            ),
            written["epub"],
        )
        assertEquals(
            NewDetails(
                author = "Jane Austen",
                series = NewSeries("Austen", "3"),
                others = emptyList(),
            ),
            written["fb2"],
        )
        // A PDF has no place for a series.
        assertEquals(NewDetails(author = "Jane Austen"), written["pdf"])
        assertEquals(
            NewDetails(author = "Jane Austen", series = NewSeries("Austen", "1")),
            written["cbz"],
        )
        assertEquals(setOf("epub", "fb2", "pdf", "cbz"), written.keys)
    }

    @Test
    fun `every author is edited at once, and written as each format names them`() {
        val authors = listOf("Boulet", "Pénélope Bagieu")
        val epub = book("epub", "Page blanche", authors = authors)
        val pdf = book("pdf", "Page blanche", BookFormat.Pdf, authors = authors)
        val cbz = book("cbz", "Page blanche", BookFormat.Cbz, authors = authors)
        assertEquals("Boulet, Pénélope Bagieu", formOf(epub).typed.author)

        fun edited(book: EditedBook, typed: String): Pair<String?, NewDetails?> {
            val form = formOf(book)
            val now = form.copy(typed = form.typed.copy(author = typed))
            return now.editsAfter().single().author to now.written()[book.fingerprint]
        }

        // One name is one author: the other goes.
        assertEquals(
            "Boulet Testauthor" to NewDetails(author = "Boulet Testauthor", others = emptyList()),
            edited(epub, "Boulet Testauthor"),
        )
        assertEquals(
            "Boulet, Pénélope Bagieu, Fabien Vehlmann" to
                NewDetails(
                    author = "Boulet",
                    others = listOf("Pénélope Bagieu", "Fabien Vehlmann"),
                ),
            edited(epub, "Boulet,Pénélope  Bagieu, Fabien Vehlmann"),
        )
        assertEquals(
            "Boulet, Fabien Vehlmann" to NewDetails(author = "Boulet; Fabien Vehlmann"),
            edited(pdf, "Boulet, Fabien Vehlmann"),
        )
        assertEquals(
            "Boulet, Fabien Vehlmann" to NewDetails(author = "Boulet, Fabien Vehlmann"),
            edited(cbz, "Boulet, Fabien Vehlmann"),
        )
        // As the file names them, however they're spaced, they're no edit.
        assertEquals(null to null, edited(epub, "Boulet ,Pénélope Bagieu"))
    }

    @Test
    fun `a number is written only as its format writes numbers`() {
        val epub = book("epub", "Emma")
        val fb2 = book("fb2", "Persuasion", BookFormat.Fb2)
        val cbz = book("cbz", "Emma, the comic", BookFormat.Cbz)

        fun written(book: EditedBook, number: String): NewSeries? {
            val form = formOf(book)
            return form
                .copy(typed = form.typed.copy(series = "Austen", number = number))
                .written()
                .getValue(book.fingerprint)
                .series
        }

        assertEquals(NewSeries("Austen", "2.5"), written(epub, "2,5"))
        assertEquals(NewSeries("Austen"), written(epub, "1A"))
        assertEquals(NewSeries("Austen"), written(fb2, "2.5"))
        assertEquals(NewSeries("Austen", "1A"), written(cbz, "1A"))
    }

    @Test
    fun `a cover is written as each format takes one`() {
        val epub = book("epub", "Emma")
        val cbz = book("cbz", "Emma, the comic", BookFormat.Cbz)

        fun written(book: EditedBook, cover: CoverPick): NewCover? {
            val form = formOf(book)
            return form
                .copy(typed = form.typed.copy(cover = cover))
                .written()[book.fingerprint]
                ?.cover
        }

        assertEquals(
            NewCover.Picture("/cache/cover.jpg"),
            written(epub, CoverPick.Picture("/cache/cover.jpg")),
        )
        assertEquals(null, written(epub, CoverPick.Page(3)))
        assertEquals(NewCover.Page(3), written(cbz, CoverPick.Page(3)))
        assertEquals(null, written(cbz, CoverPick.Picture("/cache/cover.jpg")))
    }

    @Test
    fun `a cover kept in kendai as it was picked is written once writing is on`() {
        fun writing(book: EditedBook): EditForm {
            val form = formOf(book)
            return form.copy(typed = form.typed.copy(write = true))
        }
        val picked = "/covers/study-1.picked"
        val study =
            book("study", "A Study in Scarlet", edit = EditEntity("study", cover = "study-1"))
        val comic = book("cbz", "Emma", BookFormat.Cbz, edit = EditEntity("cbz", cover = "cbz-1"))

        assertFalse(formOf(study.copy(picked = picked)).changed)
        assertTrue(writing(study.copy(picked = picked)).changed)
        assertEquals(
            mapOf("study" to NewDetails(cover = NewCover.Picture(picked))),
            writing(study.copy(picked = picked)).written(),
        )
        // One kept from a page, or before pictures were kept as picked, can't be; nor a picture
        // into a comic, whose cover is one of its pages.
        assertEquals(emptyMap<String, NewDetails>(), writing(study).written())
        assertEquals(emptyMap<String, NewDetails>(), writing(comic.copy(picked = picked)).written())
    }

    @Test
    fun `details edited in kendai before are written once writing is on`() {
        val edited =
            book("study", "A Study in Scarlet", edit = EditEntity("study", title = "Study"))
        val form = formOf(edited)

        assertFalse(form.changed)
        val writing = form.copy(typed = form.typed.copy(write = true))

        assertTrue(writing.changed)
        assertEquals(mapOf("study" to NewDetails(title = "Study")), writing.written())
    }

    @Test
    fun `a book's pages can be its cover if it's a PDF or a comic on the device`() {
        assertTrue(formOf(book("pdf", "Manual", BookFormat.Pdf)).pagesOffered)
        assertTrue(formOf(book("cbr", "Watchmen", BookFormat.Cbr)).pagesOffered)
        assertFalse(formOf(study).pagesOffered)
        assertFalse(
            formOf(book("cbz", "Watchmen", BookFormat.Cbz), book("pdf", "Manual", BookFormat.Pdf))
                .pagesOffered
        )
        val onServer =
            book("nas", "Manual", BookFormat.Pdf, path = serverLocation("nas", "/Manual.pdf"))
        assertFalse(formOf(onServer).pagesOffered)
    }
}
