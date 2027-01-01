package com.ifyou.axonory.storage

import com.ifyou.axonory.vault.DocumentId
import com.ifyou.axonory.vault.Paths
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RecoveryTest {
    private val source = "\uFEFF---\r\next: '🌱'\r\n---\r\n[[Сад]]"
    private val change = "[[Сад]]\nНовая строка 🌱"
    private val id = id("demo", "a.md")
    private val checkpoint = Note(source).checkpoint(id, change)
    private fun id(vault: String, path: String): DocumentId = assertNotNull(Paths.document(vault, path))

    @Test fun restoreAgainstOriginalSnapshot() {
        for (disk in listOf(source, "external", null)) {
            val session = assertNotNull(Recovery.open(id, disk, checkpoint))
            assertEquals(disk != source, session.conflict)
            assertTrue(session.recovered)
            assertTrue(session.note.matches(source))
            assertEquals(change, session.draft)
            assertEquals(source + "\r\nНовая строка 🌱", session.note.render(change))
        }
    }

    @Test fun interruptedCleanupDoesNotResurrectDraft() {
        val disk = Note(source).render(change)
        val session = assertNotNull(Recovery.open(id, disk, checkpoint))
        assertFalse(session.recovered)
        assertFalse(session.conflict)
        assertTrue(session.note.matches(disk))
    }

    @Test fun sourceDraftKeepsItsMode() {
        val note = Note(source, true)
        assertEquals(source.drop(1).replace("\r\n", "\n"), note.body)
        val edit = note.body.replace("ext", "other")
        val session = assertNotNull(Recovery.open(id, source, note.checkpoint(id, edit)))
        assertTrue(session.note.source && session.recovered && !session.conflict)
        assertEquals(source.replace("ext", "other"), session.note.render(session.draft))
    }

    @Test fun emptyDraftAndCorruptionAreDistinct() {
        assertEquals("", Recovery.open(id, source, Note(source).checkpoint(id, ""))?.draft)
        val foreign = listOf(id("other", "a.md"), id("demo", "b.md")).map { Note(source).checkpoint(it, change) }
        for (bad in listOf("", "SB1 1 1\nab", checkpoint.dropLast(2)) + foreign) {
            assertNull(Recovery.open(id, null, bad))
            val fallback = assertNotNull(Recovery.open(id, source, bad))
            assertTrue(fallback.damagedDraft)
            assertFalse(fallback.recovered)
            assertTrue(fallback.note.matches(source))
        }
    }
}
