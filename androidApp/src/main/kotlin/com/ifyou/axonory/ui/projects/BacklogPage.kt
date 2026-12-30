package com.ifyou.axonory.ui.projects

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ifyou.axonory.R
import com.ifyou.axonory.cards.PendingCard
import com.ifyou.axonory.designsystem.Space
import com.ifyou.axonory.designsystem.aboveBar
import com.ifyou.axonory.designsystem.end
import com.ifyou.axonory.designsystem.springing
import com.ifyou.axonory.forms.FormKind
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.texts.displayTitle
import com.ifyou.axonory.ui.common.BEHIND_FAB
import com.ifyou.axonory.ui.common.CreateFab
import com.ifyou.axonory.ui.common.EmptyState
import com.ifyou.axonory.ui.common.PriorityPicker
import com.ifyou.axonory.views.Backlog
import com.ifyou.axonory.views.BacklogRows
import com.ifyou.axonory.views.TaskRow
import com.ifyou.axonory.window.Altered

@Composable
internal fun BacklogPage(
    board: Backlog,
    project: String,
    enabled: Boolean,
    actions: ProjectActions,
    drafts: Set<String> = emptySet(),
    /** Unconfirmed edits by the ids of their tasks. */
    pending: Map<String, PendingCard> = emptyMap(),
    altered: Altered? = null,
    /** False while the page goes away. */
    live: Boolean = true,
    current: String? = null,
    onTitleHidden: (Boolean) -> Unit = {},
) {
    val duplicate = remember(board) {
        (board.openTasks + board.doneTasks).map { it.note.displayTitle }
            .groupingBy { it }.eachCount().filterValues { it > 1 }.keys
    }
    val controls = rememberBacklogControls()
    val result = remember(board, controls.filter) { BacklogRows(board, controls.filter) }
    val groups = remember(result, controls.expanded) { result.groups(controls.expanded) }
    val place = rememberBacklogPlace(board, result, groups, pending.keys)
    TitleWatch(place.list, onTitleHidden)
    val editable = live && (enabled || pending.isNotEmpty())
    var choosing by rememberSaveable { mutableStateOf<String?>(null) }
    choosing?.let { board.note(it) }?.let { note ->
        val id = note.version.noteId
        PriorityPicker(note.shownPriority(pending[id]), { choosing = null }) { priority ->
            place.change(id) { actions.priority(note, priority) }
        }
    }

    /** The core would refuse a note with an unsaved text. The page tells why before that. */
    fun change(note: KnowledgeNote, step: () -> Unit) = if (note.version.noteId in drafts) actions.explainDraft() else step()
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            place.list,
            contentPadding = PaddingValues(bottom = if (board.destination == null) Space.xl else BEHIND_FAB),
            verticalArrangement = Arrangement.spacedBy(Space.joint),
        ) {
            projectHead(board, project, notes = false, enabled, actions)
            if (result.showFilters) item(key = "/filters") { FilterBar(controls, result) }
            fun tasks(rows: List<TaskRow>) {
                itemsIndexed(rows, key = { _, row -> row.note.version.noteId }, contentType = { _, _ -> "task" }) { index, row ->
                    val note = row.note
                    val id = note.version.noteId
                    val edit = pending[id]
                    val target = if (row.shownStatus(edit) == TaskStatus.DONE) TaskStatus.OPEN else TaskStatus.DONE
                    TaskLine(
                        row,
                        index,
                        rows.size,
                        twin = note.displayTitle in duplicate,
                        draft = id in drafts,
                        pending = edit,
                        enabled = enabled,
                        editable = editable,
                        actions = TaskLineActions(
                            open = { actions.openTask(project, id) },
                            toggle = { change(note) { place.tap(id) { actions.status(note, target) } } },
                            prioritize = { change(note) { choosing = id } },
                        ),
                        modifier = springing(),
                        focus = place.focused(id),
                        active = current == id,
                    )
                }
            }
            for (group in groups) {
                item(key = group.headingKey) {
                    if (group.done) {
                        DoneHeading("${stringResource(R.string.projects_group_done)} · ${group.count}", controls, springing())
                    } else {
                        // The tab names and counts these tasks. The item keeps its place in the order of the keys.
                        Spacer(springing().height(Space.xs))
                    }
                }
                tasks(group.rows)
            }
            if (result.count == 0) {
                item(key = "/empty", contentType = "empty") {
                    val message = if (result.filter.active) R.string.backlog_no_matches else R.string.projects_no_tasks
                    EmptyState(R.drawable.projects, stringResource(message))
                }
            }
            end()
        }
        if (board.destination != null) {
            CreateFab(stringResource(R.string.projects_add_task_label)) {
                if (enabled) actions.propose(FormKind.Task, "")
            }
        }
        if (altered != null && live) {
            Box(Modifier.align(Alignment.BottomCenter).aboveBar().padding(bottom = if (board.destination == null) 0.dp else 84.dp)) {
                AlteredNotice(
                    altered,
                    enabled,
                    undo = { place.undo(altered.note.version.noteId, actions.undo) },
                    done = { actions.finishAltered(altered) },
                )
            }
        }
    }
}
