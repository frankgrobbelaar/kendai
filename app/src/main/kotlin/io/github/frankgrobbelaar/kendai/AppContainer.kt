package io.github.frankgrobbelaar.kendai

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.Room
import io.github.frankgrobbelaar.kendai.books.BookOpener
import io.github.frankgrobbelaar.kendai.books.OfflineWebViews
import io.github.frankgrobbelaar.kendai.files.DeviceFileSystem
import io.github.frankgrobbelaar.kendai.files.DeviceStorageAccess
import io.github.frankgrobbelaar.kendai.files.StorageAccess
import io.github.frankgrobbelaar.kendai.files.deviceStorageRoot
import io.github.frankgrobbelaar.kendai.library.Covers
import io.github.frankgrobbelaar.kendai.library.FolderSuggestions
import io.github.frankgrobbelaar.kendai.library.Library
import io.github.frankgrobbelaar.kendai.library.LibraryDatabase
import io.github.frankgrobbelaar.kendai.places.Places
import io.github.frankgrobbelaar.kendai.updates.Updates
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Kendai's long-lived parts, made once for the process and handed to what needs them. */
class AppContainer(
    /** Work that outlives any one screen, such as looking for books or saving a place. */
    val scope: CoroutineScope,
    val settings: KendaiSettings,
    /** Whether the screen is e-ink, which turns e-ink mode on unless Settings says otherwise. */
    val einkScreen: Boolean,
    val storageAccess: StorageAccess,
    val library: Library,
    val suggestions: FolderSuggestions,
    val opener: BookOpener,
    val places: Places,
    /** The version installed, such as 0.1.0. */
    val version: String,
    val updates: Updates,
    val webViews: OfflineWebViews,
)

/** Kendai's parts on a real device. */
fun deviceContainer(context: Context): AppContainer {
    val files = DeviceFileSystem()
    val root = deviceStorageRoot()
    val database = Room.databaseBuilder(context, LibraryDatabase::class.java, "library").build()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val opener = BookOpener(context)
    scope.launch { opener.clearLeftovers() }
    val settings =
        KendaiSettings(
            PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("settings") }
        )
    val version = BuildConfig.VERSION_NAME
    return AppContainer(
        scope = scope,
        settings = settings,
        einkScreen = EinkScreen.detect(),
        storageAccess = DeviceStorageAccess,
        library =
            Library(
                dao = database.library(),
                files = files,
                covers = Covers(File(context.filesDir, "covers")),
                scope = scope,
                storageRoot = root,
            ),
        suggestions = FolderSuggestions(files, root),
        opener = opener,
        places = Places(database.places()),
        version = version,
        updates = Updates(version, context.cacheDir, settings, scope),
        webViews = OfflineWebViews(),
    )
}

/** The container, from anywhere in the UI. */
@Composable
fun appContainer(): AppContainer =
    (LocalContext.current.applicationContext as KendaiApplication).container
