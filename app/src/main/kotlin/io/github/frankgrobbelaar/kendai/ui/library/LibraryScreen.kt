package io.github.frankgrobbelaar.kendai.ui.library

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.frankgrobbelaar.kendai.BookList
import io.github.frankgrobbelaar.kendai.Layout
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.SortBy
import io.github.frankgrobbelaar.kendai.books.FetchFailure
import io.github.frankgrobbelaar.kendai.files.openAllFilesAccess
import io.github.frankgrobbelaar.kendai.files.parentOf
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.ReadingStatus
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.ui.kit.BookTile
import io.github.frankgrobbelaar.kendai.ui.kit.Chips
import io.github.frankgrobbelaar.kendai.ui.kit.EmptyState
import io.github.frankgrobbelaar.kendai.ui.kit.FolderRow
import io.github.frankgrobbelaar.kendai.ui.kit.IconTile
import io.github.frankgrobbelaar.kendai.ui.kit.InkButton
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiDialog
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiSnackbar
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiTopBar
import io.github.frankgrobbelaar.kendai.ui.kit.LinkButton
import io.github.frankgrobbelaar.kendai.ui.kit.ProgressLine
import io.github.frankgrobbelaar.kendai.ui.kit.bookCountLabel
import io.github.frankgrobbelaar.kendai.ui.kit.windowAtLeast
import io.github.frankgrobbelaar.kendai.ui.reader.pages.PasswordFor
import io.github.frankgrobbelaar.kendai.ui.reader.pages.PasswordSheet
import io.github.frankgrobbelaar.kendai.ui.servers.TryAgainOrEdit
import io.github.frankgrobbelaar.kendai.ui.servers.refusalOf
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners
import kotlinx.coroutines.delay

@Composable
fun LibraryRoute(
    onChooseFolders: () -> Unit,
    onOpenBook: (BookItem) -> Unit,
    onAddServer: () -> Unit,
    modifier: Modifier = Modifier,
    onEditServer: (Server) -> Unit = {},
    /** A server just added, whose books the library says it's finding, until it has. */
    addedServer: String? = null,
    onAnnounce: () -> Unit = {},
    onOneBook: (book: BookItem, action: OneBookAction) -> Unit = { _, _ -> },
    onEditBooks: (List<BookItem>) -> Unit = {},
    onMoveBooks: (books: List<List<BookItem>>) -> Unit = {},
    /** A book file Show in folder asked for from elsewhere, as Details does, until it's shown. */
    showInFolder: String? = null,
    onShownInFolder: () -> Unit = {},
    viewModel: LibraryViewModel = viewModel(factory = LibraryViewModel.Factory),
    otherApps: OtherAppsViewModel = viewModel(factory = OtherAppsViewModel.Factory),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    WhenAsked(showInFolder, act = viewModel.inFolder::show, onDone = onShownInFolder)
    WhenAsked(addedServer, act = viewModel::announce, onDone = onAnnounce)
    HandingOver(
        state = otherApps.state.collectAsStateWithLifecycle().value,
        onCancel = otherApps::cancel,
        onRetry = otherApps::retry,
        onEditServer = onEditServer,
        onHandedOver = otherApps::handedOver,
    )
    // Android's settings are another app: look again whenever kendai comes back.
    LifecycleResumeEffect(viewModel) {
        viewModel.recheckAccess()
        onPauseOrDispose {}
    }
    // Back goes up a folder or a group, to the view's top, or from a page of Home's to Home,
    // then out.
    BackHandler(enabled = state.canGoUp, onBack = viewModel::up)
    // While choosing books, Back stops choosing first.
    BackHandler(enabled = state.selected.isNotEmpty(), onBack = viewModel::clearSelection)
    val notifying = rememberAskToNotify()
    Box(modifier) {
        LibraryScreen(
            state = state,
            onView = viewModel::show,
            onOpenFolder = viewModel::open,
            onPlace = viewModel::showPlace,
            onRefresh = viewModel::refresh,
            onAllowAccess = { openAllFilesAccess(context) },
            onChooseFolders = onChooseFolders,
            onOpenBook = onOpenBook,
            onToggle = viewModel::toggle,
            onSelectAll = viewModel::selectAll,
            onClearSelection = viewModel::clearSelection,
            servers =
                ServerActions(
                    onAdd = onAddServer,
                    onDecline = viewModel::declineServerOffer,
                    onDismissAdded = viewModel::dismissAdded,
                    onViewAdded = viewModel::viewAdded,
                    onRetryLook = viewModel::retryLook,
                    onShowLookFailed = viewModel::showLookFailed,
                    onEdit = onEditServer,
                ),
            organise = organiseActionsOf(viewModel),
            onConvert = { into ->
                notifying()
                viewModel.files.convert(into)
            },
            sheet =
                SheetActions(
                    screens = screensOf(viewModel, onOneBook, onEditBooks, onMoveBooks),
                    changes = fileChangesOf(viewModel, notifying),
                    outside = outsideOf(viewModel, otherApps, eink = Washi.eink),
                    reading = readingChangesOf(viewModel),
                    onAsking = viewModel::holdChosen,
                ),
            onPointedOut = viewModel.inFolder::pointedOut,
        )
        ConvertingAsks(viewModel.converting)
    }
}

/**
 * What [converting] asks and says as conversions start: the password of each PDF locked with one,
 * in turn, and otherwise how far the PDFs to convert are opened to find those.
 */
@Composable
private fun ConvertingAsks(converting: Converting) {
    val asked = converting.password.collectAsStateWithLifecycle().value
    val opening = converting.opening.collectAsStateWithLifecycle().value
    if (asked != null) ConvertPassword(converting, asked)
    else OpeningPdfsDialog(opening, onCancel = converting::stopOpening)
}

/**
 * How far the PDFs to convert are [opening], with Cancel ([onCancel]), once that's taken half a
 * second, as it can for many or big PDFs, or while a job has PDFium.
 */
