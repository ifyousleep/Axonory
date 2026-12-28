package com.ifyou.axonory.views

import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.knowledge.TaskStatus

/** ALL includes unassigned tasks. NONE selects only those tasks. */
enum class PriorityFilter(val level: Priority?) {
    ALL(null),
    URGENT(Priority.URGENT),
    HIGH(Priority.HIGH),
    MEDIUM(Priority.MEDIUM),
    LOW(Priority.LOW),
    NONE(null),
}

/** A null status accepts every Knowledge status. */
data class BacklogFilter(val status: TaskStatus? = null, val priority: PriorityFilter = PriorityFilter.ALL) {
    val active = status != null || priority != PriorityFilter.ALL

    internal fun matching(rows: List<TaskRow>): List<TaskRow> {
        if (!active) return rows
        return rows.filter {
            (status == null || it.task.status == status) && (priority == PriorityFilter.ALL || it.note.priority == priority.level)
        }
    }
}

/** Count includes matches hidden by a collapsed heading. Only visible rows are exposed to the list. */
class BacklogGroup internal constructor(val done: Boolean, matches: List<TaskRow>, expanded: Boolean) {
    val count = matches.size
    val rows = if (expanded) matches else emptyList()
}

/** Project the confirmed Knowledge snapshot in its original order, independent of pending edits. */
class BacklogRows(board: Backlog, val filter: BacklogFilter) {
    private val open = filter.matching(board.openTasks)
    private val done = filter.matching(board.doneTasks)
    val total = board.openTasks.size + board.doneTasks.size
    val openCount = open.size
    val doneCount = done.size
    val count = openCount + doneCount
    val showFilters = total > 0 || filter.active

    /** Folding a group never re-runs the filter. */
    fun groups(doneExpanded: Boolean): List<BacklogGroup> = buildList {
        if (open.isNotEmpty()) add(BacklogGroup(done = false, open, expanded = true))
        if (done.isNotEmpty()) add(BacklogGroup(done = true, done, doneExpanded))
    }
}
