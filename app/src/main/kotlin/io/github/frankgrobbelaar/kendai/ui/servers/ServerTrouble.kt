package io.github.frankgrobbelaar.kendai.ui.servers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.R
import io.github.frankgrobbelaar.kendai.books.FetchFailure
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.ui.kit.InkButton
import io.github.frankgrobbelaar.kendai.ui.kit.RuleButton

/**
 * Try again and Edit server side by side, as on board 10.3; either alone is the main action. Try
 * again waits while [retrying].
 */
@Composable
internal fun TryAgainOrEdit(
    onRetry: (() -> Unit)?,
    onEdit: (() -> Unit)?,
    modifier: Modifier = Modifier,
    retrying: Boolean = false,
) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val editServer = stringResource(R.string.fetch_edit_server)
        if (onRetry != null) {
            InkButton(
                stringResource(R.string.fetch_try_again),
                onRetry,
                Modifier.weight(1f),
                enabled = !retrying,
            )
        }
        when {
            onEdit == null -> Unit
            onRetry == null -> InkButton(editServer, onEdit, Modifier.weight(1f))
            else -> RuleButton(editServer, onEdit, Modifier.weight(1f))
        }
    }
}

/** What went wrong, in Settings' own words where it has them. */
@Composable
internal fun refusalOf(why: FetchFailure, server: Server?, name: String): String {
    val on = server?.name.orEmpty()
    return when (why) {
        FetchFailure.LoginRefused -> stringResource(R.string.fail_login, on)
        FetchFailure.GuestRefused -> stringResource(R.string.fail_guest, on)
        FetchFailure.BadKey -> stringResource(R.string.fail_bad_key)
        FetchFailure.SecurityKey -> stringResource(R.string.fail_security_key)
        FetchFailure.Incompatible -> stringResource(R.string.fail_incompatible, on)
        FetchFailure.ShareMissing ->
            stringResource(R.string.fail_share, server?.share.orEmpty(), on)
        FetchFailure.KeyUnknown -> stringResource(R.string.fetch_key_unknown_body, on)
        FetchFailure.Locked -> stringResource(R.string.fail_locked, on)
        else -> stringResource(R.string.fetch_unreadable_body, on, name)
    }
}
