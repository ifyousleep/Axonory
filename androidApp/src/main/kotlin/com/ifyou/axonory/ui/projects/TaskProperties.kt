package com.ifyou.axonory.ui.projects

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import com.ifyou.axonory.ui.common.ProjectPicker
import com.ifyou.axonory.ui.common.ProjectPlate
import com.ifyou.axonory.ui.common.StatusGlyph
import com.ifyou.axonory.ui.common.captionRes
import com.ifyou.axonory.ui.common.spokenRes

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
    /** Above the text that is edited: one line aligned to the text edge. */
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
            sign = { StatusGlyph(it) },
        ) { actions.status(note, it) }

        Field.PRIORITY -> PriorityPicker(priority, dismiss) { actions.priority(note, it) }

        Field.PROJECT -> ProjectPicker(
            stringResource(R.string.task_project_label),
            receivers,
            project,
            dismiss,
        ) { actions.assign(note.version.noteId, it) }

        null -> Unit
    }
    val (priorityBg, priorityFg) = when (priority) {
        Priority.URGENT -> MaterialTheme.attention.strong to MaterialTheme.attention.onStrong
        Priority.HIGH -> MaterialTheme.attention.container to MaterialTheme.attention.onContainer
        Priority.MEDIUM -> MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer
        Priority.LOW, null -> MaterialTheme.colorScheme.surfaceContainerLow to MaterialTheme.colorScheme.onSurface
    }
    val pills = @Composable {
        CardPill(
            label = stringResource(R.string.task_status_label),
            text = labels.getValue(status),
            saving = pending?.status != null,
            enabled = editable,
            onClick = { field = Field.STATUS },
            sign = { StatusGlyph(status, Modifier.size(20.dp), editable) },
        )
        CardPill(
            label = stringResource(R.string.task_priority_label),
            text = priority?.token ?: stringResource(R.string.task_priority_unset),
            saving = pending?.priority != null,
            enabled = editable,
            onClick = { field = Field.PRIORITY },
            containerColor = priorityBg,
            contentColor = priorityFg,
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
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                .padding(horizontal = Space.l, vertical = Space.xs),
            Arrangement.spacedBy(Space.s),
            Alignment.CenterVertically,
        ) {
            pills()
        }
    } else {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) { pills() }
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
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    spokenValue: String? = null,
    sign: (@Composable () -> Unit)?,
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
        containerColor,
        contentColor,
        weight = FontWeight.SemiBold,
        leading = if (saving) ({ CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) }) else sign,
        trailing = R.drawable.expand,
    )
}
