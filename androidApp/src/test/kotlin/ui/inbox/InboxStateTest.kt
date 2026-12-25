package com.ifyou.axonory.ui.inbox

import androidx.compose.ui.text.input.TextFieldValue
import com.ifyou.axonory.files.PrivateFiles
import com.ifyou.axonory.files.WorkingBrowser
import com.ifyou.axonory.files.checked
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.sample.Sample
import com.ifyou.axonory.storage.WorkingFiles
import com.ifyou.axonory.storage.WorkingVault
import com.ifyou.axonory.texts.message
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.views.BoardController
import com.ifyou.axonory.workflow.Classification
import com.ifyou.axonory.workflow.CreateProject
import java.util.UUID
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class InboxStateTest {
    @get:Rule val folder = TemporaryFolder()
    private val text = "  Взять карту 🌿\r\n[[Лес/План]]  "
    private val form = Thought(TextFieldValue(text))

    @Test fun previewLeavesOriginalUntouched() {
        assertEquals(Preview("Взять карту 🌿", "[[Лес/План]]"), Preview.from(text))
        assertEquals("Без текста", Preview.from(" \n ").first)
        assertFalse(Thought(TextFieldValue("  \n ")).ready)
        assertEquals(text, form.command("a").text)
    }

    @Test fun retryIsScopedToOneFormAndVault() {
        val sent = form.command("a")
        val failed = form.copy(pending = sent, failure = "Нет подтверждения")
        assertSame(sent, failed.copy(checking = true).copy(checking = false).command("a"))
        assertNotEquals(sent.noteId, failed.command("b").noteId)
        assertNotEquals(sent.noteId, failed.copy(input = TextFieldValue("Ещё")).command("a").noteId)
        assertNotEquals(sent.noteId, Thought(form.input).command("a").noteId)
    }

    @Test fun clearOnlyConfirmedText() {
        val sent = form.command("a")
        assertFalse(form.confirmed(sent, false))
        assertFalse(form.copy(input = TextFieldValue("more")).confirmed(sent, true))
        assertTrue(form.confirmed(sent, true))
    }

    private fun vault() = WorkingVault(PrivateFiles(folder.newFolder(UUID.randomUUID().toString()).canonicalFile))
        .also { it.initialize(Sample).checked() }

    @Test fun reviewUsesExactRevisionAndProjectAndClearsPriorityForNotes() {
        val vault = vault()
        val controller = BoardController(vault.store)
        val before = controller.show("Лес", form.command(vault.identity)).board!!
        val entry = ReviewEntry(before.inbox.single(), "Озеро", "  Маршрут ", priority = Priority.HIGH)
        assertNull(entry.command(before))
        assertNull(entry.command(null))
        val project = CreateProject(Paths.document(vault.identity, "Озеро.md")!!, "Озеро")
        val board = controller.show("Озеро", project).board!!
        assertNull(entry.copy(title = "  ").command(board))
        assertNull(entry.copy(projectName = "Другой").command(board))
        assertEquals(Priority.HIGH, entry.command(board)!!.priority)
        val note = entry.copy(kind = Classification.NOTE).command(board)!!
        assertNull(note.priority)
        assertEquals("Маршрут", note.title)
        assertEquals(board.destination, note.project)
        assertEquals("Маршрут.md", note.path)
        assertEquals("Озеро — Маршрут.md", entry.command(board)!!.path)
        assertEquals("План.md", entry.copy(customName = " План ").command(board)!!.path)
        assertNull(entry.copy(customName = "озеро").command(board))
        assertNotNull(entry.copy(customName = "Лес/План").nameError(board))
        val after = controller.show("Озеро", note).board!!
        assertTrue(after.inbox.isEmpty())
        assertNull(entry.command(after))
        val file = folder.root.resolve(vault.identity).resolve(note.expected.noteId + ".md")
        assertTrue(file.readText().endsWith("---\n" + text))
        assertEquals(text.replace("\r\n", "\n"), WorkingBrowser(vault).open("Маршрут.md").body)
    }

    @Test fun repeatedSuccessfulCaptureAndStaleEntry() {
        val vault = vault()
        val controller = BoardController(vault.store)
        val project = CreateProject(Paths.document(vault.identity, "Озеро.md")!!, "Озеро")
        controller.show("Озеро", project)
        val sent = form.command(vault.identity)
        val saved = controller.show("Озеро", sent)
        assertTrue(saved.captured)
        val retry = controller.show("Озеро", form.copy(pending = sent).command(vault.identity))
        assertFalse(retry.captured)
        val row = retry.board!!.inbox.single()
        assertTrue(WorkingBrowser(vault).open(row.expected.address.path).save("Ещё").success)
        val fresh = controller.show("Озеро", null).board!!
        assertNull(ReviewEntry(row, "Озеро", "Маршрут").command(fresh))
        assertNotNull(ReviewEntry(fresh.inbox.single(), "Озеро", "Маршрут").command(fresh))
        val typed = ReviewEntry(row, "Озеро", "Маршрут", priority = Priority.HIGH)
        assertEquals(typed, typed.refreshed(null))
        val current = typed.refreshed(fresh)
        assertEquals("Маршрут", current.title)
        assertEquals(Priority.HIGH, current.command(fresh)!!.priority)
        assertEquals(fresh.inbox.single().expected, current.command(fresh)!!.expected)
    }

    @Test fun failedPublicationRetriesTheSameCommandOnlyOnce() {
        val disk = PrivateFiles(folder.newFolder(UUID.randomUUID().toString()).canonicalFile)
        val sent = form.command(disk.identity)
        var fail = true
        val vault = WorkingVault(object : WorkingFiles by disk {
            override fun put(name: String, expected: String?, value: String?): Status {
                if (fail && name == sent.noteId + ".md") {
                    fail = false
                    return Status.ACCESS
                }
                return disk.put(name, expected, value)
            }
        })
        vault.initialize(Sample).checked()
        val controller = BoardController(vault.store)
        val failed = controller.show(null, sent)
        assertFalse(failed.captured)
        assertFalse(fail)
        val retry = form.copy(pending = sent, failure = failed.message).command(vault.identity)
        val result = controller.show(null, retry)
        assertTrue(result.captured)
        assertEquals(sent.noteId, result.board!!.inbox.single().expected.noteId)
    }
}