@Composable
private fun OpeningPdfsDialog(opening: OpeningPdfs?, onCancel: () -> Unit) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(opening != null) {
        shown = false
        if (opening != null) {
            delay(OPENING_SHOWN_AFTER_MILLIS)
            shown = true
        }
    }
    if (!shown || opening == null) return
    val colors = MaterialTheme.colorScheme
    KendaiDialog(
        title = stringResource(R.string.convert_opening_title),
        onDismiss = onCancel,
        buttons = { LinkButton(text = stringResource(R.string.cancel), onClick = onCancel) },
    ) {
        Text(
            text = stringResource(R.string.convert_opening),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        // Not a live region: it changes as each opens.
        Text(
            text = stringResource(R.string.convert_opened, opening.opened, opening.of),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
        ProgressLine(
            fraction = opening.opened.toFloat() / opening.of,
            track = colors.outlineVariant,
            fill = colors.primary,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** Asks for the password [asked] for, of a PDF locked with one that [converting] is to convert. */
@Composable
private fun ConvertPassword(converting: Converting, asked: PasswordAsk) {
    PasswordSheet(
        name = asked.title,
        wrong = asked.wrong,
        trying = asked.trying,
        onOpen = converting::unlock,
        onBack = converting::skip,
        purpose = PasswordFor.Converting,
    )
}

/**
 * Does [act] with what's [asked] from another screen, once it's asked, then says it's done
 * ([onDone]), so it's done once.
 */
@Composable
private fun <T : Any> WhenAsked(asked: T?, act: (T) -> Unit, onDone: () -> Unit) {
    val acting by rememberUpdatedState(act)
    val done by rememberUpdatedState(onDone)
    LaunchedEffect(asked) {
        if (asked != null) {
            acting(asked)
            done()
        }
    }
}

/**
 * What hands the books chosen to other apps, through [otherApps], fetching in tenths in [eink], or
 * shows the one book in its folder: each ends the choosing as it starts, as Move or copy does.
 */
private fun outsideOf(viewModel: LibraryViewModel, otherApps: OtherAppsViewModel, eink: Boolean) =
    OutsideActions(
        onShare = {
            val books = viewModel.state.value.chosenFiles
            viewModel.clearSelection()
            otherApps.share(books, eink)
        },
        onOpenWith = {
            viewModel.state.value.chosenFiles.singleOrNull()?.let { book ->
                viewModel.clearSelection()
                otherApps.openWith(book, eink)
            }
        },
        onShowInFolder = {
            // The file chosen, first of its book's.
            viewModel.state.value.chosenFiles.singleOrNull()?.first()?.let {
                viewModel.inFolder.show(it.path)
            }
        },
    )

/**
 * What [viewModel] does with what reading has left of the books chosen, once asked: Export ends the
 * choosing once the highlights are saved or shared, as Clear reading data does.
 */
private fun readingChangesOf(viewModel: LibraryViewModel) =
    ReadingChanges(
        onClear = viewModel.reading::clear,
        exported = viewModel.reading::exported,
        onExported = viewModel::clearSelection,
    )

/**
 * Opens the screen for one book chosen ([onOneBook]), or Edit details ([onEditBooks]) for those
 * chosen, or Move or copy ([onMoveBooks]) for their files, each book's together, ending the
 * choosing as it opens, as it ends once books are converted.
 */
private fun screensOf(
    viewModel: LibraryViewModel,
    onOneBook: (book: BookItem, action: OneBookAction) -> Unit,
    onEditBooks: (List<BookItem>) -> Unit,
    onMoveBooks: (books: List<List<BookItem>>) -> Unit,
) =
    BookScreens(
        onOne = { book, action ->
            viewModel.clearSelection()
            onOneBook(book, action)
        },
        onEdit = { books ->
            viewModel.clearSelection()
            onEditBooks(books)
        },
        onMove = {
            val books = viewModel.state.value.chosenFiles
            viewModel.clearSelection()
            onMoveBooks(books)
        },
    )

/**
 * What [viewModel] does to the files of the books chosen, asking first to tell how the jobs it
 * starts go ([notifying]).
 */
private fun fileChangesOf(viewModel: LibraryViewModel, notifying: () -> Unit) =
    FileChanges(
        onKeepOffline = {
            notifying()
            viewModel.files.keepOffline()
        },
        onFreeOffline = viewModel.files::freeOffline,
        onDelete = {
            notifying()
            viewModel.files.delete()
        },
        onRename = {
            notifying()
            viewModel.files.rename(it)
        },
    )

/** What [viewModel] does with groups, Home's lists, marks and the search. */
private fun organiseActionsOf(viewModel: LibraryViewModel) =
    OrganiseActions(
        onUp = viewModel::up,
        onSeeAll = viewModel::seeAll,
        onOpenGroup = viewModel::openGroup,
        onOpenPinned = viewModel::openPinned,
        onMake = viewModel::makeGroup,
        onPin = viewModel::pinGroup,
        onRename = viewModel::renameGroup,
        onMove = viewModel::moveGroup,
        onDelete = viewModel::deleteGroup,
        onSetChosenIn = viewModel::setChosenIn,
        onMoveChosenTo = viewModel::moveChosenTo,
        onRemoveChosen = viewModel::removeChosen,
        onOpenCategory = viewModel.categories::open,
        marking =
            MarkActions(
                onMark = viewModel.marking::status,
                onFavour = viewModel.marking::favourite,
                onHide = viewModel.marking::hide,
            ),
        onHideFolder = viewModel.marking::hideFolder,
        search =
            LibrarySearchActions(
                onOpen = viewModel.search::open,
                onType = viewModel.search::type,
                onFilter = viewModel.search::filter,
                onClose = viewModel.search::close,
            ),
        sorting =
            SortActions(
                onSort = viewModel.sorting::sort,
                onLayout = viewModel.sorting::layout,
                onShowFinished = viewModel.sorting::showFinished,
            ),
        missing =
            MissingActions(
                onFind = viewModel.missing::find,
                onForget = viewModel.missing::forget,
                onRemove = viewModel.missing::remove,
            ),
    )

/**
 * Asks Android to let kendai notify, unless it does already: a job says how it's going in a
 * notification, which Android asks about the first time.
 */
@Composable
internal fun rememberAskToNotify(): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    return remember(context, launcher) {
        {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val notify = Manifest.permission.POST_NOTIFICATIONS
                val granted = PackageManager.PERMISSION_GRANTED
                if (ContextCompat.checkSelfPermission(context, notify) != granted) {
                    launcher.launch(notify)
                }
            }
        }
    }
}

/**
 * The library, as on the design's library board: Home with the books being read, the groups pinned
 * there and what was added recently; Groups, the user's own shelves; and Folders, the real folders
 * that hold books. Pulling the list down looks for books again. A long press on a book starts
 * choosing books, as on the design's Selecting board, for the actions sheet.
 */
@Composable
fun LibraryScreen(
    state: LibraryUiState,
    onView: (LibraryView) -> Unit,
    onOpenFolder: (String?) -> Unit,
    onPlace: (Place) -> Unit,
    onRefresh: () -> Unit,
    onAllowAccess: () -> Unit,
    onChooseFolders: () -> Unit,
    onOpenBook: (BookItem) -> Unit,
    onToggle: (BookItem) -> Unit,
    onSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    onConvert: (BookFormat) -> Unit,
    modifier: Modifier = Modifier,
    servers: ServerActions = ServerActions({}, {}, {}, {}, {}, {}),
    organise: OrganiseActions = OrganiseActions(),
    sheet: SheetActions = SheetActions(),
    onPointedOut: () -> Unit = {},
) {
    val opened = rememberOpened(onClearSelection)
    // The actions are for the books chosen: once none are, they're closed for good. None are
    // until the library's loaded, as kendai comes back after Android closed it behind its back.
    val noneChosen = state.loaded && state.selected.isEmpty()
    LaunchedEffect(noneChosen) { if (noneChosen) opened.noneChosen() }
    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Top(
                state = state,
                onView = onView,
                onSelectAll = onSelectAll,
                onClearSelection = onClearSelection,
                onMore = { opened.more(chosen = state.selected.isNotEmpty()) },
                onAsk = opened::ask,
                onAsking = sheet.onAsking,
                organise = organise,
            )
            Shelves(
                state = state,
                taps =
                    remember(onOpenBook, onToggle) {
                        BookTaps(onOpenBook, onToggle) { opened.actAlone(it, onToggle) }
                    },
                onRefresh = onRefresh,
                onOpenFolder = onOpenFolder,
                onPlace = onPlace,
                onAllowAccess = onAllowAccess,
                onChooseFolders = onChooseFolders,
                servers = servers,
                organise = organise,
                onAsk = opened::ask,
                onSortAndView = { opened.sorting = true },
                onPointedOut = onPointedOut,
            )
        }
        LookSnackbar(state, servers, Modifier.align(Alignment.BottomCenter))
    }
    // The sheets wait for the library, which brings back the books chosen and the list sorted, as
    // do the questions about the books chosen, which go if none are.
    if (!state.loaded) return
    SortAndViewSheet(state, opened.sorting, organise.sorting, onClose = { opened.sorting = false })
    ChosenActions(state, opened, onConvert, sheet, organise)
    opened.asking?.let { question ->
        GroupQuestions(
            asking = question,
            state = state,
            actions = organise,
            onAsk = opened::ask,
            onDoneChoosing = onClearSelection,
            onSortAndView = { opened.sorting = true },
        )
    }
}

