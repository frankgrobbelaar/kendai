package io.github.frankgrobbelaar.kendai.ui.jobs

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.frankgrobbelaar.kendai.KendaiApplication
import io.github.frankgrobbelaar.kendai.files.baseOf
import io.github.frankgrobbelaar.kendai.files.nameOf
import io.github.frankgrobbelaar.kendai.files.parentOf
import io.github.frankgrobbelaar.kendai.files.serverIdOf
import io.github.frankgrobbelaar.kendai.files.serverPathOf
import io.github.frankgrobbelaar.kendai.jobs.Job
import io.github.frankgrobbelaar.kendai.jobs.JobBook
import io.github.frankgrobbelaar.kendai.jobs.Jobs
import io.github.frankgrobbelaar.kendai.jobs.SaveFailure
import io.github.frankgrobbelaar.kendai.jobs.SaveOutcome
import io.github.frankgrobbelaar.kendai.jobs.SavedBook
import io.github.frankgrobbelaar.kendai.jobs.Saving
import io.github.frankgrobbelaar.kendai.ui.reader.ReadBook
import io.github.frankgrobbelaar.kendai.ui.reader.cleanedBy
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.Json

/** The parts of the Jobs screen, in the order it shows them. */
enum class JobSection {
    Now,
    Done,
    Paused,
    Stopped,
    Next,
    Earlier,
}

/**
 * The jobs, by section, the save sheet when it's open, and the book just saved to [read], once, as
 * a cleaned-up one opens in the reader.
 */
@Immutable
data class JobsUiState(
    val sections: Map<JobSection, List<Job>> = emptyMap(),
    val saving: SaveSheetState? = null,
    val read: ReadBook? = null,
)

/**
 * Saving the [books] [job] converted, [bytes] in all: as new files, the one book [name]d, in
 * [folder], on the device or the server called [server], or next to the originals when that's null;
 * or in place of the originals, when it's to [replace] them. While it's [busy] saving, the sheet
 * shows the books as they were when it began.
 */
@Immutable
data class SaveSheetState(
    val job: Job,
    val books: List<JobBook>,
    val bytes: Long,
    val replace: Boolean = false,
    val name: String = "",
    val folder: String? = null,
    val server: String = "",
    val busy: Boolean = false,
    val failure: SaveFailure? = null,
)

/**
 * The jobs, and the sheet saving one, naming the servers as [serverNames] has them, by their ids.
 */
