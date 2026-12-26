package com.ifyou.axonory.ui.projects

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.designsystem.BlockRow
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.end
import com.ifyou.axonory.designsystem.path
import com.ifyou.axonory.forms.FormKind
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.knowledge.projects
import com.ifyou.axonory.texts.displayTitle
import com.ifyou.axonory.ui.common.BEHIND_FAB
import com.ifyou.axonory.ui.common.CreateFab
import com.ifyou.axonory.ui.common.EmptyState
import com.ifyou.axonory.ui.common.Heading
import com.ifyou.axonory.ui.common.PriorityBadge
import com.ifyou.axonory.ui.common.captionRes
import com.ifyou.axonory.ui.common.icon
import com.ifyou.axonory.ui.common.inset
import com.ifyou.axonory.ui.common.spokenRes
import com.ifyou.axonory.ui.common.tint
import com.ifyou.axonory.ui.drafts.DraftBadge
import com.ifyou.axonory.views.Backlog
import com.ifyou.axonory.views.TaskRow

@Composable
internal fun BacklogPage(board: Backlog, project: String, enabled: Boolean, actions: ProjectActions, drafts: Set<String> = emptySet()) {
    val duplicate = remember(board) {
        (board.openTasks + board.doneTasks).map { it.note.displayTitle }
            .groupingBy { it }.eachCount().filterValues { it > 1 }.keys
    }
    Box(Modifier.fillMaxSize()) {
        // In large letters the priority goes under the title.
        val large = LocalDensity.current.fontScale > 1.3f
        val openTaskCd = stringResource(R.string.projects_open_task_cd)
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = if (board.destination == null) Space.xl else BEHIND_FAB),
            verticalArrangement = Arrangement.spacedBy(Space.joint),
        ) {
            projectHead(board, project, notes = false, enabled, actions)
            fun group(keyPrefix: String, titleRes: Int, rows: List<TaskRow>) {
                item(key = "/heading/$keyPrefix", contentType = "heading") { Heading("${stringResource(titleRes)} · ${rows.size}") }
                itemsIndexed(rows, key = { _, row -> row.note.version.noteId }, contentType = { _, _ -> "task" }) { index, row ->
                    val note = row.note
                    val status = row.task.status
                    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
                    val prioritySpoken = stringResource(note.priority.spokenRes)
                    BlockRow(
                        index,
                        rows.size,
                        inset.semantics { onClick(label = openTaskCd, action = null) },
                        { actions.openTask(project, note.version.noteId) },
                        enabled,
                    ) {
                        Icon(painterResource(status.icon), contentDescription = null, tint = status.tint)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                note.displayTitle,
                                style = MaterialTheme.typography.titleMedium,
                                color = if (status == TaskStatus.DONE) quiet else MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                stringResource(status.captionRes) + if (note.displayTitle in duplicate) " · " + note.path else "",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (status == TaskStatus.BLOCKED) status.tint else quiet,
                            )
                            if (note.version.noteId in drafts) DraftBadge()
                            if (large) PriorityBadge(note.priority, prioritySpoken)
                        }
                        if (!large) PriorityBadge(note.priority, prioritySpoken)
                    }
                }
            }
            group("open", R.string.projects_group_open, board.openTasks)
            group("done", R.string.projects_group_done, board.doneTasks)
            if (board.openTasks.isEmpty() && board.doneTasks.isEmpty()) {
                item(key = "/empty", contentType = "empty") {
                    EmptyState(R.drawable.projects, stringResource(R.string.projects_no_tasks))
                }
            }
            end()
        }
        if (board.destination != null) {
            CreateFab(stringResource(R.string.projects_add_task_label)) {
                if (enabled) actions.propose(FormKind.Task, "")
            }
        }
    }
}