/**
 * The actions sheet for the books chosen in [state], while it's [opened], doing what [sheet] does
 * with them; the question its Rename or Delete asks once before their files change; and the one
 * Export or Clear reading data asks before what reading has left of them is written out or
 * forgotten. The questions are about the books chosen, so they go with them: once none are, they're
 * closed for good, as when kendai comes back to one without them after Android closed it behind its
 * back, so it isn't asked of the next books chosen.
 */
@Composable
private fun ChosenActions(
    state: LibraryUiState,
    opened: Opened,
    onConvert: (BookFormat) -> Unit,
    sheet: SheetActions,
    organise: OrganiseActions,
) {
    var question by rememberSaveable { mutableStateOf<FileQuestion?>(null) }
    var readingQuestion by rememberSaveable { mutableStateOf<ReadingQuestion?>(null) }
    val noneChosen = state.selected.isEmpty()
    LaunchedEffect(noneChosen) {
        if (noneChosen) {
            question = null
            readingQuestion = null
        }
    }
    // What a row's More opened: the sheet, and any question it asked.
    val asked = question != null || readingQuestion != null || opened.asking?.aboutChosen == true
    val open = opened.acting || asked
    LaunchedEffect(open) { if (!open) opened.forgetAlone() }
    if (noneChosen) return
    if (opened.acting) {
        // Each question holds the books chosen as they are, so it's about those books.
        ChosenSheet(
            state = state,
            onClose = opened::close,
            onDismiss = opened::dismiss,
            onAsk = {
                sheet.onAsking()
                opened.ask(it)
            },
            onConvert = onConvert,
            sheet = sheet,
            organise = organise,
            onReadingQuestion = {
                sheet.onAsking()
                readingQuestion = it
            },
        ) {
            sheet.onAsking()
            question = it
        }
    }
    question?.let {
        FileQuestions(it, state, sheet.changes) {
            question = null
            opened.answer()
        }
    }
    readingQuestion?.let {
        ReadingQuestions(it, state, sheet.reading) {
            readingQuestion = null
            opened.answer()
        }
    }
}

/**
 * The actions sheet for the books chosen in [state], which each action closes ([onClose]) as it's
 * taken, as does [onDismiss] without one: putting the books in a group asks which ([onAsk]),
 * [organise] takes them out of the group open and marks them, and [sheet] does the rest, but for
 * Rename and Delete, which ask first ([onQuestion]), as Export and Clear reading data do
 * ([onReadingQuestion]).
 */
@Composable
private fun ChosenSheet(
    state: LibraryUiState,
    onClose: () -> Unit,
    onDismiss: () -> Unit,
    onAsk: (Asking) -> Unit,
    onConvert: (BookFormat) -> Unit,
    sheet: SheetActions,
    organise: OrganiseActions,
    onReadingQuestion: (ReadingQuestion) -> Unit,
    onQuestion: (FileQuestion) -> Unit,
) {
    val marking = organise.marking
    val changes = sheet.changes
    val outside = sheet.outside
    fun closing(action: () -> Unit): () -> Unit = {
        onClose()
        action()
    }
    ActionsSheet(
        books = state.chosen,
        frees = state.chosenFiles.sumOf { files -> files.sumOf { it.size } },
        conversions = state.conversions,
        offline = state.offline,
        onConvert = {
            onClose()
            onConvert(it)
        },
        onKeepOffline = closing(changes.onKeepOffline),
        onFreeOffline = closing(changes.onFreeOffline),
        onDismiss = onDismiss,
        cleanUp = state.cleanUp,
        fixDetails = state.fixDetails,
        convertGuide = state.convertGuide,
        // Choosing ends as the books' screen opens, which closes the sheet.
        screens = sheet.screens,
        group = state.group?.name,
        grouping =
            Grouping(
                onAdd = closing { onAsk(Asking.AddChosen) },
                onMove = closing { onAsk(Asking.MoveChosen) },
                onRemove = closing(organise.onRemoveChosen),
            ),
        marks = state.marks,
        marking =
            MarkActions(
                onMark = {
                    onClose()
                    marking.onMark(it)
                },
                onFavour = {
                    onClose()
                    marking.onFavour(it)
                },
                onHide = closing(marking.onHide),
            ),
        files =
            FileActions(
                onRename = closing { onQuestion(FileQuestion.Rename) },
                onDelete = closing { onQuestion(FileQuestion.Delete) },
            ),
        reading = state.chosenReading,
        readingActions =
            ReadingActions(
                onExport = closing { onReadingQuestion(ReadingQuestion.Export) },
                onClear = closing { onReadingQuestion(ReadingQuestion.Clear) },
            ),
        outside =
            OutsideActions(
                onShare = closing(outside.onShare),
                onOpenWith = closing(outside.onOpenWith),
                onShowInFolder = closing(outside.onShowInFolder),
            ),
        // In the folder view, a book's folder is the one open, but in the search.
        folderShown = !state.choosesBooks,
    )
}

/**
 * What the actions sheet does with the books chosen, but for organising and converting them:
 * [screens] opens a screen for them, [changes] changes their files, [outside] hands them to other
 * apps or shows the one in its folder, and [reading] exports or forgets what reading has left of
 * them. [onAsking] is told as a question about them is asked, from the sheet or the selecting bar,
 * to hold them as they are, so it's about those books.
 */
