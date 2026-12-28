package com.ifyou.axonory.ui

import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.Property
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.knowledge.knowledgeIndex
import com.ifyou.axonory.ui.projects.backlogKeys
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.views.Backlog
import com.ifyou.axonory.views.BacklogFilter
import com.ifyou.axonory.views.BacklogRows
import com.ifyou.axonory.views.PriorityFilter
import org.junit.Assert.assertEquals
import org.junit.Test

class BacklogKeysTest {
    @Test fun emptyListKeepsTheFilterKeyOnlyWhileFiltering() {
        val board = Backlog(knowledgeIndex(emptyList()), "Garden")
        fun keys(status: TaskStatus?, priority: PriorityFilter): List<String> {
            val rows = BacklogRows(board, BacklogFilter(status, priority))
            return backlogKeys(board, rows, rows.groups(doneExpanded = true))
        }
        val empty = listOf("/title", "/tabs", "/hint", "/empty", "/end")
        val filtered = listOf("/title", "/tabs", "/hint", "/filters", "/empty", "/end")
        assertEquals(filtered, keys(TaskStatus.OPEN, PriorityFilter.ALL))
        assertEquals(filtered, keys(null, PriorityFilter.NONE))
        assertEquals(empty, keys(null, PriorityFilter.ALL))
    }

    @Test fun collapsedRowsHaveNoScrollKeys() {
        val notes = listOf("open", "done").map { status ->
            val path = "$status.md"
            KnowledgeNote(
                Version(requireNotNull(Paths.document("test", path)), path, "1"),
                mapOf("type" to Property.Scalar("task"), "project" to Property.Scalar("Forest"), "status" to Property.Scalar(status)),
                invalidHeader = false,
                links = emptyList(),
            )
        }
        val board = Backlog(knowledgeIndex(notes), "Forest")
        val rows = BacklogRows(board, BacklogFilter())
        val collapsed = backlogKeys(board, rows, rows.groups(doneExpanded = false))
        val expanded = backlogKeys(board, rows, rows.groups(doneExpanded = true))
        assertEquals(listOf("/heading/open", "open.md", "/heading/done", "/end"), collapsed.takeLast(4))
        assertEquals(collapsed.dropLast(1) + listOf("done.md", "/end"), expanded)
    }
}
