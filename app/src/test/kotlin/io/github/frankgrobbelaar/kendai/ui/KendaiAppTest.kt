package io.github.frankgrobbelaar.kendai.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import io.github.frankgrobbelaar.kendai.TestKendaiApplication
import io.github.frankgrobbelaar.kendai.library.Samples
import io.github.frankgrobbelaar.kendai.servers.Secret
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class KendaiAppTest {
    @get:Rule val compose = createComposeRule()

    /** A place in the navigation bar or rail, rather than its screen's title. */
    private fun place(label: String): SemanticsNodeInteraction =
        compose.onNode(hasText(label) and isSelectable())

    @Test
    @Config(qualifiers = "w360dp-h780dp")
    fun `a phone has the bar along the bottom, and each place opens from it`() {
        compose.setContent { KendaiTheme { KendaiApp() } }

        compose.onNodeWithTag(NAVIGATION_BAR).assertExists()
        compose.onNodeWithTag(NAVIGATION_RAIL).assertDoesNotExist()
        compose.waitForText("Your library is empty")

        place("Jobs").performClick()
        place("Jobs").assertIsSelected()
        compose.onNodeWithText("Nothing running").assertExists()

        place("Settings").performClick()
        compose.onNodeWithText("E-ink mode").assertExists()
    }

    @Test
    @Config(qualifiers = "w360dp-h780dp")
    fun `turning e-ink mode on keeps the place you're in`() {
        var eink by mutableStateOf(false)
        compose.setContent { KendaiTheme(eink = eink) { KendaiApp() } }
        place("Jobs").performClick()

        eink = true
        compose.waitForIdle()

        place("Jobs").assertIsSelected()
        compose.onNodeWithText("Nothing running").assertExists()
    }

    @Test
    @Config(qualifiers = "w360dp-h780dp")
    fun `an empty library leads to its folders in Settings, which have the screen to themselves`() {
        compose.setContent { KendaiTheme { KendaiApp() } }

        compose.waitForText("Choose folders")
        compose.onNodeWithText("Choose folders").performClick()

        compose.onNodeWithText("Library folders").assertExists()
        compose.onNodeWithTag(NAVIGATION_BAR).assertDoesNotExist()

        compose.onNodeWithContentDescription("Back").performClick()

        compose.onNodeWithText("E-ink mode").assertExists()
        place("Settings").assertIsSelected()
    }

    @Test
    @Config(qualifiers = "w360dp-h780dp")
    fun `a server added in Settings is listed there, and opens to be edited`() {
        compose.setContent { KendaiTheme { KendaiApp() } }
        place("Settings").performClick()

        compose.onNodeWithText("Add a server").performScrollTo().performClick()
        compose.onNodeWithText("SMB").performClick()
        compose.onNodeWithText("Add a server").assertExists()
        for ((label, text) in listOf("Host" to "nas", "Share" to "Media", "Username" to "sam")) {
            compose.onNode(hasText(label) and hasSetTextAction()).performTextInput(text)
        }
        compose.onNode(hasText("Password") and hasSetTextAction()).performTextInput("test-1")
        compose.onNodeWithText("Connect").performClick()

        // A new server goes on to choosing its folders; Back from there is Settings.
        compose.waitForText("Choose folders on nas")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForText("E-ink mode")
        compose.onNodeWithText("nas").performScrollTo().performClick()
        compose.onNodeWithText("SMB server").assertExists()
        compose.onNodeWithText("Save").assertExists()

        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("E-ink mode").assertExists()
    }

    @Test
    @Config(qualifiers = "w360dp-h780dp")
    fun `Home offers a server, whose folders are chosen, then says how its books are coming in`() {
        val app = RuntimeEnvironment.getApplication() as TestKendaiApplication
        val book = Samples.epub(File(app.root, "staging/Moby-Dick.epub"))
        app.serverFiles.put("/Books/Moby-Dick.epub", book.readBytes())
        runBlocking { app.container.library.addFolders(listOf("${app.root}/Books")) }
        compose.setContent { KendaiTheme { KendaiApp() } }

        compose.waitForText(
            "Read books from your NAS or another computer, at home or over Tailscale."
        )
        compose.onNode(hasText("Add a server") and hasClickAction()).performClick()
        compose.onNodeWithText("SMB").performClick()
        for ((label, text) in listOf("Host" to "nas", "Share" to "Media", "Username" to "sam")) {
            compose.onNode(hasText(label) and hasSetTextAction()).performTextInput(text)
        }
        compose.onNode(hasText("Password") and hasSetTextAction()).performTextInput("test-1")
        compose.onNodeWithText("Connect").performClick()

        compose.waitForText("1 book")
        compose.onNodeWithContentDescription("Choose Books").performClick()
        compose.onNodeWithText("Add 1 folder").performClick()

        val added = hasContentDescription("nas added: 1 book")
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodes(added).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("View").performClick()
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodes(added).fetchSemanticsNodes().isEmpty()
        }
        // View shows the server's own tab in Folders, beside the device's.
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodes(hasText("nas") and isSelectable()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNode(hasText("nas") and isSelectable()).assertIsSelected()
        compose.onNode(hasText("Device") and isSelectable()).assertExists()
    }

    @Test
    @Config(qualifiers = "w360dp-h780dp")
    fun `a server's book opens from the library, and out of reach, Edit server opens the server`() {
        val app = RuntimeEnvironment.getApplication() as TestKendaiApplication
        val nas = Server(id = "nas", name = "NAS", kind = Server.Kind.Smb, host = "nas", port = 445)
        val book = Samples.epub(File(app.root, "staging/Moby-Dick.epub"))
        app.serverFiles.put("/Media/Books/Moby-Dick.epub", book.readBytes())
        runBlocking {
            app.container.servers.save(nas.copy(share = "Media"), Secret())
            app.container.library.addFolders(listOf("server:nas/Media/Books"))
            app.container.library.lookSoon(setOf("nas")).await()
        }
        app.serverFiles.reachable = false
        compose.setContent { KendaiTheme { KendaiApp() } }

        compose.waitForText("Moby-Dick")
        compose.onAllNodes(hasText("Moby-Dick") and hasClickAction()).onFirst().performClick()

        // Board 10.3's words, not Home's snackbar about the server.
        compose.waitForText(
            "It didn't answer. If you're away from home, check that Tailscale is on."
        )
        compose.onNodeWithText("This book isn't where it was").assertDoesNotExist()
        compose.onNodeWithText("Edit server").performClick()
        compose.waitForText("SMB server")
        compose.onNodeWithText("Save").assertExists()
    }

    @Test
    @Config(qualifiers = "w360dp-h780dp")
    fun `folders chosen on a server being edited go back to the form, keeping what's typed`() {
        val app = RuntimeEnvironment.getApplication() as TestKendaiApplication
        val nas = Server(id = "nas", name = "NAS", kind = Server.Kind.Smb, host = "nas", port = 445)
        runBlocking { app.container.servers.save(nas.copy(share = "Media"), Secret()) }
        app.serverFiles.put("/Media/Books/Moby-Dick.epub", byteArrayOf(1))
        compose.setContent { KendaiTheme { KendaiApp() } }
        place("Settings").performClick()
        // The servers come from their store a moment after Settings opens.
        compose.waitForText("NAS")
        compose.onNodeWithText("NAS").performScrollTo().performClick()
        val name = hasText("NAS") and hasSetTextAction()
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodes(name).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNode(name).performTextReplacement("NAS at home")

        compose.onNodeWithText("Choose folders").performScrollTo().performClick()
        compose.waitForText("Media")
        compose.onNodeWithText("Media").performClick()
        compose.waitUntil(timeoutMillis = 10_000) {
            compose
                .onAllNodesWithContentDescription("Choose Books")
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        compose.onNodeWithContentDescription("Choose Books").performClick()
        compose.onNodeWithText("Add 1 folder").performClick()

        compose.waitUntil(timeoutMillis = 10_000) {
            compose
                .onAllNodes(hasText("NAS at home") and hasSetTextAction())
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        compose.onNodeWithText("Save").assertExists()
        assertTrue(
            compose
                .onAllNodes(hasContentDescription("NAS added", substring = true))
                .fetchSemanticsNodes()
                .isEmpty()
        )
        assertEquals(
            listOf("server:nas/Media/Books"),
            runBlocking { app.container.library.folders.first() },
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h780dp")
    fun `folders chosen from Library folders go back there`() {
        val app = RuntimeEnvironment.getApplication() as TestKendaiApplication
        val nas = Server(id = "nas", name = "NAS", kind = Server.Kind.Smb, host = "nas", port = 445)
        runBlocking { app.container.servers.save(nas.copy(share = "Media"), Secret()) }
        app.serverFiles.put("/Media/Books/Moby-Dick.epub", byteArrayOf(1))
        compose.setContent { KendaiTheme { KendaiApp() } }
        place("Settings").performClick()
        compose.onNodeWithText("Folders").performScrollTo().performClick()

        // Add a folder comes once the library's folders are read.
        compose.waitForText("Add a folder")
        compose.onNodeWithText("Add a folder").performClick()
        compose.onNodeWithText("NAS").performClick()
        compose.waitForText("Media")
        compose.onNodeWithText("Media").performClick()
        compose.waitUntil(timeoutMillis = 10_000) {
            compose
                .onAllNodesWithContentDescription("Choose Books")
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        compose.onNodeWithContentDescription("Choose Books").performClick()
        compose.onNodeWithText("Add 1 folder").performClick()

        compose.waitUntil(timeoutMillis = 10_000) {
            compose
                .onAllNodesWithContentDescription("Remove Books on NAS")
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        compose.onNodeWithText("Library folders").assertExists()
    }

    @Test
    @Config(qualifiers = "w360dp-h780dp")
    fun `the device's folders are chosen in kendai from Library folders, Download too`() {
        val app = RuntimeEnvironment.getApplication() as TestKendaiApplication
        Samples.epub(File(app.root, "Download/Kokoro.epub").apply { parentFile?.mkdirs() })
        compose.setContent { KendaiTheme { KendaiApp() } }
        place("Settings").performClick()
        compose.onNodeWithText("Folders").performScrollTo().performClick()

        // Without a server, Add a folder goes straight to the device's folders.
        compose.waitForText("Add a folder")
        compose.onNodeWithText("Add a folder").performClick()
        compose.waitForText("Choose folders on this phone")
        compose.waitUntil(timeoutMillis = 10_000) {
            compose
                .onAllNodesWithContentDescription("Choose Download")
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        compose.onNodeWithContentDescription("Choose Download").performClick()
        compose.onNodeWithText("Add 1 folder").performClick()

        compose.waitUntil(timeoutMillis = 10_000) {
            compose
                .onAllNodesWithContentDescription("Remove Download on this device")
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        compose.onNodeWithText("Library folders").assertExists()
    }

    @Test
    @Config(qualifiers = "w360dp-h780dp")
    fun `Settings › Sync goes through a folder chosen on a server, until it's stopped`() {
        val app = RuntimeEnvironment.getApplication() as TestKendaiApplication
        val nas = Server(id = "nas", name = "NAS", kind = Server.Kind.Smb, host = "nas", port = 445)
        runBlocking { app.container.servers.save(nas.copy(share = "Media"), Secret()) }
        app.serverFiles.folder("/Media/Books")
        compose.setContent { KendaiTheme { KendaiApp() } }
        place("Settings").performClick()

        compose.onNodeWithText("Sync with your other devices").performScrollTo().performClick()
        compose.waitForText("SMB server")
        compose.onNodeWithText("NAS").performClick()
        compose.waitForText("Media")
        compose.onNodeWithText("Media").performClick()
        compose.waitForText("Books")
        compose.onNodeWithText("Books").performClick()
        compose.waitForText("No folders here")
        compose.onNodeWithText("Sync here").performClick()

        compose.waitForText("Last synced just now · 1 device")
        compose.onNodeWithText("Galaxy S24 (this phone)").assertExists()
        compose.onNodeWithContentDescription("Folder: NAS › Media › Books. Change").assertExists()
        assertTrue(
            "/Media/Books/kendai" in
                runBlocking { app.serverFiles.list("/Media/Books") }.map { it.path }
        )
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Stop syncing").performClick()
        compose.waitForText("Choose the server to sync through, then a folder on it.")

        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Sync with your other devices").performScrollTo().assertExists()
    }

    @Test
    @Config(qualifiers = "w360dp-h780dp")
    fun `a server added from Sync with none goes back to Sync, not on to library folders`() {
        compose.setContent { KendaiTheme { KendaiApp() } }
        place("Settings").performClick()
        compose.onNodeWithText("Sync with your other devices").performScrollTo().performClick()

        compose.waitForText("Add a server")
        compose.onNodeWithText("Add a server").performClick()
        compose.onNodeWithText("SMB").performClick()
        for ((label, text) in listOf("Host" to "nas", "Share" to "Media", "Username" to "sam")) {
            compose.onNode(hasText(label) and hasSetTextAction()).performTextInput(text)
        }
        compose.onNode(hasText("Password") and hasSetTextAction()).performTextInput("test-1")
        compose.onNodeWithText("Connect").performClick()

        compose.waitForText("Choose the server to sync through, then a folder on it.")
        compose.onNodeWithText("nas").assertExists()
        compose.onNodeWithText("Choose folders on nas").assertDoesNotExist()

        // Back from Sync is Settings, with nothing of the form left over it.
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForText("E-ink mode")
    }

    @Test
    @Config(qualifiers = "w360dp-h780dp")
    fun `Settings opens the languages for reading text, with none downloaded until asked`() {
        compose.setContent { KendaiTheme { KendaiApp() } }
        place("Settings").performClick()

        compose.onNodeWithText("None").performScrollTo().assertExists()
        compose.onNodeWithText("Languages").performScrollTo().performClick()

        compose.waitUntil {
            compose
                .onAllNodesWithContentDescription("Download English, 4.1 MB")
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        compose.onNodeWithText("Text recognition").assertExists()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("E-ink mode").assertExists()
    }

    @Test
    @Config(qualifiers = "w360dp-h780dp")
    fun `Not now puts Home's offer of a server away for good`() {
        val app = RuntimeEnvironment.getApplication() as TestKendaiApplication
        runBlocking { app.container.library.addFolders(listOf("${app.root}/Books")) }
        compose.setContent { KendaiTheme { KendaiApp() } }

        compose.waitForText("Not now")
        compose.onNodeWithText("Not now").performClick()

        compose.waitUntil { compose.onAllNodesWithText("Not now").fetchSemanticsNodes().isEmpty() }
        assertTrue(runBlocking { app.container.settings.choices.first().serverOfferDeclined })
    }

    @Test
    @Config(qualifiers = "w1040dp-h650dp")
    fun `a tablet has the rail down the side`() {
        compose.setContent { KendaiTheme { KendaiApp() } }

        compose.onNodeWithTag(NAVIGATION_RAIL).assertExists()
        compose.onNodeWithTag(NAVIGATION_BAR).assertDoesNotExist()
    }
}
