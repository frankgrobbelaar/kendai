package io.github.frankgrobbelaar.kendai.ui.reader.pages

import android.speech.tts.TextToSpeech
import androidx.media3.common.Timeline
import io.github.frankgrobbelaar.kendai.books.FakePdf
import io.github.frankgrobbelaar.kendai.books.FakePdf.Companion.SHORT
import io.github.frankgrobbelaar.kendai.books.FakePdf.Companion.line
import io.github.frankgrobbelaar.kendai.books.PdfSearch
import io.github.frankgrobbelaar.kendai.library.ShownBook
import io.github.frankgrobbelaar.kendai.places.PagePlace
import io.github.frankgrobbelaar.kendai.places.toPagePlace
import io.github.frankgrobbelaar.kendai.savedSoon
import io.github.frankgrobbelaar.kendai.speech.ReadAloud
import io.github.frankgrobbelaar.kendai.speech.ReadAloudTrouble
import io.github.frankgrobbelaar.kendai.speech.SpokenPdf
import io.github.frankgrobbelaar.kendai.ui.reader.ReadAloudUi
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowTextToSpeech

// The test scheduler's runCurrent, to let the reader's main thread catch up, and its unconfined
// dispatcher, to be told of each voice as it's marked.
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class PagesReadAloudTest : PagesReadAloudHarness() {
    @Test
    fun `a scanned PDF says which pages have no text to read aloud, until that's put away`() =
        readingTest {
            // A voice for the phone's language, so it's the text that's missing.
            aVoice()
            val scan = FakePdf(List(25) { emptyList() })
            val reader = reader(scan)
            reader.reading()
            val engine = ShadowTextToSpeech.getLastTextToSpeechInstance()

            reader.startReadingAloud()

            val trouble =
                reader.state.first {
                    (it as? PagesUiState.Reading)?.readAloud is ReadAloudUi.CantStart
                }
            assertEquals(
                ReadAloudUi.CantStart(ReadAloudTrouble.NoTextOn(0..19)),
                (trouble as PagesUiState.Reading).readAloud,
            )
            // That's known without starting a speech engine.
            assertSame(engine, ShadowTextToSpeech.getLastTextToSpeechInstance())

            reader.stopReadingAloud()
            runCurrent()
            assertNull(reader.now.readAloud)
        }

    @Test
    fun `a PDF is read aloud from the top of the page being read, the place following it`() =
        readingTest {
            aVoice()
            val reader = reader(garden())
            reader.reading()
            reader.onMove(PagePlace(page = 1, zoom = 2f, x = 0.25f, y = 0.5f), showing = 1..1)
            val marked = voices(reader)

            reader.startReadingAloud()
            readAloudUntil { reader.now.readAloud is ReadAloudUi.On && reader.now.voice != null }

            // The first sentence is marked, and the pages follow it, as they do each after it.
            val first = marked.first()
            assertEquals(1 to 0, first.sentence.page to first.sentence.index)
            assertEquals(1, first.move)
            assertEquals(reader.now.voice?.sentence, reader.now.marked)
            // The volume keys set the voice's volume.
            assertFalse(reader.now.volumeKeysTurnPages)
            // The last sentence is found on its page as reading ends, or soon after.
            readAloudUntil { reader.now.readAloud == null && reader.now.voice?.sentence?.page == 5 }
            assertEquals(
                listOf(
                    "The second page tells of the sage, which grew by the wall.",
                    "The sage grew tall.",
                    "The third page is about the gate and the path to it from the house.",
                    "The painter came at noon and set his easel by the gate.",
                    "He painted until the sun went down.",
                    "Then he went home to his supper.",
                    "The gate closes at six.",
                ),
                said(),
            )
            // Once it's read to the end, the pages show where it ended, which is kept, unmarked, at
            // the top of its page, zoomed in as the reader had it.
            assertEquals(5 to 0, reader.now.voice?.sentence?.let { it.page to it.index })
            assertTrue(checkNotNull(reader.now.voice).move > first.move)
            assertNull(reader.now.marked)
            savedSoon {
                places.of("fingerprint")?.toPagePlace() == PagePlace(page = 5, zoom = 2f, x = 0.25f)
            }
        }

    @Test
    fun `a jump while reading aloud reads on from the top of the page, marked at once`() =
        readingTest {
            aVoice()
            val reader = reader(garden())
            reader.reading()
            reader.startReadingAloud()
            readAloudUntil { reader.now.readAloud is ReadAloudUi.On && reader.now.voice != null }
            val move = checkNotNull(reader.now.voice).move

            reader.jumped(3, null)

            // The mark goes from where the voice was at once, and comes on the page jumped to as
            // soon as its first sentence is found. The pages are there already, so they don't
            // follow it.
            assertNull(reader.now.marked)
            val marked = voices(reader)
            readAloudUntil { reader.now.voice != null }
            val first = marked.first()
            assertEquals(3 to 0, first.sentence.page to first.sentence.index)
            assertEquals(move, first.move)
            // The voice reads the page, each sentence once, and on to the end, where its last
            // sentence is found.
            readAloudUntil { reader.now.readAloud == null && reader.now.voice?.sentence?.page == 5 }
            assertEquals(
                listOf(
                    "The painter came at noon and set his easel by the gate.",
                    "He painted until the sun went down.",
                    "Then he went home to his supper.",
                    "The gate closes at six.",
                ),
                said().dropWhile { !it.startsWith("The painter") },
            )
        }

    @Test
    fun `a search's find picked while reading aloud reads on from its paragraph`() = readingTest {
        aVoice()
        val pdf = garden()
        val reader = reader(pdf)
        reader.reading()
        reader.onMove(PagePlace(page = 1), showing = 1..1)
        reader.startReadingAloud()
        readAloudUntil { reader.now.readAloud is ReadAloudUi.On && reader.now.voice != null }
        val found = PdfSearch(pdf).find("supper").toList().flatMap { it.found }.single()

        reader.jumped(found.page, found)
        val marked = voices(reader)

        readAloudUntil { reader.now.voice != null }
        assertEquals(3 to 1, marked.first().sentence.let { it.page to it.index })
        readAloudUntil { reader.now.readAloud == null }
        assertEquals(
            listOf(
                "He painted until the sun went down.",
                "Then he went home to his supper.",
                "The gate closes at six.",
            ),
            said().takeLast(3),
        )
    }

    @Test
    fun `Back reads on from the sentence the voice was reading where the jump started`() =
        readingTest {
            aVoice()
            val pdf = garden()
            val reader = reader(pdf)
            reader.reading()
            reader.startReadingAloud()
            readAloudUntil { reader.now.readAloud is ReadAloudUi.On && reader.now.voice != null }
            // Paused, the voice stays where it's taken.
            reader.playOrPause()
            readAloudUntil { (reader.now.readAloud as? ReadAloudUi.On)?.speech?.playing == false }
            val found = PdfSearch(pdf).find("supper").toList().flatMap { it.found }.single()
            reader.jumped(found.page, found)
            readAloudUntil { reader.now.voice != null }
            reader.onMove(PagePlace(page = 3), showing = 3..3)
            reader.jumped(0, null)
            readAloudUntil { reader.now.voice?.sentence?.page == 0 }

            assertEquals(PagePlace(page = 3), reader.back())

            // Not the top of the page, but the paragraph the find was in, where the voice was.
            readAloudUntil { reader.now.voice != null }
            assertEquals(3 to 1, reader.now.voice?.sentence?.let { it.page to it.index })
            reader.playOrPause()
            readAloudUntil { "He painted until the sun went down." in said() }
        }

    @Test
    fun `a sentence found for where the voice was before a jump is passed over`() = readingTest {
        aVoice()
        val pdf = garden()
        val reader = reader(pdf)
        reader.reading()
        reader.startReadingAloud()
        readAloudUntil { reader.now.readAloud is ReadAloudUi.On && reader.now.voice != null }
        // Finding where a sentence of the second page is drawn waits, once the page's text has
        // been read for the voice.
        val held = CompletableDeferred<Unit>()
        var waiting = false
        pdf.beforeRead = { page ->
            if (page == 1 && pdf.reads.count { it == 1 } > 1) {
                waiting = true
                held.await()
                waiting = false
            }
        }
        readAloudUntil { waiting }

        reader.jumped(3, null)
        val marked = voices(reader)
        held.complete(Unit)

        readAloudUntil { reader.now.voice != null }
        assertEquals(3, marked.first().sentence.page)
    }

    @Test
    fun `a sentence the voice went to before a jump isn't marked once the jump is made`() =
        readingTest {
            aVoice()
            val pdf = longPage()
            val reader = reader(pdf)
            reader.reading()
            reader.onMove(PagePlace(page = 1), showing = 1..1)
            reader.startReadingAloud()
            readAloudUntil { reader.now.readAloud is ReadAloudUi.On && reader.now.voice != null }
            pause(reader)
            val move = checkNotNull(reader.now.voice).move
            val said = (reader.now.readAloud as ReadAloudUi.On).speech.sentence
            val readsOfTheSecond = pdf.reads.count { it == 1 }

            // Readium's speech reader says where a skip took it only after the jump is made, and
            // that's looked for on its page, the second.
            reader.nextSentence()
            reader.jumped(0, null)
            readAloudUntil {
                (reader.now.readAloud as? ReadAloudUi.On)?.speech?.sentence != said &&
                    reader.now.voice != null &&
                    pdf.reads.count { it == 1 } > readsOfTheSecond
            }

            // The voice reads on from the page jumped to, where the pages are already.
            assertEquals(0 to 0, reader.now.voice?.sentence?.let { it.page to it.index })
            assertEquals(move, reader.now.voice?.move)
        }

    @Test
    fun `a jump made while reading aloud is starting starts it where the reader jumped`() =
        readingTest {
            aVoice()
            val reader = reader(garden())
            reader.reading()
            val marked = voices(reader)

            // Reading aloud is asked to start, and is opening its voice, when the reader jumps.
            reader.startReadingAloud()
            runCurrent()
            assertEquals(ReadAloudUi.Starting, reader.now.readAloud)
            reader.jumped(3, null)

            // It starts on the page jumped to, the pages following it there, and only that page on
            // is read.
            readAloudUntil { reader.now.readAloud == null }
            val first = marked.first()
            assertEquals(
                Triple(3, 0, 1),
                Triple(first.sentence.page, first.sentence.index, first.move),
            )
            assertTrue(marked.all { it.sentence.page >= 3 })
            assertEquals(
                listOf(
                    "The painter came at noon and set his easel by the gate.",
                    "He painted until the sun went down.",
                    "Then he went home to his supper.",
                    "The gate closes at six.",
                ),
                said(),
            )
        }

    @Test
    fun `a PDF read aloud hands Media3 its cover once, on what's read, not each part`() =
        readingTest {
            aVoice()
            val readAloud = ReadAloud(RuntimeEnvironment.getApplication(), settings, this)
            val cover = File(RuntimeEnvironment.getApplication().filesDir, "covers/fingerprint.jpg")
            cover.parentFile?.mkdirs()
            cover.writeBytes("A cover".toByteArray())
            val reader = reader(garden(), readAloud, ShownBook("Kendai tests", cover))
            reader.reading()

            reader.startReadingAloud()
            readAloudUntil { reader.now.readAloud is ReadAloudUi.On }

            // As a picture: Android's media controls can't read the file kendai keeps it in.
            val player = checkNotNull(readAloud.speech.value).player
            assertArrayEquals("A cover".toByteArray(), player.mediaMetadata.artworkData)
            assertNull(player.mediaMetadata.artworkUri)
            // Made once, as Media3 asks for it often, and making it copies the picture.
            assertSame(player.mediaMetadata, player.mediaMetadata)
            // Readium's parts of the book go without: Media3 would keep a copy of it for each.
            val part = player.currentTimeline.getWindow(0, Timeline.Window()).mediaItem
            assertNull(part.mediaMetadata.artworkData)
            assertNull(part.mediaMetadata.artworkUri)
            readAloud.stop()
        }

    @Test
    fun `a PDF read aloud whose cover can't be read is read without one`() = readingTest {
        aVoice()
        val readAloud = ReadAloud(RuntimeEnvironment.getApplication(), settings, this)
        val gone = File(RuntimeEnvironment.getApplication().filesDir, "covers/gone.jpg")
        val reader = reader(garden(), readAloud, ShownBook("Kendai tests", gone))
        reader.reading()

        reader.startReadingAloud()
        readAloudUntil { reader.now.readAloud is ReadAloudUi.On }

        val metadata = checkNotNull(readAloud.speech.value).player.mediaMetadata
        assertNull(metadata.artworkData)
        assertNull(metadata.artworkUri)
        readAloud.stop()
    }

    @Test
    fun `a PDF read aloud is by its author in the notification, as the library has it`() =
        readingTest {
            aVoice()
            val readAloud = ReadAloud(RuntimeEnvironment.getApplication(), settings, this)
            val reader = reader(garden(), readAloud, ShownBook("Kendai tests", cover = null))
            reader.reading()

            reader.startReadingAloud()
            readAloudUntil { reader.now.readAloud is ReadAloudUi.On }

            val metadata = checkNotNull(readAloud.speech.value).player.mediaMetadata
            assertEquals("Kendai tests", metadata.artist)
            readAloud.stop()
        }

    @Test
    fun `a PDF read aloud by no one known is by no one in the notification, rather than null`() =
        readingTest {
            aVoice()
            val readAloud = ReadAloud(RuntimeEnvironment.getApplication(), settings, this)
            // Not in the library's folders, and the PDF read aloud names no author.
            val reader = reader(garden(), readAloud, shown = null)
            reader.reading()

            reader.startReadingAloud()
            readAloudUntil { reader.now.readAloud is ReadAloudUi.On }

            // With none, the phone's media controls can say "null".
            val metadata = checkNotNull(readAloud.speech.value).player.mediaMetadata
            assertEquals("", metadata.artist)
            readAloud.stop()
        }

    @Test
    fun `a PDF starting to be read aloud doesn't once the book read before is stopped meanwhile`() =
        readingTest {
            aVoice()
            val readAloud = ReadAloud(RuntimeEnvironment.getApplication(), settings, this)
            // Another book is being read aloud, paused, as one left in the notification.
            readAloudUntilItReads(readAloud, SpokenPdf(longPage(), "Another PDF", compute()))
            checkNotNull(readAloud.speech.value).playOrPause()
            val reader = reader(garden(), readAloud)
            reader.reading()

            // It's stopped from the notification as Readium's speech reader starts for this PDF,
            // once kendai's engine has listed the voices for each book.
            reader.startReadingAloud()
            readAloudUntilAnEngineWaits(ready = 3)
            readAloud.stop()
            readAloudUntil { reader.now.readAloud != ReadAloudUi.Starting }

            // Nothing reads, nor is a sentence marked or followed.
            assertNull(readAloud.speech.value)
            assertNull(reader.now.readAloud)
            assertNull(reader.now.voice)
        }

    @Test
    fun `a PDF stops starting to be read aloud as soon as the book read before is stopped`() =
        readingTest {
            aVoice()
            val readAloud = ReadAloud(RuntimeEnvironment.getApplication(), settings, this)
            readAloudUntilItReads(readAloud, SpokenPdf(longPage(), "Another PDF", compute()))
            val reader = reader(garden(), readAloud)
            reader.reading()

            // It's stopped from the notification as kendai's engine lists the voices for this PDF,
            // while what was being read is held for it.
            reader.startReadingAloud()
            readAloudUntilAnEngineWaits(ready = 2)
            readAloud.stop()
            testScheduler.runCurrent()

            // The PDF stops saying it's starting at once, and doesn't start once the voices are
            // listed.
            assertNull(reader.now.readAloud)
            readAloudUntil { true }
            assertNull(readAloud.speech.value)
            assertNull(reader.now.readAloud)
        }

    @Test
    fun `a book read aloud falls silent as another starts, which doesn't read once the first is stopped`() =
        readingTest {
            aVoice()
            val readAloud = ReadAloud(RuntimeEnvironment.getApplication(), settings, this)
            readAloudUntilItReads(readAloud, SpokenPdf(longPage(), "A PDF", compute()))
            val other = SpokenPdf(garden(), "Another PDF", compute())
            val start = checkNotNull(other.startAt(0))

            // It's stopped, as from the notification, as kendai's engine lists the voices for the
            // other.
            val starting = async { readAloud.startAt(other.publication, other.readFrom(start)) }
            readAloudUntilAnEngineWaits(ready = 2)
            assertFalse(checkNotNull(readAloud.speech.value).state.value.playing)
            readAloud.stop()
            readAloudUntil { starting.isCompleted }

            // The other doesn't read, though there's no trouble to say.
            assertNull(starting.await())
            assertNull(readAloud.speech.value)
        }

    @Test
    fun `a book that can't be read aloud for want of a speech engine stops the book read before`() =
        readingTest {
            aVoice()
            val readAloud = ReadAloud(RuntimeEnvironment.getApplication(), settings, this)
            readAloudUntilItReads(readAloud, SpokenPdf(longPage(), "A PDF", compute()))
            val other = SpokenPdf(garden(), "Another PDF", compute())
            val start = checkNotNull(other.startAt(0))

            val starting = async { readAloud.startAt(other.publication, other.readFrom(start)) }
            readAloudUntilAnEngineWaits(ready = 2)
            val engine = checkNotNull(ShadowTextToSpeech.getLastTextToSpeechInstance())
            shadowOf(engine).onInitListener.onInit(TextToSpeech.ERROR)
            readAloudUntil { starting.isCompleted }

            assertEquals(ReadAloudTrouble.NoEngine, starting.await())
            assertNull(readAloud.speech.value)
        }

    @Test
    fun `after a jump to the page the voice is on, each sentence it's skipped to is followed`() =
        readingTest {
            aVoice()
            val reader = reader(longPage())
            reader.reading()
            reader.onMove(PagePlace(page = 1), showing = 1..1)
            reader.startReadingAloud()
            readAloudUntil { reader.now.readAloud is ReadAloudUi.On && reader.now.voice != null }
            pause(reader)
            // The voice reads the page again from its top, and is skipped on to its second
            // sentence.
            reader.jumped(1, null)
            readAloudUntil { reader.now.voice?.sentence?.index == 0 }
            reader.nextSentence()
            readAloudUntil { reader.now.voice?.sentence?.index == 1 }
            val move = checkNotNull(reader.now.voice).move

            // Again, from the sentence it was skipped to.
            reader.jumped(1, null)
            readAloudUntil { reader.now.voice?.sentence?.index == 0 }
            reader.nextSentence()
            readAloudUntil { reader.now.voice?.sentence?.index == 1 }

            assertEquals(move + 1, reader.now.voice?.move)
        }

    @Test
    fun `a sentence skipped to from the notification is followed while paused`() = readingTest {
        aVoice()
        val readAloud = ReadAloud(RuntimeEnvironment.getApplication(), settings, this)
        val reader = reader(longPage(), readAloud)
        reader.reading()
        reader.startReadingAloud()
        readAloudUntil { reader.now.readAloud is ReadAloudUi.On && reader.now.voice != null }
        pause(reader)
        val voice = checkNotNull(reader.now.voice)

        // As the notification's next does, or the lock screen's, or a headset's.
        checkNotNull(readAloud.speech.value).player.seekToNext()

        readAloudUntil { reader.now.voice?.sentence != voice.sentence }
        assertEquals(voice.move + 1, reader.now.voice?.move)
    }

    @Test
    fun `sentences skipped to as the reader jumps aren't marked or followed`() = readingTest {
        aVoice()
        val reader = reader(shortPages())
        reader.reading()
        val marked = voices(reader)
        reader.startReadingAloud()
        readAloudUntil { reader.now.readAloud is ReadAloudUi.On && reader.now.voice != null }
        pause(reader)
        val move = checkNotNull(reader.now.voice).move
        val before = marked.size

        // Two skips, each to a page Readium's speech reader hasn't read yet, then a jump, all made
        // before the speech reader makes the skips; then a skip from where it jumped.
        reader.nextSentence()
        reader.nextSentence()
        reader.jumped(6, null)
        readAloudUntil { reader.now.voice?.sentence?.page == 6 }
        reader.nextSentence()
        readAloudUntil { reader.now.voice?.sentence?.page == 7 }

        assertEquals(listOf(6, 7), marked.drop(before).map { it.sentence.page }.distinct())
        assertEquals(move + 1, reader.now.voice?.move)
    }

    @Test
    fun `a sentence skipped back to after a jump while paused is followed to the page before`() =
        readingTest {
            aVoice()
            val reader = reader(shortPages())
            reader.reading()
            reader.startReadingAloud()
            readAloudUntil { reader.now.readAloud is ReadAloudUi.On && reader.now.voice != null }
            pause(reader)
            reader.jumped(6, null)
            readAloudUntil { reader.now.voice?.sentence?.page == 6 }
            val move = checkNotNull(reader.now.voice).move

            reader.previousSentence()

            readAloudUntil { reader.now.voice?.sentence?.page == 5 }
            assertEquals(move + 1, reader.now.voice?.move)
            // Read from there once it plays, not from where the reader jumped.
            val before = said().size
            reader.playOrPause()
            readAloudUntil { reader.now.readAloud == null }
            assertEquals(SHORT_PAGES.drop(5), said().drop(before))
        }

    @Test
    fun `sentences skipped from a headset, then in kendai, after a jump while paused all count`() =
        readingTest {
            aVoice()
            val readAloud = ReadAloud(RuntimeEnvironment.getApplication(), settings, this)
            val reader = reader(shortPages(), readAloud)
            reader.reading()
            reader.startReadingAloud()
            readAloudUntil { reader.now.readAloud is ReadAloudUi.On && reader.now.voice != null }
            pause(reader)
            reader.jumped(1, null)
            readAloudUntil { reader.now.voice?.sentence?.page == 1 }

            // As a headset's next does, twice, before kendai's own.
            val player = checkNotNull(readAloud.speech.value).player
            player.seekToNext()
            player.seekToNext()
            reader.nextSentence()

            readAloudUntil { reader.now.voice?.sentence?.page == 4 }
            val before = said().size
            reader.playOrPause()
            readAloudUntil { reader.now.readAloud == null }
            assertEquals(SHORT_PAGES.drop(4), said().drop(before))
        }

    /** Where a PDF read aloud without a reader works through its text: the test's thread. */
    private fun TestScope.compute() = StandardTestDispatcher(testScheduler)

    /** Starts reading [pdf] aloud with [readAloud], from its start, until it reads. */
    private suspend fun TestScope.readAloudUntilItReads(readAloud: ReadAloud, pdf: SpokenPdf) {
        val start = checkNotNull(pdf.startAt(0))
        val reading = async { readAloud.startAt(pdf.publication, pdf.readFrom(start)) }
        readAloudUntil { reading.isCompleted }
        checkNotNull(readAloud.speech.value)
    }

    /** A PDF of six pages to read aloud, the fifth a picture's, without text. */
    private fun garden() =
        FakePdf(
            listOf(
                listOf(
                    line("The first page begins the story of the garden and", 0),
                    line("its keeper. It is a long story.", 1, right = SHORT),
                ),
                listOf(
                    line("The second page tells of the sage, which grew by the", 0),
                    line("wall. The sage grew tall.", 1, right = SHORT),
                ),
                listOf(
                    line("The third page is about the gate and the path to it", 0),
                    line("from the house.", 1, right = SHORT),
                ),
                listOf(
                    line("The painter came at noon and set his easel by the", 0),
                    line("gate.", 1, right = SHORT),
                    line("He painted until the sun went down. Then he went home to", 2),
                    line("his supper.", 3, right = SHORT),
                ),
                emptyList(),
                listOf(line("The gate closes at six.", 0, right = SHORT)),
            )
        )

    /**
     * A PDF of two pages to read aloud, the second of five short sentences, so the voice can skip
     * through it without reading another page.
     */
    private fun longPage() =
        FakePdf(
            listOf(
                listOf(
                    line("The first page begins the story of the garden and", 0),
                    line("its keeper. It is a long story.", 1, right = SHORT),
                ),
                listOf(
                    line("The sage grew tall. The gate was shut. The path was", 0),
                    line("long. The house was quiet. The painter came.", 1, right = SHORT),
                ),
            )
        )

    /**
     * A PDF of eight pages of a sentence each, down the page, so each sentence the voice goes on to
     * is on the next page.
     */
    private fun shortPages() =
        FakePdf(
            SHORT_PAGES.mapIndexed { page, words ->
                listOf(line(words, row = 10 + page, right = SHORT))
            }
        )

    /**
     * Each voice the reader marks from now on, in order, each as it's marked: Robolectric's speech
     * engine says a sentence at once, so the voice can be sentences on by the time the test looks.
     */
    private fun TestScope.voices(reader: PagesViewModel): List<VoiceAt> {
        val marked = mutableListOf<VoiceAt>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            reader.state
                .mapNotNull { (it as? PagesUiState.Reading)?.voice }
                .distinctUntilChanged()
                .toList(marked)
        }
        return marked
    }
}

/** What [PagesReadAloudTest]'s short pages say: a sentence each, in order. */
private val SHORT_PAGES =
    listOf(
        "The garden was quiet.",
        "The gate was shut.",
        "The path was long.",
        "The house was dark.",
        "The painter came at noon.",
        "He set up his easel.",
        "He painted the lilies.",
        "Then he went home.",
    )
