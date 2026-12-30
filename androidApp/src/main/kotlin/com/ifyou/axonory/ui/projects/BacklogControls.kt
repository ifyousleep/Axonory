package com.ifyou.axonory.ui.projects

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.BlockRow
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.ui.common.AppIcon
import com.ifyou.axonory.ui.common.ChoicePill
import com.ifyou.axonory.ui.common.Picker
import com.ifyou.axonory.ui.common.PrioritySign
import com.ifyou.axonory.ui.common.StatusGlyph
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
    val levels = Priority.entries.associateWith { stringResource(it.captionRes) }
    var showStatus by remember { mutableStateOf(false) }
    var showPriority by remember { mutableStateOf(false) }
    FlowRow(
        inset,
        Arrangement.spacedBy(Space.s),
        Arrangement.spacedBy(Space.s),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        ChoicePill(
            statuses[filters.status] ?: status,
            filters.status != null,
            { showStatus = true },
            Modifier.semantics { stateDescription = if (filters.status == null) all else status },
            R.drawable.expand,
        )
        val selected = filters.priority
        val description = if (selected == PriorityFilter.ALL) all else stringResource(selected.level.spokenRes)
        ChoicePill(
            if (selected == PriorityFilter.ALL) priority else selected.level?.token ?: none,
            selected != PriorityFilter.ALL,
            { showPriority = true },
            Modifier.semantics { stateDescription = description },
            R.drawable.expand,
        )
        if (filters.active) {
            TextButton({ controls.filter = BacklogFilter() }) { Text(stringResource(R.string.backlog_reset)) }
        }
        // Without a filter the tab says how many there are.
        Text(
            if (filters.active) stringResource(R.string.backlog_count, rows.count, rows.total) else "",
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (showStatus) {
        Picker(
            status,
            listOf<TaskStatus?>(null) + TaskStatus.entries,
            filters.status,
            { statuses[it] ?: all },
            { showStatus = false },
            sign = { StatusSign(it) },
        ) {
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
            sign = { LevelSign(it) },
        ) { controls.filter = filters.copy(priority = it) }
    }
}

@Composable
internal fun DoneHeading(title: String, controls: BacklogControls, modifier: Modifier = Modifier) {
    val state = stringResource(if (controls.expanded) R.string.backlog_expanded else R.string.backlog_collapsed)
    BlockRow(
        0,
        1,
        modifier.then(inset).padding(top = Space.m).semantics {
            heading()
            stateDescription = state
        },
        { controls.expanded = !controls.expanded },
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        AppIcon(R.drawable.done, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(title, Modifier.weight(1f), MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium)
        AppIcon(if (controls.expanded) R.drawable.collapse else R.drawable.expand, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Every row of the list, whatever it is. */
@Composable
private fun AllSign() = AppIcon(R.drawable.bullets, tint = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun LevelSign(filter: PriorityFilter) = when (filter) {
    PriorityFilter.ALL -> Box(Modifier.widthIn(min = 36.dp), Alignment.Center) { AllSign() }
    else -> PrioritySign(filter.level)
}

@Composable
private fun StatusSign(status: TaskStatus?) = if (status == null) AllSign() else StatusGlyph(status)
