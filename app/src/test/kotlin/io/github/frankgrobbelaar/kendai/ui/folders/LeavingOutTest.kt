package io.github.frankgrobbelaar.kendai.ui.folders

import android.os.Looper
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import io.github.frankgrobbelaar.kendai.TestKendaiApplication
import io.github.frankgrobbelaar.kendai.library.FolderChanges
import io.github.frankgrobbelaar.kendai.servers.Secret
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import io.github.frankgrobbelaar.kendai.ui.waitForText
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Unticking folders inside those the library looks through, to leave them out, and back. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class LeavingOutTest {
    @get:Rule val compose = createComposeRule()

    private val app = RuntimeEnvironment.getApplication() as TestKendaiApplication
    private val library
        get() = app.container.library

    private var finished = false

    @Before
    fun addServer() {
        val nas = Server(id = "nas", name = "NAS", kind = Server.Kind.Smb, host = "nas", port = 445)
        runBlocking { app.container.servers.save(nas.copy(share = "Media"), Secret()) }
        with(app.serverFiles) {
            put("/Media/Loomings.epub", byteArrayOf(1))
            put("/Media/Books/Moby-Dick.epub", byteArrayOf(2))
            put("/Media/Books/Typee.epub", byteArrayOf(3))
            put("/Media/Books/Older/Omoo.epub", byteArrayOf(4))
        }
    }

    private fun show() {
        compose.setContent {
            KendaiTheme {
                ChooseFoldersRoute(serverId = "nas", onFinish = { finished = true }, onBack = {})
            }
        }
    }

    /** Waits for the chooser to close, letting Compose run, as nothing on screen says it's done. */
    private fun waitToFinish() {
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.waitForIdle()
            finished
        }
    }

    /** Waits for the tick for [name] to say [state], as the library's folders come in. */
    private fun waitForTick(name: String, state: String) {
        val tick = hasContentDescription("Choose $name") and said(state)
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodes(tick).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `a folder in one chosen is unticked to leave it out, and isn't counted with it`() {
        show()
        compose.waitForText("4 books")
        compose.onNodeWithText("Media").performClick()
        compose.waitForText("3 books")
        compose.onNodeWithContentDescription("Choose Books in Media").performClick()

        compose.onNodeWithContentDescription("Choose Books").assertIsEnabled().performClick()

        compose.onNodeWithContentDescription("Choose Books").assertIsOff().assert(said("Left out"))
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForText("1 book")
        compose.onNodeWithText("Save changes").performClick()
        waitToFinish()
        assertEquals(listOf("server:nas/Media"), runBlocking { library.folders.first() })
        assertEquals(listOf("server:nas/Media/Books"), runBlocking { library.leftOut.first() })
    }

    @Test
    fun `a folder left out of the library's says so, and ticking it puts it back`() {
        runBlocking {
            library.addFolders(listOf("server:nas/Media"))
            library.arrange(FolderChanges(leftOut = setOf("server:nas/Media/Books")))
        }
        show()
        // Counted as the library looks through it.
        compose.waitForText("1 book")
        compose.onNodeWithText("Media").performClick()
        waitForTick("Books", "Left out")
        compose.onNodeWithContentDescription("Choose Books").assertIsOff()

        compose.onNodeWithContentDescription("Choose Books").performClick()

        compose
            .onNodeWithContentDescription("Choose Books")
            .assertIsOn()
            .assert(said("In the library with the folder it's in"))
        compose.onNodeWithText("Save changes").performClick()
        waitToFinish()
        assertEquals(listOf("server:nas/Media"), runBlocking { library.folders.first() })
        assertEquals(emptyList<String>(), runBlocking { library.leftOut.first() })
    }

    @Test
    fun `a folder in one left out can be chosen on its own`() {
        runBlocking {
            library.addFolders(listOf("server:nas/Media"))
            library.arrange(FolderChanges(leftOut = setOf("server:nas/Media/Books")))
        }
        show()
        compose.waitForText("1 book")
        compose.onNodeWithText("Media").performClick()
        waitForTick("Books", "Left out")
        compose.onNodeWithText("Books").performClick()
        waitForTick("Older", "Left out with the folder it's in")

        compose.onNodeWithContentDescription("Choose Older").performClick()

        compose.onNodeWithContentDescription("Choose Older").assertIsOn()
        compose.onNodeWithText("Add 1 folder").performClick()
        waitToFinish()
        assertEquals(
            listOf("server:nas/Media", "server:nas/Media/Books/Older"),
            runBlocking { library.folders.first() },
        )
        assertEquals(listOf("server:nas/Media/Books"), runBlocking { library.leftOut.first() })
    }

    @Test
    fun `ticking a folder just unticked undoes it, leaving what's left out in it so`() {
        runBlocking {
            library.addFolders(listOf("server:nas/Media"))
            library.arrange(FolderChanges(leftOut = setOf("server:nas/Media/Books/Older")))
        }
        show()
        compose.waitForText("3 books")
        compose.onNodeWithText("Media").performClick()
        compose.waitForText("2 books")

        compose.onNodeWithContentDescription("Choose Books").performClick()
        compose.onNodeWithContentDescription("Choose Books").assert(said("Left out"))
        compose.onNodeWithContentDescription("Choose Books").performClick()

        compose.onNodeWithContentDescription("Choose Books").assertIsOn()
        compose.onNodeWithText("Add 0 folders").assertIsNotEnabled()
    }

    @Test
    fun `unticking the folder open counts its folders again, as what's left out in them goes`() {
        show()
        compose.waitForText("4 books")
        compose.onNodeWithText("Media").performClick()
        compose.waitForText("3 books")
        compose.onNodeWithContentDescription("Choose Books in Media").performClick()
        compose.onNodeWithText("Books").performClick()
        compose.waitForText("1 book")
        compose.onNodeWithContentDescription("Choose Older").performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForText("2 books")

        compose.onNodeWithContentDescription("Choose Books in Media").performClick()

        compose.waitForText("3 books")
    }

    @Test
    fun `what's chosen, left out and put back is kept while kendai is closed behind its back`() {
        runBlocking {
            library.addFolders(listOf("server:nas/Media"))
            library.arrange(FolderChanges(leftOut = setOf("server:nas/Media/Books/Older")))
        }
        val saved = SavedStateHandle()
        val before = chooser(saved)
        before.toggle("server:nas/Media/Books/Older")
        before.toggle("server:nas/Media/Films")
        before.toggle("server:nas/Elsewhere")

        val after = chooser(saved).state.value

        assertEquals(before.state.value.leavingOut, after.leavingOut)
        assertEquals(before.state.value.puttingBack, after.puttingBack)
        assertEquals(before.state.value.chosen, after.chosen)
        assertEquals(setOf("server:nas/Media/Films"), after.leavingOut)
        assertEquals(setOf("server:nas/Media/Books/Older"), after.puttingBack)
        assertEquals(setOf("server:nas/Elsewhere"), after.chosen)
        assertTrue(after.changed)
    }

    /** The chooser's screen as it starts with [saved], once the library's folders are known. */
    private fun chooser(saved: SavedStateHandle): ChooseFoldersViewModel {
        val chooser =
            ChooseFoldersViewModel(
                serverId = "nas",
                servers = app.container.servers,
                files = app.container.locations,
                library = library,
                saved = saved,
            )
        val looper = shadowOf(Looper.getMainLooper())
        val end = System.currentTimeMillis() + 10_000
        while (chooser.state.value.leftOut.isEmpty()) {
            check(System.currentTimeMillis() < end) { "The library's folders didn't come in" }
            looper.idle()
            Thread.sleep(10)
        }
        return chooser
    }

    /** What TalkBack says of a tick's state. */
    private fun said(state: String) =
        SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, state)
}
