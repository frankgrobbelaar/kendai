package io.github.frankgrobbelaar.kendai.ui.reader.pages

import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import io.github.frankgrobbelaar.kendai.books.FakePdf
import io.github.frankgrobbelaar.kendai.books.FakePdf.Companion.SHORT
import io.github.frankgrobbelaar.kendai.books.FakePdf.Companion.line
import io.github.frankgrobbelaar.kendai.convert.PdfLine
import io.github.frankgrobbelaar.kendai.places.PagePlace
import io.github.frankgrobbelaar.kendai.speech.ReadAloud
import io.github.frankgrobbelaar.kendai.speech.ReadAloudTrouble
import io.github.frankgrobbelaar.kendai.ui.reader.ReadAloudUi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLog
import org.robolectric.shadows.ShadowTextToSpeech

/**
 * How reading a PDF aloud ends: at pages without text, at the PDF's end, stopped from outside
 * kendai, or with the voice failing on the last sentence.
 */
// The test scheduler's runCurrent, to let the reader's main thread catch up.
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class PagesReadAloudEndTest : PagesReadAloudHarness() {
    @Test
    fun `reading aloud on into 20 pages without text stops, saying after which page`() =
        readingTest {
            aVoice()
            val reader = reader(photographs())
            reader.reading()

            reader.startReadingAloud()

            readAloudUntil { reader.now.readAloud is ReadAloudUi.CantStart }
            assertEquals(
                ReadAloudUi.CantStart(ReadAloudTrouble.NoTextAfter(page = 0)),
                reader.now.readAloud,
            )
            assertEquals(listOf("The photographs follow."), said())
        }

    @Test
    fun `reading aloud on into pages without text, then over 200 more, stops saying where`() =
        readingTest {
            aVoice()
            val photos = FakePdf(listOf(photographsFollow) + List(221) { emptyList() })
            val reader = reader(photos)
            reader.reading()

            reader.startReadingAloud()

            readAloudUntil { reader.now.readAloud is ReadAloudUi.CantStart }
            assertEquals(
                ReadAloudUi.CantStart(ReadAloudTrouble.NoTextAfter(page = 0)),
                reader.now.readAloud,
            )
            // The pages after the 20 without text reading looked through aren't looked through
            // for text: there are pages after them either way.
            assertEquals(20, photos.reads.max())
        }

    @Test
    fun `reading aloud on into pages without text to the end of a PDF ends there quietly`() =
        readingTest {
            aVoice()
            val readAloud = ReadAloud(RuntimeEnvironment.getApplication(), settings, this)
            // After the 20 pages without text reading looks through, 200 more to the end.
            val photos = FakePdf(listOf(photographsFollow) + List(220) { emptyList() })
            val reader = reader(photos, readAloud)
            reader.reading()

            reader.startReadingAloud()
            readAloudUntil { said().isNotEmpty() && readAloud.speech.value == null }
            runCurrent()

            assertNull(reader.now.readAloud)
            // Those were looked through for text, to the PDF's last page.
            assertTrue(220 in photos.reads)
        }

    @Test
    fun `reading aloud on into pages without text, then plates, ends there quietly`() =
        readingTest {
            aVoice()
            val readAloud = ReadAloud(RuntimeEnvironment.getApplication(), settings, this)
            // After the 20 pages without text reading looks through, plates: pictures, each only
            // saying its page's number, which isn't read.
            val plates = List(10) { listOf(line("${it + 22}", 0, right = SHORT)) }
            val photos = FakePdf(listOf(photographsFollow) + List(20) { emptyList() } + plates)
            val reader = reader(photos, readAloud)
            reader.reading()

            reader.startReadingAloud()
            readAloudUntil { said().isNotEmpty() && readAloud.speech.value == null }
            runCurrent()

            assertNull(reader.now.readAloud)
            assertTrue(30 in photos.reads)
        }

    @Test
    fun `reading aloud started again while text is looked for after where it stopped starts`() =
        readingTest {
            aVoice()
            val held = CompletableDeferred<Unit>()
            val photos = photographs()
            val reader = lookingForText(held, photos)

            reader.startReadingAloud()
            runCurrent()
            held.complete(Unit)
            settle()

            // The look stopped there. The voice is opening still, and then reads.
            assertEquals(22, photos.reads.max())
            assertEquals(ReadAloudUi.Starting, reader.now.readAloud)
            readAloudUntil { said().size == 2 }
        }

    @Test
    fun `a jump while text is looked for after where reading aloud stopped stops the look`() =
        readingTest {
            aVoice()
            val held = CompletableDeferred<Unit>()
            val photos = photographs()
            val reader = lookingForText(held, photos)

            reader.jumped(26, null)
            runCurrent()
            held.complete(Unit)
            settle()

            // The reader has gone on from where it stopped, so that isn't said.
            assertEquals(22, photos.reads.max())
            assertNull(reader.now.readAloud)
        }

    @Test
    fun `pages without text where reading aloud starts again aren't said to follow the end`() =
        readingTest {
            aVoice()
            val held = CompletableDeferred<Unit>()
            val reader = lookingForText(held)

            reader.onMove(PagePlace(page = 1), showing = 1..1)
            reader.startReadingAloud()
            runCurrent()
            held.complete(Unit)
            settle()

            assertEquals(
                ReadAloudUi.CantStart(ReadAloudTrouble.NoTextOn(1..20)),
                reader.now.readAloud,
            )
        }

    @Test
    fun `a look for text after pages without text that fails says nothing, but how in the log`() =
        readingTest {
            aVoice()
            val readAloud = ReadAloud(RuntimeEnvironment.getApplication(), settings, this)
            val photos = photographs()
            photos.beforeRead = { if (it == 22) throw IllegalStateException("The end.") }
            val reader = reader(photos, readAloud)
            reader.reading()

            reader.startReadingAloud()
            readAloudUntil { 22 in photos.reads && readAloud.speech.value == null }
            runCurrent()

            assertNull(reader.now.readAloud)
            // Only what went wrong: what it says can hold the page's text.
            val warning = ShadowLog.getLogsForTag("PagesViewModel").single()
            assertTrue(IllegalStateException::class.java.name in warning.msg)
            assertFalse("The end." in warning.msg)
            assertNull(warning.throwable)
        }

    @Test
    fun `reading aloud stopped from outside kendai before pages without text says nothing`() =
        readingTest {
            aVoice()
            val readAloud = ReadAloud(RuntimeEnvironment.getApplication(), settings, this)
            val reader = reader(photographs(first = fiveSentences()), readAloud)
            reader.reading()
            reader.startReadingAloud()
            readAloudUntil { reader.now.readAloud is ReadAloudUi.On && reader.now.voice != null }
            pause(reader)
            // To the last sentence before the pages without text, by when Readium's speech reader
            // has read on to them, and given up.
            repeat(4 - checkNotNull(reader.now.voice).sentence.index) { reader.nextSentence() }
            readAloudUntil { reader.now.voice?.sentence?.index == 4 }

            // As a stop from the notification, the lock screen or a headset does.
            readAloud.stop()
            runCurrent()

            assertNull(reader.now.readAloud)
        }

    @Test
    fun `reading a PDF aloud stopped from outside kendai stops reading its pages ahead`() =
        readingTest {
            aVoice()
            val readAloud = ReadAloud(RuntimeEnvironment.getApplication(), settings, this)
            // Ten pages to a part: the second part's are read ahead as the voice reads the first's,
            // and wait at its 16th page, as the speech reader does if it gets there first.
            val pdf = FakePdf(listOf(fiveSentences()) + List(999) { emptyList() })
            val held = CompletableDeferred<Unit>()
            pdf.beforeRead = { if (it == 15) held.await() }
            val reader = reader(pdf, readAloud)
            reader.reading()
            reader.startReadingAloud()
            readAloudUntil { reader.now.readAloud is ReadAloudUi.On && 15 in pdf.reads }

            readAloud.stop()
            runCurrent()
            held.complete(Unit)

            settle()
            assertEquals(15, pdf.reads.max())
        }

    @Test
    fun `reading aloud stopped from the notification as a jump finds where to read on stays stopped`() =
        readingTest {
            aVoice()
            val readAloud = ReadAloud(RuntimeEnvironment.getApplication(), settings, this)
            val pdf = FakePdf(List(5) { fiveSentences() })
            val reader = reader(pdf, readAloud)
            reader.reading()
            reader.startReadingAloud()
            readAloudUntil { reader.now.readAloud is ReadAloudUi.On && reader.now.voice != null }

            // Stopped while the jump waits for PDFium to read the page it lands on.
            val reading = CompletableDeferred<Unit>()
            val read = CompletableDeferred<Unit>()
            pdf.beforeRead = { page ->
                if (page == 3) {
                    reading.complete(Unit)
                    read.await()
                }
            }
            reader.jumped(3, null)
            readAloudUntil { reading.isCompleted }
            val saying = said()
            readAloud.stop()
            runCurrent()
            read.complete(Unit)
            settle()

            // The voice isn't sent on from there.
            assertNull(readAloud.speech.value)
            assertNull(reader.now.voice)
            assertNull(reader.now.readAloud)
            assertEquals(saying, said())
        }

    @Test
    fun `a voice failing on the last sentence says so, and reads it again on Play`() = readingTest {
        aVoice()
        val reader = reader(FakePdf(listOf(fiveSentences())))
        reader.reading()

        failOnTheLastSentence(reader)

        val failed = (reader.now.readAloud as? ReadAloudUi.On)?.speech
        assertEquals(true, failed?.failed)
        assertEquals(false, failed?.playing)
        val before = said().size
        reader.playOrPause()
        readAloudUntil { reader.now.readAloud == null }
        assertEquals(listOf("The photographs follow."), said().drop(before))
    }

    @Test
    fun `after a voice fails on the last sentence, a jump reads on from where it lands`() =
        readingTest {
            aVoice()
            val garden = listOf(line("The garden was quiet.", 0, right = SHORT))
            val reader = reader(FakePdf(listOf(garden, fiveSentences())))
            reader.reading()
            failOnTheLastSentence(reader)
            val before = said().size

            reader.jumped(0, null)

            readAloudUntil { reader.now.readAloud == null }
            assertEquals(
                listOf(
                    "The garden was quiet.",
                    "The sage grew tall.",
                    "The gate was shut.",
                    "The path was long.",
                    "The house was quiet.",
                    "The photographs follow.",
                ),
                said().drop(before),
            )
        }

    @Test
    fun `after a voice fails on the last sentence and is paused, a jump waits there for Play`() =
        readingTest {
            aVoice()
            val readAloud = ReadAloud(RuntimeEnvironment.getApplication(), settings, this)
            val garden = listOf(line("The garden was quiet.", 0, right = SHORT))
            val reader = reader(FakePdf(listOf(garden, fiveSentences())), readAloud)
            reader.reading()
            failOnTheLastSentence(reader)
            // As headphones unplugged, a call, the sleep timer or a headset's pause does.
            checkNotNull(readAloud.speech.value).player.pause()
            runCurrent()
            val before = said().size

            reader.jumped(0, null)
            settle()

            // The speech reader is sent there, but waits, paused, until it's played, and then
            // reads from there.
            assertEquals(false, (reader.now.readAloud as? ReadAloudUi.On)?.speech?.playing)
            assertEquals(before, said().size)
            reader.playOrPause()
            readAloudUntil { reader.now.readAloud == null }
            assertEquals("The garden was quiet.", said().getOrNull(before))
        }

    @Test
    fun `after a voice fails on the last sentence, Play from outside kendai shows it plays`() =
        readingTest {
            aVoice()
            val readAloud = ReadAloud(RuntimeEnvironment.getApplication(), settings, this)
            val reader = reader(FakePdf(listOf(fiveSentences())), readAloud)
            reader.reading()
            failOnTheLastSentence(reader)

            // As the notification's Play does, or the lock screen's, or a headset's.
            checkNotNull(readAloud.speech.value).player.play()
            runCurrent()

            val speech = (reader.now.readAloud as? ReadAloudUi.On)?.speech
            assertEquals(true to false, speech?.playing to speech?.failed)
            readAloudUntil { reader.now.readAloud == null }
        }

    /** A page that says "The photographs follow.". */
    private val photographsFollow = listOf(line("The photographs follow.", 0, right = SHORT))

    /**
     * A PDF of [first], a page of text, then 25 pages without, as a book's photographs, then a page
     * of text again.
     */
    private fun photographs(first: List<PdfLine> = photographsFollow) =
        FakePdf(
            listOf(first) +
                List(25) { emptyList() } +
                listOf(listOf(line("The end.", 0, right = SHORT)))
        )

    /**
     * A reader of [photos], as [photographs] makes, whose voice has read on into the pages without
     * text, and stopped, and which is looking for text after them: at the 23rd page, which only
     * that reads, it waits for [held].
     */
    private suspend fun TestScope.lookingForText(
        held: CompletableDeferred<Unit>,
        photos: FakePdf = photographs(),
    ): PagesViewModel {
        photos.beforeRead = { if (it == 22) held.await() }
        val reader = reader(photos)
        reader.reading()
        reader.startReadingAloud()
        readAloudUntil { 22 in photos.reads }
        return reader
    }

    /**
     * Reads [reader]'s PDF aloud until the speech engine fails on its last sentence, "The
     * photographs follow.", or reading aloud ends.
     */
    private fun TestScope.failOnTheLastSentence(reader: PagesViewModel) {
        reader.startReadingAloud()
        readAloudUntil { reader.now.readAloud is ReadAloudUi.On && reader.now.voice != null }
        pause(reader)
        failOnce("The photographs follow.")
        reader.playOrPause()
        readAloudUntil {
            val speech = (reader.now.readAloud as? ReadAloudUi.On)?.speech
            speech?.failed == true || reader.now.readAloud == null
        }
    }

    /**
     * Lets read-aloud go on, on the test's thread and the main thread, as far as it would if it
     * hadn't stopped: nothing it does then can be waited for. A speech engine started meanwhile
     * isn't told it's ready, so it's still starting after, and Readium reads nothing for it.
     */
    private fun TestScope.settle() {
        repeat(SETTLE_STEPS) {
            testScheduler.runCurrent()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    /** A page of five sentences, the last "The photographs follow.". */
    private fun fiveSentences() =
        listOf(
            line("The sage grew tall. The gate was shut. The path was", 0),
            line("long. The house was quiet. The photographs follow.", 1, SHORT),
        )

    /** Makes the speech engine fail, once, as it says [sentence]. */
    private fun failOnce(sentence: String) {
        val engine = checkNotNull(ShadowTextToSpeech.getLastTextToSpeechInstance())
        val readium = shadowOf(engine).utteranceProgressListener
        var failing = true
        engine.setOnUtteranceProgressListener(
            object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = readium.onStart(utteranceId)

                override fun onDone(utteranceId: String?) {
                    if (failing && sentence in shadowOf(engine).spokenTextList.last()) {
                        failing = false
                        readium.onError(utteranceId, TextToSpeech.ERROR_SYNTHESIS)
                    } else {
                        readium.onDone(utteranceId)
                    }
                }

                @Deprecated("As Android's")
                override fun onError(utteranceId: String?) =
                    readium.onError(utteranceId, TextToSpeech.ERROR)
            }
        )
    }

    private companion object {
        /** As many of read-aloud's steps as reading pages would go on for ([settle]). */
        const val SETTLE_STEPS = 10
    }
}
