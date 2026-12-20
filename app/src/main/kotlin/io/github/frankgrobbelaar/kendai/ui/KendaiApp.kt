package io.github.frankgrobbelaar.kendai.ui

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import io.github.frankgrobbelaar.kendai.appContainer
import io.github.frankgrobbelaar.kendai.files.serverIdOf
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.ui.cleanup.CleanUpBook
import io.github.frankgrobbelaar.kendai.ui.cleanup.CleanUpRoute
import io.github.frankgrobbelaar.kendai.ui.convert.ConvertGuide
import io.github.frankgrobbelaar.kendai.ui.convert.ConvertGuideRoute
import io.github.frankgrobbelaar.kendai.ui.details.BookDetailsPage
import io.github.frankgrobbelaar.kendai.ui.details.BookDetailsRoute
import io.github.frankgrobbelaar.kendai.ui.details.EditBooks
import io.github.frankgrobbelaar.kendai.ui.details.EditBooksRoute
import io.github.frankgrobbelaar.kendai.ui.folders.ChooseFoldersRoute
import io.github.frankgrobbelaar.kendai.ui.jobs.JobEndings
import io.github.frankgrobbelaar.kendai.ui.jobs.JobsRoute
import io.github.frankgrobbelaar.kendai.ui.jobs.jobsToSeeTo
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiNavigationBar
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiNavigationRail
import io.github.frankgrobbelaar.kendai.ui.kit.Place
import io.github.frankgrobbelaar.kendai.ui.kit.windowAtLeast
import io.github.frankgrobbelaar.kendai.ui.library.BookItem
import io.github.frankgrobbelaar.kendai.ui.library.LibraryRoute
import io.github.frankgrobbelaar.kendai.ui.library.OneBookAction
import io.github.frankgrobbelaar.kendai.ui.move.MoveBooks
import io.github.frankgrobbelaar.kendai.ui.move.MoveBooksRoute
import io.github.frankgrobbelaar.kendai.ui.reader.ReadBook
import io.github.frankgrobbelaar.kendai.ui.reader.ReaderRoute
import io.github.frankgrobbelaar.kendai.ui.reader.WithServerCopy
import io.github.frankgrobbelaar.kendai.ui.servers.AddServerScreen
import io.github.frankgrobbelaar.kendai.ui.servers.ServerFormRoute
import io.github.frankgrobbelaar.kendai.ui.settings.LibraryFoldersRoute
import io.github.frankgrobbelaar.kendai.ui.settings.LicencesScreen
import io.github.frankgrobbelaar.kendai.ui.settings.ReadingDefaultsRoute
import io.github.frankgrobbelaar.kendai.ui.settings.SettingsRoute
import io.github.frankgrobbelaar.kendai.ui.settings.TextRecognitionRoute
import io.github.frankgrobbelaar.kendai.ui.sync.ChooseSyncFolder
import io.github.frankgrobbelaar.kendai.ui.sync.SyncFolderRoute
import io.github.frankgrobbelaar.kendai.ui.sync.SyncRoute
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import io.github.frankgrobbelaar.kendai.updates.newVersion
import kotlinx.serialization.Serializable

@Serializable data object LibraryHome : NavKey

@Serializable data object JobsHome : NavKey

@Serializable data object SettingsHome : NavKey

/** Settings › Reading defaults: how books start out and are read, for each kind of book. */
@Serializable data object ReadingDefaultsPage : NavKey

/** Settings › Library folders: the folders the library holds. */
@Serializable data object LibraryFolders : NavKey

/** Choosing the device's folders that join the library, from Library folders. */
@Serializable data object ChooseDeviceFolders : NavKey

/** Settings › Text recognition: the languages Clean up reads text in, downloaded when asked. */
@Serializable data object TextRecognitionPage : NavKey

/** Settings › Licences: the open-source work kendai is built with. */
@Serializable data object Licences : NavKey

/** Settings › Sync: the folder sync goes through, and how it's going. */
@Serializable data object SyncPage : NavKey