class JobsViewModel(
    private val jobs: Jobs,
    private val saved: SavedStateHandle,
    private val serverNames: Flow<Map<String, String>> = flowOf(emptyMap()),
) : ViewModel() {
    // What the sheet says outlives kendai being closed behind Android's folder picker.
    private val sheet = MutableStateFlow(saved.get<String>(SHEET)?.let(::sheetOf))

    /** The cleaned-up book just saved, to open in the reader, until it's opened. */
    private val toRead = MutableStateFlow<ReadBook?>(null)

    val state: StateFlow<JobsUiState> =
        combine(jobs.all, sheet, toRead, serverNames) { all, sheet, read, names ->
                // The sheet goes once its job is saved, or gone some other way.
                val job = sheet?.let {
                    all.find { it.id == sheet.id && it.status == Job.Status.Ready }
                }
                JobsUiState(sectionsOf(all), job?.let { sheet.stateFor(it, names) }, read)
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MILLIS), JobsUiState())

    init {
        sheet
            .onEach { saved[SHEET] = it?.let { open -> JSON.encodeToString(open) } }
            .launchIn(viewModelScope)
    }

    fun pause(id: Long) = jobs.pause(id)

    fun resume(id: Long) = jobs.resume(id)

    fun cancel(id: Long) = jobs.cancel(id)

    fun retry(id: Long) = jobs.retry(id)

    /**
     * Opens the save sheet for a converted or cleaned-up job, naming one book as its original was,
     * a cleaned-up one with "(clean)" after it, as the design's boards do, and a guide written
     * again in UTF-8 with "(UTF-8)", as its format is the same, once the jobs are back, as they may
     * not be yet when a notification opens kendai. The sheet already open for it stays as it is.
     */
    fun openSave(id: Long) {
        viewModelScope.launch {
            val job = jobs.find(id)?.takeIf { it.status == Job.Status.Ready } ?: return@launch
            if (sheet.value?.id == id) return@launch
            // Only a conversion or a cleaned-up book waits to be saved.
            val into = checkNotNull(job.into) { "Job $id has nothing to save" }
            val one = job.books.singleOrNull { it.path in job.made }
            val after =
                when {
                    job.cleanup != null -> CLEANED
                    job.encoding != null -> RECODED
                    else -> ""
                }
            val name = one?.let {
                "${baseOf(nameIn(it.path))}$after.${into.extensions.first()}"
            }
            sheet.value = Sheet(id, name = name.orEmpty(), folder = one?.let { folderOf(it.path) })
        }
    }

    /** Closes the sheet; a save under way carries on. */
    fun closeSave() {
        sheet.value = null
    }

    /** Throws away what the sheet's job converted, and the job with it, unless it's being saved. */
    fun discard() {
        val open = sheet.value ?: return
        val saving = jobs.all.value.any { it.id == open.id && it.saving }
        if (open.started != null || saving) return
        sheet.value = null
        jobs.cancel(open.id)
    }

    fun chooseReplace(replace: Boolean) = sheet.update {
        it?.copy(replace = replace, failure = null)
    }

    /** Names the new file, which chooses to save one. */
    fun rename(name: String) = sheet.update {
        if (it == null || it.name == name) it
        else it.copy(name = name, replace = false, failure = null)
    }

    /**
     * Saves new files into [folder], a path picked with Android's folder picker, if it's on the
     * device.
     */
    fun chooseFolder(folder: String?) = sheet.update {
        when {
            it == null -> null
            folder == null -> it.copy(failure = SaveFailure.NotAllowed)
            else -> it.copy(folder = folder, replace = false, failure = null)
        }
    }

    /** The book saved is open in the reader. */
    fun readOpened() {
        toRead.value = null
    }

    /**
     * Saves as the sheet says; it closes once saved, or says why it couldn't. A cleaned-up book
     * whose text was recognised, or that was shrunk smaller, opens in the reader once it's saved,
     * if the sheet's still open for it.
     */
    fun save() {
        val asked = sheet.value?.takeIf { it.started == null } ?: return
        val job =
            jobs.all.value.find { it.id == asked.id && it.status == Job.Status.Ready && !it.saving }
                ?: return
        val books = job.books.filter { it.path in job.made }
        sheet.value = asked.copy(started = Started(books, job.madeBytes), failure = null)
        val saving =
            if (asked.replace) Saving.Replace
            else Saving.NewFiles(folder = asked.folder, name = asked.name.ifBlank { null })
        viewModelScope.launch {
            val outcome = jobs.save(asked.id, saving)
            val read = (outcome as? SaveOutcome.Saved)?.let { readAfter(asked.id, it.books) }
            // The sheet may have been closed meanwhile, or opened for another job.
            val before = sheet.getAndUpdate { open ->
                if (open == null || open.id != asked.id) {
                    open
                } else {
                    when (outcome) {
                        is SaveOutcome.Saved -> null
                        is SaveOutcome.Failed -> open.copy(started = null, failure = outcome.why)
                    }
                }
            }
            if (before?.id == asked.id) toRead.value = read
        }
    }

    /**
     * The book the job with [id] [saved], to open in the reader, if it's a cleaned-up one the board
     * opens: null for any other.
     */
    private fun readAfter(id: Long, saved: List<SavedBook>): ReadBook? {
        val job = jobs.all.value.find { it.id == id } ?: return null
        val cleaned = cleanedBy(job) ?: return null
        val title = job.books.singleOrNull()?.title ?: return null
        val book = saved.singleOrNull() ?: return null
        return ReadBook(book.fingerprint, book.path, title, cleaned)
    }

    /** What the sheet says so far, for the job with [id]. */
    @Serializable
    private data class Sheet(
        val id: Long,
        val replace: Boolean = false,
        val name: String = "",
        val folder: String? = null,
        /** What a save under way began with. */
        @Transient val started: Started? = null,
        @Transient val failure: SaveFailure? = null,
    ) {
        /** What the sheet shows for [job], naming the servers as [names] has them. */
        fun stateFor(job: Job, names: Map<String, String>) =
            SaveSheetState(
                job = job,
                books = started?.books ?: job.books.filter { it.path in job.made },
                bytes = started?.bytes ?: job.madeBytes,
                replace = replace,
                name = name,
                folder = folder,
                server = folder?.let(::serverIdOf)?.let(names::get).orEmpty(),
                // Saving still, if the sheet was closed and opened again meanwhile.
                busy = started != null || job.saving,
                failure = failure,
            )
    }

    /** The [books] a save began with, [bytes] in all, shown until it's done. */
    private data class Started(val books: List<JobBook>, val bytes: Long)

    companion object {
        private const val STOP_MILLIS = 5_000L
        private const val SHEET = "sheet"

        /** What a cleaned-up book's name has after its original's. */
        private const val CLEANED = " (clean)"
        private const val RECODED = " (UTF-8)"
        private val JSON = Json { ignoreUnknownKeys = true }

        private fun sheetOf(json: String): Sheet = JSON.decodeFromString(json)

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val application =
                    checkNotNull(this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY])
                        as KendaiApplication
                val container = application.container
                JobsViewModel(
                    container.jobs,
                    createSavedStateHandle(),
                    container.servers.all.map { servers -> servers.associate { it.id to it.name } },
                )
            }
        }
    }
}

