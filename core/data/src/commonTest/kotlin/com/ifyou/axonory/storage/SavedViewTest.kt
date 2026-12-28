package com.ifyou.axonory.storage

import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.views.Backlog
import com.ifyou.axonory.views.SavedView
import com.ifyou.axonory.views.ViewRows
import com.ifyou.axonory.views.ViewSort
import com.ifyou.axonory.views.savedView
import com.ifyou.axonory.workflow.ChangeStatus
import com.ifyou.axonory.workflow.Workspace
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** A view is a note with a question. Its answer is worked out from the other notes and written nowhere. */
class SavedViewTest {
    private val disk = WorkingTest.Disk(visible = true).also { assertEquals(Status.OK, WorkingVault(it).initialize(null).status) }
    private val vault = WorkingVault(disk)
    private val ws = Workspace(vault.store)

    private fun add(name: String, header: String) {
        assertEquals(Status.OK, vault.create("$name.md", "---\n$header\n---\n").status, name)
    }
    private fun note(from: Workspace, name: String): KnowledgeNote = from.index!!.query().single { it.path == "$name.md" }
    private fun rows(view: SavedView, from: Workspace = ws) = ViewRows(from.index!!, view)
    private fun ViewRows.names() = page(0, ViewRows.MAX_PAGE).map { it.note.path.dropLast(3) }
    private fun names(view: SavedView) = rows(view).names()

    private val header = "type: view\ntitle: Горит # моё\nfilter:\n  type: task\n  проект: [Лес, 'Сад']\nsort: [-срок, оценка]\n" +
        "group: status\nlayout: board\nцвет: {фон: синий}"

    @Test fun anUnknownPropertyIsAQuestionLikeAnyOther() {
        add("вид", header)
        add("а", "type: task\nпроект: Лес\nсрок: 2026-02-01\nоценка: 10\nstatus: open")
        add("б", "type: task\nпроект: Сад\nсрок: 2026-02-01\nоценка: 9.5\nstatus: open")
        add("в", "type: task\nпроект: Сад\nсрок: 2026-11-30T09:00\nstatus: ждёт")
        add("г", "type: task\nпроект: [Лес, Дом]\nоценка: 1\nstatus: done")
        add("д", "type: task\nпроект: Дом\nстатус: open")
        add("е", "type: task\nпроект: Лес\nсрок: 2026-03-01")
        add("ж", "type: task\nпроект: {a: Лес}\nstatus: open")
        assertEquals(Status.OK, ws.rebuild())
        val view = assertNotNull(savedView(note(ws, "вид")))
        assertEquals(
            SavedView(
                mapOf("type" to setOf("task"), "проект" to setOf("Лес", "Сад")),
                listOf(ViewSort("срок", true), ViewSort("оценка")),
                "status",
            ),
            view,
        )
        val expected = listOf("б", "а", "г", "в", "е")
        assertEquals(expected, names(view))
        assertEquals(listOf("open" to 2, "done" to 1, "ждёт" to 1, null to 1), rows(view).groups.map { it.name to it.count })

        // Another start and a change from outside need nothing but the files. The view keeps every sign of its own.
        val before = disk.files.filterKeys { it.startsWith("/") }
        val next = Workspace(WorkingVault(disk).store).also { assertEquals(Status.OK, it.rebuild()) }
        assertEquals(expected, rows(savedView(note(next, "вид"))!!, next).names())
        assertEquals(before, disk.files.filterKeys { it.startsWith("/") })
        disk.files["/е.md"] = disk.files.getValue("/е.md").replace("Лес", "Нет")
        disk.files["/вид.md"] = disk.files.getValue("/вид.md").replace("[-срок, оценка]", "оценка")
        assertEquals(Status.OK, next.rebuild())
        assertEquals(listOf("б", "а", "г", "в"), rows(savedView(note(next, "вид"))!!, next).names())
        assertEquals("---\n${header.replace("[-срок, оценка]", "оценка")}\n---\n", disk.files["/вид.md"])
    }

    /** The backlog and a view answer from the same cards. */
    @Test fun aViewCanBeTheBacklog() {
        for ((i, status) in listOf("open", "done", "in-progress", "blocked", "open", "done").withIndex()) {
            add("$i", "type: task\nproject: Лес\nstatus: $status\npriority: ${listOf("P3", "high", "P2")[i % 3]}")
        }
        add("чужая", "type: task\nproject: Сад\nstatus: open")
        ws.rebuild()
        fun same() {
            val board = Backlog(ws.index!!, "Лес")
            val open = SavedView(
                mapOf("type" to setOf("task"), "project" to setOf("лес"), "status" to setOf("open", "in-progress", "blocked")),
                listOf(ViewSort("priority")),
            )
            assertEquals(board.openTasks.map { it.note }, rows(open).page(0, 100).map { it.note })
            val done = open.copy(filter = open.filter + ("status" to setOf("done")))
            assertEquals(board.doneTasks.map { it.note }, rows(done).page(0, 100).map { it.note })
        }
        same()
        assertEquals(Status.OK, ws.execute(Backlog(ws.index!!, "Лес").openTasks.first().change).status)
        same()
        assertNotNull(ws.execute(ChangeStatus(note(ws, "5").version, TaskStatus.BLOCKED)).event)
        same()
    }

    /** A wrong answer is worse than none. */
    @Test fun aQuestionThatIsNotKnownHereHasNoAnswer() {
        val version = Version(Paths.document(vault.identity, "вид.md")!!, "id", "1")
        fun read(header: String) = savedView(describe(version, "---\n$header\n---\n"))
        assertEquals(SavedView(emptyMap()), read("type: view"))
        assertEquals(SavedView(mapOf("a" to emptySet()), listOf(ViewSort("b", true))), read("type: view\nfilter:\n  a: []\nsort: -b"))
        for (bad in listOf(
            "type: note", "filter: x", "filter: {a: b}", "filter:\n  a: null", "filter:\n  a: '< 5'", "filter:\n  a: [b, '!c']",
            "filter:\n  file.name: x", "filter:\n  a: ''", "sort: file.name", "sort: '-'", "sort:\n  a: b",
            "group: [a, b]", "group: file.folder", "group: ''", "сломано",
        )) {
            assertNull(read(if (bad.startsWith("type")) bad else "type: view\n$bad"), bad)
        }
    }
}