/** Settings › Add a server: SMB or SFTP. */
@Serializable data object AddServerPage : NavKey

/** A server's details: a new one of [kind], or the one with [serverId] to edit or remove. */
@Serializable
data class ServerFormPage(val kind: Server.Kind, val serverId: String? = null) : NavKey

/**
 * Choosing the folders on the server with [serverId] that join the library: once it's [justAdded],
 * ending on Home, which says how its books are coming in, or else going back to where it was opened
 * from.
 */
@Serializable
data class ChooseServerFolders(val serverId: String, val justAdded: Boolean = false) : NavKey

/**
 * Kendai's three places: Library, Jobs and Settings, each keeping its own history. Phones get a bar
 * along the bottom; tablets and wide windows, such as one side of a split screen on a tablet, get a
 * rail down the side. A screen opened from a place has the screen to itself.
 */
@Composable
fun KendaiApp(modifier: Modifier = Modifier) {
    var place by rememberSaveable { mutableStateOf(Place.Library) }
    val histories =
        Histories(
            library = rememberNavBackStack(LibraryHome),
            jobs = rememberNavBackStack(JobsHome),
            settings = rememberNavBackStack(SettingsHome),
        )
    val history = histories.of(place)
    // A server just added, which the library says how it's going with once it's shown.
    val addedServer = rememberSaveable { mutableStateOf<String?>(null) }
    // A book file Details asked the library to show in its folder.
    val inFolder = rememberSaveable { mutableStateOf<String?>(null) }
    val entries =
        rememberEntries(
            place,
            histories,
            crossingsOf(histories, { place = it }, Crossed(addedServer, inFolder)),
        )
    val eink = Washi.eink
    val container = appContainer()
    // A new version is marked on Settings until it's installed.
    val update by container.updates.update.collectAsStateWithLifecycle()
    // Only the count is read here, so a job's progress doesn't make the whole app compose again.
    val jobs = container.jobs.all.collectAsStateWithLifecycle()
    val toSeeTo by remember { derivedStateOf { jobsToSeeTo(jobs.value) } }
    ShowRequestedJobs {
        place = Place.Jobs
        histories.jobs.retainAll(listOf(JobsHome))
    }
    Frame(
        place = place,
        placesShown = history.size == 1,
        jobs = toSeeTo,
        newVersion = update.newVersion,
        // A book has the whole screen, under Android's bars and the reader's own.
        edgeToEdge = history.lastOrNull() is ReadBook,
        onSelect = { place = it },
        modifier = modifier,
    ) { screensModifier ->
        NavDisplay(
            entries = entries,
            modifier = screensModifier,
            onBack = {
                if (history.size > 1) history.removeLastOrNull() else place = Place.Library
            },
            transitionSpec = { screenChange(eink) },
            popTransitionSpec = { screenChange(eink) },
            predictivePopTransitionSpec = { screenChange(eink) },
        )
    }
}

/**
 * The places' bar along the bottom, or rail down the side when the window is wide, while
 * [placesShown], and the [screens] beside them, kept clear of Android's bars unless they're
 * [edgeToEdge]; over them, how each job ends, for TalkBack ([JobEndings]).
 */