class SheetActions(
    val screens: BookScreens = BookScreens(),
    val changes: FileChanges = FileChanges(),
    val outside: OutsideActions = OutsideActions(),
    val reading: ReadingChanges = ReadingChanges(),
    val onAsking: () -> Unit = {},
)

/**
 * What a list of books' Sort and view sheet sets: its order, its layout, and its books finished.
 */
class SortActions(
    val onSort: (BookList, SortBy) -> Unit = { _, _ -> },
    val onLayout: (BookList, Layout) -> Unit = { _, _ -> },
    val onShowFinished: (BookList, show: Boolean) -> Unit = { _, _ -> },
)

/**
 * What can be done with groups and Home's lists from the library: going up from a page of Home's, a
 * group or an author's, a series' or a kind's page, opening one, making, pinning, renaming, moving
 * and deleting groups, and putting the books chosen in groups or taking them out; then [marking]
 * the books chosen, hiding a folder ([onHideFolder]), the [search], [sorting] each list of books,
 * and what's done about a book [missing] from its groups.
 */
class OrganiseActions(
    val onUp: () -> Unit = {},
    val onSeeAll: (HomeList?) -> Unit = {},
    val onOpenGroup: (String?) -> Unit = {},
    val onOpenPinned: (String) -> Unit = {},
    val onMake: (name: String, parent: String?, forChosen: ForChosen?) -> Unit = { _, _, _ -> },
    val onPin: (id: String, pinned: Boolean) -> Unit = { _, _ -> },
    val onRename: (id: String, name: String) -> Unit = { _, _ -> },
    val onMove: (id: String, parent: String?) -> Unit = { _, _ -> },
    val onDelete: (id: String, withGroupsInside: Boolean) -> Unit = { _, _ -> },
    val onSetChosenIn: (id: String, inside: Boolean) -> Unit = { _, _ -> },
    val onMoveChosenTo: (id: String) -> Unit = {},
    val onRemoveChosen: () -> Unit = {},
    /** Opens the page of the author, series or kind with this key in this view, if it's showing. */
    val onOpenCategory: (LibraryView, String) -> Unit = { _, _ -> },
    val marking: MarkActions = MarkActions(),
    val onHideFolder: (path: String) -> Unit = {},
    val search: LibrarySearchActions = LibrarySearchActions(),
    val sorting: SortActions = SortActions(),
    val missing: MissingActions = MissingActions(),
)

/**
 * What's done about a book missing from its groups, by its fingerprint: [onFind] looks for it,
 * [onForget] stops saying how that went, and [onRemove] takes it out of its groups.
 */
class MissingActions(
    val onFind: (String) -> Unit = {},
    val onForget: () -> Unit = {},
    val onRemove: (String) -> Unit = {},
)

/**
 * The library's top: its bar, with Search, and the view chips; the search's bar; the bar of a page
 * of Home's, a group, or an author's, a series' or a kind's page, with Back, which goes up as
 * [organise] does; or, while books are being chosen, the selecting bar. More opens the actions for
 * the books chosen, the list's Sort and view, or what to do with the group open.
 */
@Composable
private fun Top(
    state: LibraryUiState,
    onView: (LibraryView) -> Unit,
    onSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    onMore: () -> Unit,
    onAsk: (Asking) -> Unit,
    onAsking: () -> Unit,
    organise: OrganiseActions,
) {
    val seeing = state.seeing.takeIf { state.view == LibraryView.Home }
    val group = state.group
    val category = state.category
    val searching = state.search
    Column {
        when {
            state.selected.isNotEmpty() ->
                ChoosingBar(
                    state = state,
                    onSelectAll = onSelectAll,
                    onClearSelection = onClearSelection,
                    onMore = onMore,
                    onAsk = onAsk,
                    onAsking = onAsking,
                    onMark = organise.marking.onMark,
                )
            searching != null ->
                SearchBar(searching.typed, organise.search.onType, organise.search.onClose)
            seeing != null ->
                KendaiTopBar(
                    title = listTitle(seeing),
                    subtitle = stringResource(R.string.library_home),
                    onBack = organise.onUp,
                ) {
                    MoreButton(onClick = onMore)
                }
            group != null ->
                KendaiTopBar(
                    title = group.name,
                    subtitle = stringResource(R.string.library_groups),
                    onBack = organise.onUp,
                ) {
                    IconButton(onClick = { onAsk(Asking.NewGroup(group.id)) }) {
                        Icon(
                            KendaiIcons.Add,
                            contentDescription = stringResource(R.string.groups_new),
                        )
                    }
                    IconButton(onClick = { onAsk(Asking.Menu(group.id)) }) {
                        Icon(
                            KendaiIcons.More,
                            contentDescription = stringResource(R.string.group_options),
                        )
                    }
                }
            category != null ->
                KendaiTopBar(
                    title = categoryName(category.name),
                    subtitle = viewName(state.view),
                    onBack = organise.onUp,
                ) {
                    MoreButton(onClick = onMore)
                }
            else -> LibraryBar(state, onView, onSearch = organise.search.onOpen, onMore = onMore)
        }
    }
}

/**
 * The library's own bar, with Search ([onSearch]) once there are books to search, and the folder
 * view's More, over the view chips.
 */
@Composable
private fun LibraryBar(
    state: LibraryUiState,
    onView: (LibraryView) -> Unit,
    onSearch: () -> Unit,
    onMore: () -> Unit,
) {
    KendaiTopBar(title = stringResource(R.string.nav_library)) {
        if (state.access && state.showsBooks) {
            IconButton(onClick = onSearch) {
                Icon(
                    KendaiIcons.Search,
                    contentDescription = stringResource(R.string.library_search),
                )
            }
        }
        if (state.view == LibraryView.Folders) MoreButton(onClick = onMore)
    }
    ViewChips(state.view, onView)
}

/**
 * The bar while books are being chosen, as on the design's Selecting board: how many, Add to group,
 * which asks which groups ([onAsk]), telling [onAsking] first, Mark finished while one of them
 * isn't ([onMark]), and More, over the line naming the list Select all chooses.
 */
@Composable
private fun ChoosingBar(
    state: LibraryUiState,
    onSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    onMore: () -> Unit,
    onAsk: (Asking) -> Unit,
    onAsking: () -> Unit,
    onMark: (ReadingStatus) -> Unit,
) {
    val count = state.selected.size
    Column {
        KendaiTopBar(
            title = pluralStringResource(R.plurals.selected_count, count, count),
            onBack = onClearSelection,
            backIcon = KendaiIcons.Close,
            backDescription = stringResource(R.string.selection_close),
        ) {
            IconButton(
                onClick = {
                    onAsking()
                    onAsk(Asking.AddChosen)
                }
            ) {
                Icon(
                    KendaiIcons.AddToGroup,
                    contentDescription = stringResource(R.string.action_add_to_group),
                )
            }
            if (state.marks.changes(ReadingStatus.Finished)) {
                IconButton(onClick = { onMark(ReadingStatus.Finished) }) {
                    Icon(
                        KendaiIcons.MarkFinished,
                        contentDescription = markLabel(ReadingStatus.Finished),
                    )
                }
            }
            MoreButton(onClick = onMore)
        }
        SelectionLine(state, onSelectAll)
    }
}

