package com.ifyou.axonory.storage

import com.ifyou.axonory.knowledge.*
import com.ifyou.axonory.notes.*
import com.ifyou.axonory.vault.*
import com.ifyou.axonory.views.*
import com.ifyou.axonory.workflow.*
import kotlin.test.*

class RecoveryTest {
    private val source = "\uFEFF---\r\next: '🌱'\r\n---\r\n[[Сад]]"
    private val change = "[[Сад]]\nНовая строка 🌱"
    private val checkpoint = Note(source).checkpoint(change)

    @Test fun restoreAgainstOriginalSnapshot() {
        for (disk in listOf(source, "external", null)) {
            val session = assertNotNull(Recovery.open(disk, checkpoint))
            assertEquals(disk != source, session.conflict)
            assertTrue(session.recovered)
            assertTrue(session.note.matches(source))
            assertEquals(change, session.draft)
            assertEquals(source + "\r\nНовая строка 🌱", session.note.render(change))
        }
    }

    @Test fun interruptedCleanupDoesNotResurrectDraft() {
        val disk = Note(source).render(change)
        val session = assertNotNull(Recovery.open(disk, checkpoint))
        assertFalse(session.recovered)
        assertFalse(session.conflict)
        assertTrue(session.note.matches(disk))
    }

    @Test fun sourceDraftKeepsItsMode() {
        val note = Note(source, true)
        assertEquals(source.drop(1).replace("\r\n", "\n"), note.body)
        val edit = note.body.replace("ext", "other")
        val session = assertNotNull(Recovery.open(source, note.checkpoint(edit)))
        assertTrue(session.note.source && session.recovered && !session.conflict)
        assertEquals(source.replace("ext", "other"), session.note.render(session.draft))
    }

    @Test fun emptyDraftAndCorruptionAreDistinct() {
        assertEquals("", Recovery.open(source, Note(source).checkpoint(""))?.draft)
        for (bad in listOf("", "SB1 0 0", "SB1 -1 0\nx", checkpoint.dropLast(2), "SB1 1 1\n🌱")) {
            assertNull(Recovery.open(null, bad))
            val fallback = assertNotNull(Recovery.open(source, bad))
            assertTrue(fallback.damagedDraft)
            assertFalse(fallback.recovered)
            assertTrue(fallback.note.matches(source))
        }
    }
}
