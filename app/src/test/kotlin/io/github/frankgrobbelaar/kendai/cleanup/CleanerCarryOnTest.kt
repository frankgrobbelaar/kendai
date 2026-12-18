package io.github.frankgrobbelaar.kendai.cleanup

import com.tom_roush.pdfbox.pdmodel.PDDocument
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** A clean-up carried on after it stopped doesn't read again the text it read before. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CleanerCarryOnTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun `a run that carries on doesn't read again the pages an earlier run read`() = runTest {
        val scan = FakePdfPages(List(3) { Pages.text(seed = it) })
        val cleanup =
            Cleanup(Fixes(recognise = true), List(3) { PlannedPage(it) }, languages = listOf("eng"))
        val to = File(folder.root, "clean.pdf")
        val stopped = FakeRecogniser(stopAt = 2)
        val carried = FakeRecogniser()

        // The first run stops as it starts to read its third page.
        val first = runCatching { clean(scan, cleanup, to, stopped) }
        clean(scan, cleanup, to, carried)

        assertTrue(first.isFailure)
        assertEquals(3, stopped.pages.size)
        // The two it read are kept, so only the third is read again.
        assertEquals(1, carried.pages.size)
        PDDocument.load(to).use { document ->
            for (page in document.pages) assertEquals("Kendai", textOn(page).first().text)
        }
        // Whole, the text kept for it goes.
        assertFalse(File(folder.root, "texts").exists())
    }

    private suspend fun clean(scan: PdfPages, cleanup: Cleanup, to: File, engine: TextRecogniser) =
        cleanPages(
            File("scan.pdf"),
            scan,
            cleanup,
            to,
            folder.newFolder(),
            recogniser = { engine },
        ) {}
}