/**
 * The library's books, or what the search found; or, when there are none to show yet, why, and what
 * to do about it.
 */
@Composable
private fun Shelves(
    state: LibraryUiState,
    taps: BookTaps,
    onRefresh: () -> Unit,
    onOpenFolder: (String?) -> Unit,
    onPlace: (Place) -> Unit,
    onAllowAccess: () -> Unit,
    onChooseFolders: () -> Unit,
    servers: ServerActions,
    organise: OrganiseActions,
    onAsk: (Asking) -> Unit,
    onSortAndView: () -> Unit,
    onPointedOut: () -> Unit,
) {
    // Here, so each view keeps where it was scrolled to while the search is over it.
    val saved = rememberSaveableStateHolder()
    val search = state.search
    val list = state.bookList
    when {
        !state.access ->
            EmptyState(
                icon = KendaiIcons.Lock,
                title = stringResource(R.string.access_lost_title),
                body = stringResource(R.string.access_lost_body),
            ) {
                InkButton(text = stringResource(R.string.access_allow), onClick = onAllowAccess)
            }
        !state.hasFolders ->
            EmptyState(
                icon = KendaiIcons.Library,
                title = stringResource(R.string.library_empty_title),
                body = stringResource(R.string.library_empty_body),
            ) {
                InkButton(
                    text = stringResource(R.string.library_empty_action),
                    onClick = onChooseFolders,
                )
            }
        // Library folders lists them, each with Unhide.
        state.foldersHidden ->
            EmptyState(
                icon = KendaiIcons.EyeOff,
                title = stringResource(R.string.library_hidden_title),
                body = stringResource(R.string.library_hidden_body),
            ) {
                InkButton(
                    text = stringResource(R.string.library_hidden_action),
                    onClick = onChooseFolders,
                )
            }
        search != null ->
            SearchResults(state, search, taps, onSortAndView, onFilter = organise.search.onFilter)
        else ->
            Views(
                state = state,
                saved = saved,
                taps = taps,
                onRefresh = onRefresh,
                folderTaps = FolderTaps(onOpenFolder, onPlace, organise.onHideFolder, onPointedOut),
                groupTaps =
                    GroupTaps(
                        onOpen = organise.onOpenGroup,
                        onMenu = { onAsk(Asking.Menu(it)) },
                        onNew = { onAsk(Asking.NewGroup(state.group?.id)) },
                        missing = organise.missing,
                    ),
                servers = servers,
                organise = organise,
                onShowFinishedBooks = { list?.let { organise.sorting.onShowFinished(it, true) } },
            )
    }
}

@Composable
private fun MoreButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(onClick = onClick, modifier = modifier) {
        Icon(KendaiIcons.More, contentDescription = stringResource(R.string.more_options))
    }
}

/** The library's ways in: Home, Groups, Folders, Authors, Series and Kinds. */
@Composable
private fun ViewChips(
    view: LibraryView,
    onView: (LibraryView) -> Unit,
    modifier: Modifier = Modifier,
) {
    val views = LibraryView.entries
    Chips(
        count = views.size,
        label = { viewName(views[it]) },
        selected = views.indexOf(view),
        onSelect = { onView(views[it]) },
        modifier = modifier,
    )
}

/** What [view] is called, as its chip and its pages' bars say. */
@Composable
private fun viewName(view: LibraryView): String =
    stringResource(
        when (view) {
            LibraryView.Home -> R.string.library_home
            LibraryView.Groups -> R.string.library_groups
            LibraryView.Folders -> R.string.library_folders
            LibraryView.Authors -> R.string.library_authors
            LibraryView.Series -> R.string.library_series
            LibraryView.Kinds -> R.string.library_kinds
        }
    )

/** Under the top bar while choosing: what the view or the search holds, and Select all. */
@Composable
private fun SelectionLine(
    state: LibraryUiState,
    onSelectAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val category = state.category
    val books = listedCount(state)
    val search = state.search
    val name =
        if (search != null) {
            // With no words, what the filters let through.
            val words = search.words
            if (words.isNullOrBlank()) stringResource(R.string.library_search)
            else stringResource(R.string.library_search_named, words)
        } else {
            when (state.view) {
                LibraryView.Home -> listTitle(state.seeing ?: HomeList.RecentlyAdded)
                LibraryView.Groups -> state.group?.name.orEmpty()
                LibraryView.Folders ->
                    state.shelf?.crumbs?.lastOrNull()?.name ?: placeName(state.place)
                LibraryView.Authors,
                LibraryView.Series,
                LibraryView.Kinds -> category?.let { categoryName(it.name) }.orEmpty()
            }
        }
    val where = stringResource(R.string.selection_in, name, books)
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = 44.dp).padding(start = 20.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = where,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        LinkButton(text = stringResource(R.string.select_all), onClick = onSelectAll)
    }
}

/**
 * How many books the selecting line says [state] lists: the search's as its count says them, "18
 * comics"; an author's, a series' or a kind's as its row counts them, "20 comics"; or as books.
 */
@Composable
private fun listedCount(state: LibraryUiState): String {
    val count = state.listed.size
    val search = state.search
    val category = state.category
    return when {
        search != null -> bookCountLabel(search.count)
        category != null ->
            categoryCount(category.count.kind, count, series = state.view == LibraryView.Series)
        else -> pluralStringResource(R.plurals.count_books, count, count)
    }
}

/**
 * What a tap on a book does: opens it, or with a long press starts choosing books with it; its
 * row's More opens the actions sheet for it alone ([onMore]). While choosing, a tap chooses a book
 * or puts it back.
 */
internal class BookTaps(
    val onOpen: (BookItem) -> Unit,
    val onToggle: (BookItem) -> Unit,
    val onMore: (BookItem) -> Unit = {},
)

/** The [taps] on [book], [selected] or not while choosing, or null when not choosing. */
internal fun Modifier.taps(
    taps: BookTaps,
    book: BookItem,
    selected: Boolean?,
    longPressLabel: String,
): Modifier =
    if (selected == null) {
        combinedClickable(
            onLongClickLabel = longPressLabel,
            onLongClick = { taps.onToggle(book) },
            onClick = { taps.onOpen(book) },
        )
    } else {
        toggleable(value = selected, role = Role.Checkbox, onValueChange = { taps.onToggle(book) })
    }

/** Whether [book] is chosen, while books are being chosen; null when they aren't. */
internal fun LibraryUiState.selectionOf(book: BookItem): Boolean? = selectionOf(selected, book)

