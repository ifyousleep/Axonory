package com.ifyou.axonory.ui

import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.Property
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.knowledge.knowledgeIndex
import com.ifyou.axonory.ui.projects.BacklogRows
import com.ifyou.axonory.ui.projects.PriorityFilter
import com.ifyou.axonory.ui.projects.backlogKeys
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.views.Backlog
import org.junit.Assert.assertEquals
import org.junit.Test

class BacklogRowsTest {
    @Test fun emptyListKeepsTheFilterKeyOnlyWhileFiltering() {
        val board = Backlog(knowledgeIndex(emptyList()), "Garden")
        fun keys(status: TaskStatus?, priority: PriorityFilter) = backlogKeys(board, BacklogRows(board, status, priority), expanded = true)
        val empty = listOf("/title", "/tabs", "/hint", "/empty", "/end")
        val filtered = listOf("/title", "/tabs", "/hint", "/filters", "/empty", "/end")
        assertEquals(filtered, keys(TaskStatus.OPEN, PriorityFilter.ALL))
        assertEquals(filtered, keys(null, PriorityFilter.NONE))
        assertEquals(empty, keys(null, PriorityFilter.ALL))
    }

    @Test fun largeBoardPreservesKnowledgeOrderAndIndexesOnlyVisibleRows() {
        val notes = List(10_000) { index ->
            val path = "Forest/$index.md"
            val status = TaskStatus.entries[index % 4]
            val priority = PriorityFilter.entries[1 + index / 4 % 4].level
            KnowledgeNote(
                Version(requireNotNull(Paths.document("test", path)), path, "1"),
                buildMap {
                    put("type", Property.Scalar("task"))
                    put("title", Property.Scalar("Task $index"))
                    put("project", Property.Scalar("Forest"))
                    put("status", Property.Scalar(status.token))
                    if (priority != null) put("priority", Property.Scalar(priority.token))
                },
                invalidHeader = false,
                links = emptyList(),
            )
        }
        val board = Backlog(knowledgeIndex(notes), "Forest")
        for (priority in PriorityFilter.entries) {
            val rows = BacklogRows(board, null, priority)
            assertEquals(if (priority == PriorityFilter.ALL) 10_000 else 2_500, rows.count)
            val keys = backlogKeys(board, rows, expanded = false)
            assertEquals(rows.open.map { it.note.version.noteId }, keys.filterNot { it.startsWith("/") })
        }
        val done = BacklogRows(board, TaskStatus.DONE, PriorityFilter.NONE)
        assertEquals(625, done.count)
        assertEquals(board.doneTasks.filter { it.note.priority == null }, done.done)
        val expanded = backlogKeys(board, done, expanded = true)
        assertEquals(done.done.map { it.note.version.noteId }, expanded.filterNot { it.startsWith("/") })
        assertEquals(expanded.size, expanded.distinct().size)
    }
}
