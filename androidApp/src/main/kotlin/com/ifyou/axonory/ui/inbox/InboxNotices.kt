package com.ifyou.axonory.ui.inbox

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.aboveBar
import com.ifyou.axonory.texts.filedText
import com.ifyou.axonory.texts.returnedText
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.common.BriefNotice
import com.ifyou.axonory.window.Relocated

/** Keep the notice above the primary action on the page. */
@Composable
internal fun BoxScope.PageInboxNotices(editor: Editor, above: Dp = 84.dp) {
    Box(Modifier.align(Alignment.BottomCenter).aboveBar().padding(bottom = above)) {
        InboxNotices(editor, editor.session.captured)
    }
}

/** What has just happened to a thought. The notice leads to what it has become, or takes that back. */
@Composable
internal fun InboxNotices(editor: Editor, captured: String? = null) {
    val navigator = editor.navigator
    val inbox = editor.inbox
    val moved = editor.session.moved
    if (captured != null) CaptureNotice(captured) { open -> navigator.finishCaptured(captured, open) }
    if (moved != null) {
        FiledNotice(moved, undo = if (inbox.undoes(moved)) inbox::undo else null, enabled = !editor.busy) { open ->
            navigator.finishMoved(moved, open)
        }
    }
    if (inbox.returned) ReturnedNotice(inbox::finishReturned)
}

@Composable
private fun CaptureNotice(id: String, done: (open: Boolean) -> Unit) {
    val host = remember { SnackbarHostState() }
    val message = stringResource(R.string.inbox_added)
    val action = stringResource(R.string.inbox_open_action)
    LaunchedEffect(id) {
        val result = host.showSnackbar(message, action, duration = SnackbarDuration.Short)
        done(result == SnackbarResult.ActionPerformed)
    }
    SnackbarHost(host) { BriefNotice(it) }
}

@Composable
private fun FiledNotice(moved: Relocated, undo: (() -> Unit)?, enabled: Boolean, done: (open: Boolean) -> Unit) {
    val host = remember { SnackbarHostState() }
    val action = stringResource(R.string.inbox_open_action)
    LaunchedEffect(moved) {
        val result = host.showSnackbar(filedText(moved.task, moved.project), action, duration = SnackbarDuration.Long)
        done(result == SnackbarResult.ActionPerformed)
    }
    SnackbarHost(host) { data ->
        // The store takes the notice away together with the filing, so nothing is dismissed here.
        FiledSnackbar(data.visuals.message, undo, open = data::performAction, enabled)
    }
}

/** The actions have a line of their own, so that neither a long project name nor large letters push them out. */
@Composable
internal fun FiledSnackbar(message: String, undo: (() -> Unit)?, open: () -> Unit, enabled: Boolean = true) {
    val colors = ButtonDefaults.textButtonColors(contentColor = SnackbarDefaults.actionColor)
    Snackbar(
        Modifier.padding(horizontal = Space.l, vertical = Space.m),
        action = {
            Row {
                if (undo != null) {
                    TextButton({ if (enabled) undo() }, colors = colors) { Text(stringResource(R.string.inbox_undo_action)) }
                }
                TextButton({ if (enabled) open() }, colors = colors) { Text(stringResource(R.string.inbox_open_action)) }
            }
        },
        actionOnNewLine = undo != null,
        shape = MaterialTheme.shapes.medium,
    ) { Text(message) }
}

/** The entry itself is on the screen again. TalkBack needs the words more than anyone else. */
@Composable
private fun ReturnedNotice(done: () -> Unit) {
    val host = remember { SnackbarHostState() }
    val message = returnedText(null)
    LaunchedEffect(Unit) {
        // The page that the user leaves must not end the notice on the next one.
        host.showSnackbar(message, duration = SnackbarDuration.Short)
        done()
    }
    SnackbarHost(host) { BriefNotice(it) }
}