/** Whether [book] is among the [selected], while books are being chosen; null when none are. */
internal fun selectionOf(selected: Set<String>, book: BookItem): Boolean? =
    if (selected.isEmpty()) null else book.path in selected

/**
 * The view chosen, which a pull looks for books again in. Each keeps its own scroll position, as do
 * Home's pages, each group and each folder.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Views(
    state: LibraryUiState,
    saved: SaveableStateHolder,
    taps: BookTaps,
    onRefresh: () -> Unit,
    folderTaps: FolderTaps,
    groupTaps: GroupTaps,
    servers: ServerActions,
    organise: OrganiseActions,
    onShowFinishedBooks: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pull = rememberPullToRefreshState()
    PullToRefreshBox(
        isRefreshing = state.refreshing,
        onRefresh = onRefresh,
        modifier = modifier.fillMaxSize(),
        state = pull,
        indicator = { PullIndicator(pull, state.refreshing, Modifier.align(Alignment.TopCenter)) },
    ) {
        val seeing = state.seeing
        when (state.view) {
            LibraryView.Home ->
                if (seeing == null) {
                    saved.SaveableStateProvider("home") {
                        Home(state, taps, servers, organise, onMenu = groupTaps.onMenu)
                    }
                } else {
                    saved.SaveableStateProvider("home/$seeing") {
                        state.reading?.let {
                            SeeAllPage(
                                list = seeing,
                                books = state.books,
                                choice = state.sortAndView,
                                sortedBy = state.seeingSortedBy,
                                finishedHidden = state.finishedHidden,
                                taps = taps,
                                selectionOf = state::selectionOf,
                                onShowFinishedBooks = onShowFinishedBooks,
                            )
                        }
                    }
                }
            LibraryView.Groups ->
                saved.SaveableStateProvider("groups/${state.group?.id}") {
                    GroupsView(state, taps, groupTaps, onShowFinishedBooks)
                }
            // Each place's folders too, so going back up returns to where you were.
            LibraryView.Folders ->
                saved.SaveableStateProvider(
                    "folders/${state.place.serverId}/${state.shelf?.folder}"
                ) {
                    Folders(state, taps, folderTaps, servers, onShowFinishedBooks)
                }
            // And each author's, series' and kind's page.
            LibraryView.Authors,
            LibraryView.Series,
            LibraryView.Kinds ->
                saved.SaveableStateProvider("${state.view}/${state.category?.key}") {
                    CategoryView(state, taps, organise.onOpenCategory, onShowFinishedBooks)
                }
        }
    }
}

/**
 * Home, as on the design's Home board: the books being read, the groups pinned there, and the books
 * found most recently, each with See all but the groups, which a long press asks about.
 */
@Composable
private fun Home(
    state: LibraryUiState,
    taps: BookTaps,
    servers: ServerActions,
    organise: OrganiseActions,
    onMenu: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val recent = state.recent ?: return
    val finding = state.finding
    val list = rememberLazyListState()
    val offer = state.offerServer
    // The offer comes in above the first item, which the list keeps in its place, out of sight;
    // a list at its top moves up to show it. Whether it was is read before it's laid out again.
    val atTop =
        remember(offer) {
            Snapshot.withoutReadObservation {
                list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0
            }
        }
    LaunchedEffect(offer) { if (offer && atTop) list.requestScrollToItem(0) }
    // Continue reading's cards scroll out to the screen's edges; the rest keep the list's margins.
    val edges = Modifier.padding(horizontal = 20.dp)
    val columns = windowAtLeast(COLUMNS_FROM)
    Box(modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            state = list,
            contentPadding = PaddingValues(top = 6.dp, bottom = 16.dp),
        ) {
            if (offer) item(key = "server-offer") { ServerOffer(servers, edges) }
            when {
                recent.isNotEmpty() ->
                    homeLists(
                        state = state,
                        taps = taps,
                        organise = organise,
                        onMenu = onMenu,
                        edges = edges,
                        columns = columns,
                    )
                finding != null ->
                    item(key = "finding") {
                        EmptyState(
                            icon = KendaiIcons.Library,
                            title = stringResource(R.string.finding_title),
                            body =
                                pluralStringResource(
                                    R.plurals.finding_so_far,
                                    finding.found,
                                    finding.found,
                                ),
                            modifier = Modifier.fillParentMaxSize().then(edges),
                        )
                    }
                else ->
                    item(key = "none") {
                        EmptyState(
                            icon = KendaiIcons.Library,
                            title = stringResource(R.string.library_none_title),
                            body = stringResource(R.string.library_none_body),
                            modifier = Modifier.fillParentMaxSize().then(edges),
                        )
                    }
            }
        }
    }
}

/**
 * What can be done about servers from the library: add one, or not now, the one added, a look that
 * couldn't finish, which is said for as many milliseconds as [onShowLookFailed] is told as it first
 * shows, and editing one out of reach.
 */
class ServerActions(
    val onAdd: () -> Unit,
    val onDecline: () -> Unit,
    val onDismissAdded: () -> Unit,
    val onViewAdded: () -> Unit,
    val onRetryLook: () -> Unit,
    val onShowLookFailed: (millis: Long) -> Unit,
    val onEdit: (Server) -> Unit = {},
)

/**
 * Home's offer to add a server, until there's one or it's turned down, as on the design's board.
 */
@Composable
private fun ServerOffer(servers: ServerActions, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier
            .padding(top = 8.dp, bottom = 8.dp)
            .fillMaxWidth()
            .background(colors.surfaceContainer, WashiCorners.Tile)
            .border(Washi.ruleWidth, colors.outlineVariant, WashiCorners.Tile)
            .padding(start = 16.dp, top = 16.dp, end = 10.dp, bottom = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(Modifier.padding(end = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                Modifier.size(40.dp)
                    .background(colors.primaryContainer, MaterialTheme.shapes.small),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    KendaiIcons.Nas,
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier.size(22.dp),
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.server_offer_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontSize = 18.sp,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = stringResource(R.string.server_offer_body),
                    style = MaterialTheme.typography.bodyMedium,
                    fontSize = 14.sp,
                    color = colors.onSurfaceVariant,
                )
            }
        }
        Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            LinkButton(
                text = stringResource(R.string.server_offer_not_now),
                onClick = servers.onDecline,
                color = colors.onSurfaceVariant,
            )
            LinkButton(text = stringResource(R.string.server_offer_title), onClick = servers.onAdd)
        }
    }
}

/**
 * What the library says of its looks: one that couldn't finish, said over the server just added
 * until the next starts, or how the server just added is going.
 */
