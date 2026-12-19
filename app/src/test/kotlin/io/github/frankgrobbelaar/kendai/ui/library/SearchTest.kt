package io.github.frankgrobbelaar.kendai.ui.library

import io.github.frankgrobbelaar.kendai.library.AuthorEntity
import io.github.frankgrobbelaar.kendai.library.BookEntity
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.LibraryBook
import java.text.Normalizer
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

/** The library's search: what it matches, and in what order. */
class SearchTest {
    private fun book(title: String, author: String = "", series: String = "") =
        LibraryBook(
            BookEntity(
                fingerprint = title,
                title = title,
                author = author,
                series = series,
                seriesIndex = null,
                format = BookFormat.Epub,
                kind = BookFormat.Epub.kind,
                size = 1,
                addedAt = 0,
                hasCover = false,
                excerpt = "",
            ),
            path = "/Books/$title",
            locator = null,
            progression = null,
            readAt = null,
        )

    private val library =
        listOf(
            book("The Hound of the Baskervilles", "Arthur Conan Doyle", "Sherlock Holmes"),
            book("The Adventures of Sherlock Holmes", "Arthur Conan Doyle", "Sherlock Holmes"),
            book("Good Omens", "Terry Pratchett and Neil Gaiman"),
            book("Kokoro", "Natsume Sōseki"),
            book("Émile", "Jean-Jacques Rousseau"),
            book("Volume 10"),
            book("Volume 2"),
        )

    /** Every author of Good Omens, as the authors table keeps them. */
    private val authors =
        listOf(
            AuthorEntity("Good Omens", 0, "Terry Pratchett", "Pratchett, Terry"),
            AuthorEntity("Good Omens", 1, "Neil Gaiman", "Gaiman, Neil"),
        )

    private fun find(words: String, books: List<LibraryBook> = library) =
        SearchIndex(books, authors, files = emptyList()) { item(it) }.find(words).map { it.title }

    private fun item(book: LibraryBook) =
        BookItem(
            fingerprint = book.book.fingerprint,
            path = book.path,
            title = book.book.title,
            author = book.book.author,
            format = book.book.format,
            meta = "",
            cover = null,
            kind = book.book.kind,
            excerpt = "",
            addedAt = 0,
        )

    @Test
    fun `finds books by any part of their title`() {
        assertEquals(listOf("Kokoro"), find("koro"))
        assertEquals(listOf("The Adventures of Sherlock Holmes"), find("adventures"))
    }

    @Test
    fun `finds books by every one of their authors, not only the first`() {
        assertEquals(listOf("Good Omens"), find("gaiman"))
        assertEquals(listOf("Good Omens"), find("pratchett"))
        assertEquals(
            listOf("The Adventures of Sherlock Holmes", "The Hound of the Baskervilles"),
            find("conan doyle"),
        )
    }

    @Test
    fun `finds books by their series, whatever their titles`() {
        assertEquals(
            listOf("The Adventures of Sherlock Holmes", "The Hound of the Baskervilles"),
            find("holmes"),
        )
    }

    @Test
    fun `accents and capitals don't matter, either way round`() {
        assertEquals(listOf("Kokoro"), find("SOSEKI"))
        assertEquals(listOf("Émile"), find("emile"))
        assertEquals(listOf("Émile"), find("ÉMILE"))
        assertEquals(listOf("Kokoro"), find("sōseki"))
    }

    @Test
    fun `every word has to be somewhere in a book, each in any of its details`() {
        assertEquals(listOf("The Hound of the Baskervilles"), find("  hound   DOYLE "))
        assertEquals(emptyList<String>(), find("hound gaiman"))
    }

    @Test
    fun `no words find nothing, and the books found are in the library's order of titles`() {
        assertEquals(emptyList<String>(), find(""))
        assertEquals(emptyList<String>(), find("   "))
        assertEquals(listOf("Volume 2", "Volume 10"), find("volume"))
    }

    @Test
    fun `a book whose authors aren't known yet is found by the author its line shows`() {
        assertEquals(
            listOf("Good Omens"),
            SearchIndex(library, emptyList(), emptyList()) { item(it) }
                .find("gaiman")
                .map { it.title },
        )
    }

    @Test
    fun `apostrophes don't count, either way round, and other punctuation parts words`() {
        val books = listOf(book("Ender’s Game", "Orson Scott Card"), book("Moby-Dick"))

        assertEquals(listOf("Ender’s Game"), find("ender's", books))
        assertEquals(listOf("Ender’s Game"), find("ENDERS", books))
        assertEquals(listOf("Moby-Dick"), find("moby dick", books))
        assertEquals(
            listOf("The Adventures of Sherlock Holmes", "The Hound of the Baskervilles"),
            find("Doyle, Arthur"),
        )
    }

