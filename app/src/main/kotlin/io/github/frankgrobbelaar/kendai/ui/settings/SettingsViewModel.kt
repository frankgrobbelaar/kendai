package io.github.frankgrobbelaar.kendai.ui.settings

import android.os.Build
import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.frankgrobbelaar.kendai.BookList
import io.github.frankgrobbelaar.kendai.Choices
import io.github.frankgrobbelaar.kendai.EinkMode
import io.github.frankgrobbelaar.kendai.KendaiApplication
import io.github.frankgrobbelaar.kendai.KendaiSettings
import io.github.frankgrobbelaar.kendai.Layout
import io.github.frankgrobbelaar.kendai.SortBy
import io.github.frankgrobbelaar.kendai.Theme
import io.github.frankgrobbelaar.kendai.isOn
import io.github.frankgrobbelaar.kendai.recognition.installedOf
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.ui.sync.SyncFolder
import io.github.frankgrobbelaar.kendai.ui.sync.syncFolderOf
import io.github.frankgrobbelaar.kendai.updates.Update
import io.github.frankgrobbelaar.kendai.updates.Updates
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SettingsUiState(
    val choices: Choices = Choices(),
    /** Whether this device's screen is e-ink, which Automatic follows. */
    val einkScreen: Boolean = false,
    /** Whether e-ink mode is on now. */
    val einkOn: Boolean = false,
    /** Dynamic colour needs Android 12; before that, Settings doesn't offer it. */
    val dynamicColorAvailable: Boolean = false,
    val version: String = "",
    /** How many folders the library holds. */
    val folders: Int = 0,
    /** How many books and folders are hidden from the library. */
    val hidden: HiddenCount = HiddenCount(),
    /** The servers added, in the order they were added. */
    val servers: List<Server> = emptyList(),
    /** The folder sync goes through, or null while sync is off. */
    val sync: SyncFolder? = null,
    /** The languages Clean up reads text in that are installed, by name, in the order offered. */
    val languages: List<String> = emptyList(),
    val update: Update = Update.Unknown,
    /** A downloaded update to hand to Android's installer, once. */
    val install: File? = null,
)

/** How many [books] and [folders] are hidden from the library. */
@Immutable data class HiddenCount(val books: Int = 0, val folders: Int = 0)

class SettingsViewModel(
    private val settings: KendaiSettings,
    folders: Flow<List<String>>,
    servers: Flow<List<Server>>,
    languages: Flow<List<String>>,
    private val updates: Updates,
    einkScreen: Boolean,
    dynamicColorAvailable: Boolean,
    version: String,
    hidden: Flow<HiddenCount> = flowOf(HiddenCount()),
    /** The folder sync goes through, as a location, or null while sync is off. */
    syncFolder: Flow<String?> = flowOf(null),
) : ViewModel() {
    private val install = MutableStateFlow<File?>(null)

    // What the screen shows before the settings are read: the defaults, on this device.
    private val fixed =
        SettingsUiState(
            einkScreen = einkScreen,
            einkOn = Choices().einkMode.isOn(einkScreen),
            dynamicColorAvailable = dynamicColorAvailable,
            version = version,
            update = updates.update.value,
        )

    private val offer = combine(updates.update, install, ::Pair)

    private val library = combine(folders, hidden, ::Pair)

    private val reached =
        combine(servers, syncFolder) { all, folder -> all to folder?.let { syncFolderOf(it, all) } }

    val state: StateFlow<SettingsUiState> =
        combine(settings.choices, library, reached, languages, offer) {
                choices,
                (folders, hidden),
                (servers, sync),
                languages,
                (update, install) ->
                fixed.copy(
                    choices = choices,
                    einkOn = choices.einkMode.isOn(einkScreen),
                    folders = folders.size,
                    hidden = hidden,
                    servers = servers,
                    sync = sync,
                    languages = languages,
                    update = update,
                    install = install,
                )
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_AFTER_MILLIS), fixed)

    fun setTheme(theme: Theme) {
        viewModelScope.launch { settings.setTheme(theme) }
    }

    fun setDynamicColor(on: Boolean) {
        viewModelScope.launch { settings.setDynamicColor(on) }
    }

    fun setEinkMode(mode: EinkMode) {
        viewModelScope.launch { settings.setEinkMode(mode) }
    }

    /** Orders the books of [list], here the lists' default ([BookList.Default]), by [sort]. */
    fun setSort(list: BookList, sort: SortBy) {
        viewModelScope.launch { settings.setSort(list, sort) }
    }

    fun setLayout(list: BookList, layout: Layout) {
        viewModelScope.launch { settings.setLayout(list, layout) }
    }

    fun setShowFinished(list: BookList, show: Boolean) {
        viewModelScope.launch { settings.setShowFinished(list, show) }
    }

    fun setCheckUpdates(on: Boolean) {
        viewModelScope.launch { settings.setCheckUpdates(on) }
    }

    fun checkNow() = updates.check()

    /** Downloads the update on offer, and has Android install it once it's here and checked. */
    fun downloadAndInstall() {
        updates.download()
        viewModelScope.launch {
            val ended = updates.update.first { it !is Update.Downloading }
            if (ended is Update.Ready) install.value = ended.apk
        }
    }

    fun cancelDownload() = updates.cancel()

    /** Offers the downloaded update to Android's installer again, say after it was turned down. */
    fun install() {
        (updates.update.value as? Update.Ready)?.let { install.value = it.apk }
    }

    fun installHandled() {
        install.value = null
    }

    companion object {
        /** Kept alive this long after the screen goes, so turning the device doesn't restart it. */
        private const val STOP_AFTER_MILLIS = 5_000L

        val Factory = viewModelFactory {
            initializer {
                val container = (this[APPLICATION_KEY] as KendaiApplication).container
                SettingsViewModel(
                    settings = container.settings,
                    folders = container.library.folders,
                    servers = container.servers.all,
                    languages =
                        container.languages.states.map { states ->
                            installedOf(container.languages.offered, states.orEmpty()).map {
                                it.name
                            }
                        },
                    updates = container.updates,
                    einkScreen = container.einkScreen,
                    dynamicColorAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
                    version = container.version,
                    hidden =
                        combine(container.states.hiddenBooks, container.states.hiddenFolders) {
                            books,
                            folders ->
                            HiddenCount(books.size, folders.size)
                        },
                    syncFolder = container.sync.state.map { it.folder }.distinctUntilChanged(),
                )
            }
        }
    }
}
