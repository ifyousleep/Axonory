package com.ifyou.axonory.storage

import com.ifyou.axonory.contract.LargeVault
import com.ifyou.axonory.knowledge.LinkIndex
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.views.SavedView
import com.ifyou.axonory.views.ViewRows
import com.ifyou.axonory.views.ViewSort
import com.ifyou.axonory.workflow.Workspace
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Links and views of ten thousand notes. What they cost is counted in files, because times depend on the machine. */
class KnowledgeScaleTest {
    private val size = 10_000

    @Test fun aRenameTouchesOnlyTheNotesThatItChanges() {
        val disk = WorkingTest.Disk(visible = true).also { it.files.putAll(LargeVault(size).files(it.identity, it::digest)) }
        val files = ScaleTest.Stamped(disk)
        val vault = WorkingVault(files)
        val ws = Workspace(vault.store)
        assertEquals(Status.OK, ws.rebuild())
        val note = ws.index!!.query().last { it.type == "task" }
        val sources = List(20) { "Обзор $it.md" }
        for (path in sources) {
            assertEquals(
                Status.OK,
                vault.create(path, "[[${note.path}|она]] [и так](/${note.path.replace(" ", "%20")})").status,
            )
        }
        assertEquals(Status.OK, ws.rebuild())

        val before = disk.files.filterKeys { it.startsWith("/") }
        val (plan, planned) = files.reads { ws.plan(note.version, "Новое имя.md").plan!! }
        assertEquals(sources.toSet(), plan.links.map { it.note.address.path }.toSet())
        assertTrue(planned <= sources.size, "the plan reads $planned notes")
        assertEquals(before, disk.files.filterKeys { it.startsWith("/") })

        files.writes = 0
        val (done, read) = files.reads { ws.execute(plan) }
        assertEquals(Status.OK, done.status)
        // The same as so many separate edits.
        assertTrue(read <= 8 * (sources.size + 1), "the rename reads $read notes")
        assertTrue(files.writes <= 8 * (sources.size + 1), "the rename writes ${files.writes} files")
        val after = disk.files.filterKeys { it.startsWith("/") }
        val changed = (before.keys + after.keys).filter { before[it] != after[it] }.map { it.drop(1) }
        assertEquals((sources + note.path + "Новое имя.md").toSet(), changed.toSet())

        // Neither links nor views ask for a file. Without the copy on the device the files alone give the same answers.
        val view = SavedView(mapOf("type" to setOf("task")), listOf(ViewSort("priority"), ViewSort("title", true)), "status")
        fun answers(from: Workspace) =
            LinkIndex(from.index!!, vault.store.attachments()!!).backlinks(note.version.noteId).map { it.path } to
                ViewRows(from.index!!, view).let { rows ->
                    rows.groups.map { it.name to it.count } to
                        rows.page(rows.total - 100, 100).map { it.note.path }
                }
        val (known, unread) = files.reads { answers(ws) }
        assertEquals(0, unread)
        assertEquals(sources.sorted(), known.first)
        files.copy = null
        val fresh = Workspace(WorkingVault(files).store).also { assertEquals(Status.OK, it.rebuild()) }
        assertEquals(known, answers(fresh))

        assertEquals(Status.OK, fresh.execute(assertNotNull(done.undo)).status)
        assertEquals(before, disk.files.filterKeys { it.startsWith("/") })
    }
}
