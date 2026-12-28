package com.ifyou.axonory.storage

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class NoteTest {
    private class MemoryFile(var disk: String) : NoteFile {
        var fail = false
        override fun replace(base: Note, text: String): SaveResult {
            if (!base.matches(disk)) return SaveResult.CONFLICT
            if (fail) return SaveResult.FAILED
            disk = text
            return SaveResult.SAVED
        }
    }

    @Test fun editPreservesHeaderAndLinks() {
        val header = "\uFEFF---\r\nнеизвестно: # comment\r\n  nested: [1, '02']\r\n---\r\n"
        val body = "# Идеи\r\n[[План|ссылка]]  \r\n[текст](a.md) 🌱"
        val file = MemoryFile(header + body)
        val note = Note(file.disk)
        assertEquals(body.replace("\r\n", "\n"), note.body)
        assertEquals(SaveResult.SAVED, note.save(note.body.replace("Идеи", "Мысли"), file))
        assertEquals(header + body.replace("Идеи", "Мысли"), file.disk)
        assertEquals(SaveResult.SAVED, note.save(note.body + "\n", file))
        assertEquals(header + body.replace("Идеи", "Мысли") + "\r\n", file.disk)
    }

    @Test fun firstBodyStartsOnNewLineAfterHeader() {
        val header = "---\r\next: 1\r\n---"
        val file = MemoryFile(header)
        val note = Note(header)
        assertEquals("", note.body)
        assertEquals(SaveResult.SAVED, note.save("", file))
        assertEquals(header, file.disk)
        assertEquals(SaveResult.SAVED, note.save("Привет", file))
        assertEquals(header + "\r\nПривет", file.disk)
        assertEquals("Привет", note.body)
        assertEquals(note.body, Note(file.disk).body)
    }

    @Test fun unchangedRoundTrip() {
        for (text in listOf(
            "",
            "текст  ",
            "\uFEFFЗаметка\n",
            "---\nkey: true\n",
            "a\r\nb\nc\n",
            "---\ncustom: |\n  ---\n...\n# Заголовок\n\n",
        )) {
            val file = MemoryFile(text)
            val note = Note(text)
            assertEquals(SaveResult.SAVED, note.save(note.body, file))
            assertContentEquals(text.encodeToByteArray(), file.disk.encodeToByteArray())
        }
    }

    @Test fun conflictDoesNotAdvanceSnapshot() {
        val note = Note("old")
        val file = MemoryFile("new")
        repeat(2) { assertEquals(SaveResult.CONFLICT, note.save("mine", file)) }
        assertEquals("new", file.disk)
        assertEquals("old", note.body)
    }

    @Test fun failedWriteCanBeRetried() {
        val file = MemoryFile("old")
        val note = Note(file.disk)
        file.fail = true
        assertEquals(SaveResult.FAILED, note.save("mine", file))
        assertEquals("old", file.disk)
        assertEquals("old", note.body)
        file.fail = false
        assertEquals(SaveResult.SAVED, note.save("mine", file))
        assertEquals("mine", file.disk)
    }

    @Test fun newlyAddedHeaderIsNotDuplicatedOnSecondSave() {
        val file = MemoryFile("Начало")
        val note = Note(file.disk)
        val header = "---\ncustom: yes\n---\n"
        assertEquals(SaveResult.SAVED, note.save(header + "Текст", file))
        assertEquals("Текст", note.body)
        assertEquals(SaveResult.SAVED, note.save(note.body + "!", file))
        assertEquals(header + "Текст!", file.disk)
    }

    @Test fun saveUpdatesCrlfWhenTransitioningFromLfToCrlf() {
        val file = MemoryFile("")
        val note = Note(file.disk)
        assertEquals(SaveResult.SAVED, note.save("---\r\ntitle: A\r\n---\r\nLine1\r\nLine2", file))
        assertEquals("Line1\nLine2", note.body)
        assertEquals(SaveResult.SAVED, note.save("Line1\nLine2\nLine3", file))
        assertEquals("---\r\ntitle: A\r\n---\r\nLine1\r\nLine2\r\nLine3", file.disk)
    }
}
