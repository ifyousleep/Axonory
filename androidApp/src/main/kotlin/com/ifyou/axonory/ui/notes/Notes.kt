package com.ifyou.axonory.ui.notes

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.BlockRow
import com.ifyou.axonory.designsystem.IconPlate
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.attention
import com.ifyou.axonory.designsystem.path
import com.ifyou.axonory.files.Demo
import com.ifyou.axonory.texts.FileRow
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.common.AppIcon
import com.ifyou.axonory.ui.common.EmptyState
import com.ifyou.axonory.ui.common.RowText
import com.ifyou.axonory.ui.common.StatusPill
import com.ifyou.axonory.ui.common.container
import com.ifyou.axonory.ui.common.inset
import com.ifyou.axonory.ui.common.tint
import com.ifyou.axonory.vault.Paths

internal fun LazyListScope.notes(editor: Editor, focus: FocusRequester) {
    val enabled = !editor.busy
    val folder = editor.session.folder
    val rows = editor.session.rows
    item(key = "/") {
        if (editor.session.storage is Demo) {
            FilledTonalButton({ editor.vaults.openExample() }, inset, enabled) {
                Text(stringResource(R.string.welcome_create_sample))
            }
        }
        if (folder.isNotEmpty()) {
            Trail(folder, enabled, editor.navigator::browse)
            val parent = Paths.parent(folder)
            val parentLabel = parent.substringAfterLast('/').ifEmpty { stringResource(R.string.area_files) }
            BlockRow(0, 1, inset.padding(bottom = Space.s), { editor.navigator.browse(parent) }, enabled) {
                AppIcon(R.drawable.back, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                RowText(stringResource(R.string.notes_up), parentLabel)
            }
        }
        when {
            !editor.session.listed -> Button({ editor.navigator.browse(folder) }, inset.padding(vertical = Space.s), enabled) {
                Text(stringResource(R.string.action_retry_read))
            }

            editor.session.files.isEmpty() -> EmptyState(
                R.drawable.folder,
                stringResource(R.string.notes_empty_folder),
                subtitle = if (editor.session.own != null) stringResource(R.string.notes_empty_folder_add).trim() else null,
            )
        }
    }
    itemsIndexed(rows, key = { _, row -> "/" + row.item.name }) { index, row ->
        FileLine(
            editor,
            row,
            index,
            rows.size,
            enabled,
            if (row.item.name ==
                editor.session.origin
            ) {
                Modifier.focusRequester(focus)
            } else {
                Modifier
            },
        )
    }
}

@Composable
private fun FileLine(editor: Editor, row: FileRow, index: Int, count: Int, enabled: Boolean, modifier: Modifier) {
    val file = row.item
    val open = editor.notes.document?.id?.path == Paths.child(editor.session.folder, file.name)
    val shown = editor.session.revealed == file.name
    val active = open || shown
    val draft = if (open) editor.notes.status.own else file.hasDraft
    val folderCd = if (file.directory) stringResource(R.string.notes_folder_cd) else null
    BlockRow(
        index,
        count,
        inset.then(modifier).semantics { if (active) selected = true },
        { editor.navigator.open(file) },
        enabled,
        if (active) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        IconPlate(accent = file.directory) {
            Icon(painterResource(if (file.directory) R.drawable.folder else R.drawable.file), folderCd, Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(row.title, style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
            row.detail?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (draft) {
                StatusPill(
                    text = stringResource(R.string.notes_draft_badge),
                    containerColor = MaterialTheme.attention.container,
                    contentColor = MaterialTheme.attention.onContainer,
                )
            }
        }
        AppIcon(R.drawable.next, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The whole path is one target and opens the list of folders above. */
@Composable
private fun Trail(folder: String, enabled: Boolean, open: (String) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val showParentsCd = stringResource(R.string.notes_show_parents_cd)
    val filesLabel = stringResource(R.string.area_files)
    Box(inset) {
        Row(
            Modifier.fillMaxWidth().clickable(enabled, showParentsCd, Role.Button) { menu = true }
                .heightIn(min = 48.dp).padding(horizontal = Space.xs, vertical = Space.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                folder.replace("/", " / "),
                Modifier.weight(1f),
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.titleSmall,
            )
            AppIcon(R.drawable.expand, tint = MaterialTheme.colorScheme.primary)
        }
        DropdownMenu(menu, { menu = false }) {
            for (path in ancestors(folder)) {
                DropdownMenuItem({ Text(path.ifEmpty { filesLabel }) }, {
                    menu = false
                    open(path)
                }, leadingIcon = { AppIcon(R.drawable.folder) })
            }
        }
    }
}
