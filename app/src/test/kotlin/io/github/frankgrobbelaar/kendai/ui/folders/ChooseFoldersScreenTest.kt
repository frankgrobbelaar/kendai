package io.github.frankgrobbelaar.kendai.ui.folders

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.frankgrobbelaar.kendai.TestKendaiApplication
import io.github.frankgrobbelaar.kendai.servers.Secret
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import io.github.frankgrobbelaar.kendai.ui.waitForText
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class ChooseFoldersScreenTest {
    @get:Rule val compose = createComposeRule()

    private val app = RuntimeEnvironment.getApplication() as TestKendaiApplication
    private var added = false
    private var left = false

    @Before
    fun addServer() {
        val nas = Server(id = "nas", name = "NAS", kind = Server.Kind.Smb, host = "nas", port = 445)
        runBlocking { app.container.servers.save(nas.copy(share = "Media"), Secret()) }
        with(app.serverFiles) {
            put("/Media/Loomings.epub", byteArrayOf(1))
            put("/Media/Books/Moby-Dick.epub", byteArrayOf(2))
            put("/Media/Books/Typee.epub", byteArrayOf(3))
            put("/Media/Films/Jaws.mkv", byteArrayOf(4))
        }
        compose.setContent {
            KendaiTheme {
                ChooseFoldersRoute(
                    serverId = "nas",
                    onFinish = { added = true },
                    onBack = { left = true },
                )
            }
        }
    }

    @Test
    fun `a folder's folders show their books, and the books in it can be chosen with it`() {
        compose.waitForText("Choose folders on NAS")
        compose.waitForText("1 folder")
        compose.onNodeWithText("Media").performClick()

        compose.waitForText("2 books")
        compose.onNodeWithText("Books in Media").assertExists()
        compose.onNodeWithText("No books here").assertExists()
        compose.onNodeWithContentDescription("Choose Films").assertDoesNotExist()

        // Choosing Media chooses the folders in it too.
        compose.onNodeWithContentDescription("Choose Books in Media").performClick()
        compose.onNodeWithContentDescription("Choose Books").assertIsOn().assertIsNotEnabled()
        compose.onNodeWithText("Add 1 folder").performClick()

        // Compose is let run while waiting, as nothing on screen says the chooser is done.
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.waitForIdle()
            added
        }
        assertEquals(
            listOf("server:nas/Media"),
            runBlocking { app.container.library.folders.first() },
        )
    }

    @Test
    fun `a folder already in the library is ticked, and only folders chosen now are added`() {
        runBlocking { app.container.library.addFolders(listOf("server:nas/Media/Books")) }
        compose.waitForText("1 folder")
        compose.onNodeWithText("Media").performClick()
        compose.waitForText("2 books")

        compose.onNodeWithContentDescription("Choose Books").assertIsOn().assertIsNotEnabled()
        compose.onNodeWithContentDescription("Choose Books in Media").performClick()
        compose.onNodeWithText("Add 1 folder").performClick()

        compose.waitUntil(timeoutMillis = 10_000) {
            compose.waitForIdle()
            added
        }
        // Media holds Books, so it takes its place.
        assertEquals(
            listOf("server:nas/Media"),
            runBlocking { app.container.library.folders.first() },
        )
    }

    @Test
    fun `Back goes up a folder, then leaves`() {
        compose.waitForText("1 folder")
        compose.onNodeWithText("Media").performClick()
        compose.waitForText("Books in Media")

        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForText("1 folder")
        assertFalse(left)
        compose.onNodeWithContentDescription("Back").performClick()
        assertTrue(left)
    }
}
