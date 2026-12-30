package com.ifyou.axonory.ui.notes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.BlockRow
import com.ifyou.axonory.designsystem.IconPlate
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.path
import com.ifyou.axonory.texts.FileRow
import com.ifyou.axonory.ui.Returning
import com.ifyou.axonory.ui.common.AppIcon
import com.ifyou.axonory.ui.common.Chevron
import com.ifyou.axonory.ui.common.EmptyState
import com.ifyou.axonory.ui.common.MainButton
import com.ifyou.axonory.ui.common.Menu
import com.ifyou.axonory.ui.common.Pill
import com.ifyou.axonory.ui.common.RowText
import com.ifyou.axonory.ui.common.inset
import com.ifyou.axonory.ui.common.tint
import com.ifyou.axonory.ui.drafts.DraftBadge
import com.ifyou.axonory.vault.Item
import com.ifyou.axonory.vault.Paths

/** The open folder of the vault. */
@Immutable
internal class FolderState(
    val path: String,
    val rows: List<FileRow>,
    /** False when the folder could not be read, so that it is not shown as empty. */
    val listed: Boolean,
    /** The demo offers a vault with an example, a working one its own first note. */
    val demo: Boolean,
    val working: Boolean,
    /** The file that is open beside the list, and whether its text differs from the disk. */
    val open: String?,
    val changed: Boolean,
    val back: Returning,
)

/** What the list of files asks for. */
@Immutable
internal class FolderActions(val browse: (folder: String) -> Unit = {}, val open: (Item) -> Unit = {}, val sample: () -> Unit = {})

/** A folder may be called like a part of the page, so its row has a key that no part has. */
internal fun fileKey(name: String) = "/file/$name"

/** The title and the folder come before the files. */
internal const val BEFORE_FILES = 2

internal fun LazyListScope.files(state: FolderState, enabled: Boolean, focus: FocusRequester, actions: FolderActions) {
    val folder = state.path
    val rows = state.rows
    item(key = "/", contentType = "header") {
        if (state.demo) {
            FilledTonalButton(actions.sample, inset, enabled) {
                Text(stringResource(R.string.welcome_create_sample))
            }
        }
        if (folder.isNotEmpty()) {
            Trail(folder, enabled, actions.browse)
            val parent = Paths.parent(folder)
            val parentLabel = parent.substringAfterLast('/').ifEmpty { stringResource(R.string.area_files) }
            BlockRow(0, 1, inset.padding(bottom = Space.s), { actions.browse(parent) }, enabled) {
                AppIcon(R.drawable.back, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                RowText(stringResource(R.string.notes_up), parentLabel)
            }
        }
        when {
            !state.listed -> MainButton({ actions.browse(folder) }, inset.padding(vertical = Space.s), enabled) {
                Text(stringResource(R.string.action_retry_read))
            }

            rows.isEmpty() -> EmptyState(
                R.drawable.folder,
                stringResource(R.string.notes_empty_folder),
                subtitle = if (state.working) stringResource(R.string.notes_empty_folder_add).trim() else null,
            )
        }
    }
    itemsIndexed(
        rows,
        key = { _, row -> fileKey(row.item.name) },
        contentType = { _, row -> if (row.item.directory) "folder" else "file" },
    ) { index, row ->
        val open = state.open == Paths.child(folder, row.item.name)
        FileLine(
            row,
            index,
            rows.size,
            enabled,
            active = open || state.back.revealed == row.item.name,
            draft = if (open) state.changed else row.item.hasDraft,
            open = { actions.open(row.item) },
            modifier = if (row.item.name == state.back.origin) Modifier.focusRequester(focus) else Modifier,
        )
    }
}

@Composable
private fun FileLine(
    row: FileRow,
    index: Int,
    count: Int,
    enabled: Boolean,
    active: Boolean,
    draft: Boolean,
    open: () -> Unit,
    modifier: Modifier,
) {
    val file = row.item
    val folderCd = if (file.directory) stringResource(R.string.notes_folder_cd) else null
    BlockRow(
        index,
        count,
        inset.then(modifier).semantics { if (active) selected = true },
        open,
        enabled,
        if (active) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        IconPlate(accent = file.directory) {
            Icon(painterResource(if (file.directory) R.drawable.folder else R.drawable.file), folderCd, Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(row.title, style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
            row.detail?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (draft) DraftBadge()
        }
        Chevron()
    }
}

/** The whole path is one target and opens the list of folders above. */
@Composable
private fun Trail(folder: String, enabled: Boolean, open: (String) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val showParentsCd = stringResource(R.string.notes_show_parents_cd)
    val filesLabel = stringResource(R.string.area_files)
    Box(inset.padding(bottom = Space.m)) {
        Pill(
            folder.replace("/", " / "),
            { menu = true },
            Modifier.semantics { onClick(showParentsCd, null) },
            enabled,
            MaterialTheme.colorScheme.surfaceContainerHigh,
            leading = { Icon(painterResource(R.drawable.folder), null, Modifier.size(18.dp)) },
            trailing = R.drawable.expand,
        )
        Menu(menu, { menu = false }) {
            for (path in ancestors(folder)) entry(R.drawable.folder, path.ifEmpty { filesLabel }) { open(path) }
        }
    }
}
