package io.github.frankgrobbelaar.kendai.ui

import androidx.room.Room
import io.github.frankgrobbelaar.kendai.MainDispatcherRule
import io.github.frankgrobbelaar.kendai.MemoryStore
import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.library.Covers
import io.github.frankgrobbelaar.kendai.library.Library
import io.github.frankgrobbelaar.kendai.library.LibraryDatabase
import io.github.frankgrobbelaar.kendai.servers.ReversingCipher
import io.github.frankgrobbelaar.kendai.servers.Secret
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.servers.ServerStore
import io.github.frankgrobbelaar.kendai.servers.Servers
import io.github.frankgrobbelaar.kendai.servers.StoredSecrets
import io.github.frankgrobbelaar.kendai.ui.library.Place
import io.github.frankgrobbelaar.kendai.ui.settings.LibraryFoldersViewModel
import java.io.File
import kotlin.io.path.invariantSeparatorsPathString
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Settings › Library folders: the library's folders, by where they are. */
@RunWith(RobolectricTestRunner::class)
class LibraryFoldersViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val folder = TemporaryFolder()

    private lateinit var database: LibraryDatabase
    private lateinit var library: Library

    private val servers =
        Servers(ServerStore(MemoryStore()), StoredSecrets(MemoryStore(), ReversingCipher()))
    private val nas =
        Server(id = "nas", name = "NAS", kind = Server.Kind.Sftp, host = "nas", port = 22)
    private val box =
        Server(id = "box", name = "Seedbox", kind = Server.Kind.Sftp, host = "box", port = 22)

    private val root
        get() = folder.root.toPath().invariantSeparatorsPathString

    @Before
    fun openDatabase() {
        database =
            Room.inMemoryDatabaseBuilder(
                    RuntimeEnvironment.getApplication(),
                    LibraryDatabase::class.java,
                )
                .allowMainThreadQueries()
                .setQueryCoroutineContext(StandardTestDispatcher(main.dispatcher.scheduler))
                .build()
    }

    @After
    fun closeDatabase() {
        database.close()
    }

    private suspend fun TestScope.foldersScreen(vararg folders: String): LibraryFoldersViewModel {
        library =
            Library(
                dao = database.library(),
                files = DeviceFileSystem(),
                covers = Covers(File(folder.root, ".covers")),
                scope = backgroundScope,
                storageRoot = root,
            )
        library.addFolders(folders.toList())
        val screen =
            LibraryFoldersViewModel(
                library = library,
                servers = servers,
                compute = StandardTestDispatcher(testScheduler),
            )
        backgroundScope.launch { screen.state.collect {} }
        return screen
    }

    @Test
    fun `each place has a section of its own, a server's named as it's renamed`() = runTest {
        servers.save(nas, Secret())
        servers.save(box, Secret())
        val screen = foldersScreen("$root/Books", "server:nas/Comics", "server:nas/Novels")

        val sections = screen.state.first { it.places?.size == 2 }.places.orEmpty()
        assertEquals(listOf(Place.Device, Place.OnServer("nas", "NAS")), sections.map { it.place })
        assertEquals(listOf("Books"), sections[0].folders.map { it.name })
        assertEquals(listOf("Comics", "Novels"), sections[1].folders.map { it.name })

        servers.save(nas.copy(name = "Attic"), Secret())
        screen.state.first { it.places?.lastOrNull()?.place == Place.OnServer("nas", "Attic") }
    }

    @Test
    fun `only places with folders have a section, and every server can have one added`() = runTest {
        servers.save(nas, Secret())
        servers.save(box, Secret())
        val screen = foldersScreen("server:nas/Comics")

        val state = screen.state.first { it.places != null }
        assertEquals(
            listOf(Place.OnServer("nas", "NAS")),
            state.places.orEmpty().map { it.place },
        )
        assertEquals(
            listOf(Place.OnServer("nas", "NAS"), Place.OnServer("box", "Seedbox")),
            state.servers,
        )
    }

    @Test
    fun `a server's folder is removed as the device's are, and a server's top is named after it`() =
        runTest {
            servers.save(nas, Secret())
            servers.save(box, Secret())
            val screen = foldersScreen("$root/Books", "server:nas/Comics", "server:box")

            val seedbox =
                screen.state.first { it.places?.size == 3 }.places.orEmpty().last().folders
            assertEquals(listOf("Seedbox"), seedbox.map { it.name })

            screen.remove("server:nas/Comics")

            val left = screen.state.first { it.places?.size == 2 }.places.orEmpty()
            assertEquals(
                listOf(Place.Device, Place.OnServer("box", "Seedbox")),
                left.map { it.place },
            )
            assertEquals(listOf("$root/Books", "server:box"), library.folders.first().sorted())
        }
}