@Composable
private fun Frame(
    place: Place,
    placesShown: Boolean,
    jobs: Int,
    newVersion: Boolean,
    edgeToEdge: Boolean,
    onSelect: (Place) -> Unit,
    modifier: Modifier = Modifier,
    screens: @Composable (Modifier) -> Unit,
) {
    val wide = windowAtLeast(RAIL_FROM)
    Box(
        modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .then(
                if (edgeToEdge) Modifier
                else
                    Modifier.windowInsetsPadding(
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
                    )
            )
    ) {
        // Without the bar along the bottom, the screens keep clear of Android's own.
        val clear =
            if (edgeToEdge) Modifier
            else
                Modifier.statusBarsPadding()
                    .then(if (wide || !placesShown) Modifier.navigationBarsPadding() else Modifier)
        // One place for the screens either way, so they keep their state when the window changes.
        Row(Modifier.fillMaxSize()) {
            if (wide && placesShown) {
                KendaiNavigationRail(
                    current = place,
                    jobs = jobs,
                    newVersion = newVersion,
                    onSelect = onSelect,
                    modifier = Modifier.testTag(NAVIGATION_RAIL),
                )
            }
            Column(Modifier.weight(1f)) {
                screens(Modifier.weight(1f).then(clear))
                if (!wide && placesShown) {
                    KendaiNavigationBar(
                        current = place,
                        jobs = jobs,
                        newVersion = newVersion,
                        onSelect = onSelect,
                        modifier = Modifier.testTag(NAVIGATION_BAR),
                    )
                }
            }
        }
        // Over the screens, so TalkBack hears it whichever is shown, a book too.
        JobEndings(appContainer().jobs.all)
    }
}

/**
 * Brings Jobs to the front when a job's notification asks for it. Jobs opens the job, and lets the
 * request go.
 */
@Composable
private fun ShowRequestedJobs(onShow: () -> Unit) {
    val request by appContainer().jobRequests.collectAsStateWithLifecycle()
    val show by rememberUpdatedState(onShow)
    LaunchedEffect(request) { if (request != null) show() }
}

/** The ways from a screen in one place to another place. */
private class Crossings(
    val onChooseFolders: () -> Unit,
    val onAddServer: () -> Unit,
    /** Opens the server's form in Settings, to put right what kept a book from coming. */
    val onEditServer: (Server) -> Unit,
    /** The server with this id was added, with folders for the library to look through. */
    val onServerAdded: (String) -> Unit,
    val addedServer: () -> String?,
    val onAnnounce: () -> Unit,
    /** Shows the book file at this path in its folder, in the library. */
    val onShowInFolder: (String) -> Unit,
    val inFolder: () -> String?,
    val onShownInFolder: () -> Unit,
)

/**
 * What's carried from one screen to the library: the server just [added], and the book file to show
 * [inFolder].
 */
private class Crossed(val added: MutableState<String?>, val inFolder: MutableState<String?>)

/** The ways between places, going to a place with [goTo], and keeping what's [crossed] over. */
private fun crossingsOf(histories: Histories, goTo: (Place) -> Unit, crossed: Crossed) =
    Crossings(
        onChooseFolders = {
            goTo(Place.Settings)
            histories.settings.retainAll(listOf(SettingsHome))
            histories.settings.add(LibraryFolders)
        },
        onAddServer = {
            goTo(Place.Settings)
            histories.settings.retainAll(listOf(SettingsHome))
            histories.settings.add(AddServerPage)
        },
        onEditServer = { server ->
            goTo(Place.Settings)
            histories.settings.retainAll(listOf(SettingsHome))
            histories.settings.add(ServerFormPage(server.kind, server.id))
        },
        onServerAdded = { serverId ->
            goTo(Place.Library)
            histories.settings.retainAll(listOf(SettingsHome))
            histories.library.retainAll(listOf(LibraryHome))
            crossed.added.value = serverId
        },
        // Read where it's shown, as the screens are made once and don't see it change.
        addedServer = { crossed.added.value },
        onAnnounce = { crossed.added.value = null },
        onShowInFolder = { path ->
            goTo(Place.Library)
            histories.library.backTo(LibraryHome)
            crossed.inFolder.value = path
        },
        inFolder = { crossed.inFolder.value },
        onShownInFolder = { crossed.inFolder.value = null },
    )

/** Each place's history of screens. */
private class Histories(
    val library: NavBackStack<NavKey>,
    val jobs: NavBackStack<NavKey>,
    val settings: NavBackStack<NavKey>,
) {
    fun of(place: Place) =
        when (place) {
            Place.Library -> library
            Place.Jobs -> jobs
            Place.Settings -> settings
        }
}

/**
 * The screens to show in [place]. Every history is decorated all the time, so a place out of sight
 * keeps its screens' state, and the library sits under the other places, so back from their first
 * screen goes to the library.
 */
