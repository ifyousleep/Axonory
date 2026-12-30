package com.ifyou.axonory.ui.inbox

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.ChoiceField
import com.ifyou.axonory.designsystem.Field
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.aboveBar
import com.ifyou.axonory.designsystem.impulse
import com.ifyou.axonory.designsystem.path
import com.ifyou.axonory.designsystem.pathKeyboard
import com.ifyou.axonory.designsystem.proseKeyboard
import com.ifyou.axonory.designsystem.reading
import com.ifyou.axonory.inbox.Review
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.texts.text
import com.ifyou.axonory.trash.TrashIntent
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.Lasting
import com.ifyou.axonory.ui.LocalVisualBusy
import com.ifyou.axonory.ui.Unread
import com.ifyou.axonory.ui.common.AppIcon
import com.ifyou.axonory.ui.common.Banner
import com.ifyou.axonory.ui.common.BottomAction
import com.ifyou.axonory.ui.common.ButtonText
import com.ifyou.axonory.ui.common.CardMenu
import com.ifyou.axonory.ui.common.ConfirmLeave
import com.ifyou.axonory.ui.common.Options
import com.ifyou.axonory.ui.common.Picker
import com.ifyou.axonory.ui.common.ProjectPlate
import com.ifyou.axonory.ui.common.ScreenTopBar
import com.ifyou.axonory.ui.drafts.DraftActions
import com.ifyou.axonory.ui.drafts.DraftPanel
import com.ifyou.axonory.ui.drafts.draftActions
import com.ifyou.axonory.ui.projects.receivers
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.views.InboxRow
import com.ifyou.axonory.workflow.Classification
import kotlinx.coroutines.delay

@Composable
internal fun ReviewScreen(editor: Editor, id: String) {
    val board = editor.session.board
    val row = board?.inbox?.find { it.expected.noteId == id }
    val sorting = editor.inbox.sorting
    val current = ReviewState(
        row,
        sorting.review(id),
        remember(board) { board?.receivers.orEmpty() },
        name = row?.let(sorting::name).orEmpty(),
        flaw = row?.let(sorting::flaw)?.text,
        filled = editor.inbox.filled(id),
        complete = sorting.command(id) != null,
        message = editor.message,
        unsaved = id in editor.drafted,
        left = board?.inbox.orEmpty().count { it.expected.noteId != id },
    )
    val actions = remember(editor, id) {
        ReviewActions(
            edit = { change -> editor.inbox.edit(id, change) },
            file = { if (!editor.busy) editor.inbox.file(id) },
            leave = { if (!editor.busy) editor.inbox.leave(id) },
            openFile = { if (!editor.busy) editor.navigator.openFile() },
            reveal = { path -> if (!editor.busy) editor.navigator.reveal(path) },
            createProject = { if (!editor.busy) editor.forms.proposeProject(id) },
            delete = { version -> if (!editor.busy) editor.trash.send(TrashIntent.Ask(version)) },
        )
    }
    val note = board?.note(id)
    val draft = remember(editor, note) { note?.let(editor::draftActions) ?: DraftActions() }
    val visualBusy = LocalVisualBusy.current
    Lasting(current.takeIf { editor.inbox.entry == id }) { state, live ->
        val notice: @Composable () -> Unit = { if (live) InboxNotices(editor) }
        ReviewPage(state, live && !visualBusy, actions, writable = live && !editor.busy, draft = draft, notice = notice) {
            // A retry waits until the running command has ended.
            if (editor.session.reading != null || !editor.busy) Unread(editor.session.reading, !visualBusy, editor.navigator)
        }
    }
}

/** An entry of the Inbox and what is typed for it. */
@Immutable
internal class ReviewState(
    val row: InboxRow?,
    val review: Review,
    /** Projects that can take it. */
    val receivers: List<String>,
    /** The file name and what is wrong with it. */
    val name: String,
    val flaw: String?,
    /** Something was typed, so leaving asks first. */
    val filled: Boolean,
    /** The entry can be filed as it stands. */
    val complete: Boolean,
    val message: String,
    /** Its text waits in the editor, and nothing can be made of it until then. */
    val unsaved: Boolean = false,
    /** Entries that wait besides this one. */
    val left: Int = 0,
)

