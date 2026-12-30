package com.ifyou.axonory.ui.vault

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.BlockRow
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.attention
import com.ifyou.axonory.designsystem.end
import com.ifyou.axonory.designsystem.reading
import com.ifyou.axonory.files.Demo
import com.ifyou.axonory.files.FolderLink
import com.ifyou.axonory.forms.FormKind
import com.ifyou.axonory.texts.openCount
import com.ifyou.axonory.texts.problems
import com.ifyou.axonory.texts.waitingCount
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.Lasting
import com.ifyou.axonory.ui.LocalListPane
import com.ifyou.axonory.ui.LocalVisualBusy
import com.ifyou.axonory.ui.ReadingNotice
import com.ifyou.axonory.ui.ReturnFocus
import com.ifyou.axonory.ui.common.AppIcon
import com.ifyou.axonory.ui.common.BEHIND_FAB
import com.ifyou.axonory.ui.common.EmptyState
import com.ifyou.axonory.ui.common.Heading
import com.ifyou.axonory.ui.common.MainButton
import com.ifyou.axonory.ui.common.PageTitle
import com.ifyou.axonory.ui.common.Tone
import com.ifyou.axonory.ui.common.container
import com.ifyou.axonory.ui.common.content
import com.ifyou.axonory.ui.common.inset
import com.ifyou.axonory.ui.common.tint
import com.ifyou.axonory.ui.inbox.inboxRows
import com.ifyou.axonory.ui.inbox.rememberInboxItems
import com.ifyou.axonory.ui.notes.BEFORE_FILES
import com.ifyou.axonory.ui.notes.FolderActions
import com.ifyou.axonory.ui.notes.FolderState
import com.ifyou.axonory.ui.notes.fileKey
import com.ifyou.axonory.ui.notes.files
import com.ifyou.axonory.ui.projects.projects
import com.ifyou.axonory.ui.projects.rememberProjectGroups
import com.ifyou.axonory.ui.titleRes
import com.ifyou.axonory.views.Backlog
import com.ifyou.axonory.window.Area

/** The list of the chosen area: the Inbox, the projects or a folder. */
@Composable
internal fun AreaScreen(editor: Editor, area: Area, expectedFolder: String = editor.session.folder) {
    val enabled = !LocalVisualBusy.current
    val navigator = editor.navigator
    val session = editor.session
    if (area == Area.FILES) {
        val doc = editor.notes.document
        val folder = FolderState(
            session.folder,
            session.rows,
            session.listed,
            demo = session.storage is Demo,
            working = session.own != null,
            open = doc?.id?.path,
            changed = doc != null && editor.notes.status.own,
            back = editor.returning,
        )
        val actions = remember(editor) {
            FolderActions(navigator::browse, navigator::open, editor.vaults::openExample)
        }
        Lasting(folder.takeIf { it.path == expectedFolder }) { state, live ->
            FolderPage(state, enabled && live, actions)
        }
        return
    }
    val list = rememberLazyListState()
    val board = session.board
    if (board == null) {
        AreaPage(area, null, list) {
            item(key = "/unread", contentType = "unread") {
                val reading = session.reading
                if (reading != null) {
                    ReadingNotice(reading, navigator::stop, navigator::resume)
                } else {
                    UnreadArea(session.problem, enabled, { navigator.turn(area) }, navigator::open)
                }
            }
        }
    } else {
        val actions = remember(editor) {
            AreaActions(
                openEntry = navigator::openEntry,
                openProject = navigator::openProject,
                openLoose = navigator::openLoose,
                openNote = navigator::open,
                createProject = { if (!editor.busy) editor.forms.propose(FormKind.Project) },
                capture = editor.inbox::startThought,
            )
        }
        if (area == Area.INBOX) {
            val current = if (LocalListPane.current) editor.inbox.entry else null
            InboxPage(board, session.own?.location, enabled, actions, list, editor.drafted, current)
        } else {
            ProjectsPage(board, enabled, actions, list)
        }
    }
}

/** What the lists of the whole vault ask for. */
@Immutable
internal class AreaActions(
    val openEntry: (id: String) -> Unit = {},
    val openProject: (name: String) -> Unit = {},
    val openLoose: () -> Unit = {},
    val openNote: (path: String) -> Unit = {},
    val createProject: () -> Unit = {},
    val capture: () -> Unit = {},
)

