package com.ifyou.axonory.ui.projects

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.BlockRow
import com.ifyou.axonory.designsystem.IconPlate
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.end
import com.ifyou.axonory.designsystem.springing
import com.ifyou.axonory.forms.FormKind
import com.ifyou.axonory.texts.folderTitle
import com.ifyou.axonory.texts.noteRows
import com.ifyou.axonory.texts.notesCount
import com.ifyou.axonory.ui.ReturnFocus
import com.ifyou.axonory.ui.Returning
import com.ifyou.axonory.ui.common.AppIcon
import com.ifyou.axonory.ui.common.BEHIND_FAB
import com.ifyou.axonory.ui.common.Chevron
import com.ifyou.axonory.ui.common.CreateFab
import com.ifyou.axonory.ui.common.EmptyState
import com.ifyou.axonory.ui.common.Heading
import com.ifyou.axonory.ui.common.PageTitle
import com.ifyou.axonory.ui.common.RowText
import com.ifyou.axonory.ui.common.inset
import com.ifyou.axonory.views.Backlog
import com.ifyou.axonory.views.FolderRow

/** A folder may be called like a part of the page, so its row has a key that no part has. */
internal fun folderKey(path: String) = "/folder/$path"

/** One folder among the notes of a project. Everything in it that belongs to other projects stays out. */
@Composable
internal fun ProjectFolderPage(
    board: Backlog,
    project: String,
    folder: String,
    enabled: Boolean,
    back: Returning,
    actions: ProjectActions,
    drafts: Set<String> = emptySet(),
    onTitleHidden: (Boolean) -> Unit = {},
) {
    val rows = remember(board, folder) { noteRows(board.filedIn(folder)) }
    val folders = remember(board, folder) { board.folderRows(folder) }
    val list = rememberLazyListState()
    TitleWatch(list, onTitleHidden)
    val focus = remember { FocusRequester() }
    fun returned(id: String) = if (id == back.origin) Modifier.focusRequester(focus) else Modifier
    ReturnFocus(back, list, focus, { id -> if (folders.any { it.path == id }) folderKey(id) else id }) { id ->
        val order = buildList<String?> {
            add(null)
            if (folders.isNotEmpty()) {
                add(null)
                folders.forEach { add(it.path) }
                add(null)
            }
            rows.forEach { add(it.note.version.noteId) }
        }
        order.indexOf(id).takeIf { it >= 0 }
    }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            list,
            contentPadding = PaddingValues(bottom = BEHIND_FAB),
            verticalArrangement = Arrangement.spacedBy(Space.joint),
        ) {
            item(key = "/title", contentType = "title") {
                PageTitle(folder.substringAfterLast('/'), "$project · ${folderTitle(folder)}")
            }
            if (folders.isNotEmpty()) {
                projectFolders(folders, enabled, null, { actions.openFolder(project, it) }) { returned(it) }
                if (rows.isNotEmpty()) {
                    item(key = "/notes", contentType = "heading") {
                        Heading("${stringResource(R.string.projects_notes_heading)} · ${rows.size}", springing())
                    }
                }
            }
            notes(rows, enabled, drafts, actions.openNote) { returned(it) }
            if (rows.isEmpty()) {
                item(key = "/empty", contentType = "empty") {
                    EmptyState(
                        R.drawable.folder,
                        stringResource(R.string.projects_folder_empty),
                        subtitle = stringResource(R.string.projects_no_notes_add).trim().takeIf { board.destination != null },
                    )
                }
            }
            end()
        }
        if (board.destination != null) {
            CreateFab(stringResource(R.string.notes_add_label)) {
                if (enabled) actions.propose(FormKind.Note, "")
            }
        }
    }
}

/** The folders of a project or of an open folder of it. Create is the last row, and null where nothing can be made. */
internal fun LazyListScope.projectFolders(
    rows: List<FolderRow>,
    enabled: Boolean,
    create: (() -> Unit)?,
    open: (path: String) -> Unit,
    modifier: (path: String) -> Modifier,
) {
    val count = rows.size + if (create == null) 0 else 1
    item(key = "/folders", contentType = "heading") { Heading(stringResource(R.string.projects_folders_heading), springing()) }
    itemsIndexed(rows, key = { _, row -> folderKey(row.path) }, contentType = { _, _ -> "folder" }) { index, row ->
        BlockRow(index, count, inset.then(springing()).then(modifier(row.path)), { open(row.path) }, enabled) {
            IconPlate(accent = true) { AppIcon(R.drawable.folder) }
            RowText(row.title, notesCount(row.notes), lines = 3)
            Chevron()
        }
    }
    if (create != null) {
        item(key = "/new-folder", contentType = "create") {
            BlockRow(count - 1, count, inset.then(springing()), create, enabled) {
                IconPlate(accent = false) { AppIcon(R.drawable.new_folder) }
                RowText(stringResource(R.string.folder_new), null, titleColor = MaterialTheme.colorScheme.primary)
            }
        }
    }
}