/** What the review of an entry asks for. */
@Immutable
internal class ReviewActions(
    val edit: ((Review) -> Review) -> Unit = {},
    val file: () -> Unit = {},
    val leave: () -> Unit = {},
    val openFile: () -> Unit = {},
    val reveal: (path: String) -> Unit = {},
    /** The entry stays open and gets the new project. */
    val createProject: () -> Unit = {},
    val delete: (Version) -> Unit = {},
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReviewPage(
    state: ReviewState,
    enabled: Boolean,
    actions: ReviewActions,
    writable: Boolean = enabled,
    draft: DraftActions = DraftActions(),
    /** What the entry before this one has become. */
    notice: @Composable () -> Unit = {},
    unread: @Composable () -> Unit,
) {
    val row = state.row
    val review = state.review
    val edit = actions.edit
    var confirm by rememberSaveable { mutableStateOf(false) }
    var choose by remember { mutableStateOf(false) }
    var naming by rememberSaveable { mutableStateOf(false) }
    fun close() {
        if (!writable) return
        if (state.filled) confirm = true else actions.leave()
    }
    NavigationBackHandler(
        state = rememberNavigationEventState(currentInfo = NavigationEventInfo.None),
        isBackEnabled = state.filled || !writable,
        onBackCompleted = ::close,
    )
    if (confirm) {
        ConfirmLeave(stringResource(R.string.inbox_review_leave_body), { confirm = false }) {
            confirm = false
            actions.leave()
        }
    }
    val scroll = rememberScrollState()
    val manager = LocalFocusManager.current
    LaunchedEffect(state.message) {
        if (state.message.isNotEmpty()) {
            manager.clearFocus()
            scroll.scrollTo(0)
        }
    }
    val task = review.kind == Classification.TASK
    val ready = enabled && state.complete && !state.unsaved
    // The next entry comes right under the finger, and the second half of a double tap must not file it, too.
    var settled by remember { mutableStateOf(false) }
    val doubleTap = LocalViewConfiguration.current.doubleTapTimeoutMillis
    LaunchedEffect(Unit) {
        delay(doubleTap)
        settled = true
    }
    val submit: @Composable (Modifier) -> Unit = { modifier ->
        Button({ if (settled) actions.file() }, modifier, enabled = ready) {
            ButtonText(stringResource(if (task) R.string.inbox_make_task else R.string.inbox_make_note))
        }
    }
    val receivers = state.receivers
    if (choose) {
        Picker(
            stringResource(R.string.task_project_label),
            receivers,
            review.project,
            { it },
            { choose = false },
            create = actions.createProject,
        ) { project -> edit { it.copy(project = project) } }
    }
    val project: @Composable (Modifier) -> Unit = { modifier ->
        val none = receivers.isEmpty()
        ChoiceField(
            stringResource(R.string.task_project_label),
            if (none) stringResource(R.string.picker_new_project) else review.project ?: stringResource(R.string.inbox_select_project),
            { if (writable) if (none) actions.createProject() else choose = true },
            modifier,
            enabled && row != null,
            leading = review.project?.takeUnless { none }?.let { { ProjectPlate(it) } },
        ) { AppIcon(if (none) R.drawable.plus else R.drawable.expand, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxHeight < 250.dp && WindowInsets.isImeVisible
        val low = maxHeight < 480.dp
        Column(Modifier.fillMaxSize().let { if (compact) it.aboveBar() else it }) {
            if (!compact) {
                ScreenTopBar(stringResource(R.string.inbox_review_title), enabled, actions = {
                    if (row != null) {
                        if (state.left > 0) {
                            Badge(containerColor = MaterialTheme.impulse.plate, contentColor = MaterialTheme.impulse.dot) {
                                Text(
                                    stringResource(R.string.inbox_more, state.left),
                                    Modifier.padding(horizontal = Space.xs, vertical = 2.dp),
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }
                        }
                        CardMenu(
                            stringResource(R.string.inbox_delete_entry),
                            enabled,
                            { actions.reveal(row.expected.address.path) },
                            removable = !state.unsaved,
                            edit = actions.openFile,
                        ) { actions.delete(row.expected) }
                    }
                }, back = ::close)
            }
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(horizontal = Space.l, vertical = Space.s),
                verticalArrangement = Arrangement.spacedBy(Space.m),
            ) {
                if (compact) TextButton(::close, enabled = enabled) { Text(stringResource(R.string.action_back)) }
                if (state.message.isNotEmpty()) Banner(state.message)
                if (row == null) {
                    unread()
                    return@Column
                }
                if (state.unsaved) DraftPanel(stringResource(R.string.inbox_draft_locked), conflict = false, enabled, draft)
                Text(
                    row.text.trimEnd(),
                    Modifier.padding(horizontal = Space.xs, vertical = Space.s),
                    style = MaterialTheme.typography.reading,
                )
                Options(
                    listOf(stringResource(R.string.inbox_kind_task), stringResource(R.string.inbox_kind_note)),
                    if (task) 0 else 1,
                    enabled,
                ) { index ->
                    edit { it.copy(kind = if (index == 0) Classification.TASK else Classification.NOTE) }
                }
                Field(
                    review.title,
                    { text -> edit { it.copy(title = text) } },
                    stringResource(R.string.inbox_title_label),
                    enabled = enabled,
                    readOnly = !writable,
                    hint = if (review.title.isBlank()) stringResource(R.string.inbox_title_missing) else null,
                    keyboardOptions = proseKeyboard,
                )
                val flaw = state.flaw
                if (naming || review.name != null || flaw != null) {
                    Field(
                        state.name,
                        { text ->
                            naming = true // an emptied field stays
                            edit { it.copy(name = text.ifEmpty { null }) }
                        },
                        stringResource(R.string.inbox_filename_label),
                        enabled = enabled,
                        readOnly = !writable,
                        hint = flaw,
                        isError = flaw != null,
                        keyboardOptions = pathKeyboard,
                    )
                } else if (review.title.isNotBlank()) {
                    val change = stringResource(R.string.inbox_filename_change)
                    Row(Modifier.padding(start = Space.l), Arrangement.spacedBy(Space.s), Alignment.CenterVertically) {
                        Text(
                            if (state.name.endsWith(".md")) state.name else state.name + ".md",
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.path,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton({ naming = true }, Modifier.semantics { contentDescription = change }, enabled) {
                            Text(stringResource(R.string.action_change))
                        }
                    }
                }
                if (task) {
                    Text(
                        stringResource(R.string.inbox_priority_label),
                        Modifier.padding(start = Space.xs),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    // Without a choice an entry keeps the priority that it has, so "None" would be wrong there.
                    val unset = if (row.keepsPriority) "—" else stringResource(R.string.priority_none_short)
                    Options(
                        listOf(unset) + Priority.entries.map { it.token },
                        (review.priority?.ordinal ?: -1) + 1,
                        enabled,
                    ) { index ->
                        edit { it.copy(priority = Priority.entries.getOrNull(index - 1)) }
                    }
                }
                if (receivers.isEmpty()) {
                    Text(
                        stringResource(R.string.inbox_create_project_first),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (compact) {
                    project(Modifier.fillMaxWidth())
                    submit(Modifier.fillMaxWidth().heightIn(min = 48.dp))
                }
                Text(
                    stringResource(R.string.inbox_triage_footer),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // The project stays in sight next to the button that sends the entry there.
            if (!compact) {
                notice()
                BottomAction { modifier ->
                    if (low) {
                        Row(modifier, Arrangement.spacedBy(Space.s), Alignment.CenterVertically) {
                            project(Modifier.weight(1f))
                            submit(Modifier.weight(1f))
                        }
                    } else {
                        Column(modifier, Arrangement.spacedBy(Space.m)) {
                            project(Modifier.fillMaxWidth())
                            submit(Modifier.fillMaxWidth().heightIn(min = 60.dp))
                        }
                    }
                }
            }
        }
    }
}
