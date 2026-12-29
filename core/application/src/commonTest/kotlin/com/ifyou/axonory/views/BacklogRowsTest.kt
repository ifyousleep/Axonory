package com.ifyou.axonory.views

import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.Property
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.knowledge.knowledgeIndex
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Version
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BacklogRowsTest {
    @Test fun emptyProjectKeepsActiveFiltersUntilReset() {
        val board = Backlog(knowledgeIndex(emptyList()), "Garden")
        val reset = BacklogRows(board, BacklogFilter())
        assertFalse(reset.showFilters)
        assertFalse(reset.filter.active)
        for (filter in listOf(BacklogFilter(TaskStatus.OPEN), BacklogFilter(priority = PriorityFilter.NONE))) {
            val rows = BacklogRows(board, filter)
            assertTrue(rows.showFilters)
            assertTrue(rows.filter.active)
            assertEquals(0, rows.total)
            assertEquals(0, rows.count)
            assertTrue(rows.groups(doneExpanded = true).isEmpty())
        }
    }

    @Test fun largeBoardPreservesKnowledgeOrderAndCountsCollapsedMatches() {
        val levels = listOf("P0", "P1", "P2", "P3", null)
        val notes = List(10_000) { index ->
            val path = "Forest/$index.md"
            val status = TaskStatus.entries[index % 4]
            val priority = levels[index / 4 % levels.size]
            KnowledgeNote(
                Version(requireNotNull(Paths.document("test", path)), path, "1"),
                buildMap {
                    put("type", Property.Scalar("task"))
                    put("title", Property.Scalar("Task $index"))
                    put("project", Property.Scalar("Forest"))
                    put("status", Property.Scalar(status.token))
                    if (priority != null) put("priority", Property.Scalar(priority))
                },
                invalidHeader = false,
                links = emptyList(),
            )
        }
        val board = Backlog(knowledgeIndex(notes), "Forest")
        for (priority in PriorityFilter.entries) {
            val rows = BacklogRows(board, BacklogFilter(priority = priority))
            val count = if (priority == PriorityFilter.ALL) 10_000 else 2_000
            assertEquals(10_000, rows.total)
            assertEquals(count, rows.count)
            val collapsed = rows.groups(doneExpanded = false)
            assertEquals(listOf(false, true), collapsed.map { it.done })
            assertEquals(listOf(rows.openCount, rows.doneCount), collapsed.map { it.count })
            assertEquals(count, collapsed.sumOf { it.count })
            assertTrue(collapsed.last().rows.isEmpty())
            val expanded = rows.groups(doneExpanded = true)
            assertEquals(collapsed.first().rows, expanded.first().rows)
            assertEquals(count, expanded.sumOf { it.rows.size })
            if (priority != PriorityFilter.ALL) {
                val expected = levels[priority.ordinal - 1]
                assertTrue(expanded.flatMap { it.rows }.all { it.note.priority?.token == expected })
            }
        }
        for (status in TaskStatus.entries) {
            val rows = BacklogRows(board, BacklogFilter(status, PriorityFilter.NONE))
            val group = rows.groups(doneExpanded = true).single()
            assertEquals(500, rows.count)
            assertEquals(status == TaskStatus.DONE, group.done)
            val source = if (group.done) board.doneTasks else board.openTasks
            assertEquals(source.filter { it.task.status == status && it.note.priority == null }, group.rows)
        }
    }
}
