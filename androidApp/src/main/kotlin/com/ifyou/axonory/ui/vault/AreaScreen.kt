package com.ifyou.axonory.ui.vault

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.BlockRow
import com.ifyou.axonory.designsystem.IconPlate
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
import com.ifyou.axonory.ui.common.AppIcon
import com.ifyou.axonory.ui.common.BEHIND_FAB
import com.ifyou.axonory.ui.common.EmptyState
import com.ifyou.axonory.ui.common.Heading
import com.ifyou.axonory.ui.common.MainButton
import com.ifyou.axonory.ui.common.RowText
import com.ifyou.axonory.ui.common.Tone
import com.ifyou.axonory.ui.common.container
import com.ifyou.axonory.ui.common.content
import com.ifyou.axonory.ui.common.inset
import com.ifyou.axonory.ui.common.tint
import com.ifyou.axonory.ui.inbox.inboxRows
import com.ifyou.axonory.ui.inbox.rememberInboxItems
import com.ifyou.axonory.ui.notes.FolderPage
import com.ifyou.axonory.ui.notes.folderActions
import com.ifyou.axonory.ui.notes.folderState
import com.ifyou.axonory.ui.projects.projects
import com.ifyou.axonory.ui.projects.rememberProjectGroups
import com.ifyou.axonory.views.Backlog
import com.ifyou.axonory.window.Area
import com.ifyou.axonory.window.Route

/** The list of the chosen area: the Inbox, the projects or what there is about the vault. The demo has only its files. */
@Composable
internal fun AreaScreen(editor: Editor, area: Area, openPage: (VaultPage) -> Unit, chooseVault: () -> Unit) {
    val enabled = !LocalVisualBusy.current
    val navigator = editor.navigator
    val session = editor.session
    if (area == Area.FILES) {
        val own = session.own
        if (own != null) {
            val choose by rememberUpdatedState(chooseVault)
            val actions = remember(editor, openPage) {
                HubActions({ choose() }, { navigator.browse("") }, navigator::openTrash, openPage)
            }
            HubPage(own.label, enabled, actions)
        } else {
            val state = folderState(editor).takeIf { session.storage is Demo && session.place?.route is Route.Folder }
            val actions = remember(editor) { folderActions(editor) }
            Lasting(state) { shown, live -> FolderPage(shown, enabled && live, actions) }
        }
        return
    }
    val list = rememberLazyListState()
    val board = session.board
    if (board == null) {
        AreaPage(null, list) {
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
    AreaPage(board.inbox.size.takeIf { it > 0 }?.let(::waitingCount), list) {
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
    AreaPage(openCount(board.openCount).takeIf { board.projects.isNotEmpty() }, list) {
        projects(board, groups, enabled, actions.openProject, actions.openLoose)
        problems(board, enabled, actions.openNote)
    }
}

/** The name of the page stands in the bar above. */
@Composable
private fun AreaPage(
    summary: String?,
    list: LazyListState,
    modifier: Modifier = Modifier.fillMaxSize(),
    content: LazyListScope.() -> Unit,
) = LazyColumn(
    modifier,
    list,
    contentPadding = PaddingValues(bottom = BEHIND_FAB),
    verticalArrangement = Arrangement.spacedBy(Space.joint),
) {
    // It is always there, so that a list at its top stays at the top when the summary comes or goes.
    item(key = "/summary", contentType = "summary") {
        if (summary != null) {
            Text(
                summary,
                inset.padding(top = Space.xs, bottom = Space.m),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Spacer(Modifier.height(Space.xs))
        }
    }
    content()
    end()
}

private val HUB_MAX_WIDTH = 600.dp

/** What the page of the vault leads to. */
@Immutable
internal class HubActions(
    val choose: () -> Unit = {},
    val files: () -> Unit = {},
    val trash: () -> Unit = {},
    val open: (VaultPage) -> Unit = {},
)

/** Everything about the vault that is neither an entry nor a project. It reads nothing, so it is there even when the lists are not. */
@Composable
internal fun HubPage(vault: String, enabled: Boolean, actions: HubActions, list: LazyListState = rememberLazyListState()) {
    val content = listOf(
        Choice(R.drawable.folder, stringResource(R.string.area_files), stringResource(R.string.vault_files_desc), actions.files),
        Choice(R.drawable.trash, stringResource(R.string.vault_trash), stringResource(R.string.vault_trash_desc), actions.trash),
    )
    val safety = listOf(page(VaultPage.COPIES, actions.open))
    val manage = listOf(page(VaultPage.ABOUT, actions.open), page(VaultPage.SETTINGS, actions.open))
    val safetyHeading = stringResource(R.string.vault_safety_heading)
    val manageHeading = stringResource(R.string.vault_manage_heading)
    Box(Modifier.fillMaxSize(), Alignment.TopCenter) {
        AreaPage(null, list, Modifier.widthIn(max = HUB_MAX_WIDTH).fillMaxWidth()) {
            item(key = "/vault", contentType = "vault") { OpenVault(vault, enabled, actions.choose) }
            choices("content", content, enabled)
            choices("safety", safety, enabled, safetyHeading)
            choices("manage", manage, enabled, manageHeading)
        }
    }
}

/** The open vault with its whole name. It leads to the menu with all of them. */
@Composable
private fun OpenVault(name: String, enabled: Boolean, choose: () -> Unit) =
    BlockRow(0, 1, inset.padding(bottom = Space.m), choose, enabled) {
        IconPlate(accent = true) { AppIcon(R.drawable.layers) }
        RowText(name, stringResource(R.string.vault_switch_desc))
        Icon(painterResource(R.drawable.expand), null, Modifier.size(20.dp), MaterialTheme.colorScheme.onSurfaceVariant)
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
