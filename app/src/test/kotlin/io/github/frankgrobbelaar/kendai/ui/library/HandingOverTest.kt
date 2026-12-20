package io.github.frankgrobbelaar.kendai.ui.library

import android.content.ComponentName
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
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

    /** What's started from [phone]. */
    private val started = mutableListOf<Intent>()

    /** The phone, as kendai's screen hands books over from it, keeping what's started. */
    private val phone =
        object : ContextWrapper(application) {
            override fun startActivity(intent: Intent?) {
                started += checkNotNull(intent)
            }
        }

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
    fun `Open with offers the apps that open a book in Android's chooser, every time`() {
        installApp(opens = "application/epub+zip")
        val kokoro = Handed(File("Kokoro.epub"), BookFormat.Epub)
        val link = Uri.parse("content://kendai/Kokoro.epub")

        openWith(phone, link, kokoro)

        val chooser = started.single()
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        assertEquals("Open with", chooser.getCharSequenceExtra(Intent.EXTRA_TITLE))
        val view = viewIn(chooser)
        assertEquals(Intent.ACTION_VIEW, view.action)
        assertEquals(link, view.data)
        assertEquals("application/epub+zip", view.type)
        assertTrue(readsOnly(view))
        assertEquals(emptyList<Intent>(), alternatesIn(chooser))
        assertNull(ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun `a comic is offered to the apps that open it as its type, and as the older type`() {
        installApp(opens = "application/vnd.comicbook+zip")
        installApp(opens = "application/x-cbz", called = "Older")
        val akira = Handed(File("Akira.cbz"), BookFormat.Cbz)
        val link = Uri.parse("content://kendai/Akira.cbz")

        openWith(phone, link, akira)

        val chooser = started.single()
        assertEquals("application/vnd.comicbook+zip", viewIn(chooser).type)
        val older = alternatesIn(chooser)
        assertEquals(listOf("application/x-cbz"), older.map { it.type })
        // The app chosen may read the comic, as by its own type, and no more.
        assertEquals(listOf(link), older.map { it.data })
        assertTrue(older.all(::readsOnly))
    }

    @Test
    fun `a comic only the older type's apps open is offered to them as that`() {
        installApp(opens = "application/x-cbz")
        val akira = Handed(File("Akira.cbz"), BookFormat.Cbz)

        openWith(phone, Uri.parse("content://kendai/Akira.cbz"), akira)

        val chooser = started.single()
        assertEquals("application/x-cbz", viewIn(chooser).type)
        assertEquals(emptyList<String>(), alternatesIn(chooser))
    }

    @Test
    fun `a comic no app opens either way is said to have no app`() {
        installApp(opens = "application/epub+zip")
        val akira = Handed(File("Akira.cbr"), BookFormat.Cbr)

        openWith(phone, Uri.parse("content://kendai/Akira.cbr"), akira)

        assertEquals(emptyList<Intent>(), started)
        assertEquals("No app on this phone opens CBR files.", ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun `a book no app opens is said to have no app, as only comics have older types`() {
        installApp(opens = "application/x-cbz")
        val kokoro = Handed(File("Kokoro.epub"), BookFormat.Epub)

        openWith(phone, Uri.parse("content://kendai/Kokoro.epub"), kokoro)

        assertEquals(emptyList<Intent>(), started)
        assertEquals("No app on this phone opens EPUB files.", ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun `a book Android won't hand to another app to open is said plainly`() {
        installApp(opens = "application/epub+zip")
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
        installApp(opens = "application/x-cbz")
        val kokoro = Handed(File("Kokoro.epub"), BookFormat.Epub)
        openWith(phone, Uri.parse("content://kendai/Kokoro.epub"), kokoro)
    }

    /** Puts an app [called] so on the device, which opens files of the type it [opens]. */
    private fun installApp(opens: String, called: String = "Reader") {
        val app = ComponentName("org.example.${called.lowercase()}", "org.example.$called")
        shadowOf(application.packageManager).run {
            addActivityIfNotPresent(app)
            addIntentFilterForActivity(
                app,
                IntentFilter(Intent.ACTION_VIEW).apply {
                    addCategory(Intent.CATEGORY_DEFAULT)
                    addDataScheme("content")
                    addDataType(opens)
                },
            )
        }
    }

    /** What the [chooser] asks the app picked to do. */
    private fun viewIn(chooser: Intent): Intent =
        checkNotNull(chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java))

    /** What else the [chooser] offers the apps for, as for the book's other types. */
    private fun alternatesIn(chooser: Intent): List<Intent> =
        chooser
            .getParcelableArrayExtra(Intent.EXTRA_ALTERNATE_INTENTS, Intent::class.java)
            .orEmpty()
            .toList()

    /**
     * Whether [intent] lets the app it goes to read its link, and no more: neither write to it, nor
     * keep reading it, nor read what's beside it.
     */
    private fun readsOnly(intent: Intent): Boolean {
        val more =
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
        return intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0 &&
            intent.flags and more == 0
    }

    private companion object {
        const val WAIT_MILLIS = 5_000L
    }
}