@Composable
private fun rememberEntries(
    place: Place,
    histories: Histories,
    crossings: Crossings,
): List<NavEntry<NavKey>> {
    val decorators: List<NavEntryDecorator<NavKey>> =
        listOf(
            rememberSaveableStateHolderNavEntryDecorator(),
            rememberViewModelStoreNavEntryDecorator(),
        )
    val library =
        rememberDecoratedNavEntries(
            histories.library,
            decorators,
            screensFor(Place.Library, histories.library, crossings),
        )
    val jobs =
        rememberDecoratedNavEntries(
            histories.jobs,
            decorators,
            screensFor(Place.Jobs, histories.jobs, crossings),
        )
    val settings =
        rememberDecoratedNavEntries(
            histories.settings,
            decorators,
            screensFor(Place.Settings, histories.settings, crossings),
        )
    return when (place) {
        Place.Library -> library
        Place.Jobs -> library + jobs
        Place.Settings -> library + settings
    }
}

/** What each key shows in [place]. What's opened from a place goes on top of its [history]. */
private fun screensFor(place: Place, history: NavBackStack<NavKey>, crossings: Crossings) =
    entryProvider {
        // Each place keeps its own state for a screen, should two places ever open the same one.
        val keyIn: (NavKey) -> Any = { "${place.name}/$it" }
        entry<LibraryHome>(keyIn) {
            LibraryRoute(
                onChooseFolders = crossings.onChooseFolders,
                onOpenBook = {
                    history.open(ReadBook(it.fingerprint, it.path, it.title), from = LibraryHome)
                },
                onAddServer = crossings.onAddServer,
                onEditServer = crossings.onEditServer,
                addedServer = crossings.addedServer(),
                onAnnounce = crossings.onAnnounce,
                onOneBook = { book, action ->
                    history.open(screenFor(book, action), from = LibraryHome)
                },
                onEditBooks = { books ->
                    history.open(EditBooks(books.map { it.path }), from = LibraryHome)
                },
                onMoveBooks = { books ->
                    val paths = books.map { files -> files.map { it.path } }
                    history.open(MoveBooks(paths), from = LibraryHome)
                },
                showInFolder = crossings.inFolder(),
                onShownInFolder = crossings.onShownInFolder,
            )
        }
        bookScreens(keyIn, history, crossings)
        entry<JobsHome>(keyIn) { JobsRoute(onRead = { history.open(it, from = JobsHome) }) }
        entry<SettingsHome>(keyIn) {
            SettingsRoute(
                onReadingDefaults = { history.open(ReadingDefaultsPage, from = SettingsHome) },
                onLibraryFolders = { history.open(LibraryFolders, from = SettingsHome) },
                onServer = {
                    history.open(ServerFormPage(it.kind, it.id), from = SettingsHome)
                },
                onAddServer = { history.open(AddServerPage, from = SettingsHome) },
                onSync = { history.open(SyncPage, from = SettingsHome) },
                onTextRecognition = { history.open(TextRecognitionPage, from = SettingsHome) },
                onLicences = { history.open(Licences, from = SettingsHome) },
            )
        }
        folderScreens(keyIn, history)
        serverScreens(keyIn, history, crossings)
        syncScreens(keyIn, history)
        entry<ReadingDefaultsPage>(keyIn) {
            ReadingDefaultsRoute(onBack = { history.leave(ReadingDefaultsPage) })
        }
        entry<TextRecognitionPage>(keyIn) {
            TextRecognitionRoute(onBack = { history.leave(TextRecognitionPage) })
        }
        entry<Licences>(keyIn) { LicencesScreen(onBack = { history.leave(Licences) }) }
    }

/**
 * A book's own screens, opened over the library in [history]: the reader, Details, Edit details,
 * Move or copy, Clean up, and Convert to UTF-8, which a guide the reader can't read opens in the
 * reader's place, as there's nothing to go back to there.
 */
