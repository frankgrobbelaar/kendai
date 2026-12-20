package io.github.frankgrobbelaar.kendai.speech

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.ExperimentalReadiumApi
import org.robolectric.RobolectricTestRunner

/** The sentences read aloud. */
@OptIn(ExperimentalReadiumApi::class)
@RunWith(RobolectricTestRunner::class)
class SentencesTest {
    private fun split(text: String) =
        sentencesIn(language = null).tokenize(text).map(text::substring).map(String::trim)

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
    fun `other sentences end where they did`() {
        assertEquals(
            listOf("It was late.", "Who came?", "Mrs. Hudson did."),
            split("It was late. Who came? Mrs. Hudson did."),
        )
    }
}
