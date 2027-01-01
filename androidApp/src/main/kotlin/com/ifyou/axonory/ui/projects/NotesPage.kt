package com.ifyou.axonory.ui.projects

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.BlockRow
import com.ifyou.axonory.designsystem.IconPlate
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.end
import com.ifyou.axonory.designsystem.springing
import com.ifyou.axonory.forms.FormKind
import com.ifyou.axonory.texts.NoteRow
import com.ifyou.axonory.texts.looseRows
import com.ifyou.axonory.texts.noteRows
import com.ifyou.axonory.texts.projectRows
import com.ifyou.axonory.ui.ReturnFocus
import com.ifyou.axonory.ui.Returning
import com.ifyou.axonory.ui.common.AppIcon
import com.ifyou.axonory.ui.common.BEHIND_FAB
import com.ifyou.axonory.ui.common.Chevron
import com.ifyou.axonory.ui.common.ChoicePill
import com.ifyou.axonory.ui.common.CreateFab
import com.ifyou.axonory.ui.common.EmptyState
import com.ifyou.axonory.ui.common.Heading
import com.ifyou.axonory.ui.common.PageTitle
import com.ifyou.axonory.ui.common.RowText
import com.ifyou.axonory.ui.common.inset
import com.ifyou.axonory.ui.drafts.DraftBadge
import com.ifyou.axonory.views.Backlog

