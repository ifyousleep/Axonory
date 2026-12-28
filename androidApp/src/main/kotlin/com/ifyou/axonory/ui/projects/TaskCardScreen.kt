package com.ifyou.axonory.ui.projects

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.cards.PendingCard
import com.ifyou.axonory.designsystem.Panel
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.attention
import com.ifyou.axonory.designsystem.path
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.knowledge.ProjectTask
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.texts.displayTitle
import com.ifyou.axonory.trash.TrashIntent
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.Lasting
import com.ifyou.axonory.ui.LocalVisualBusy
import com.ifyou.axonory.ui.Unread
import com.ifyou.axonory.ui.common.BottomAction
import com.ifyou.axonory.ui.common.ButtonText
import com.ifyou.axonory.ui.common.CardMenu
import com.ifyou.axonory.ui.common.MarkdownText
import com.ifyou.axonory.ui.common.MessageBanner
import com.ifyou.axonory.ui.common.Picker
import com.ifyou.axonory.ui.common.Pill
import com.ifyou.axonory.ui.common.PriorityPicker
import com.ifyou.axonory.ui.common.ProjectPlate
import com.ifyou.axonory.ui.common.ScreenTopBar
import com.ifyou.axonory.ui.common.TextLinks
import com.ifyou.axonory.ui.common.captionRes
import com.ifyou.axonory.ui.common.content
import com.ifyou.axonory.ui.common.icon
import com.ifyou.axonory.ui.common.spokenRes
import com.ifyou.axonory.ui.common.tint
import com.ifyou.axonory.ui.drafts.DraftActions
import com.ifyou.axonory.ui.drafts.DraftPanel
import com.ifyou.axonory.ui.drafts.draftActions
import com.ifyou.axonory.ui.inbox.CaptureButton
import com.ifyou.axonory.views.LinkState
import com.ifyou.axonory.views.LinkWay
import com.ifyou.axonory.views.MarkdownLink
import com.ifyou.axonory.window.Details
import com.ifyou.axonory.window.Hindrance
import com.ifyou.axonory.window.Landing

@Composable
internal fun TaskCardScreen(editor: Editor, noteId: String) {
    val board = editor.session.board
    val task = editor.session.task?.projectTask?.takeIf { it.note.version.noteId == noteId }
        ?: board?.note(noteId)?.projectTask
    val navigator = editor.navigator
    val enabled = !LocalVisualBusy.current
    val current = board?.let { b -> task?.let { t -> b to t } }
    val isActive = editor.session.place?.card == noteId
    val known by remember(editor, noteId) { derivedStateOf { editor.projects.details(noteId) } }
    // A card that leaves the screen keeps its text until it is gone.
    val last = remember(noteId) { arrayOfNulls<Details>(1) }
    known?.let { last[0] = it }
    val details = known ?: last[0].takeIf { !isActive }
    val hasShown = remember(noteId) { BooleanArray(1) }
    if (current != null) hasShown[0] = true
    Column(Modifier.fillMaxSize()) {
        ScreenTopBar(
            // The card names its project below.
            "",
            enabled = enabled,
            heading = false,
            actions = {
                if (task != null) {
                    if (editor.session.own != null) CaptureButton(enabled, editor.inbox::startThought)
                    CardMenu(
                        stringResource(R.string.projects_delete_task),
                        enabled,
                        { navigator.reveal(task.note.path) },
                        removable = details?.obstacle == null,
                    ) { if (!editor.busy) editor.trash.send(TrashIntent.Ask(task.note.version)) }
                }
            },
            back = navigator::back,
        )
        MessageBanner(editor.message)
        // The entry keeps the state of its card. After a move two cards of one task are on the screen for a moment.
        if (current != null || (!isActive && hasShown[0])) {
            Lasting(current) { (keptBoard, keptTask), live ->
                TaskCard(
                    keptTask,
                    keptBoard.receivers,
                    details,
                    editor.projects.pending[noteId],
                    enabled = enabled && live,
                    actions = remember(editor) {
                        TaskActions(
                            editor.projects::set,
                            editor.projects::set,
                            editor.projects::assign,
                            navigator::openFile,
                            navigator::follow,
                            navigator::landed,
                        )
                    },
                    draft = remember(editor, keptTask) { editor.draftActions(keptTask.note) },
                    landing = editor.session.landing?.takeIf { it.id == noteId },
                )
            }
        } else {
            Unread(editor.session.reading.takeIf { board == null }, enabled, navigator)
        }
    }
}

