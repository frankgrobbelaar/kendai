package io.github.frankgrobbelaar.kendai.ui.jobs

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.appContainer
import io.github.frankgrobbelaar.kendai.files.pathOfPicked
import io.github.frankgrobbelaar.kendai.jobs.Job
import io.github.frankgrobbelaar.kendai.ui.kit.EmptyState
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiIcons
import io.github.frankgrobbelaar.kendai.ui.kit.KendaiTopBar
import io.github.frankgrobbelaar.kendai.ui.kit.LinkButton
import io.github.frankgrobbelaar.kendai.ui.kit.Overline
import io.github.frankgrobbelaar.kendai.ui.kit.ProgressLine
import io.github.frankgrobbelaar.kendai.ui.kit.RuleButton
import io.github.frankgrobbelaar.kendai.ui.reader.ReadBook
import io.github.frankgrobbelaar.kendai.ui.reader.pages.PasswordFor
import io.github.frankgrobbelaar.kendai.ui.reader.pages.PasswordSheet
import io.github.frankgrobbelaar.kendai.ui.theme.Washi
import io.github.frankgrobbelaar.kendai.ui.theme.WashiCorners

/**
 * Jobs, opening a cleaned-up book it saved in the reader ([onRead]), and asking for the password of
 * a PDF a conversion has found locked with one, in the sheet the library asks in.
 */
@Composable
fun JobsRoute(
    onRead: (ReadBook) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: JobsViewModel = viewModel(factory = JobsViewModel.Factory),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val read by rememberUpdatedState(onRead)
    LaunchedEffect(state.read) {
        state.read?.let {
            read(it)
            viewModel.readOpened()
        }
    }
    // A converted job's notification opens its save sheet.
    val requests = appContainer().jobRequests
    val request by requests.collectAsStateWithLifecycle()
    LaunchedEffect(request) {
        request?.let {
            it.id?.let(viewModel::openSave)
            requests.value = null
        }
    }
    val pickFolder =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
            if (tree != null) viewModel.chooseFolder(pathOfPicked(tree))
        }
    JobsScreen(
        state = state,
        onPause = viewModel::pause,
        onResume = viewModel::resume,
        onCancel = viewModel::cancel,
        onRetry = viewModel::retry,
        onOpen = viewModel::openSave,
        modifier = modifier,
    )
    state.saving?.let { saving ->
        // Another job's sheet starts afresh, with its own name typed.
        key(saving.job.id) {
            SaveSheet(
                state = saving,
                onReplace = viewModel::chooseReplace,
                onRename = viewModel::rename,
                onChangeFolder = { pickFolder.launch(null) },
                onSave = viewModel::save,
                onDiscard = viewModel::discard,
                onDismiss = viewModel::closeSave,
            )
        }
    }
    state.password?.let { asked ->
        // Another PDF's sheet starts afresh, with no password typed.
        key(asked.job, asked.book) {
            PasswordSheet(
                name = asked.ask.title,
                wrong = asked.ask.wrong,
                trying = asked.ask.trying,
                onOpen = viewModel::unlock,
                onBack = viewModel::leaveLocked,
                purpose = PasswordFor.Converting,
            )
        }
    }
}

/**
 * Jobs, as on the design's job boards: what's running now, what's done and waiting to be saved,
 * what's paused or stopped, what's next and what was done earlier, each on a card.
 */
@Composable
fun JobsScreen(
    state: JobsUiState,
    onPause: (Long) -> Unit,
    onResume: (Long) -> Unit,
    onCancel: (Long) -> Unit,
    onRetry: (Long) -> Unit,
    onOpen: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize()) {
        KendaiTopBar(title = stringResource(R.string.nav_jobs))
        if (state.sections.isEmpty()) {
            EmptyState(
                icon = KendaiIcons.Jobs,
                title = stringResource(R.string.jobs_empty_title),
                body = stringResource(R.string.jobs_empty_body),
            )
            return@Column
        }
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // The list keeps its first item where it is as jobs come in above it, so with an item
            // that's always first, a list at its top shows a job that's started or just converted,
            // rather than pushing it out of sight above the stopped ones.
            item(key = TOP) { Spacer(Modifier) }
            state.sections.entries.forEachIndexed { at, (section, jobs) ->
                item(key = "section/$section") {
                    Overline(
                        text = stringResource(section.label),
                        modifier = Modifier.padding(top = if (at == 0) 0.dp else 12.dp),
                    )
                }
                itemsIndexed(jobs, key = { _, job -> job.id }) { index, job ->
                    val id = job.id
                    JobCard(
                        job = job,
                        next = index == 0,
                        onPause = { onPause(id) },
                        onResume = { onResume(id) },
                        onCancel = { onCancel(id) },
                        onRetry = { onRetry(id) },
                        onOpen = { onOpen(id) },
                    )
                }
            }
        }
        Text(
            text = stringResource(R.string.jobs_footer),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 18.dp),
        )
    }
}

