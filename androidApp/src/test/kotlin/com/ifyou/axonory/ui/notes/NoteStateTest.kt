package com.ifyou.axonory.ui.notes

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.ifyou.axonory.android.storage.PrivateFiles
import com.ifyou.axonory.files.WorkingBrowser
import com.ifyou.axonory.files.checked
import com.ifyou.axonory.files.list
import com.ifyou.axonory.files.open
import com.ifyou.axonory.notes.Document
import com.ifyou.axonory.sample.Sample
import com.ifyou.axonory.storage.WorkingFiles
import com.ifyou.axonory.storage.WorkingVault
import com.ifyou.axonory.vault.Status
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.UUID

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
        store = WorkingBrowser(
            WorkingVault(object : WorkingFiles by disk {
                override fun put(name: String, expected: String?, value: String?) =
                    if (refused(name)) Status.ACCESS else disk.put(name, expected, value)
            }),
        )
        store.vault.initialize(Sample).checked()
        doc = store.open(path)
    }

    private fun NoteStatus.kept(value: String) = if (doc.checkpoint(value)) checkpointed(doc, value) else rejected()

    @Test fun draftIsConfirmedOnlyAfterItsWrite() {
        val opened = NoteStatus.opened(doc)
        assertEquals(NoteStatus.empty(), opened)
        val typed = opened.typed()
        assertEquals(Phase.CHANGED, typed.phase)
        assertEquals(Phase.DRAFT, typed.kept("Мой текст").phase)
        assertTrue(store.list("Лес").single { it.name == "План.md" }.hasDraft)
        val restored = NoteStatus.opened(store.open(path))
        assertEquals(Phase.RESTORED, restored.phase)
        assertTrue(restored.own)
        assertEquals(NoteStatus.empty(), typed.kept(doc.body))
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
        assertEquals(NoteStatus.empty(), status.finished(doc.save("Правка 2"), latest = true))
    }

    @Test fun typingDuringASaveIsNeverCalledSaved() {
        val outcome = doc.save("Первая")
        val status = NoteStatus.empty().saving().finished(outcome, latest = false)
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
        assertEquals(NoteStatus.empty(), NoteStatus.opened(copy.document))
        assertEquals("Моя правка 2", copy.document.body)
        assertEquals("Внешняя правка", store.open(path).body)
        assertEquals(NoteStatus.empty(), NoteStatus.opened(store.open(path)))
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
        val failedCopy = conflict.settled(doc.saveCopy("Моя"), "Моя")
        assertEquals(com.ifyou.axonory.notes.SaveReply.NOT_COPIED, failedCopy.failure?.reply)
        assertEquals(Trouble.CONFLICT, failedCopy.trouble)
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

    @Test fun markFindsItsPlaceInAnotherText() {
        val mark = Mark(null, "один два", TextRange(5), 3)
        assertEquals(TextRange(9), mark.on("---\nодин два").selection)
        // The caret is lost with its text, the first visible character still tells where the page was.
        assertEquals(TextRange(3), mark.on("совсем другое").selection)
        assertEquals(TextRange(2), Mark(null, null, TextRange(7), 1).on("но").selection)
        assertTrue(mark.of(doc))
        assertFalse(Mark("другая", "", TextRange.Zero, 0).of(doc))
    }

    @Test fun ancestorsLeadToTheRoot() {
        assertEquals(listOf("a/b", "a", ""), ancestors("a/b/c"))
        assertEquals(listOf(""), ancestors("a"))
        assertTrue(ancestors("").isEmpty())
    }
}
