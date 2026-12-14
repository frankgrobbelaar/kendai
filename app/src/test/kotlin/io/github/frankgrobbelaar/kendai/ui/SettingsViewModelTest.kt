package io.github.frankgrobbelaar.kendai.ui

import io.github.frankgrobbelaar.kendai.EinkMode
import io.github.frankgrobbelaar.kendai.KendaiSettings
import io.github.frankgrobbelaar.kendai.MainDispatcherRule
import io.github.frankgrobbelaar.kendai.MemoryStore
import io.github.frankgrobbelaar.kendai.Theme
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.ui.settings.HiddenCount
import io.github.frankgrobbelaar.kendai.ui.settings.SettingsViewModel
import io.github.frankgrobbelaar.kendai.updates.Update
import io.github.frankgrobbelaar.kendai.updates.Updates
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SettingsViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val folder = TemporaryFolder()

    private val store = KendaiSettings(MemoryStore())
    private val apk = "the next kendai".toByteArray()

    /** GitHub, offering 0.2.0. */
    private fun github(url: String): InputStream =
        when (url) {
            Updates.LATEST ->
                """
                {
                  "tag_name": "v0.2.0",
                  "body": "- Comics turn right to left.",
                  "assets": [
                    {"name": "kendai.apk", "size": ${apk.size}, "browser_download_url": "$APK_URL"},
                    {"name": "kendai.apk.sha256", "size": 65, "browser_download_url": "$APK_URL.sha256"}
                  ]
                }
                """
                    .byteInputStream()
            APK_URL -> apk.inputStream()
            "$APK_URL.sha256" -> sha256(apk).byteInputStream()
            else -> throw IOException("HTTP 404 from $url")
        }

    private fun viewModel(
        einkScreen: Boolean = false,
        hidden: Flow<HiddenCount> = flowOf(HiddenCount()),
    ) =
        SettingsViewModel(
            settings = store,
            folders = flowOf(listOf("/storage/emulated/0/Books", "/storage/emulated/0/Download")),
            servers = flowOf(listOf(NAS, SEEDBOX)),
            languages = flowOf(listOf("English", "German")),
            updates =
                Updates(
                    installed = "0.1.0",
                    cache = folder.root,
                    settings = store,
                    scope = CoroutineScope(SupervisorJob() + main.dispatcher),
                    get = ::github,
                    io = main.dispatcher,
                ),
            einkScreen = einkScreen,
            dynamicColorAvailable = true,
            version = "0.1.0",
            hidden = hidden,
        )

    @Test
    fun `settings says how many books and folders are hidden from the library`() = runTest {
        val settings = viewModel(hidden = flowOf(HiddenCount(books = 3, folders = 1)))
        backgroundScope.launch { settings.state.collect {} }

        assertEquals(HiddenCount(3, 1), settings.state.first { it.hidden.books > 0 }.hidden)
    }

    @Test
    fun `e-ink mode is on by itself on an e-ink reader, and can be turned off`() = runTest {
        val settings = viewModel(einkScreen = true)
        backgroundScope.launch { settings.state.collect {} }

        assertTrue(settings.state.value.einkOn)
        assertTrue(settings.state.value.einkScreen)

        settings.setEinkMode(EinkMode.Off)
        assertFalse(settings.state.first { it.choices.einkMode == EinkMode.Off }.einkOn)
    }

    @Test
    fun `e-ink mode can be turned on anywhere, and the theme is kept`() = runTest {
        val settings = viewModel(einkScreen = false)
        backgroundScope.launch { settings.state.collect {} }
        assertFalse(settings.state.value.einkOn)

        settings.setEinkMode(EinkMode.On)
        settings.setTheme(Theme.Dark)

        val state = settings.state.first { it.choices.theme == Theme.Dark }
        assertTrue(state.einkOn)
        assertEquals("0.1.0", state.version)
        assertEquals(2, state.folders)
    }

    @Test
    fun `servers are listed in the order they were added`() = runTest {
        val settings = viewModel()
        backgroundScope.launch { settings.state.collect {} }

        val state = settings.state.first { it.servers.isNotEmpty() }

        assertEquals(listOf(NAS, SEEDBOX), state.servers)
    }

    @Test
    fun `the languages installed for reading text are named`() = runTest {
        val settings = viewModel()
        backgroundScope.launch { settings.state.collect {} }

        val state = settings.state.first { it.languages.isNotEmpty() }

        assertEquals(listOf("English", "German"), state.languages)
    }

    @Test
    fun `a downloaded update is handed to Android's installer once`() = runTest {
        val settings = viewModel()
        backgroundScope.launch { settings.state.collect {} }

        settings.checkNow()
        assertTrue(settings.state.first { it.update is Update.Available }.install == null)

        settings.downloadAndInstall()
        val apk = settings.state.first { it.install != null }.install
        assertEquals(File(folder.root, "${Updates.FOLDER}/kendai.apk"), apk)

        settings.installHandled()
        assertEquals(null, settings.state.first { it.install == null }.install)
        // Turned down at first, it can be offered again.
        settings.install()
        assertEquals(apk, settings.state.first { it.install != null }.install)
    }

    private companion object {
        const val APK_URL = "${Updates.DOWNLOADS}v0.2.0/kendai.apk"
        val NAS = Server("nas", "NAS", Server.Kind.Smb, "nas", 445, share = "Media")
        val SEEDBOX = Server("seedbox", "Seedbox", Server.Kind.Sftp, "seedbox", 22)

        fun sha256(bytes: ByteArray) =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {
                "%02x".format(it)
            }
    }
}