/**
 * One job, as on the design's Kit · Job card: what it does and how it's going, what can be done
 * with it, and how far it has got. A converted one opens its save sheet when tapped; a stopped one
 * says what kendai did about it underneath. A waiting job says it starts [next] if it's first.
 */
@Composable
private fun JobCard(
    job: Job,
    next: Boolean,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val resources = LocalResources.current
    val status = job.status
    val title = JobWords.title(job, resources)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(
            modifier =
                Modifier.fillMaxWidth()
                    .background(colors.surfaceContainer, WashiCorners.Tile)
                    .border(Washi.ruleWidth, colors.outlineVariant, WashiCorners.Tile)
                    .then(
                        if (status == Job.Status.Ready) {
                            Modifier.clickable(
                                onClickLabel = stringResource(R.string.save),
                                role = Role.Button,
                                onClick = onOpen,
                            )
                        } else {
                            Modifier
                        }
                    )
                    .padding(start = 16.dp, top = 14.dp, end = 10.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = JobWords.detail(job, resources, next),
                        style = MaterialTheme.typography.bodySmall,
                        color =
                            if (status == Job.Status.Stopped) colors.primary
                            else colors.onSurfaceVariant,
                    )
                }
                Actions(job, title, onPause, onResume, onCancel, onRetry)
            }
            Progress(job)
        }
        if (status == Job.Status.Stopped) Stopped(job, title, onDismiss = onCancel)
    }
}

/**
 * How far a running job has got, or a paused one got: the books it converted, or the bytes kept.
 */
@Composable
private fun Progress(job: Job) {
    val colors = MaterialTheme.colorScheme
    when (job.status) {
        Job.Status.Running ->
            ProgressLine(
                fraction = job.progress.fraction,
                track = colors.outlineVariant,
                fill = colors.primary,
                modifier = Modifier.padding(end = 6.dp),
            )
        Job.Status.Paused ->
            ProgressLine(
                fraction =
                    if (job.keepsOffline && job.bytes > 0) {
                        job.keptBytes.toFloat() / job.bytes
                    } else {
                        job.made.size.toFloat() / job.books.size
                    },
                track = colors.outlineVariant,
                fill = colors.onSurfaceVariant,
                modifier = Modifier.padding(end = 6.dp),
            )
        else -> Unit
    }
}

/** What a job card offers: pause, resume, cancel or try again, or a tick once it's done. */
@Composable
private fun Actions(
    job: Job,
    title: String,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
) {
    when (job.status) {
        Job.Status.Running -> {
            if (job.pauses) {
                CardButton(KendaiIcons.Pause, named(R.string.job_pause, title), onPause)
            }
            CardButton(KendaiIcons.Cancel, named(R.string.cancel, title), onCancel)
        }
        Job.Status.Paused -> {
            CardButton(KendaiIcons.Resume, named(R.string.job_resume, title), onResume)
            CardButton(KendaiIcons.Cancel, named(R.string.cancel, title), onCancel)
        }
        Job.Status.Queued -> CardButton(KendaiIcons.Cancel, named(R.string.cancel, title), onCancel)
        Job.Status.Stopped ->
            LinkButton(
                text = stringResource(R.string.job_try_again),
                onClick = onRetry,
                description = named(R.string.job_try_again, title),
            )
        Job.Status.Ready,
        Job.Status.Saved ->
            Icon(
                KendaiIcons.Done,
                contentDescription = stringResource(R.string.job_done),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(end = 8.dp).size(22.dp),
            )
    }
}

/**
 * What a card's button does, then which job it's on, as TalkBack would otherwise say "Cancel" for
 * every card alike.
 */
@Composable
private fun named(@StringRes action: Int, title: String) =
    stringResource(R.string.job_action_on, stringResource(action), title)

/** A job card's icon button, as on the design but 48 dp across, so it's easy to touch. */
@Composable
private fun CardButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.heightIn(min = 48.dp)) {
        Icon(icon, contentDescription = description)
    }
}

/**
 * Under a stopped job: that kendai left the books alone, or that a download carries on from where
 * it stopped, and a way to clear the job away.
 */
@Composable
private fun Stopped(job: Job, title: String, onDismiss: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text =
                if (job.keepsOffline || job.change != null) {
                    stringResource(R.string.job_keep_stopped_body)
                } else pluralStringResource(R.plurals.job_stopped_body, job.books.size),
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 21.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val dismiss = named(R.string.job_dismiss, title)
        RuleButton(
            text = stringResource(R.string.job_dismiss),
            onClick = onDismiss,
            modifier = Modifier.semantics { contentDescription = dismiss },
        )
    }
}

private val JobSection.label: Int
    get() =
        when (this) {
            JobSection.Now -> R.string.jobs_now
            JobSection.Done -> R.string.jobs_done
            JobSection.Paused -> R.string.jobs_paused
            JobSection.Stopped -> R.string.jobs_stopped
            JobSection.Next -> R.string.jobs_next
            JobSection.Earlier -> R.string.jobs_earlier
        }

/** The key of the list item that is always first. */
private const val TOP = "top"
