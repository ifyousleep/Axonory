package com.ifyou.axonory.ui.projects

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.cards.PendingCard
import com.ifyou.axonory.designsystem.Panel
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.attention
import com.ifyou.axonory.designsystem.end
import com.ifyou.axonory.designsystem.path
import com.ifyou.axonory.designsystem.reading
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.knowledge.ProjectTask
import com.ifyou.axonory.knowledge.Property
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.knowledge.projects
import com.ifyou.axonory.texts.displayTitle
import com.ifyou.axonory.texts.message
import com.ifyou.axonory.texts.text
import com.ifyou.axonory.trash.TrashIntent
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.Unread
import com.ifyou.axonory.ui.common.Banner
import com.ifyou.axonory.ui.common.BottomAction
import com.ifyou.axonory.ui.common.CardMenu
import com.ifyou.axonory.ui.common.MessageBanner
import com.ifyou.axonory.ui.common.Picker
import com.ifyou.axonory.ui.common.PreviewPage
import com.ifyou.axonory.ui.common.ScreenTopBar
import com.ifyou.axonory.ui.common.ThemePreviews
import com.ifyou.axonory.ui.common.captionRes
import com.ifyou.axonory.ui.common.container
import com.ifyou.axonory.ui.common.content
import com.ifyou.axonory.ui.common.icon
import com.ifyou.axonory.ui.common.tint
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.window.Details

@Composable
internal fun TaskCardScreen(editor: Editor, projectName: String, noteId: String) {
    val board = editor.session.board
    val task = editor.session.task?.projectTask?.takeIf { it.note.version.noteId == noteId }
        ?: board?.note(noteId)?.projectTask
    val navigator = editor.navigator
    Column(Modifier.fillMaxSize()) {
        ScreenTopBar(
            projectName,
            enabled = !editor.busy,
            heading = false,
            actions = {
                if (task != null) {
                    CardMenu(
                        stringResource(R.string.projects_delete_task),
                        !editor.busy,
                        { navigator.reveal(task.note.path) },
                        removable = editor.session.details?.obstacle == null,
                    ) { editor.trash.send(TrashIntent.Ask(task.note.version)) }
                }
            },
            back = navigator::back,
        )
        MessageBanner(editor.message)
        // The entry keeps the state of its card. After a move two cards of one task are on the screen for a moment.
        if (board != null && task != null) {
            TaskCard(
                task,
                board.receivers,
                editor.session.details,
                editor.projects.pending?.takeIf { it.id == noteId },
                enabled = !editor.busy,
                actions = remember(editor) {
                    TaskActions(editor.projects::set, editor.projects::set, editor.projects::assign, navigator::openFile)
                },
            )
        } else {
            Unread(editor.session.reading.takeIf { board == null }, !editor.busy, navigator)
        }
    }
}

/** What a card asks for. */
@Immutable
internal class TaskActions(
    val status: (KnowledgeNote, TaskStatus) -> Unit = { _, _ -> },
    val priority: (KnowledgeNote, Priority) -> Unit = { _, _ -> },
    val assign: (id: String, project: String) -> Unit = { _, _ -> },
    val openFile: () -> Unit = {},
)

private enum class Field { STATUS, PRIORITY, PROJECT }