@Composable
internal fun InboxPage(
    board: Backlog,
    location: FolderLink?,
    enabled: Boolean,
    actions: AreaActions,
    list: LazyListState = rememberLazyListState(),
    drafts: Set<String> = emptySet(),
    current: String? = null,
) {
    val items = rememberInboxItems(board.inbox)
    val emptyLabel = stringResource(R.string.msg_empty_entry)
    val triageLabel = stringResource(R.string.inbox_triage_action)
    // An empty page says the same in its middle.
    AreaPage(Area.INBOX, board.inbox.size.takeIf { it > 0 }?.let(::waitingCount), list) {
        if (board.blank) {
            item(key = "/first", contentType = "first") { FirstStep(location, enabled, actions.createProject, actions.capture) }
        } else if (board.inbox.isEmpty()) {
            item(key = "/empty", contentType = "empty") { EmptyState(R.drawable.inbox, stringResource(R.string.inbox_all_sorted)) }
        }
        inboxRows(items, enabled, emptyLabel, triageLabel, drafts, current) {
            if (it.expected.noteId != current) actions.openEntry(it.expected.noteId)
        }
        problems(board, enabled, actions.openNote)
    }
}

@Composable
internal fun ProjectsPage(board: Backlog, enabled: Boolean, actions: AreaActions, list: LazyListState = rememberLazyListState()) {
    val groups = rememberProjectGroups(board)
    AreaPage(Area.PROJECTS, openCount(board.openCount).takeIf { board.projects.isNotEmpty() }, list) {
        projects(board, groups, enabled, actions.openProject, actions.openLoose)
        problems(board, enabled, actions.openNote)
    }
}

@Composable
private fun AreaPage(area: Area, summary: String?, list: LazyListState, title: String? = null, content: LazyListScope.() -> Unit) =
    LazyColumn(
        Modifier.fillMaxSize(),
        list,
        contentPadding = PaddingValues(bottom = BEHIND_FAB),
        verticalArrangement = Arrangement.spacedBy(Space.joint),
    ) {
        item(key = "/title", contentType = "title") { PageTitle(title ?: stringResource(area.titleRes), summary) }
        content()
        end()
    }

@Composable
internal fun FolderPage(state: FolderState, enabled: Boolean, actions: FolderActions) {
    val list = rememberLazyListState()
    val focus = remember { FocusRequester() }
    ReturnFocus(state.back, list, focus, ::fileKey) { name ->
        state.rows.indexOfFirst { it.item.name == name }.takeIf { it >= 0 }?.plus(BEFORE_FILES)
    }
    val heading = state.path.substringAfterLast('/').ifEmpty { null }
    AreaPage(Area.FILES, null, list, title = heading) { files(state, enabled, focus, actions) }
}

/** The lists could not be read. The note that stopped them can be opened and corrected. */
@Composable
private fun UnreadArea(problem: String?, enabled: Boolean, again: () -> Unit, open: (String) -> Unit) {
    Row(inset, horizontalArrangement = Arrangement.spacedBy(Space.s)) {
        MainButton(again, enabled = enabled) { Text(stringResource(R.string.action_retry_read)) }
        if (problem != null) {
            FilledTonalButton({ open(problem) }, enabled = enabled) { Text("${stringResource(R.string.inbox_open_action)} $problem") }
        }
    }
}

/** Notes that stand in no list until their files are corrected. */
private fun LazyListScope.problems(board: Backlog, enabled: Boolean, open: (String) -> Unit) {
    if (board.problems.isNotEmpty()) {
        item(key = "/problems", contentType = "heading") { Heading(stringResource(R.string.vault_problems_heading)) }
    }
    itemsIndexed(
        board.problems,
        key = { _, row -> "/problem/${row.path}" },
        contentType = { _, _ -> "problem" },
    ) { index, row ->
        BlockRow(
            index,
            board.problems.size,
            inset,
            { open(row.path) },
            enabled && row.opens,
            Tone.ATTENTION.container,
        ) {
            AppIcon(R.drawable.warning, tint = MaterialTheme.attention.color)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(row.title, style = MaterialTheme.typography.titleMedium, color = Tone.ATTENTION.content)
                Text(row.text + "\n" + row.path, style = MaterialTheme.typography.bodyMedium, color = Tone.ATTENTION.content)
            }
            if (row.opens) AppIcon(R.drawable.next, tint = Tone.ATTENTION.content)
        }
    }
}
