package com.ifyou.axonory.ui.projects

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.cards.PendingCard
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.attention
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.knowledge.ProjectTask
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.ui.common.Picker
import com.ifyou.axonory.ui.common.Pill
import com.ifyou.axonory.ui.common.PriorityPicker
import com.ifyou.axonory.ui.common.ProjectPlate
import com.ifyou.axonory.ui.common.captionRes
import com.ifyou.axonory.ui.common.icon
import com.ifyou.axonory.ui.common.spokenRes
import com.ifyou.axonory.ui.common.tint

private enum class Field { STATUS, PRIORITY, PROJECT }

/** The properties of a task that are seen and changed without its file. Each one opens a choice, so it is a button and no filter. */
@Composable
internal fun TaskProperties(
    task: ProjectTask,
    receivers: List<String>,
    /** Edits of this card that are not confirmed yet. */
    pending: PendingCard?,
    editable: Boolean,
    actions: TaskActions,
    /** Above the text that is edited: one line, which begins with the end of the task. */
    slim: Boolean = false,
) {
    val note = task.note
    var field by remember(note.version.noteId) { mutableStateOf<Field?>(null) }
    val dismiss = { field = null }
    val status = pending?.status ?: task.status
    val priority = note.shownPriority(pending)
    val project = pending?.project ?: task.project
    val labels = TaskStatus.entries.associateWith { stringResource(it.captionRes) }
    when (field) {
        Field.STATUS -> Picker(
            stringResource(R.string.task_status_label),
            TaskStatus.entries,
            status,
            { labels.getValue(it) },
            dismiss,
        ) { actions.status(note, it) }

        Field.PRIORITY -> PriorityPicker(priority, dismiss) { actions.priority(note, it) }

        Field.PROJECT -> Picker(
            stringResource(R.string.task_project_label),
            receivers,
            project,
            { it },
            dismiss,
        ) { actions.assign(note.version.noteId, it) }

        null -> Unit
    }
    val pills = @Composable {
        CardPill(
            label = stringResource(R.string.task_status_label),
            text = labels.getValue(status),
            saving = pending?.status != null && !slim,
            enabled = editable,
            onClick = { field = Field.STATUS },
        ) {
            Icon(
                painterResource(status.icon),
                null,
                Modifier.size(20.dp),
                if (editable) status.tint else LocalContentColor.current,
            )
        }
        CardPill(
            label = stringResource(R.string.task_priority_label),
            text = priority?.token ?: stringResource(R.string.task_priority_unset),
            saving = pending?.priority != null,
            enabled = editable,
            onClick = { field = Field.PRIORITY },
            urgent = priority == Priority.URGENT || priority == Priority.HIGH,
            spokenValue = stringResource(priority.spokenRes),
        ) { Icon(painterResource(R.drawable.flag), null, Modifier.size(18.dp)) }
        CardPill(
            label = stringResource(R.string.task_project_label),
            text = project,
            saving = pending?.project != null,
            enabled = editable,
            onClick = { field = Field.PROJECT },
        ) { ProjectPlate(project, 24.dp) }
    }
    if (slim) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = Space.l, vertical = Space.xs),
            Arrangement.spacedBy(Space.s),
            Alignment.CenterVertically,
        ) {
            EndPill(status, pending?.status != null, editable) { actions.status(note, it) }
            pills()
        }
    } else {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) { pills() }
    }
}

/** Ends the task or takes it up again. The words are those of the large button below a card. */
@Composable
private fun EndPill(status: TaskStatus, saving: Boolean, enabled: Boolean, set: (TaskStatus) -> Unit) {
    val done = status == TaskStatus.DONE
    val spoken = stringResource(if (done) R.string.task_reopen else R.string.task_close)
    val state = stringResource(R.string.task_saving)
    FilledTonalIconButton(
        { set(if (done) TaskStatus.OPEN else TaskStatus.DONE) },
        Modifier.size(48.dp).semantics {
            contentDescription = spoken
            if (saving) stateDescription = state
        },
        enabled,
    ) {
        if (saving) {
            CircularProgressIndicator(Modifier.size(18.dp), LocalContentColor.current, 2.dp)
        } else {
            Icon(painterResource(if (done) R.drawable.circle else R.drawable.check), null, Modifier.size(22.dp))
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
        // A row that scrolls gives no width, and a pill without one would write its letters below each other.
        Modifier.widthIn(max = 320.dp).semantics {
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