private fun EntryProviderScope<NavKey>.bookScreens(
    keyIn: (NavKey) -> Any,
    history: NavBackStack<NavKey>,
    crossings: Crossings,
) {
    entry<ReadBook>(keyIn) { book ->
        ReaderRoute(
            book = book,
            onBack = { history.leave(book) },
            onEditServer = crossings.onEditServer,
            onConvertGuide = {
                history.swap(book, ConvertGuide(book.fingerprint, book.path, book.title))
            },
        )
    }
    entry<CleanUpBook>(keyIn) { book ->
        val onClose = { history.leave(book) }
        if (serverIdOf(book.path) == null) {
            CleanUpRoute(book = book, onClose = onClose)
        } else {
            val read = ReadBook(book.fingerprint, book.path, book.title)
            WithServerCopy(read, onClose, crossings.onEditServer) { copy ->
                // A server's book changed since the library looked is cleaned up as it is now.
                val now = book.copy(fingerprint = copy.fingerprint)
                CleanUpRoute(book = now, onClose = onClose, copy = copy.path)
            }
        }
    }
    entry<BookDetailsPage>(keyIn) { page ->
        BookDetailsRoute(
            page = page,
            onRead = { history.open(ReadBook(it.fingerprint, it.path, it.title), from = page) },
            onEdit = { history.open(EditBooks(listOf(page.path)), from = page) },
            onBack = { history.leave(page) },
            // Once, while Details is on top: a second tap as it fades out asks for nothing more.
            onShowInFolder = { path ->
                if (history.lastOrNull() == page) crossings.onShowInFolder(path)
            },
        )
    }
    entry<EditBooks>(keyIn) { books ->
        EditBooksRoute(key = books, onClose = { history.leave(books) })
    }
    entry<MoveBooks>(keyIn) { books ->
        MoveBooksRoute(key = books, onClose = { history.leave(books) })
    }
    entry<ConvertGuide>(keyIn) { guide ->
        val onClose = { history.leave(guide) }
        if (serverIdOf(guide.path) == null) {
            ConvertGuideRoute(book = guide, onClose = onClose)
        } else {
            val read = ReadBook(guide.fingerprint, guide.path, guide.title)
            WithServerCopy(read, onClose, crossings.onEditServer) { copy ->
                val now = guide.copy(fingerprint = copy.fingerprint)
                ConvertGuideRoute(book = now, onClose = onClose, copy = copy.path)
            }
        }
    }
}

/** The screen the actions open for [action] on [book]. */
private fun screenFor(book: BookItem, action: OneBookAction): NavKey =
    when (action) {
        OneBookAction.Details -> BookDetailsPage(book.fingerprint, book.path)
        OneBookAction.CleanUp,
        OneBookAction.FixDetails ->
            CleanUpBook(book.fingerprint, book.path, book.title, action == OneBookAction.FixDetails)
        OneBookAction.ConvertGuide -> ConvertGuide(book.fingerprint, book.path, book.title)
    }

/** Sync, and choosing the folder it goes through, opened over Settings in [history]. */
private fun EntryProviderScope<NavKey>.syncScreens(
    keyIn: (NavKey) -> Any,
    history: NavBackStack<NavKey>,
) {
    entry<SyncPage>(keyIn) {
        SyncRoute(
            onBack = { history.leave(SyncPage) },
            onChoose = { serverId, folder ->
                history.open(ChooseSyncFolder(serverId, folder), from = SyncPage)
            },
            onAddServer = { history.open(AddServerPage, from = SyncPage) },
        )
    }
    entry<ChooseSyncFolder>(keyIn) { key ->
        SyncFolderRoute(key = key, onClose = { history.leave(key) })
    }
}

/**
 * Settings › Library folders, and choosing the device's folders from it, opened over Settings in
 * [history].
 */
