package io.github.frankgrobbelaar.kendai.ui.convert

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import io.github.frankgrobbelaar.kendai.MainDispatcherRule
import io.github.frankgrobbelaar.kendai.books.FetchedBooks
import io.github.frankgrobbelaar.kendai.cleanup.Cleaner
import io.github.frankgrobbelaar.kendai.convert.TextEncoding
import io.github.frankgrobbelaar.kendai.convert.windowsLines
import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.jobs.FakeConverter
import io.github.frankgrobbelaar.kendai.jobs.Jobs
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Convert to UTF-8: guessing what a guide was written in, previewing it, and converting it. */
@RunWith(RobolectricTestRunner::class)
class ConvertGuideViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val temporary = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val jobs by lazy {
        Jobs(
            scope,
            temporary.newFolder("jobs"),
            FakeConverter(),
            shelf = { _, _, _, _ -> },
            offline =
                FetchedBooks(
                    temporary.newFolder("offline"),
                    DeviceFileSystem(),
                    allocate = { _, _ -> },
                ),
            cleaner = Cleaner { _, _, _, _, _ -> awaitCancellation() },
        )
    }
    private val screens = mutableListOf<ConvertGuideViewModel>()

    @After
    fun stop() {
        screens.forEach { it.viewModelScope.cancel() }
        scope.cancel()
    }

    private fun screen(name: String, bytes: ByteArray? = null): ConvertGuideViewModel {
        val file = File(temporary.root, name)
        bytes?.let(file::writeBytes)
        val guide = ConvertGuide("fingerprint", file.path, name.substringBeforeLast('.'))
        return ConvertGuideViewModel(guide, jobs, SavedStateHandle()).also { screens += it }
    }

    @Test
    fun `a guide in Shift-JIS is read as Shift-JIS first, and converted as it's chosen`() =
        runTest {
            val text = windowsLines("Starfall Tactics", "ゲームの攻略ガイドです。", "第三章：沈んだ書庫")
            val screen = screen("Walkthrough.txt", text.toByteArray(SHIFT_JIS))

            val first = screen.state.first { it.reading != GuideReading.Opening }.reading
            first as GuideReading.Choosing
            assertEquals(TextEncoding.ShiftJis, first.chosen)
            // From the first line encodings read differently.
            assertEquals(listOf("ゲームの攻略ガイドです。", "第三章：沈んだ書庫", ""), first.preview)

            screen.choose(TextEncoding.Windows1252)
            val chosen = screen.state.value.reading as GuideReading.Choosing
            assertEquals(TextEncoding.Windows1252, chosen.chosen)
            assertEquals("ƒQ", chosen.preview.first().take(2))

            screen.choose(TextEncoding.ShiftJis)
            screen.start()
            screen.state.first { it.started }

            val job = jobs.all.value.single()
            assertEquals(TextEncoding.ShiftJis, job.encoding)
            assertEquals(File(temporary.root, "Walkthrough.txt").path, job.books.single().path)
        }

    @Test
    fun `a guide in English for its first 64 KB is guessed from where its boxes start`() = runTest {
        // A stray nul byte before them is no part of how it's written.
        val contents =
            "\u0000" +
                windowsLines("Contents").repeat(10_000) +
                windowsLines("╔══════════╗", "║  MAPS ║")
        val screen = screen("Guide.txt", contents.toByteArray(charset("IBM437")))

        val reading = screen.state.first { it.reading != GuideReading.Opening }.reading

        reading as GuideReading.Choosing
        assertEquals(TextEncoding.Dos, reading.chosen)
        assertEquals(listOf("╔══════════╗", "║  MAPS ║", ""), reading.preview)
    }

    @Test
    fun `a guide is guessed from 64 KB past its first byte beyond ASCII, however late it comes`() =
        runTest {
            // The guide's first letter beyond ASCII is the last byte of the first 64 KB.
            val heading = windowsLines("Contents").repeat(6552) + windowsLines("Fifteen chars")
            val text = heading + windowsLines("ゲームの攻略ガイドです。", "第三章：沈んだ書庫")
            val screen = screen("Walkthrough.txt", text.toByteArray(SHIFT_JIS))

            val reading = screen.state.first { it.reading != GuideReading.Opening }.reading

            reading as GuideReading.Choosing
            assertEquals(64 * 1024 - 1, heading.length)
            assertEquals(TextEncoding.ShiftJis, reading.chosen)
            assertEquals(listOf("ゲームの攻略ガイドです。", "第三章：沈んだ書庫", ""), reading.preview)
        }

    @Test
    fun `a guide mostly in UTF-8 is read as UTF-8 first, past a nul byte the reader reads past`() =
        runTest {
            // With a quote pasted from Windows.
            val bytes =
                (windowsLines("Notes").repeat(2000) + "Café crème, it").toByteArray() +
                    byteArrayOf(-110) +
                    "s déjà vu.\u0000\r\n".toByteArray()
            val screen = screen("Notes.txt", bytes)

            val reading = screen.state.first { it.reading != GuideReading.Opening }.reading

            reading as GuideReading.Choosing
            assertEquals(TextEncoding.Utf8, reading.chosen)
            assertEquals("Café crème, it’s déjà vu.", reading.preview.first())
        }

    @Test
    fun `a guide in UTF-8 already has nothing to convert, and one that's gone says so`() = runTest {
        val utf8 = screen("Notes.txt", "ゲームの攻略ガイドです。".toByteArray())
        val gone = screen("Gone.txt")

        assertEquals(
            GuideReading.Utf8,
            utf8.state.first { it.reading != GuideReading.Opening }.reading,
        )
        assertEquals(
            GuideReading.Missing,
            gone.state.first { it.reading != GuideReading.Opening }.reading,
        )
    }

    private companion object {
        val SHIFT_JIS = charset("windows-31j")
    }
}
