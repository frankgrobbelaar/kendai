package io.github.frankgrobbelaar.kendai.ui.library

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.TransactionTooLargeException
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.frankgrobbelaar.kendai.books.FetchFailure
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBuild
import org.robolectric.shadows.ShadowToast

/** What the library says of books on their way to another app, and as they're handed over. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class HandingOverTest {
    @get:Rule val compose = createComposeRule()

    private val application = RuntimeEnvironment.getApplication()
    private val nas =
        Server(id = "nas", name = "NAS", kind = Server.Kind.Sftp, host = "nas", port = 22)
    private val done = mutableListOf<String>()

    /** The phone, with Android turning away whatever's started from it. */
    private val refusing =
        object : ContextWrapper(application) {
            // As Android throws it, around the TransactionTooLargeException it was handed.
            @Suppress("TooGenericExceptionThrown")
            override fun startActivity(intent: Intent?) {
                throw RuntimeException("Failure from system", TransactionTooLargeException())
            }
        }

    private fun show(state: Handing) {
        compose.setContent {
            KendaiTheme {
                HandingOver(
                    state = state,
                    onCancel = { done += "closed" },
                    onRetry = { done += "tried again" },
                    onEditServer = { done += "edit ${it.name}" },
                    onHandedOver = { done += "handed over" },
                )
            }
        }
    }

    @Test
    fun `a login refused offers Edit server, as the reader does, which closes the question`() {
        show(Handing.Failed(FetchFailure.LoginRefused, "Kokoro.epub", nas))

        compose
            .onNodeWithText("NAS didn't accept the login. Check the username and password.")
            .assertExists()
        compose.onNodeWithText("Try again").assertDoesNotExist()
        compose.onNodeWithText("Edit server").performClick()

        assertEquals(listOf("closed", "edit NAS"), done)
    }

    @Test
    fun `a server out of reach offers Try again`() {
        show(Handing.Failed(FetchFailure.OutOfReach, "Kokoro.epub", nas))

        compose.onNodeWithText("Edit server").assertDoesNotExist()
        compose.onNodeWithText("Try again").performClick()
        compose.onNodeWithText("Close").performClick()

        assertEquals(listOf("tried again", "closed"), done)
    }

    @Test
    fun `books gone from the phone are said to be left out of what's handed over`() {
        // That's said before the rest are handed over, so it doesn't matter that the provider
        // can't link to this file, outside its folders, nor to any on Windows.
        show(
            Handing.Ready(
                HandOver.Share,
                listOf(Handed(File(application.cacheDir, "Kokoro.epub"), BookFormat.Epub)),
                gone = listOf("Emma", "Botchan"),
            )
        )
        compose.waitUntil(WAIT_MILLIS) { done.isNotEmpty() }

        val said = "Emma and Botchan aren't on the phone any more, so they're left out."
        assertTrue(ShadowToast.showedToast(said))
        assertEquals(listOf("handed over"), done)
    }

    @Test
    fun `with every book gone from the phone, that's said, and nothing's handed over`() {
        show(Handing.Gone(listOf("Emma")))
        compose.waitUntil(WAIT_MILLIS) { done.isNotEmpty() }

        assertEquals("Emma isn't on the phone any more.", ShadowToast.getTextOfLatestToast())
        assertNull(shadowOf(application).nextStartedActivity)
        assertEquals(listOf("handed over"), done)
    }

    @Test
    fun `a share Android turns away, as too big for it, is said plainly`() {
        val files =
            listOf(
                Handed(File("Kokoro.epub"), BookFormat.Epub),
                Handed(File("Emma.pdf"), BookFormat.Pdf),
            )

        share(refusing, files.map { Uri.parse("content://kendai/${it.file.name}") }, files)

        assertEquals(
            "Android couldn't take that many books at once. Try sharing fewer.",
            ShadowToast.getTextOfLatestToast(),
        )
    }

    @Test
    fun `a comic no app opens as its type is opened as the older type comic readers know`() {
        val phone = OneAppPhone(application, opens = "application/x-cbz")
        val akira = Handed(File("Akira.cbz"), BookFormat.Cbz)

        openWith(phone, Uri.parse("content://kendai/Akira.cbz"), akira)

        assertEquals(listOf("application/vnd.comicbook+zip", "application/x-cbz"), phone.asked)
        assertNull(ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun `a comic no app opens either way is said to have no app`() {
        val phone = OneAppPhone(application, opens = "application/epub+zip")
        val akira = Handed(File("Akira.cbr"), BookFormat.Cbr)

        openWith(phone, Uri.parse("content://kendai/Akira.cbr"), akira)

        assertEquals(listOf("application/vnd.comicbook-rar", "application/x-cbr"), phone.asked)
        assertEquals("No app on this phone opens CBR files.", ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun `a book no app opens is asked about once, as only comics have older types`() {
        val phone = OneAppPhone(application, opens = "application/x-cbz")
        val kokoro = Handed(File("Kokoro.epub"), BookFormat.Epub)

        openWith(phone, Uri.parse("content://kendai/Kokoro.epub"), kokoro)

        assertEquals(listOf("application/epub+zip"), phone.asked)
        assertEquals("No app on this phone opens EPUB files.", ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun `a book Android won't hand to another app to open is said plainly`() {
        val kokoro = Handed(File("Kokoro.epub"), BookFormat.Epub)

        openWith(refusing, Uri.parse("content://kendai/Kokoro.epub"), kokoro)

        assertEquals(
            "Kendai can't hand Kokoro.epub to another app.",
            ShadowToast.getTextOfLatestToast(),
        )
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp")
    fun `a tablet says what's on it, or not, as this tablet rather than this phone`() {
        show(Handing.Gone(listOf("Emma")))
        compose.waitUntil(WAIT_MILLIS) { done.isNotEmpty() }

        assertEquals("Emma isn't on the tablet any more.", ShadowToast.getTextOfLatestToast())
        openKokoro()
        assertEquals("No app on this tablet opens EPUB files.", ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun `an e-ink reader says what's on it as this e-reader`() {
        ShadowBuild.setManufacturer("Onyx")

        openKokoro()

        assertEquals(
            "No app on this e-reader opens EPUB files.",
            ShadowToast.getTextOfLatestToast(),
        )
    }

    /** Opens Kokoro, an EPUB, on a device whose one app opens only comics. */
    private fun openKokoro() {
        val phone = OneAppPhone(application, opens = "application/x-cbz")
        val kokoro = Handed(File("Kokoro.epub"), BookFormat.Epub)
        openWith(phone, Uri.parse("content://kendai/Kokoro.epub"), kokoro)
    }

    /** A phone with one app, which opens files of the type it [opens], and the types [asked]. */
    private class OneAppPhone(base: Context, private val opens: String) : ContextWrapper(base) {
        val asked = mutableListOf<String?>()

        override fun startActivity(intent: Intent?) {
            asked += intent?.type
            if (intent?.type != opens) throw ActivityNotFoundException()
        }
    }

    private companion object {
        const val WAIT_MILLIS = 5_000L
    }
}
