package com.ifyou.axonory.inbox

import com.ifyou.axonory.contract.Disk
import com.ifyou.axonory.contract.ObsidianProject
import com.ifyou.axonory.contract.Shelf
import com.ifyou.axonory.contract.TestWindow
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.presentation.markdown
import com.ifyou.axonory.storage.ExportTarget
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.views.MarkdownLink
import com.ifyou.axonory.window.Pick
import com.ifyou.axonory.window.Route
import com.ifyou.axonory.window.WindowIntent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** An entry of a project that has been kept in Obsidian. */
class ObsidianEntryTest {
    private val project = Route.Project(ObsidianProject.NAME)

    private fun open(columns: Boolean): TestWindow {
        val shelf = Shelf(Disk())
        val imported = shelf.vault.initialize(ObsidianProject)
        assertEquals(Status.OK to emptyList(), imported.status to imported.skipped)
        return TestWindow(columns, shelf).also { it.enter() }
    }

    private fun TestWindow.files(): Map<String, String> = buildMap {
        vault.exportTo(object : ExportTarget {
            override fun add(path: String, binary: Boolean, data: String?): Status {
                if (data != null) put(path, data)
                return Status.OK
            }
        })
    }
    private fun TestWindow.id(path: String) = checkNotNull(vault.read(path).document?.version).noteId
    private fun TestWindow.links() = markdown(state.details!!.text).flatMap { it.runs }.filter { it.link != null }.map {
        it.text to
            it.link!!
    }
    private fun TestWindow.link(name: String): MarkdownLink = links().first { it.first == name }.second
    private fun TestWindow.follow(name: String) = send(WindowIntent.Follow(link(name)))

    @Test fun newEntryJoinsTheProject() {
        val window = open(columns = false)
        val inbox = InboxStore(window.store)
        fun send(intent: InboxIntent) {
            inbox.accept(intent)
            window.desk.settle()
        }
        window.go(project, Pick.Card(window.id(ObsidianProject.PLAN)))
        val plan = window.place
        window.follow("мысль")
        val id = window.place!!.card!!
        send(InboxIntent.Edit(id, Review(project = ObsidianProject.NAME, title = "Купить лопату", priority = Priority.URGENT)))
        send(InboxIntent.File(id))
        val filed = window.board.note(id)!!
        assertEquals(ObsidianProject.NAME to Priority.URGENT, filed.project to filed.priority)
        // The entry was opened from a link, so its form returns there.
        assertEquals(plan, window.place)
        val files = window.files()
        assertTrue(files.getValue(filed.path).endsWith("---\nКупить лопату\n\nИ перчатки.\n"))
        assertTrue("source: телефон\n" in files.getValue(filed.path))
        assertEquals(ObsidianProject.files - ObsidianProject.ENTRY, files - filed.path)
        assertEquals(id, window.state.details!!.way(window.link("мысль")).note)
    }
}
