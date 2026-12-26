package com.ifyou.axonory.ui.notes

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.files.Demo
import com.ifyou.axonory.texts.FileRow
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.common.AppIcon
import com.ifyou.axonory.ui.common.EmptyState
import com.ifyou.axonory.ui.common.StatusPill
import com.ifyou.axonory.ui.common.inset
import com.ifyou.axonory.vault.Paths

internal fun LazyListScope.notes(editor: Editor, focus: FocusRequester) {
    val enabled = !editor.busy
    val folder = editor.session.folder
    val rows = editor.session.rows
    item(key = "/") {
        if (editor.session.storage is Demo) FilledTonalButton({ editor.vaults.openExample() }, inset, enabled) {
            Text(stringResource(R.string.welcome_create_sample))
        }
        if (folder.isNotEmpty()) {
            Trail(folder, enabled, editor.navigator::browse)
            val parent = Paths.parent(folder)
            val parentLabel = parent.substringAfterLast('/').ifEmpty { stringResource(R.string.area_files) }
            Surface(
                onClick = { editor.navigator.browse(parent) },
                enabled = enabled,
                modifier = inset.fillMaxWidth().padding(bottom = 2.dp),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                Row(
                    Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AppIcon(R.drawable.back, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Column {
                        Text(stringResource(R.string.notes_up), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                        Text(parentLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        when {
            !editor.session.listed -> Button({ editor.navigator.browse(folder) }, inset.padding(vertical = 8.dp), enabled) {
                Text(stringResource(R.string.action_retry_read))
            }
            editor.session.files.isEmpty() -> EmptyState(
                R.drawable.folder,
                stringResource(R.string.notes_empty_folder),
                subtitle = if (editor.session.own != null) stringResource(R.string.notes_empty_folder_add).trim() else null,
            )
        }
    }
    items(rows, key = { "/" + it.item.name }) { row ->
        FileLine(editor, row, enabled, if (row.item.name == editor.session.origin) Modifier.focusRequester(focus) else Modifier)
    }
}

@Composable
private fun FileLine(editor: Editor, row: FileRow, enabled: Boolean, modifier: Modifier) {
    val file = row.item
    val open = editor.notes.document?.id?.path == Paths.child(editor.session.folder, file.name)
    val shown = editor.session.revealed == file.name
    val active = open || shown
    val draft = if (open) editor.notes.status.own else file.hasDraft
    val folderCd = if (file.directory) stringResource(R.string.notes_folder_cd) else null
    Surface(
        onClick = { editor.navigator.open(file) },
        enabled = enabled,
        modifier = inset.fillMaxWidth().then(modifier).semantics { if (active) selected = true },
        shape = RoundedCornerShape(16.dp),
        color = if (active) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                modifier = Modifier.size(38.dp),
                shape = RoundedCornerShape(10.dp),
                color = if (file.directory) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f) else MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = if (file.directory) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(painterResource(if (file.directory) R.drawable.folder else R.drawable.file), folderCd, Modifier.size(20.dp))
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(row.title, style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                row.detail?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (draft) StatusPill(
                    text = stringResource(R.string.notes_draft_badge),
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            AppIcon(R.drawable.next, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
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
                .heightIn(min = 44.dp).padding(horizontal = 4.dp, vertical = 6.dp),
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
            for (path in ancestors(folder)) DropdownMenuItem({ Text(path.ifEmpty { filesLabel }) }, {
                menu = false
                open(path)
            }, leadingIcon = { AppIcon(R.drawable.folder) })
        }
    }
}