    @Test
    fun `letters are found however Unicode writes them`() {
        val books = listOf(book("Symphony № 5"), book("ΟΔΥΣΣΕΥΣ"))

        assertEquals(listOf("Symphony № 5"), find("no 5", books))
        assertEquals(listOf("ΟΔΥΣΣΕΥΣ"), find("οδυσσευσ", books))
    }

    @Test
    fun `letters Unicode writes whole are found as they're typed without them, either way round`() {
        val books =
            listOf(book("Smørrebrød"), book("Łódź"), book("Đorđe"), book("Straße"), book("Cœur"))

        assertEquals(listOf("Smørrebrød"), find("smorrebrod", books))
        assertEquals(listOf("Łódź"), find("LODZ", books))
        assertEquals(listOf("Đorđe"), find("dorde", books))
        assertEquals(listOf("Straße"), find("strasse", books))
        assertEquals(listOf("Straße"), find("STRASSE", books))
        assertEquals(listOf("Cœur"), find("coeur", books))
        assertEquals(listOf("Smørrebrød"), find("smørrebrød", books))
        assertEquals(listOf("Straße"), find("straße", books))
    }

    @Test
    fun `marks that show nothing inside a word don't count`() {
        val books =
            listOf(
                book("Hyphen\u00adation"),
                book("Zero\u200bwidth"),
                book("\ufeffWord\u2060joined"),
            )

        assertEquals(listOf("Hyphen\u00adation"), find("hyphenation", books))
        assertEquals(listOf("Zero\u200bwidth"), find("zerowidth", books))
        assertEquals(listOf("\ufeffWord\u2060joined"), find("wordjoined", books))
    }

    @Test
    fun `kana keep their marks, which aren't accents`() {
        val books = listOf(book("ガイド"), book("カイト"))

        assertEquals(listOf("ガイド"), find("ガイ", books))
        assertEquals(listOf("カイト"), find("カイ", books))
    }

    @Test
    fun `makes each book's item as the index is made, not for each search`() {
        var made = 0
        val index =
            SearchIndex(library, authors, files = emptyList()) {
                made++
                item(it)
            }
        assertEquals(library.size, made)

        val found = index.find("the").map { it.title }
        index.find("sherlock holmes")
        index.find("", SearchFilters(favourites = true))

        assertEquals(library.size, made)
        assertEquals(
            listOf(
                "The Adventures of Sherlock Holmes",
                "The Hound of the Baskervilles",
            ),
            found,
        )
    }

    /**
     * What a book was searched by before its keys were made in one pass: a regular expression for
     * each step.
     */
    private fun keyByExpressions(text: String): String {
        val spelled =
            mapOf(
                'ø' to "o",
                'ł' to "l",
                'đ' to "d",
                'ð' to "d",
                'ħ' to "h",
                'ŧ' to "t",
                'ı' to "i",
                'ß' to "ss",
                'æ' to "ae",
                'œ' to "oe",
                'þ' to "th",
                'ς' to "σ",
            )
        val plain = Normalizer.normalize(text, Normalizer.Form.NFKD).lowercase(Locale.ROOT)
        val letters = buildString { for (c in plain) append(spelled[c] ?: c) }
        val bare = letters.replace(Regex("[\\u0300-\\u036f]"), "").replace(Regex("['‘’ʼ]"), "")
        return bare.replace(Regex("\\p{P}"), " ").trim().replace(Regex("\\s+"), " ")
    }

    @Test
    fun `a book's keys are what the regular expressions made of it before`() {
        val names =
            listOf(
                "",
                "   ",
                "Kokoro",
                "Natsume Sōseki",
                "ÉMILE",
                "Jean-Jacques Rousseau",
                "  The Hound   of the\tBaskervilles\r\n",
                "Ender’s Game",
                "' a '",
                "a ' b",
                "Moby-Dick; or, The Whale",
                "Doyle, Arthur Conan",
                "Symphony № 5",
                "ΟΔΥΣΣΕΥΣ",
                "Ὀδύσσεια",
                "İstanbul",
                "Straße",
                "Œuvres complètes",
                "Þórr",
                "Łódź",
                "Smørrebrød",
                "Đorđe",
                "ガイド",
                "ﾊﾟﾝ",
                "Ｆｕｌｌ ｗｉｄｔｈ",
                "ﬁnal ﬂight",
                "x² and ½",
                "C++ & Java",
                "“Quoted” «Guillemets» ¿Qué? ¡Hola!",
                "a—b–c (d) [e] {f} g_h i.j k/l\\m #1 @home 100% \$5",
                "émoji 📚 books",
                "𝔄𝔟𝔠",
                "Aegean\uD800\uDD00separator",
                "non-breaking\u00a0and\u3000ideographic\u2009thin spaces",
                "...",
                "--a--",
            )

        for (name in names) assertEquals(name, keyByExpressions(name), searchKeyOf(name))
    }

    @Test
    fun `every kind of space parts words, as one space`() {
        // A line separator and the Ogham space, which the regular expressions left as they were.
        assertEquals("a b c", searchKeyOf("a\u2028b\u1680c"))
    }
}
