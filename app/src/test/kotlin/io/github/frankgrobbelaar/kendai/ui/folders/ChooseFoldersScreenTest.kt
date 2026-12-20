package io.github.frankgrobbelaar.kendai.ui.folders

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import io.github.frankgrobbelaar.kendai.TestKendaiApplication
import io.github.frankgrobbelaar.kendai.files.DeviceVolume
import io.github.frankgrobbelaar.kendai.servers.Secret
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import io.github.frankgrobbelaar.kendai.ui.waitForText
import java.io.File
import java.nio.file.Files
import kotlin.io.path.invariantSeparatorsPathString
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
    }

    /** The chooser for the server with [serverId], or the device's, for none. */
    private fun show(serverId: String? = "nas") {
        compose.setContent {
            KendaiTheme {
                ChooseFoldersRoute(
                    serverId = serverId,
                    onFinish = { added = true },
                    onBack = { left = true },
                )
            }
        }
    }

    @Test
    fun `a folder's folders show their books, and the books in it can be chosen with it`() {
        show()
        compose.waitForText("Choose folders on NAS")
        compose.waitForText("1 folder")
        compose.onNodeWithText("Media").performClick()

        compose.waitForText("2 books")
        compose.onNodeWithText("Books in Media").assertExists()
        compose.onNodeWithText("No books here").assertExists()
        compose.onNodeWithContentDescription("Choose Films").assertDoesNotExist()

        // Choosing Media chooses the folders in it too, as TalkBack says, each to leave out.
        compose.onNodeWithContentDescription("Choose Books in Media").performClick()
        compose
            .onNodeWithContentDescription("Choose Books")
            .assertIsOn()
            .assertIsEnabled()
            .assert(said("Chosen with the folder it's in"))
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
    fun `counting the folders in one asks the server what identifies only the one they're in`() {
        show()
        compose.waitForText("1 folder")
        compose.onNodeWithText("Media").performClick()

        compose.waitForText("2 books")
        compose.waitForText("No books here")
        assertEquals(listOf("/", "/Media"), app.serverFiles.identified)
    }

    @Test
    fun `a folder already in the library is ticked, and only folders chosen now are added`() {
        runBlocking { app.container.library.addFolders(listOf("server:nas/Media/Books")) }
        show()
        compose.waitForText("1 folder")
        compose.onNodeWithText("Media").performClick()
        compose.waitForText("2 books")
        // The library's folders come from its database, as the folders are listed and counted.
        val held = hasContentDescription("Choose Books") and isOn()
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodes(held).fetchSemanticsNodes().isNotEmpty()
        }

        compose
            .onNodeWithContentDescription("Choose Books")
            .assertIsOn()
            .assertIsEnabled()
            .assert(said("Already in the library"))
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
    fun `a folder already in the library is unticked to take it out as the change is saved`() {
        runBlocking { app.container.library.addFolders(listOf("server:nas/Media/Books")) }
        show()
        compose.waitForText("1 folder")
        compose.onNodeWithText("Media").performClick()
        val held = hasContentDescription("Choose Books") and isOn()
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodes(held).fetchSemanticsNodes().isNotEmpty()
        }

        compose.onNodeWithContentDescription("Choose Books").performClick().assertIsOff()
        compose.onNodeWithText("Save changes").performClick()

        compose.waitUntil(timeoutMillis = 10_000) {
            compose.waitForIdle()
            added
        }
        assertEquals(emptyList<String>(), runBlocking { app.container.library.folders.first() })
    }

    @Test
    fun `books far down a folder are counted, as the library will find them`() {
        app.serverFiles.put("/Media/Deep/1/2/3/4/5/6/7/8/Pequod.epub", byteArrayOf(5))
        show()
        compose.waitForText("1 folder")
        compose.onNodeWithText("Media").performClick()

        compose.waitUntil(timeoutMillis = 10_000) {
            compose
                .onAllNodesWithContentDescription("Choose Deep")
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
    }

    @Test
    fun `a folder that can't be looked in says so, and opening it says why`() {
        app.serverFiles.locked += "/Media/Films"
        show()
        compose.waitForText("1 folder")
        compose.onNodeWithText("Media").performClick()

        compose.waitForText("Couldn't look inside")
        compose.onNodeWithText("No books here").assertDoesNotExist()
        compose.onNodeWithText("Films").performClick()
        compose.waitForText("NAS doesn't let kendai into this folder.")
    }

    @Test
    fun `a server that doesn't answer says so, until it does`() {
        app.serverFiles.reachable = false
        show()
        compose.waitForText("NAS didn't answer. Check it's on and connected, then try again.")

        app.serverFiles.reachable = true
        compose.onNodeWithText("Try again").performClick()
        compose.waitForText("1 folder")
    }

    @Test
    fun `a server that's gone says so, rather than looking for it for good`() {
        show("gone")

        compose.waitForText("This server isn't in kendai any more.")
        compose.onNodeWithText("Try again").assertDoesNotExist()
        // With no name to put in it, the title doesn't leave a gap.
        compose.onNodeWithText("Choose folders").assertExists()
    }

    @Test
    fun `the device's folders are chosen from the top of its storage, Download too`() {
        File(app.root, "Download").mkdirs()
        File(app.root, "Download/Kokoro.epub").writeBytes(byteArrayOf(1))
        File(app.root, "Typee.epub").writeBytes(byteArrayOf(2))
        File(app.root, "Android/media").mkdirs()
        File(app.root, "Android/media/Emma.epub").writeBytes(byteArrayOf(3))
        show(serverId = null)

        compose.waitForText("Choose folders on this phone")
        waitForTick("Choose Download")
        // Neither the top itself, which kendai couldn't name, nor Android's own folder.
        compose.onNodeWithText("Books in Device").assertDoesNotExist()
        compose.onNodeWithText("Android").assertDoesNotExist()
        compose.onNodeWithText("1 folder").assertExists()
        compose.onNodeWithContentDescription("Choose Download").performClick()
        compose.onNodeWithText("Add 1 folder").performClick()

        // Compose is let run while waiting, as nothing on screen says the chooser is done.
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.waitForIdle()
            added
        }
        val folders = runBlocking { app.container.library.folders.first() }
        assertEquals(listOf("${app.root}/Download"), folders)
    }

    @Test
    fun `a device folder gone by the time it's opened says so, as the device's`() {
        val books = File(app.root, "Books").apply { mkdirs() }
        File(books, "Kokoro.epub").writeBytes(byteArrayOf(1))
        show(serverId = null)
        waitForTick("Choose Books")

        books.deleteRecursively()
        compose.onNodeWithText("Books").performClick()

        compose.waitForText("This folder isn't on this phone any more.")
        compose.onNodeWithText("Device › Books").assertExists()
    }

    @Test
    fun `a device with an SD card offers each storage at the top, named as Android names it`() {
        val card = Files.createTempDirectory("kendai-card").invariantSeparatorsPathString
        File(card, "Comics").mkdirs()
        File(card, "Comics/Nemo.cbz").writeBytes(byteArrayOf(1))
        File(card, "Android/data").mkdirs()
        File(card, "Android/data/Typee.epub").writeBytes(byteArrayOf(2))
        File(app.root, "Books").mkdirs()
        File(app.root, "Books/Kokoro.epub").writeBytes(byteArrayOf(3))
        showDevice(
            listOf(DeviceVolume("Internal shared storage", app.root), DeviceVolume("SD card", card))
        )

        compose.waitForText("SD card")
        compose.onNodeWithText("Internal shared storage").assertExists()
        compose.onNodeWithText("2 folders").assertExists()
        // Opened, but not chosen whole, as kendai couldn't name a storage's top.
        compose.waitForText("1 book")
        compose.onNodeWithContentDescription("Choose SD card").assertDoesNotExist()
        compose.onNodeWithText("SD card").performClick()
        waitForTick("Choose Comics")
        compose.onNodeWithText("Device › SD card").assertExists()
        // Nor is the card's Android folder offered, as Android keeps apps' own folders there too.
        compose.onNodeWithText("Android").assertDoesNotExist()
        compose.onNodeWithContentDescription("Choose Comics").performClick()

        // Back goes up from the card's top to the storages, then leaves.
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForText("Internal shared storage")
        assertFalse(left)
        compose.onNodeWithText("Add 1 folder").performClick()
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.waitForIdle()
            added
        }
        val folders = runBlocking { app.container.library.folders.first() }
        assertEquals(listOf("$card/Comics"), folders)
    }

    @Test
    fun `a folder on an SD card taken out since isn't opened again, but the top is`() {
        File(app.root, "Books").mkdirs()
        File(app.root, "Books/Kokoro.epub").writeBytes(byteArrayOf(1))

        showDevice(saved = SavedStateHandle(mapOf("folder" to "/storage/1234-5678/Comics")))

        waitForTick("Choose Books")
        compose.onNodeWithText("This folder isn't on this phone any more.").assertDoesNotExist()
    }

    /** The device's chooser, with its storage [volumes], opened where [saved] says. */
    private fun showDevice(
        volumes: List<DeviceVolume> = emptyList(),
        saved: SavedStateHandle = SavedStateHandle(),
    ) {
        val chooser =
            ChooseFoldersViewModel(
                serverId = null,
                servers = app.container.servers,
                files = app.container.locations,
                library = app.container.library,
                saved = saved,
                volumes = volumes,
            )
        compose.setContent {
            KendaiTheme {
                ChooseFoldersRoute(
                    serverId = null,
                    onFinish = { added = true },
                    onBack = { left = true },
                    viewModel = chooser,
                )
            }
        }
    }

    /** Waits for the tick described as [choose], shown once its folder's books are counted. */
    private fun waitForTick(choose: String) {
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodesWithContentDescription(choose).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `Back goes up a folder, then leaves`() {
        show()
        compose.waitForText("1 folder")
        compose.onNodeWithText("Media").performClick()
        compose.waitForText("Books in Media")

        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForText("1 folder")
        assertFalse(left)
        compose.onNodeWithContentDescription("Back").performClick()
        assertTrue(left)
    }

    @Test
    fun `a folder with more books than are counted says so`() {
        repeat(1000) { app.serverFiles.put("/Media/Comics/$it.cbz", byteArrayOf(5)) }
        show()
        compose.waitForText("999+ books")

        compose.onNodeWithText("Media").performClick()

        compose.waitForText("999+ comics")
    }

    @Test
    fun `a folder with more folders than are counted shows its own books, and can be opened`() {
        repeat(200) { app.serverFiles.folder("/Media/Archive/$it") }
        show()
        // Archive's folders, too many to count, stop it, but not before Media's own book, nor
        // those in the folders listed with Archive.
        compose.waitForText("3+ books")
        compose.onNodeWithText("Media").performClick()
        compose.waitForText("Books in Media")
        compose.waitForText("Too many folders to count")

        compose.onNodeWithText("Archive").performClick()

        // Its first folder, as only Archive holds folders named so.
        compose.waitForText("0")
    }

    @Test
    fun `once the server stops answering, the folders not yet asked about aren't`() {
        show()
        compose.waitForText("3 books")
        // Those listed counting Media aren't asked about again, but those made since are, four
        // folders at once: Comics, which stops the server answering, and the three after it.
        val made = listOf("Comics", "Drama", "Essays", "Fables", "Ghosts", "Hymns")
        with(app.serverFiles) {
            made.forEachIndexed { i, folder ->
                put("/Media/$folder/$i.epub", byteArrayOf(i.toByte()))
            }
            listed.clear()
            stopsAnsweringAt = "/Media/Comics"
        }

        compose.onNodeWithText("Media").performClick()

        compose.waitForText("2 books")
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodesWithText("Couldn't look inside").fetchSemanticsNodes().size == 7
        }
        assertFalse("/Media/Ghosts" in app.serverFiles.listed)
        assertFalse("/Media/Hymns" in app.serverFiles.listed)
    }

    @Test
    fun `a share that's gone says so, naming it`() {
        compose.setContent {
            KendaiTheme {
                ChooseFoldersScreen(
                    state =
                        ChooseFoldersUiState(
                            server = "NAS",
                            failure = ListingFailure.ShareGone("Media"),
                        ),
                    actions = ChooseFoldersActions({}, {}, {}, {}, {}),
                )
            }
        }

        compose
            .onNodeWithText(
                "NAS doesn't have the share Media any more. Open it in Settings to pick another."
            )
            .assertExists()
    }

    /** What TalkBack says of a tick's state. */
    private fun said(state: String) =
        SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, state)
}
