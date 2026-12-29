package com.ifyou.axonory.ui.notes

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.notes.Document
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
    var open by remember { mutableStateOf(false) }
    val clean = enabled && notes.status.phase == Phase.SAVED && notes.status.trouble == null
    Box {
        IconButton({
            open = true
        }, enabled = enabled) { Icon(painterResource(R.drawable.more), stringResource(R.string.editor_actions_cd)) }
        DropdownMenu(open, { open = false }) {
            @Composable
            fun entry(label: String, active: Boolean = clean, action: () -> Unit) = DropdownMenuItem({ Text(label) }, {
                open = false
                action()
            }, enabled = active)
            entry(stringResource(R.string.editor_find_in_note), enabled, onFind)
            if (card) entry(stringResource(R.string.action_save), enabled && notes.savable, notes::save)
            if (notes.status.phase != Phase.SAVED && !notes.status.conflict) {
                entry(stringResource(R.string.unsaved_discard_ellipsis), enabled, discard)
            }
            if (notes.card != null) entry(stringResource(R.string.editor_open_task_card), enabled, actions.openCard)
            entry(
                stringResource(
                    when {
                        card -> if (doc.source) R.string.task_edit_text else R.string.task_edit_file
                        doc.source -> R.string.editor_hide_properties
                        else -> R.string.editor_edit_properties
                    },
                ),
                action = notes::toggleSource,
            )
            entry(stringResource(R.string.editor_rename_or_move), action = actions.move)
            if (notes.assignable && actions.askProject != null) {
                entry(stringResource(R.string.editor_project_ellipsis)) { doc.version?.let(actions.askProject) }
            }
            if (actions.reveal != null) {
                entry(stringResource(R.string.action_reveal_in_files), enabled) { actions.reveal(doc.id.path) }
            }
            entry(stringResource(R.string.editor_delete_ellipsis)) { doc.version?.let(actions.delete) }
            if (card) PathLine(doc.id.path)
            if (!clean) {
                Text(
                    stringResource(R.string.editor_clean_required_hint),
                    Modifier.widthIn(max = 260.dp).padding(horizontal = Space.m, vertical = Space.s),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
