package com.ifyou.axonory.files

import com.ifyou.axonory.android.storage.DemoFile
import com.ifyou.axonory.storage.Note
import com.ifyou.axonory.storage.SaveResult
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DemoFileTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun replaceDetectsExternalEditsAndDeletion() {
        val path = folder.newFile("example.md")
        val prefix = "\uFEFF---\r\next: [a, b]\r\n---\r\n"
        path.writeText(prefix + "Мир")
        val file = DemoFile(path)
        val session = Note(file.read())
        assertEquals(SaveResult.SAVED, session.save("Сад", file))
        assertEquals(prefix + "Сад", path.readText())
        path.writeText(prefix + "Лес")
        assertEquals(SaveResult.CONFLICT, session.save("Дом", file))
        assertEquals(prefix + "Лес", path.readText())
        assertTrue(path.delete())
        assertEquals(SaveResult.CONFLICT, session.save("Дом", file))
        assertFalse(path.exists())
        assertTrue(folder.root.listFiles()!!.isEmpty())
    }

    @Test fun invalidUtf8IsNeverOverwritten() {
        val path = folder.newFile("bad.md")
        path.writeBytes(byteArrayOf(-1))
        assertEquals(SaveResult.CONFLICT, Note("original").save("draft", DemoFile(path)))
        assertArrayEquals(byteArrayOf(-1), path.readBytes())
    }

    @Test fun restoredCopyUsesOldHeaderEvenAfterDeletion() {
        val path = folder.newFile("example.md")
        val source = "---\nkey: old\n---\nТекст"
        path.writeText(source)
        val file = DemoFile(path)
        file.persist(file.open().note.checkpoint("Правка"))
        assertEquals(source, path.readText())
        path.delete()
        val restored = DemoFile(path).open()
        assertTrue(restored.conflict)
        val copy = file.conflictCopy(restored.note.render(restored.draft))
        assertEquals(source.replace("Текст", "Правка"), copy.readText())
        assertFalse(path.exists())
        file.persist(null)
        assertFalse(file.checkpoint.exists())
    }

    @Test fun invalidOriginalStillAllowsRecovery() {
        val path = folder.newFile("example.md")
        val file = DemoFile(path)
        file.persist(Note("Исходник").checkpoint("Правка"))
        path.writeBytes(byteArrayOf(-1))
        val session = file.open()
        assertTrue(session.conflict)
        assertEquals("Правка", session.draft)
        assertEquals(SaveResult.CONFLICT, session.note.save(session.draft, file))
        assertArrayEquals(byteArrayOf(-1), path.readBytes())
    }

    @Test fun damagedDraftPreservedAndStaleDraftRemoved() {
        val path = folder.newFile("example.md")
        val file = DemoFile(path)
        path.writeText("Saved")
        file.checkpoint.writeBytes(byteArrayOf(-1))
        assertTrue(file.open().damagedDraft)
        val backup = folder.root.listFiles()!!.single { it.extension == "invalid" }
        assertArrayEquals(byteArrayOf(-1), backup.readBytes())
        file.persist(Note("Old").checkpoint("Saved"))
        assertFalse(file.open().recovered)
        assertFalse(file.checkpoint.exists())
        path.writeText("External")
        assertEquals("External", file.open().draft)
    }
}