@Composable
internal fun NotesPage(
    board: Backlog,
    project: String,
    enabled: Boolean,
    back: Returning,
    actions: ProjectActions,
    drafts: Set<String> = emptySet(),
    onTitleHidden: (Boolean) -> Unit = {},
) {
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val tag = chosen.takeIf { it in board.tags }
    val rows = remember(board, tag) { projectRows(board.filed(tag), board.folderRoot) }
    val folders = remember(board) { board.folderRows(null) }
    val about = remember(board) { noteRows(board.projectNotes.filter { it.project == project }) }
    val described = tag == null && about.isNotEmpty()
    // A tag asks for notes wherever they lie, so the folders would only stand in the way.
    val sorted = tag == null && (folders.isNotEmpty() || board.destination != null)
    val create = if (board.destination == null) null else ({ actions.propose(FormKind.Folder, "") })
    val list = rememberLazyListState()
    TitleWatch(list, onTitleHidden)
    val focus = remember { FocusRequester() }
    fun returned(id: String) = if (id == back.origin) Modifier.focusRequester(focus) else Modifier
    ReturnFocus(back, list, focus, { id -> if (folders.any { it.path == id }) folderKey(id) else id }) { id ->
        val order = buildList<String?> {
            repeat(2 + listOf(board.destination == null, board.tags.isNotEmpty(), described).count { it }) { add(null) }
            if (described) about.forEach { add(it.note.version.noteId) }
            if (sorted) {
                add(null)
                folders.forEach { add(it.path) }
                if (create != null) add(null)
            }
            if (described || sorted) add(null)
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
            projectHead(board, project, notes = true, enabled, actions)
            if (board.tags.isNotEmpty()) {
                item(key = "/tags", contentType = "tags") {
                    Row(
                        Modifier
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = Space.l)
                            .padding(top = Space.s)
                            .selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(Space.s),
                    ) {
                        ChoicePill(
                            stringResource(R.string.projects_tag_all),
                            tag == null,
                            { chosen = null },
                            Modifier.semantics { selected = tag == null },
                        )
                        board.tags.forEach { name ->
                            val on = tag == name
                            ChoicePill("#$name", on, { chosen = name.takeUnless { on } }, Modifier.semantics { selected = on })
                        }
                    }
                }
            }
            if (described) {
                item(key = "/about", contentType = "heading") {
                    Heading(stringResource(R.string.projects_description_heading), springing())
                }
                itemsIndexed(about, key = { _, row -> row.note.version.noteId }, contentType = { _, _ -> "note" }) { index, row ->
                    NoteLine(
                        NoteRow(row.note, row.title, row.note.path),
                        index,
                        about.size,
                        enabled,
                        actions.openNote,
                        springing().then(returned(row.note.version.noteId)),
                        R.drawable.projects,
                        draft = row.note.version.noteId in drafts,
                    )
                }
            }
            if (sorted) projectFolders(folders, enabled, create, { actions.openFolder(project, it) }) { returned(it) }
            if ((described || sorted) && rows.isNotEmpty()) {
                item(key = "/notes", contentType = "heading") {
                    Heading("${stringResource(R.string.projects_notes_heading)} · ${rows.size}", springing())
                }
            }
            notes(rows, enabled, drafts, actions.openNote) { returned(it) }
            if (rows.isEmpty()) {
                item(key = "/empty", contentType = "empty") {
                    EmptyState(
                        R.drawable.file,
                        stringResource(R.string.projects_no_notes),
                        subtitle = if (board.destination != null) {
                            stringResource(R.string.projects_no_notes_add).trim()
                        } else {
                            null
                        },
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

@Composable
internal fun LoosePage(
    board: Backlog,
    enabled: Boolean,
    back: Returning,
    actions: ProjectActions,
    drafts: Set<String> = emptySet(),
    onTitleHidden: (Boolean) -> Unit = {},
) {
    val rows = remember(board) { looseRows(board.loose) }
    val list = rememberLazyListState()
    TitleWatch(list, onTitleHidden)
    val focus = remember { FocusRequester() }
    ReturnFocus(back, list, focus, { it }) { id -> rows.indexOfFirst { it.note.version.noteId == id }.takeIf { it >= 0 }?.plus(1) }
    LazyColumn(
        Modifier.fillMaxSize(),
        list,
        contentPadding = PaddingValues(bottom = Space.xl),
        verticalArrangement = Arrangement.spacedBy(Space.joint),
    ) {
        item(key = "/title", contentType = "title") {
            val hint = stringResource(if (rows.isEmpty()) R.string.projects_loose_empty else R.string.projects_loose_hint)
            PageTitle(stringResource(R.string.projects_loose_title), hint)
        }
        itemsIndexed(rows, key = { _, row -> row.note.version.noteId }, contentType = { _, _ -> "note" }) { index, row ->
            val returned = if (row.note.version.noteId == back.origin) Modifier.focusRequester(focus) else Modifier
            NoteLine(
                row,
                index,
                rows.size,
                enabled,
                actions.openNote,
                springing().then(returned),
                draft = row.note.version.noteId in drafts,
            ) {
                if (row.note.assignable) {
                    FilledTonalIconButton(
                        { actions.askProject(row.note.version) },
                        enabled = enabled,
                    ) {
                        Icon(
                            painterResource(R.drawable.projects),
                            stringResource(R.string.projects_assign_cd, row.title),
                        )
                    }
                }
            }
        }
        end()
    }
}

/** Notes of a project, all of them or those of one folder. */
internal fun LazyListScope.notes(
    rows: List<NoteRow>,
    enabled: Boolean,
    drafts: Set<String>,
    open: (String) -> Unit,
    modifier: (id: String) -> Modifier,
) = itemsIndexed(rows, key = { _, row -> row.note.version.noteId }, contentType = { _, _ -> "note" }) { index, row ->
    val id = row.note.version.noteId
    NoteLine(row, index, rows.size, enabled, open, springing().then(modifier(id)), draft = id in drafts)
}

@Composable
private fun NoteLine(
    row: NoteRow,
    index: Int,
    count: Int,
    enabled: Boolean,
    open: (String) -> Unit,
    modifier: Modifier = Modifier,
    icon: Int = R.drawable.file,
    draft: Boolean = false,
    action: (@Composable () -> Unit)? = null,
) {
    BlockRow(
        index,
        count,
        inset.then(modifier),
        { open(row.note.path) },
        enabled,
        // A button at the end has a margin of its own.
        padding = PaddingValues(start = Space.l, end = if (action == null) Space.l else Space.xs, top = 14.dp, bottom = 14.dp),
    ) {
        IconPlate(accent = false) { AppIcon(icon) }
        RowText(row.title, row.detail, lines = 3) { if (draft) DraftBadge() }
        if (action != null) action() else Chevron()
    }
}