@Composable
private fun LookSnackbar(
    state: LibraryUiState,
    servers: ServerActions,
    modifier: Modifier = Modifier,
) {
    // A server out of reach whose card shows says so there, with its own Try again.
    val failed =
        state.lookFailed?.takeIf {
            state.finding == null && !(it is LookFailed.OutOfReach && state.unreached != null)
        }
    val added = state.added
    when {
        failed != null ->
            LookFailedSnackbar(
                failed = failed,
                onRetry = servers.onRetryLook,
                onShow = servers.onShowLookFailed,
                modifier = modifier,
            )
        added != null ->
            AddedSnackbar(
                added = added,
                finding = state.finding != null,
                onView = servers.onViewAdded,
                onDismiss = servers.onDismissAdded,
                modifier = modifier,
            )
    }
}

/**
 * Says a server was added and how many of its books are found so far, as on the design's board. It
 * stays while books are being found, and goes a while after, or when it's seen. A screen reader is
 * told once that books are being found, and once how many were, not each one as it comes.
 */
@Composable
private fun AddedSnackbar(
    added: ServerAdded,
    finding: Boolean,
    onView: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dismiss by rememberUpdatedState(onDismiss)
    LaunchedEffect(finding) {
        if (!finding) {
            delay(ADDED_MILLIS)
            dismiss()
        }
    }
    val said =
        if (finding) {
            stringResource(R.string.server_adding_described, added.name)
        } else {
            pluralStringResource(
                R.plurals.server_added_described,
                added.books,
                added.name,
                added.books,
            )
        }
    KendaiSnackbar(
        text = pluralStringResource(R.plurals.server_added, added.books, added.name, added.books),
        said = said,
        action = stringResource(R.string.server_added_view),
        onAction = onView,
        modifier = modifier,
    )
}

private const val ADDED_MILLIS = 10_000L
private const val LOOK_FAILED_MILLIS = 10_000L

/** How long the PDFs to convert are opened before the library says so: most open in less. */
private const val OPENING_SHOWN_AFTER_MILLIS = 500L

/**
 * Says what went wrong looking for books, with Try again: a look that couldn't finish, or a server
 * out of reach, as the design's board 10.3 words it. It's said for a while, longer if the phone's
 * accessibility settings ask for more time to act, from when it first shows, as [onShow] is told.
 */
@Composable
private fun LookFailedSnackbar(
    failed: LookFailed,
    onRetry: () -> Unit,
    onShow: (millis: Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val show by rememberUpdatedState(onShow)
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(failed) {
        show(
            accessibility?.calculateRecommendedTimeoutMillis(
                LOOK_FAILED_MILLIS,
                containsIcons = false,
                containsText = true,
                containsControls = true,
            ) ?: LOOK_FAILED_MILLIS
        )
    }
    val text =
        when (failed) {
            is LookFailed.Unfinished ->
                if (failed.server == null) stringResource(R.string.look_failed)
                else stringResource(R.string.look_failed_on, failed.server)
            is LookFailed.OutOfReach ->
                if (failed.server == null) {
                    pluralStringResource(R.plurals.look_out_of_reach, failed.count, failed.count)
                } else {
                    stringResource(R.string.look_out_of_reach_on, failed.server)
                }
        }
    KendaiSnackbar(
        text = text,
        said = text,
        action = stringResource(R.string.look_retry),
        onAction = onRetry,
        modifier = modifier,
    )
}

/**
 * What a tap in the folder view does: opens a folder, or its tab's top for null, or a place; and
 * hiding a folder, which a long press on it offers ([onHide]). [onPointedOut] is told once the book
 * Show in folder asked for is pointed out.
 */
private class FolderTaps(
    val onOpenFolder: (String?) -> Unit,
    val onPlace: (Place) -> Unit,
    val onHide: (path: String) -> Unit,
    val onPointedOut: () -> Unit,
)

@Composable
private fun Folders(
    state: LibraryUiState,
    taps: BookTaps,
    folderTaps: FolderTaps,
    servers: ServerActions,
    onShowFinishedBooks: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shelf = state.shelf ?: return
    val onOpenFolder = folderTaps.onOpenFolder
    // The folder a long press asks about, by its path.
    var asked by rememberSaveable { mutableStateOf<String?>(null) }
    val grid = rememberLazyGridState()
    PointAt(state.pointed, shelf, state.sortAndView.layout, grid, folderTaps.onPointedOut)
    Column(modifier.fillMaxSize()) {
        Places(state.places, state.place, state.outOfReach.keys, folderTaps.onPlace)
        val unreached = state.unreached
        if (unreached != null) {
            Unreachable(unreached, servers, retrying = state.refreshing) { book ->
                LibraryRow(book, taps, state.selectionOf(book))
            }
            return@Column
        }
        Crumbs(placeName(state.place), shelf, onOpenFolder)
        BookGrid(sortedBy = shelf.sortedBy, state = grid) {
            folderRows(shelf, onOpen = onOpenFolder, onAsk = { asked = it })
            books(state, shelf, taps, onShowFinishedBooks)
        }
    }
    // A folder no longer shown asks nothing.
    shelf.folders
        .find { it.path == asked }
        ?.let { folder ->
            FolderMenu(
                folder = folder,
                onHide = {
                    asked = null
                    folderTaps.onHide(folder.path)
                },
                onDismiss = { asked = null },
            )
        }
}

/**
 * Scrolls the folder view's [grid] to the book file Show in folder [pointed] at, unless it's in
 * sight already, once [shelf] is of its folder; then it's pointed out ([onPointedOut]), or can't
 * be, as a finished book hidden there can't.
 */
@Composable
private fun PointAt(
    pointed: String?,
    shelf: Shelf,
    layout: Layout,
    grid: LazyGridState,
    onPointedOut: () -> Unit,
) {
    val pointedOut by rememberUpdatedState(onPointedOut)
    LaunchedEffect(pointed, shelf) {
        if (pointed == null || shelf.folder != parentOf(pointed)) return@LaunchedEffect
        val index = indexIn(shelf, layout, pointed)
        if (index != null && grid.layoutInfo.visibleItemsInfo.none { it.index == index }) {
            grid.scrollToItem(index)
        }
        pointedOut()
    }
}

/**
 * Where the book file at [path] is among the folder view's rows in [shelf], laid out as [layout]
 * says: after the folders, and the room above the covers; null if it isn't listed there.
 */
internal fun indexIn(shelf: Shelf, layout: Layout, path: String): Int? {
    val book = shelf.books.indexOfFirst { it.path == path }
    if (book < 0) return null
    val gap = if (layout == Layout.Covers) 1 else 0
    return shelf.folders.size + gap + book
}

/**
 * The folders inside the folder shown, or the library's at its top: a tap opens one ([onOpen]), and
 * a long press asks what to do with it ([onAsk]).
 */
private fun LazyGridScope.folderRows(
    shelf: Shelf,
    onOpen: (String) -> Unit,
    onAsk: (String) -> Unit,
) {
    items(shelf.folders, key = { "folder/${it.path}" }, span = { GridItemSpan(maxLineSpan) }) {
        FolderRow(
            name = it.name,
            detail = bookCountLabel(it.count),
            modifier =
                Modifier.combinedClickable(
                    onLongClickLabel = stringResource(R.string.folder_hide),
                    onLongClick = { onAsk(it.path) },
                    onClick = { onOpen(it.path) },
                ),
        ) {
            Icon(
                KendaiIcons.Chevron,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * The folder's own books, as the folder view's sort and view lays them out, each tapped as [taps]
 * says; or why there are none, with [onShowFinished] when they're finished and hidden.
 */
private fun LazyGridScope.books(
    state: LibraryUiState,
    shelf: Shelf,
    taps: BookTaps,
    onShowFinished: () -> Unit,
) {
    val none = shelf.folder != null && shelf.books.isEmpty() && shelf.folders.isEmpty()
    when {
        none && shelf.count.books > 0 -> allFinished(onShowFinished)
        none ->
            item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                EmptyState(
                    icon = KendaiIcons.Folder,
                    title = stringResource(R.string.no_books_here),
                    body = stringResource(R.string.library_folder_empty),
                    modifier = Modifier.padding(top = 48.dp),
                )
            }
        else ->
            bookItems(
                books = shelf.books,
                layout = state.sortAndView.layout,
                cover = {
                    val select = stringResource(R.string.select)
                    val selected = state.selectionOf(it)
                    BookTile(it, Modifier.taps(taps, it, selected, select), selected)
                },
                row = { LibraryRow(it, taps, state.selectionOf(it)) },
            )
    }
}

/**
 * A server out of reach, as on board 10.3: why, with Try again and Edit server, over its books kept
 * offline, which still open, each a [row].
 */
@Composable
private fun Unreachable(
    unreached: Unreached,
    servers: ServerActions,
    retrying: Boolean,
    modifier: Modifier = Modifier,
    row: @Composable (BookItem) -> Unit,
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 16.dp),
    ) {
        item(key = "why") {
            WhyUnreachable(
                unreached,
                retrying,
                onRetry = servers.onRetryLook,
                onEdit = { servers.onEdit(unreached.server) },
            )
        }
        if (unreached.kept.isNotEmpty()) {
            item(key = "kept") {
                Section(stringResource(R.string.library_kept_offline), Modifier.padding(top = 8.dp))
            }
            items(unreached.kept, key = { "book/${it.path}" }) { row(it) }
        }
    }
}

/**
 * Why a server can't be reached, its words as the reader's, on a hairline, with what to try: Try
 * again waits while [retrying].
 */
@Composable
private fun WhyUnreachable(
    unreached: Unreached,
    retrying: Boolean,
    onRetry: () -> Unit,
    onEdit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val rule = colors.outlineVariant
    val width = Washi.ruleWidth
    val on = unreached.server.name
    val (title, body) =
        when (unreached.why) {
            FetchFailure.OutOfReach ->
                stringResource(R.string.fetch_out_of_reach_title, on) to
                    stringResource(R.string.fetch_out_of_reach_body)
            FetchFailure.KeyChanged ->
                stringResource(R.string.key_changed_title, on) to
                    stringResource(R.string.key_changed_body)
            else ->
                stringResource(R.string.server_refused, on) to
                    refusalOf(unreached.why, unreached.server, name = "")
        }
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .drawBehind {
                    val y = size.height - width.toPx() / 2
                    drawLine(rule, Offset(0f, y), Offset(size.width, y), width.toPx())
                }
                .padding(top = 24.dp, bottom = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val icon =
            if (unreached.why == FetchFailure.OutOfReach) KendaiIcons.NasOff else KendaiIcons.Nas
        IconTile(icon, tint = colors.primary)
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 16.dp).semantics { heading() },
        )
        Text(
            text =
                if (unreached.kept.isEmpty()) body
                else stringResource(R.string.library_kept_still_open, body),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 10.dp),
        )
        TryAgainOrEdit(onRetry, onEdit, Modifier.padding(top = 16.dp), retrying = retrying)
    }
}

