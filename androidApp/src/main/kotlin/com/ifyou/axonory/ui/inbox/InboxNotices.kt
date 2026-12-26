package com.ifyou.axonory.ui.inbox

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import com.ifyou.axonory.R
import com.ifyou.axonory.texts.filedText
import com.ifyou.axonory.ui.Navigator
import com.ifyou.axonory.window.Relocated

/** What has just happened to a thought. The notice leads to what it has become. */
@Composable
internal fun InboxNotices(captured: String?, moved: Relocated?, navigator: Navigator) {
    if (captured != null) CaptureNotice(captured) { open -> navigator.finishCaptured(captured, open) }
    if (moved != null) FiledNotice(moved) { open -> navigator.finishMoved(moved, open) }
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
    SnackbarHost(host)
}

@Composable
private fun FiledNotice(moved: Relocated, done: (open: Boolean) -> Unit) {
    val host = remember { SnackbarHostState() }
    val action = stringResource(R.string.inbox_open_action)
    LaunchedEffect(moved) {
        val result = host.showSnackbar(filedText(moved.task, moved.project), action, duration = SnackbarDuration.Long)
        done(result == SnackbarResult.ActionPerformed)
    }
    SnackbarHost(host)
}
