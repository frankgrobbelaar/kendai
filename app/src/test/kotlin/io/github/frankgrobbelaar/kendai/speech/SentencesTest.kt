package io.github.frankgrobbelaar.kendai.speech

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.util.Language
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The sentences read aloud. */
@OptIn(ExperimentalReadiumApi::class)
@RunWith(RobolectricTestRunner::class)
class SentencesTest {
    private fun split(text: String, language: Language? = Language("en")) =
        sentencesIn(language).tokenize(text).map(text::substring).map(String::trim)

    @Test
    fun `a title's full stop doesn't end a sentence`() {
        assertEquals(
            listOf("\"Mr. Holmes is in,\" said Dr. Watson.", "He sat down."),
            split("\"Mr. Holmes is in,\" said Dr. Watson. He sat down."),
        )
    }

    @Test
    fun `titles in a row, or at the end, or in lower case, are as they were`() {
        assertEquals(listOf("Mr. and Mrs. Smith came."), split("Mr. and Mrs. Smith came."))
        assertEquals(listOf("He met Dr."), split("He met Dr."))
        assertEquals(listOf("It was Andr.", "Then it ended."), split("It was Andr. Then it ended."))
        assertEquals(
            listOf("Latency was 50 ms.", "The next test ran."),
            split("Latency was 50 ms. The next test ran."),
        )
    }

    @Test
    fun `other languages' titles, and saints' and streets' St, don't end a sentence`() {
        assertEquals(
            listOf("M. Poirot entra.", "Il s'assit."),
            split("M. Poirot entra. Il s'assit."),
        )
        assertEquals(listOf("Sr. Silva chegou."), split("Sr. Silva chegou."))
        assertEquals(listOf("Hr. Müller kam."), split("Hr. Müller kam."))
        assertEquals(
            listOf("They sailed to St. Helena.", "It was far."),
            split("They sailed to St. Helena. It was far."),
        )
    }

    @Test
    fun `an initial doesn't end a sentence, but the last letter of one written with stops can`() {
        assertEquals(
            listOf("J. R. R. Tolkien wrote it.", "He taught."),
            split("J. R. R. Tolkien wrote it. He taught."),
        )
        assertEquals(
            listOf("She moved to the U.S.", "Then she wrote."),
            split("She moved to the U.S. Then she wrote."),
        )
    }

    @Test
    fun `a title or an initial before a word sentences start with ends its sentence`() {
        assertEquals(listOf("Press A.", "Then press B."), split("Press A. Then press B."))
        assertEquals(
            listOf("Hold L.", "Then press A.", "Then B."),
            split("Hold L. Then press A. Then B."),
        )
        assertEquals(listOf("We chose Plan B.", "It worked."), split("We chose Plan B. It worked."))
        assertEquals(listOf("It failed.", "We chose Plan B."), split("It failed. We chose Plan B."))
        assertEquals(
            listOf("It ended World War I.", "The peace was short."),
            split("It ended World War I. The peace was short."),
        )
        assertEquals(
            listOf("He lived on Baker St.", "It rained."),
            split("He lived on Baker St. It rained."),
        )
        assertEquals(listOf("We chose Plan B.", "I agreed."), split("We chose Plan B. I agreed."))
        assertEquals(listOf("Press B.", "A menu opens."), split("Press B. A menu opens."))
        // An initial, though "I" starts sentences too.
        assertEquals(listOf("J. I. Rodale wrote it."), split("J. I. Rodale wrote it."))
    }

    @Test
    fun `a title before a word sentences start with goes on, as a name, a capitalised word after`() {
        assertEquals(listOf("Dr. He Jiankui said it."), split("Dr. He Jiankui said it."))
        assertEquals(listOf("Mr. And Mrs. Smith came."), split("Mr. And Mrs. Smith came."))
        assertEquals(
            listOf("He lived on Baker St.", "It rained."),
            split("He lived on Baker St. It rained."),
        )
        // Only after a title: an initial is a letter, as one to press is.
        assertEquals(listOf("Press A.", "Then Press B."), split("Press A. Then Press B."))
    }

    @Test
    @Config(qualifiers = "de")
    fun `a text without a language is split as the phone's language is`() {
        assertEquals(
            listOf("Er drückte A.", "Dann drückte er B."),
            split("Er drückte A. Dann drückte er B.", language = null),
        )
    }

    @Test
    fun `the words sentences start with are the language's`() {
        val text = "Er drückte A. Dann drückte er B."
        val german = sentencesIn(Language("de")).tokenize(text).map(text::substring)

        assertEquals(listOf("Er drückte A.", "Dann drückte er B."), german.map(String::trim))
        assertEquals(listOf(text), split(text))
    }

    @Test
    fun `other sentences end where they did`() {
        assertEquals(
            listOf("It was late.", "Who came?", "Mrs. Hudson did."),
            split("It was late. Who came? Mrs. Hudson did."),
        )
    }
}