@Composable
private fun TaskCard(
    task: ProjectTask,
    receivers: List<String>,
    details: Details?,
    /** Edits of this card that are not confirmed yet. */
    pending: PendingCard?,
    enabled: Boolean,
    actions: TaskActions,
) {
    val note = task.note
    val locked = details?.obstacle != null
    val status = task.status
    val project = task.project
    val statusPending = pending?.status != null
    val priorityPending = pending?.priority != null
    val projectPending = pending?.project != null
    val displayStatus = pending?.status ?: status
    val displayPriority = pending?.priority ?: note.priority
    val displayProject = pending?.project ?: project
    val editable = !locked && (enabled || pending != null)
    val savingText = stringResource(R.string.task_saving)
    var field by remember(note.version.noteId) { mutableStateOf<Field?>(null) }
    val dismiss = { field = null }
    val statusLabels = TaskStatus.entries.associateWith { stringResource(it.captionRes) }
    val priorityLabels = Priority.entries.associateWith { "${it.token} · ${stringResource(it.captionRes)}" }
    when (field) {
        Field.STATUS -> Picker(
            stringResource(R.string.task_status_label),
            TaskStatus.entries,
            displayStatus,
            { statusLabels.getValue(it) },
            dismiss,
        ) { actions.status(note, it) }

        Field.PRIORITY -> Picker(
            stringResource(R.string.task_priority_label),
            Priority.entries,
            displayPriority,
            { priorityLabels.getValue(it) },
            dismiss,
        ) { actions.priority(note, it) }

        Field.PROJECT -> Picker(
            stringResource(R.string.task_project_label),
            receivers,
            displayProject,
            { it },
            dismiss,
        ) { actions.assign(note.version.noteId, it) }

        null -> Unit
    }
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Space.l, vertical = Space.s),
            verticalArrangement = Arrangement.spacedBy(Space.l),
        ) {
            Text(note.displayTitle, modifier = Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
            if (locked) Banner(stringResource(R.string.task_draft_locked))

            // Each chip opens a choice, so it is a button and not a filter.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                AssistChip(
                    onClick = { field = Field.STATUS },
                    enabled = editable,
                    modifier = Modifier.semantics { if (statusPending) stateDescription = savingText },
                    label = { Text(statusLabels.getValue(displayStatus)) },
                    leadingIcon = {
                        if (statusPending) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(
                                painterResource(displayStatus.icon),
                                null,
                                Modifier.size(18.dp),
                                if (editable) displayStatus.tint else LocalContentColor.current,
                            )
                        }
                    },
                )
                val urgent = displayPriority == Priority.HIGH
                AssistChip(
                    onClick = { field = Field.PRIORITY },
                    enabled = editable,
                    modifier = Modifier.semantics { if (priorityPending) stateDescription = savingText },
                    label = { Text(displayPriority?.token ?: stringResource(R.string.task_priority_unset)) },
                    leadingIcon = {
                        if (priorityPending) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(painterResource(R.drawable.flag), null, modifier = Modifier.size(16.dp))
                        }
                    },
                    colors = if (urgent) {
                        AssistChipDefaults.assistChipColors(
                            containerColor = MaterialTheme.attention.container,
                            labelColor = MaterialTheme.attention.onContainer,
                            leadingIconContentColor = MaterialTheme.attention.onContainer,
                        )
                    } else {
                        AssistChipDefaults.assistChipColors()
                    },
                    border = if (urgent) null else AssistChipDefaults.assistChipBorder(editable),
                )
                AssistChip(
                    onClick = { field = Field.PROJECT },
                    enabled = editable,
                    modifier = Modifier.semantics { if (projectPending) stateDescription = savingText },
                    label = { Text(displayProject) },
                    leadingIcon = {
                        if (projectPending) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(painterResource(R.drawable.projects), null, modifier = Modifier.size(16.dp))
                        }
                    },
                )
            }

            // The text with the way to the editor.
            Panel(spacing = Arrangement.spacedBy(Space.m)) {
                // Large letters put the button on a line of its own.
                FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.task_body_heading),
                        Modifier.padding(end = Space.s),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FilledTonalButton(
                        actions.openFile,
                        enabled = enabled,
                        contentPadding = PaddingValues(horizontal = Space.m, vertical = Space.xs),
                    ) {
                        Text(stringResource(R.string.action_open_editor), style = MaterialTheme.typography.labelLarge)
                    }
                }
                if (!details?.text.isNullOrEmpty()) {
                    Text(
                        details.text.trimEnd(),
                        style = MaterialTheme.typography.reading,
                        maxLines = 14,
                        overflow = TextOverflow.Ellipsis,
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
                }
                Text(stringResource(if (done) R.string.task_reopen else R.string.task_close))
            }
            if (done) {
                FilledTonalButton({ actions.status(note, TaskStatus.OPEN) }, buttonModifier, enabled = editable, content = label)
            } else {
                Button({ actions.status(note, TaskStatus.DONE) }, buttonModifier, enabled = editable, content = label)
            }
        }
    }
}

@ThemePreviews
@Composable
private fun TaskCardPreview() {
    val fields = mapOf("type" to "task", "title" to "Plant cedar", "project" to "Forest", "status" to "open", "priority" to "high")
    val address = Paths.document("preview", "Forest/Plan.md") ?: return
    val note = KnowledgeNote(Version(address, "1", "1"), fields.mapValues { Property.Scalar(it.value) }, invalidHeader = false, emptyList())
    val task = note.projectTask ?: return
    PreviewPage {
        TaskCard(
            task,
            listOf("Forest", "Garden"),
            Details("1", "# Plant cedar\nAsk neighbors about saplings", null),
            PendingCard("1", priority = Priority.LOW),
            enabled = true,
            TaskActions(),
        )
    }
}
