package com.ifyou.axonory.editor

import com.ifyou.axonory.notes.Document
import com.ifyou.axonory.notes.OpenNotice
import com.ifyou.axonory.notes.Outcome
import com.ifyou.axonory.notes.SaveReply
import com.ifyou.axonory.vault.Paths
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EditorStateTest {
    private val doc = object : Document {
        override val id = requireNotNull(Paths.document("vault", "note.md"))
        override val version = null
        override val body = "saved"
        override val source = false
        override val initial = "draft"
        override val notice = OpenNotice.DRAFT_RESTORED
        override var conflict = false
        override var missing = false
        override val hasDraft = true
        override fun describe() = null
        override fun checkpoint(value: String) = error("no I/O in state transitions")
        override fun save(value: String) = error("no I/O in state transitions")
        override fun acceptDisk() = error("no I/O in state transitions")
        override fun saveCopy(value: String) = error("no I/O in state transitions")
    }

    @Test fun backgroundCheckpointKeepsTheRecoveryNoticeUntilTyping() {
        val restored = EditorState.opened(doc)
        assertEquals(EditorPhase.RESTORED, restored.confirmed(doc, clean = false).phase)
        assertEquals(EditorPhase.DRAFT, restored.typed().confirmed(doc, clean = false).phase)
    }

    @Test fun delayedSaveNeverMarksNewTypingAsSaved() {
        val restored = EditorState.opened(doc)
        assertEquals(EditorPhase.RESTORED, restored.phase)
        val changed = restored.saving().typed().finished(Outcome(doc, SaveReply.SAVED, true), latest = false)
        assertEquals(EditorPhase.CHANGED, changed.phase)
        assertTrue(changed.own)
        assertEquals(EditorPhase.DRAFT, changed.writing().confirmed(doc, clean = false).phase)
    }

    @Test fun retryClearsOnlyTheFailureThatWasRepaired() {
        doc.conflict = true
        doc.missing = true
        val rejected = EditorState.opened(doc).rejected(leaving = true).typed().writing()
        assertTrue(rejected.leaving)
        assertEquals(EditorTrouble.DRAFT, rejected.trouble)
        val written = rejected.confirmed(doc, clean = false)
        assertFalse(written.leaving)
        assertEquals(EditorTrouble.CONFLICT, written.trouble)
        assertTrue(written.missing)
        val refusal = written.settled(Outcome(doc, SaveReply.NOT_COPIED, false), "draft")
        assertEquals(SaveReply.NOT_COPIED, refusal.failure?.reply)
        assertEquals(EditorTrouble.CONFLICT, refusal.trouble)
    }
}
