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
import com.ifyou.axonory.views.BacklogFilter
import com.ifyou.axonory.views.BacklogRows
import com.ifyou.axonory.views.PriorityFilter

internal class BacklogControls(filter: BacklogFilter = BacklogFilter(), expanded: Boolean = false) {
    var filter by mutableStateOf(filter)
    var expanded by mutableStateOf(expanded)
}

@Composable
internal fun rememberBacklogControls(): BacklogControls = rememberSaveable(
    saver = listSaver<BacklogControls, Any>(
        save = { listOf(it.filter.status?.name.orEmpty(), it.filter.priority.name, it.expanded) },
        restore = {
            val status = (it[0] as String).takeIf(String::isNotEmpty)?.let(TaskStatus::valueOf)
            BacklogControls(BacklogFilter(status, PriorityFilter.valueOf(it[1] as String)), it[2] as Boolean)
        },
    ),
) { BacklogControls() }

@Composable
internal fun FilterBar(controls: BacklogControls, rows: BacklogRows) {
    val filters = rows.filter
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
        if (filters.active) {
            TextButton({ controls.filter = BacklogFilter() }) { Text(stringResource(R.string.backlog_reset)) }
        }
        Text(
            stringResource(R.string.backlog_count, rows.count, rows.total),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.labelLarge,
        )
    }
    if (showStatus) {
        Picker(status, listOf<TaskStatus?>(null) + TaskStatus.entries, filters.status, { statuses[it] ?: all }, { showStatus = false }) {
            controls.filter = filters.copy(status = it)
            if (it == TaskStatus.DONE) controls.expanded = true
        }
    }
    if (showPriority) {
        Picker(
            priority,
            PriorityFilter.entries,
            filters.priority,
            { if (it == PriorityFilter.ALL) all else levels[it.level] ?: none },
            { showPriority = false },
        ) { controls.filter = filters.copy(priority = it) }
    }
}

@Composable
internal fun DoneHeading(title: String, controls: BacklogControls) {
    val state = stringResource(if (controls.expanded) R.string.backlog_expanded else R.string.backlog_collapsed)
    TextButton(
        { controls.expanded = !controls.expanded },
        inset.fillMaxWidth().semantics {
            heading()
            stateDescription = state
        },
    ) {
        Text(title, Modifier.weight(1f))
        AppIcon(if (controls.expanded) R.drawable.up else R.drawable.down)
    }
}