/** The jobs by section, each oldest first but Earlier, which is newest first. */
internal fun sectionsOf(jobs: List<Job>): Map<JobSection, List<Job>> {
    val by = jobs.groupBy {
        when (it.status) {
            Job.Status.Running -> JobSection.Now
            Job.Status.Ready -> JobSection.Done
            Job.Status.Paused -> JobSection.Paused
            Job.Status.Stopped -> JobSection.Stopped
            Job.Status.Queued -> JobSection.Next
            Job.Status.Saved -> JobSection.Earlier
        }
    }
    return JobSection.entries
        .mapNotNull { section ->
            val list = by[section] ?: return@mapNotNull null
            section to if (section == JobSection.Earlier) list.reversed() else list
        }
        .toMap()
}

/** The folder the book at [path] is in, on the device or a server. */
private fun folderOf(path: String): String? =
    if (serverIdOf(path) != null) parentOf(path) else File(path).parent

/** The name of the file at [path], on the device or a server. */
private fun nameIn(path: String): String =
    if (serverIdOf(path) != null) nameOf(path) else File(path).name

/**
 * [folder] as a person reads it: "Device › Books › Classics", "NAS › Books" on the [server] of that
 * name, or its path off the device.
 */
internal fun labelOf(folder: String, root: String, device: String, server: String = ""): String =
    when {
        serverIdOf(folder) != null ->
            (listOf(server) + serverPathOf(folder).split('/').filter { it.isNotEmpty() })
                .joinToString(" › ")
        folder == root -> device
        folder.startsWith("$root/") ->
            (listOf(device) + folder.removePrefix("$root/").split('/')).joinToString(" › ")
        else -> folder.trim('/').split('/').joinToString(" › ")
    }

/**
 * How many jobs the Jobs tab's badge counts: those running, waiting, paused or stopped, as the
 * design's does, and those waiting to be saved, which only the Jobs screen can do.
 */
internal fun jobsToSeeTo(jobs: List<Job>): Int = jobs.count { it.status != Job.Status.Saved }
