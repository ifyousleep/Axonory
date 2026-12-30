package com.ifyou.axonory.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import com.ifyou.axonory.knowledge.TaskStatus
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * A short pulse once a thought is written down, once it is filed, and once a task is closed.
 * It follows the confirmation and not the touch, so a refused change stays still. The notices would not do:
 * the one about a filed thought comes back when its undo is refused.
 */
@Composable
internal fun Pulses(editor: Editor) {
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(editor, haptic) {
        fun pulse() = haptic.performHapticFeedback(HapticFeedbackType.Confirm)
        // The number that is there when the screen is built anew, as after a rotation, has had its pulses.
        launch { snapshotFlow { editor.inbox.settled }.drop(1).collect { pulse() } }
        launch {
            var closing = emptySet<String>()
            snapshotFlow { editor.projects.pending.values.filter { it.status == TaskStatus.DONE }.map { it.id }.toSet() }.collect { now ->
                val board = editor.session.board
                if ((closing - now).any { board?.note(it)?.status == TaskStatus.DONE }) pulse()
                closing = now
            }
        }
    }
}