/**
 * Where the library's folders are, a tab each, as on the design's folders board: the device, then
 * each server, named as it is now. The one [shown] has a seal rule under it, they sit on a
 * hairline, and a server [unreachable] has a seal dot, as on board 10.3.
 */
@Composable
internal fun Places(
    places: List<Place>,
    shown: Place,
    unreachable: Set<String>,
    onPlace: (Place) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val rule = colors.outlineVariant
    val seal = colors.primary
    val width = Washi.ruleWidth
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .drawBehind {
                    val y = size.height - width.toPx() / 2
                    drawLine(rule, Offset(0f, y), Offset(size.width, y), width.toPx())
                }
                .horizontalScroll(rememberScrollState())
                .selectableGroup()
                .padding(start = 20.dp, end = 20.dp, top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        val outOfReach = stringResource(R.string.library_out_of_reach)
        places.forEach { place ->
            val selected = place.serverId == shown.serverId
            Row(
                modifier =
                    Modifier.selectable(
                            selected = selected,
                            role = Role.Tab,
                            onClick = { onPlace(place) },
                        )
                        .drawBehind {
                            if (selected) {
                                val y = size.height - 1.dp.toPx()
                                drawLine(seal, Offset(0f, y), Offset(size.width, y), 2.dp.toPx())
                            }
                        }
                        .padding(top = 8.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = placeName(place),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (selected) colors.onSurface else colors.onSurfaceVariant,
                )
                if (place.serverId in unreachable) {
                    Box(
                        Modifier.size(6.dp).background(seal, CircleShape).semantics {
                            contentDescription = outOfReach
                        }
                    )
                }
            }
        }
    }
}

/** [place]'s name, as its tab and the way down from it say it: "Device", or the server's name. */
@Composable
internal fun placeName(place: Place): String =
    when (place) {
        Place.Device -> stringResource(R.string.library_device)
        is Place.OnServer -> place.name
    }

/**
 * "Device › Books › Classics", from the [place] down, each step but the last a way back up, and
 * what's in it.
 */
@Composable
private fun Crumbs(
    place: String,
    shelf: Shelf,
    onOpenFolder: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.bodySmall
    val steps = listOf(place to null) + shelf.crumbs.map { it.name to it.folder }
    val folders =
        pluralStringResource(R.plurals.count_folders, shelf.folders.size, shelf.folders.size)
    val books = bookCountLabel(shelf.count)
    Row(
        modifier =
            modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState(), reverseScrolling = true),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            steps.forEachIndexed { index, (name, folder) ->
                val last = index == steps.lastIndex
                if (index > 0) Text(text = "›", style = style, color = colors.onSurfaceVariant)
                Text(
                    text = name,
                    style = style,
                    color = if (last) colors.onSurface else colors.onSurfaceVariant,
                    fontWeight = if (last) FontWeight.Bold else null,
                    modifier =
                        if (last) Modifier
                        else Modifier.clickable(role = Role.Button) { onOpenFolder(folder) },
                )
            }
        }
        Text(
            text = if (shelf.folders.isEmpty()) books else "$folders · $books",
            style = style,
            color = colors.onSurfaceVariant,
        )
    }
}
