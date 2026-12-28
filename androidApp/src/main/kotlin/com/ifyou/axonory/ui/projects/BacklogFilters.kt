package com.ifyou.axonory.ui.projects

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.ui.common.AppIcon
import com.ifyou.axonory.ui.common.Picker
import com.ifyou.axonory.ui.common.captionRes
import com.ifyou.axonory.ui.common.inset
import com.ifyou.axonory.ui.common.spokenRes
import com.ifyou.axonory.views.Backlog
import com.ifyou.axonory.views.TaskRow

internal enum class PriorityFilter(val level: Priority?) {
    ALL(null),
    HIGH(Priority.HIGH),
    MEDIUM(Priority.MEDIUM),
    LOW(Priority.LOW),
    NONE(null),
}

internal class BacklogFilters {
    var status by mutableStateOf<TaskStatus?>(null)
    var priority by mutableStateOf(PriorityFilter.ALL)
    var expanded by mutableStateOf(false)

    fun reset() {
        status = null
        priority = PriorityFilter.ALL
    }
}

@Composable
internal fun rememberBacklogFilters(): BacklogFilters = rememberSaveable(
    saver = listSaver<BacklogFilters, Any>(
        save = { listOf(it.status?.name.orEmpty(), it.priority.name, it.expanded) },
        restore = {
            BacklogFilters().apply {
                status = (it[0] as String).takeIf(String::isNotEmpty)?.let(TaskStatus::valueOf)
                priority = PriorityFilter.valueOf(it[1] as String)
                expanded = it[2] as Boolean
            }
        },
    ),
) { BacklogFilters() }

/** Keep pending rows in place until the Knowledge snapshot confirms the edit, including Undo. */
internal class BacklogRows(board: Backlog, private val status: TaskStatus?, private val priority: PriorityFilter) {
    val total = board.openTasks.size + board.doneTasks.size
    val filtered = status != null || priority != PriorityFilter.ALL
    val showFilters = total > 0 || filtered

    private fun matching(rows: List<TaskRow>) = if (!filtered) {
        rows
    } else {
        rows.filter {
            (status == null || it.task.status == status) && (priority == PriorityFilter.ALL || it.note.priority == priority.level)
        }
    }

    val open = matching(board.openTasks)
    val done = matching(board.doneTasks)
    val count = open.size + done.size
}

@Composable
internal fun FilterBar(filters: BacklogFilters, rows: BacklogRows) {
    val all = stringResource(R.string.backlog_all)
    val status = stringResource(R.string.task_status_label)
    val priority = stringResource(R.string.task_priority_label)
    val none = stringResource(R.string.priority_none)
    val statuses = TaskStatus.entries.associateWith { stringResource(it.captionRes) }
    val levels = Priority.entries.associateWith { "${it.token} · ${stringResource(it.captionRes)}" }
    var showStatus by remember { mutableStateOf(false) }
    var showPriority by remember { mutableStateOf(false) }
    FlowRow(inset, Arrangement.spacedBy(Space.s), itemVerticalAlignment = Alignment.CenterVertically) {
        FilterChip(
            filters.status != null,
            { showStatus = true },
            { Text(statuses[filters.status] ?: status) },
            modifier = Modifier.semantics { stateDescription = if (filters.status == null) all else status },
        )
        val selected = filters.priority
        val description = if (selected == PriorityFilter.ALL) all else stringResource(selected.level.spokenRes)
        FilterChip(
            selected != PriorityFilter.ALL,
            { showPriority = true },
            { Text(if (selected == PriorityFilter.ALL) priority else selected.level?.token ?: none) },
            modifier = Modifier.semantics { stateDescription = description },
        )
        if (rows.filtered) {
            TextButton(filters::reset) { Text(stringResource(R.string.backlog_reset)) }
        }
        Text(
            stringResource(R.string.backlog_count, rows.count, rows.total),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.labelLarge,
        )
    }
    if (showStatus) {
        Picker(status, listOf<TaskStatus?>(null) + TaskStatus.entries, filters.status, { statuses[it] ?: all }, { showStatus = false }) {
            filters.status = it
            if (it == TaskStatus.DONE) filters.expanded = true
        }
    }
    if (showPriority) {
        Picker(
            priority,
            PriorityFilter.entries,
            filters.priority,
            { if (it == PriorityFilter.ALL) all else levels[it.level] ?: none },
            { showPriority = false },
        ) { filters.priority = it }
    }
}

@Composable
internal fun DoneHeading(title: String, filters: BacklogFilters) {
    val state = stringResource(if (filters.expanded) R.string.backlog_expanded else R.string.backlog_collapsed)
    TextButton(
        { filters.expanded = !filters.expanded },
        inset.fillMaxWidth().semantics {
            heading()
            stateDescription = state
        },
    ) {
        Text(title, Modifier.weight(1f))
        AppIcon(if (filters.expanded) R.drawable.up else R.drawable.down)
    }
}
