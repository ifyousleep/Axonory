package com.ifyou.axonory.ui.notes

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.ifyou.axonory.files.PrivateFiles
import com.ifyou.axonory.files.WorkingBrowser
import com.ifyou.axonory.files.checked
import com.ifyou.axonory.notes.*
import com.ifyou.axonory.sample.Sample
import com.ifyou.axonory.storage.*
import com.ifyou.axonory.ui.projects.isCard
import com.ifyou.axonory.vault.*
import java.io.File
import java.util.UUID
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NoteStateTest {
    @get:Rule val folder = TemporaryFolder()
    private val path = "Лес/План.md"
    private lateinit var root: File
    private lateinit var store: WorkingBrowser
    private lateinit var doc: Document
    private var refused: (String) -> Boolean = { false }
    private val file get() = root.resolve(doc.version!!.noteId + ".md")

    @Before fun init() {
        root = folder.newFolder(UUID.randomUUID().toString()).canonicalFile
        val disk = PrivateFiles(root)
        store = WorkingBrowser(WorkingVault(object : WorkingFiles by disk {
            override fun put(name: String, expected: String?, value: String?) =
                if (refused(name)) Status.ACCESS else disk.put(name, expected, value)
        }))
        store.vault.initialize(Sample).checked()
        doc = store.open(path)
    }

    private fun NoteStatus.kept(value: String) = if (doc.checkpoint(value)) checkpointed(doc, value) else rejected()

    @Test fun draftIsConfirmedOnlyAfterItsWrite() {
        val opened = NoteStatus.opened(doc)
        assertEquals(NoteStatus(), opened)
        val typed = opened.typed()
        assertEquals(Phase.CHANGED, typed.phase)
        assertEquals(Phase.DRAFT, typed.kept("Мой текст").phase)
        assertTrue(store.list("Лес").single { it.name == "План.md" }.hasDraft)
        val restored = NoteStatus.opened(store.open(path))
        assertEquals(Phase.RESTORED, restored.phase)
        assertTrue(restored.own)
        assertEquals(NoteStatus(), typed.kept(doc.body))
    }

    @Test fun unwrittenDraftStaysVisibleUntilARetrySucceeds() {
        refused = { it.endsWith(".draft") }
        val failed = NoteStatus.opened(doc).typed().kept("А")
        assertEquals(Trouble.DRAFT, failed.trouble)
        assertFalse(failed.leaving)
        val more = failed.rejected(leaving = true).typed()
        assertEquals(Trouble.DRAFT, more.trouble)
        assertTrue(more.kept("АБ").leaving)
        refused = { false }
        val written = more.kept("АБ")
        assertNull(written.trouble)
        assertFalse(written.leaving)
        assertEquals("АБ", store.open(path).initial)
    }

    @Test fun refusedSaveKeepsTheDraftAndRetries() {
        val before = file.readBytes()
        refused = { it.endsWith(".md") }
        val status = NoteStatus.opened(doc).typed().finished(doc.save("Правка"), latest = true)
        assertEquals(Trouble.SAVE, status.trouble)
        assertEquals(Phase.DRAFT, status.phase)
        assertArrayEquals(before, file.readBytes())
        assertEquals("Правка", store.open(path).initial)
        // Typing does not hide the failure, a confirmed save does.
        assertEquals(Trouble.SAVE, status.typed().kept("Правка 2").trouble)
        refused = { false }
        assertEquals(NoteStatus(), status.finished(doc.save("Правка 2"), latest = true))
    }

    @Test fun typingDuringASaveIsNeverCalledSaved() {
        val outcome = doc.save("Первая")
        val status = NoteStatus().copy(phase = Phase.SAVING).finished(outcome, latest = false)
        assertEquals(Phase.CHANGED, status.phase)
        doc = outcome.document
        assertEquals(Phase.DRAFT, status.kept("Первая и вторая").phase)
        assertTrue(file.readText().endsWith("Первая"))
        assertEquals("Первая и вторая", store.open(path).initial)
    }

    @Test fun conflictAtSaveOffersBothVersions() {
        val status = NoteStatus.opened(doc).typed()
        file.writeText("Внешняя правка")
        val rejected = status.finished(doc.save("Моя правка"), latest = true)
        assertEquals(Trouble.CONFLICT, rejected.trouble)
        assertTrue(rejected.own && !rejected.missing)
        assertEquals(Trouble.CONFLICT, rejected.typed().kept("Моя правка 2").trouble)
        val copy = doc.saveCopy("Моя правка 2")
        assertEquals(NoteStatus(), NoteStatus.opened(copy.document))
        assertEquals("Моя правка 2", copy.document.body)
        assertEquals("Внешняя правка", store.open(path).body)
        assertEquals(NoteStatus(), NoteStatus.opened(store.open(path)))
    }

    @Test fun conflictWithoutOwnTextDoesNotClaimOne() {
        file.writeText("Внешняя правка")
        val changed = NoteStatus.opened(store.open(path))
        assertEquals(Trouble.CONFLICT, changed.trouble)
        assertFalse(changed.own || changed.missing)
        assertTrue(changed.typed().own)
        assertTrue(file.delete())
        assertTrue(NoteStatus.opened(store.open(path)).missing)
    }

    @Test fun failedChoiceKeepsTheDecisionOpen() {
        file.writeText("Внешняя правка")
        val conflict = NoteStatus.opened(doc).typed().finished(doc.save("Моя"), latest = true)
        refused = { it.endsWith(".md") }
        assertEquals(conflict, conflict.settled(doc.saveCopy("Моя"), "Моя"))
        // The draft written on the way is no longer reported as lost.
        val lost = conflict.rejected(leaving = true)
        assertEquals(Trouble.CONFLICT, lost.settled(doc.saveCopy("Моя"), "Моя").trouble)
        assertFalse(lost.settled(doc.saveCopy("Моя"), "Моя").leaving)
        refused = { it.endsWith(".draft") || it.endsWith(".md") }
        assertEquals(Trouble.DRAFT, conflict.settled(doc.saveCopy("Моя ещё"), "Моя ещё").trouble)
    }

    @Test fun caretFollowsTheTextWhenPropertiesAreShown() {
        val text = doc.body
        val caret = text.indexOf("[[")
        val source = store.vault.readSource(path).checked().document!!
        val shown = TextFieldValue(text, TextRange(caret, caret + 2)).withText(source.body)
        assertEquals("[[", shown.text.substring(shown.selection.start, shown.selection.end))
        assertEquals(TextRange(caret, caret + 2), shown.withText(text).selection)
        assertEquals(TextRange.Zero, TextFieldValue(source.body, TextRange(5)).withText(text).selection)
        assertEquals(TextRange.Zero, TextFieldValue("один", TextRange(2)).withText("другое").selection)
    }

    @Test fun cardIsOfferedForSavedTasksOnly() {
        assertTrue(doc.describe()!!.isCard)
        val source = store.vault.readSource(path).checked().document!!
        val plain = source.save(source.body.replace("type: task", "type: note")).document
        assertFalse(plain.describe()!!.isCard)
        assertEquals(doc.version!!.noteId, plain.describe()!!.version.noteId)
    }

    @Test fun pathFormSuggestsAFreeNameAndKeepsTheReason() {
        val vault = store.vault.identity
        val first = PathForm.create("Лес", store.list("Лес"))
        assertEquals("Лес/Новая заметка.md", first.path)
        assertEquals("Новая заметка", first.input.text.substring(first.input.selection.start, first.input.selection.end))
        store.vault.create(first.path, "").checked()
        assertEquals("Лес/Новая заметка 2.md", PathForm.create("Лес", store.list("Лес")).path)
        assertTrue(first.ready(vault))
        assertFalse(first.copy(input = TextFieldValue("Лес/план")).ready(vault))
        assertNotNull(first.copy(input = TextFieldValue("../план.md")).problem(vault))
        val move = PathForm.move(doc.id)
        assertFalse(move.ready(vault))
        assertTrue(move.copy(input = TextFieldValue("План.md ")).ready(vault))
        assertEquals("занят", move.copy(error = "занят").problem(vault))
        val renaming = PathForm.move(doc.id, "Кедр.md")
        assertEquals("Лес/Кедр.md", renaming.path)
        assertTrue(renaming.ready(vault) && !renaming.changed)
        assertFalse(renaming.copy(input = TextFieldValue(path)).ready(vault))
    }

    @Test fun ancestorsLeadToTheRoot() {
        assertEquals(listOf("a/b", "a", ""), ancestors("a/b/c"))
        assertEquals(listOf(""), ancestors("a"))
        assertTrue(ancestors("").isEmpty())
    }
}