private fun EntryProviderScope<NavKey>.folderScreens(
    keyIn: (NavKey) -> Any,
    history: NavBackStack<NavKey>,
) {
    entry<LibraryFolders>(keyIn) {
        LibraryFoldersRoute(
            onBack = { history.leave(LibraryFolders) },
            onAddOnDevice = { history.open(ChooseDeviceFolders, from = LibraryFolders) },
            onAddOn = { history.open(ChooseServerFolders(it), from = LibraryFolders) },
        )
    }
    entry<ChooseDeviceFolders>(keyIn) {
        val close = { history.leave(ChooseDeviceFolders) }
        ChooseFoldersRoute(serverId = null, onFinish = close, onBack = close)
    }
}

/** Adding a server, editing one and choosing its folders, opened over Settings in [history]. */
private fun EntryProviderScope<NavKey>.serverScreens(
    keyIn: (NavKey) -> Any,
    history: NavBackStack<NavKey>,
    crossings: Crossings,
) {
    entry<AddServerPage>(keyIn) {
        AddServerScreen(
            onPick = { history.open(ServerFormPage(it), from = AddServerPage) },
            onBack = { history.leave(AddServerPage) },
        )
    }
    entry<ServerFormPage>(keyIn) { page ->
        ServerFormRoute(
            kind = page.kind,
            serverId = page.serverId,
            // Saved or removed: back to Settings, which lists the servers.
            onDone = { history.backTo(SettingsHome) },
            onChooseFolders = {
                // A server added from Sync goes back to Sync, which it was added for.
                if (page.serverId == null && SyncPage in history) history.backTo(SyncPage)
                else history.chooseFoldersOn(it, justAdded = page.serverId == null)
            },
            onFolders = { history.open(ChooseServerFolders(it), from = page) },
            onBack = { history.leave(page) },
        )
    }
    entry<ChooseServerFolders>(keyIn) { page ->
        ChooseFoldersRoute(
            serverId = page.serverId,
            onFinish = {
                if (page.justAdded) crossings.onServerAdded(page.serverId) else history.leave(page)
            },
            onBack = { history.leave(page) },
        )
    }
}

/**
 * Opens [key]'s screen over [from]'s, if that's still on top: a second tap on what opens it, while
 * the new screen fades in, doesn't open it twice.
 */
private fun NavBackStack<NavKey>.open(key: NavKey, from: NavKey) {
    if (lastOrNull() == from) add(key)
}

/** Opens [key]'s screen in place of [from]'s, if that's still on top, as [open] does over it. */
private fun NavBackStack<NavKey>.swap(from: NavKey, key: NavKey) {
    if (lastOrNull() == from) set(lastIndex, key)
}

/**
 * Back from [key]'s screen, if it's still on top: a second tap on its back button while it fades
 * out doesn't take the screen under it too.
 */
private fun NavBackStack<NavKey>.leave(key: NavKey) {
    if (lastOrNull() == key) removeLastOrNull()
}

/**
 * On to choosing the folders on the server with [serverId], just saved, over Settings: one
 * [justAdded], or one moved to a new share.
 */
private fun NavBackStack<NavKey>.chooseFoldersOn(serverId: String, justAdded: Boolean) {
    backTo(SettingsHome)
    add(ChooseServerFolders(serverId, justAdded))
}

/** Back to [key]'s screen, leaving every screen opened over it. */
private fun NavBackStack<NavKey>.backTo(key: NavKey) {
    while (size > 1 && lastOrNull() != key) removeLastOrNull()
}

/** Screens change with a short, calm crossfade; in e-ink, at once. */
private fun screenChange(eink: Boolean): ContentTransform =
    if (eink) {
        EnterTransition.None togetherWith ExitTransition.None
    } else {
        fadeIn(tween(SCREEN_MILLIS)) togetherWith fadeOut(tween(SCREEN_MILLIS))
    }

private const val SCREEN_MILLIS = 250

/** Material's medium width class starts here: a tablet, or a phone on its side. */
private val RAIL_FROM = 600.dp

internal const val NAVIGATION_BAR = "navigation-bar"
internal const val NAVIGATION_RAIL = "navigation-rail"
