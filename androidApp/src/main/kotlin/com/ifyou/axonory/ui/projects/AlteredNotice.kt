package com.ifyou.axonory.ui.projects

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.texts.displayTitle
import com.ifyou.axonory.ui.common.captionRes
import com.ifyou.axonory.window.Altered

/** What has just changed goes first, so that a long title cannot push it out. */
@Composable
internal fun alteredText(altered: Altered): String {
    val note = altered.note
    val title = note.displayTitle
    val priority = note.priority
    return when {
        note.status != altered.before.status -> stringResource(
            if (note.status == TaskStatus.DONE) R.string.backlog_closed else R.string.backlog_reopened,
            title,
        )

        priority != null -> stringResource(R.string.backlog_priority_set, stringResource(priority.captionRes), title)

        else -> stringResource(R.string.backlog_priority_cleared, title)
    }
}

/** The row may have left the screen, so the notice tells what has happened to it and takes that back. */
@Composable
internal fun AlteredNotice(altered: Altered, enabled: Boolean, undo: () -> Unit, done: () -> Unit) {
    val host = remember { SnackbarHostState() }
    val message = alteredText(altered)
    val action = stringResource(R.string.inbox_undo_action)
    LaunchedEffect(altered) {
        host.showSnackbar(message, action, duration = SnackbarDuration.Long)
        done()
    }
    // The store takes the notice away together with the change, so nothing is dismissed here.
    SnackbarHost(host) { AlteredSnackbar(it.visuals.message, enabled, undo) }
}

@Composable
internal fun AlteredSnackbar(message: String, enabled: Boolean = true, undo: () -> Unit) {
    Snackbar(
        Modifier.padding(horizontal = Space.l, vertical = Space.m),
        action = {
            TextButton({ if (enabled) undo() }, colors = ButtonDefaults.textButtonColors(contentColor = SnackbarDefaults.actionColor)) {
                Text(stringResource(R.string.inbox_undo_action))
            }
        },
        shape = MaterialTheme.shapes.medium,
    ) { Text(message, maxLines = 3, overflow = TextOverflow.Ellipsis) }
}
