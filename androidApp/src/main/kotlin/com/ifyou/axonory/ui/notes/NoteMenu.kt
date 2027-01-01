package com.ifyou.axonory.ui.notes

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.notes.Document
import com.ifyou.axonory.ui.common.DateLines
import com.ifyou.axonory.ui.common.MoreMenu
import com.ifyou.axonory.ui.common.PathLine

@Composable
internal fun NoteMenu(
    notes: NoteController,
    doc: Document,
    enabled: Boolean,
    actions: NoteActions,
    onFind: () -> Unit = {},
    /** The note is edited in its card, which has properties and a title of its own. */
    card: Boolean = false,
    discard: () -> Unit,
) {
    val clean = enabled && notes.status.phase == Phase.SAVED && notes.status.trouble == null
    MoreMenu(stringResource(R.string.editor_actions_cd), enabled) {
        entry(R.drawable.search, stringResource(R.string.editor_find_in_note), enabled, onFind)
        if (card) entry(R.drawable.check, stringResource(R.string.action_save), enabled && notes.savable, notes::save)
        if (notes.status.phase != Phase.SAVED && !notes.status.conflict) {
            entry(R.drawable.close, stringResource(R.string.unsaved_discard_ellipsis), enabled, discard)
        }
        if (notes.card != null) entry(R.drawable.done, stringResource(R.string.editor_open_task_card), enabled, actions.openCard)
        val source = when {
            card -> if (doc.source) R.string.task_edit_text else R.string.task_edit_file
            doc.source -> R.string.editor_hide_properties
            else -> R.string.editor_edit_properties
        }
        entry(R.drawable.settings, stringResource(source), clean, notes::toggleSource)
        entry(R.drawable.write, stringResource(R.string.editor_rename_or_move), clean, actions.move)
        if (notes.assignable && actions.askProject != null) {
            entry(R.drawable.projects, stringResource(R.string.editor_project_ellipsis), clean) { doc.version?.let(actions.askProject) }
        }
        if (actions.reveal != null) {
            entry(R.drawable.folder, stringResource(R.string.action_reveal_in_files), enabled) { actions.reveal(doc.id.path) }
        }
        entry(R.drawable.trash, stringResource(R.string.editor_delete_ellipsis), clean) { doc.version?.let(actions.delete) }
        DateLines(notes.note)
        if (card) PathLine(doc.id.path)
        if (!clean) {
            Text(
                stringResource(R.string.editor_clean_required_hint),
                Modifier.widthIn(max = 280.dp).padding(horizontal = Space.l, vertical = Space.s),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