/** What a card asks for. */
@Immutable
internal class TaskActions(
    val status: (KnowledgeNote, TaskStatus) -> Unit = { _, _ -> },
    val priority: (KnowledgeNote, Priority?) -> Unit = { _, _ -> },
    val assign: (id: String, project: String) -> Unit = { _, _ -> },
    val openFile: () -> Unit = {},
    val follow: (MarkdownLink) -> Unit = {},
    /** The part of the text that a link has asked for is in sight. */
    val landed: () -> Unit = {},
)

private enum class Field { STATUS, PRIORITY, PROJECT }

@Composable
internal fun TaskCard(
    task: ProjectTask,
    receivers: List<String>,
    details: Details?,
    /** Edits of this card that are not confirmed yet. */
    pending: PendingCard?,
    enabled: Boolean,
    actions: TaskActions,
    draft: DraftActions = DraftActions(),
    landing: Landing? = null,
) {
    val note = task.note
    val locked = details?.obstacle != null
    val status = task.status
    val project = task.project
    val statusPending = pending?.status != null
    val priorityPending = pending?.priority != null
    val projectPending = pending?.project != null
    val displayStatus = pending?.status ?: status
    val displayPriority = note.shownPriority(pending)
    val displayProject = pending?.project ?: project
    val editable = !locked && (enabled || pending != null)
    val savingText = stringResource(R.string.task_saving)
    var field by remember(note.version.noteId) { mutableStateOf<Field?>(null) }
    val dismiss = { field = null }
    val statusLabels = TaskStatus.entries.associateWith { stringResource(it.captionRes) }
    when (field) {
        Field.STATUS -> Picker(
            stringResource(R.string.task_status_label),
            TaskStatus.entries,
            displayStatus,
            { statusLabels.getValue(it) },
            dismiss,
        ) { actions.status(note, it) }

        Field.PRIORITY -> PriorityPicker(displayPriority, dismiss) { actions.priority(note, it) }

        Field.PROJECT -> Picker(
            stringResource(R.string.task_project_label),
            receivers,
            displayProject,
            { it },
            dismiss,
        ) { actions.assign(note.version.noteId, it) }

        null -> Unit
    }
    val scroll = rememberScrollState()
    val aimed = remember { BringIntoViewRequester() }
    LaunchedEffect(landing) {
        if (landing == null) return@LaunchedEffect
        // The text has to be laid out first. A part as high as the page comes to its top.
        repeat(2) { withFrameNanos {} }
        aimed.bringIntoView(Rect(0f, 0f, 1f, scroll.viewportSize.toFloat()))
        actions.landed()
    }
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.weight(1f).align(Alignment.CenterHorizontally).widthIn(max = 680.dp).fillMaxWidth()
                .verticalScroll(scroll).padding(horizontal = Space.l, vertical = Space.s),
            verticalArrangement = Arrangement.spacedBy(Space.l),
        ) {
            Text(
                note.displayTitle,
                Modifier.padding(horizontal = Space.xs).semantics {
                    heading()
                },
                style = MaterialTheme.typography.headlineMedium,
            )
            if (locked) {
                val conflict = details.obstacle == Hindrance.CONFLICT
                DraftPanel(
                    stringResource(if (conflict) R.string.task_conflict_locked else R.string.task_draft_locked),
                    conflict,
                    enabled,
                    draft,
                )
            }

            // Each pill opens a choice, so it is a button and not a filter.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                CardPill(
                    label = stringResource(R.string.task_status_label),
                    text = statusLabels.getValue(displayStatus),
                    saving = statusPending,
                    enabled = editable,
                    onClick = { field = Field.STATUS },
                ) {
                    Icon(
                        painterResource(displayStatus.icon),
                        null,
                        Modifier.size(20.dp),
                        if (editable) displayStatus.tint else LocalContentColor.current,
                    )
                }
                CardPill(
                    label = stringResource(R.string.task_priority_label),
                    text = displayPriority?.token ?: stringResource(R.string.task_priority_unset),
                    saving = priorityPending,
                    enabled = editable,
                    onClick = { field = Field.PRIORITY },
                    urgent = displayPriority == Priority.URGENT || displayPriority == Priority.HIGH,
                    spokenValue = stringResource(displayPriority.spokenRes),
                ) { Icon(painterResource(R.drawable.flag), null, Modifier.size(18.dp)) }
                CardPill(
                    label = stringResource(R.string.task_project_label),
                    text = displayProject,
                    saving = projectPending,
                    enabled = editable,
                    onClick = { field = Field.PROJECT },
                ) { ProjectPlate(displayProject, 24.dp) }
            }

            // The text with the way to the editor.
            Panel(spacing = Arrangement.spacedBy(Space.s)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.task_body_heading),
                        Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FilledIconButton(
                        actions.openFile,
                        Modifier.size(48.dp),
                        enabled = enabled,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                        ),
                    ) { Icon(painterResource(R.drawable.write), stringResource(R.string.action_open_editor)) }
                }
                val text = details?.text.orEmpty()
                if (text.isNotEmpty()) {
                    MarkdownText(
                        text,
                        // The lists may have changed since, so a card that is on its way out leads nowhere.
                        remember(details, enabled, actions) {
                            TextLinks({ details?.way(it) ?: LinkWay(LinkState.MISSING) }, { if (enabled) actions.follow(it) })
                        },
                        aim = landing?.block,
                        aimed = Modifier.bringIntoViewRequester(aimed),
                    )
                } else {
                    Text(
                        stringResource(R.string.editor_placeholder),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                note.path,
                style = MaterialTheme.typography.path,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Space.xs),
            )
        }
        val done = displayStatus == TaskStatus.DONE
        BottomAction { wide ->
            val buttonModifier = wide.semantics { if (statusPending) stateDescription = savingText }
            val label: @Composable RowScope.() -> Unit = {
                if (statusPending) {
                    CircularProgressIndicator(Modifier.size(16.dp), color = LocalContentColor.current, strokeWidth = 2.dp)
                    Spacer(Modifier.width(Space.s))
                } else if (!done) {
                    Icon(painterResource(R.drawable.check), null, Modifier.size(22.dp))
                    Spacer(Modifier.width(Space.s))
                }
                ButtonText(stringResource(if (done) R.string.task_reopen else R.string.task_close))
            }
            if (done) {
                FilledTonalButton({ actions.status(note, TaskStatus.OPEN) }, buttonModifier, enabled = editable, content = label)
            } else {
                Button({ actions.status(note, TaskStatus.DONE) }, buttonModifier, enabled = editable, content = label)
            }
        }
    }
}

/** What the card says about the task. While a new value is written, a ring stands for its sign. */
@Composable
private fun CardPill(
    label: String,
    text: String,
    saving: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    urgent: Boolean = false,
    spokenValue: String? = null,
    sign: @Composable () -> Unit,
) {
    val spoken = stringResource(R.string.task_saving)
    val state = listOfNotNull(spokenValue, spoken.takeIf { saving }).joinToString(", ")
    Pill(
        text,
        onClick,
        Modifier.semantics {
            contentDescription = label
            if (state.isNotEmpty()) stateDescription = state
        },
        enabled,
        if (urgent) MaterialTheme.attention.container else MaterialTheme.colorScheme.surfaceContainerLow,
        if (urgent) MaterialTheme.attention.onContainer else MaterialTheme.colorScheme.onSurface,
        weight = FontWeight.SemiBold,
        leading = { if (saving) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else sign() },
        trailing = R.drawable.expand,
    )
}
