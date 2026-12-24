package com.ifyou.axonory.knowledge

import com.ifyou.axonory.vault.*
import kotlin.test.*

class RulesTest {
    private fun note(id: String, path: String, vararg fields: Pair<String, String>) = KnowledgeNote(
        Version(Paths.document("vault", path)!!, id, "1"), fields.associate { (key, value) -> key to Property.Scalar(value) },
        false, emptyList())

    @Test fun labelsHoldOneTrimmedLine() {
        for (good in listOf("Чай", "a: 'b' # [c] 🍵", "я".repeat(1024))) assertTrue(validLabel(good), good)
        for (bad in listOf("", " ", " Чай", "Чай ", "а\nб", "а\u2028б", "\uFEFFа", "\uD83C", "я".repeat(1025))) assertFalse(validLabel(bad))
        assertTrue(validProject("Дом 1"))
        for (bad in listOf("a/b", "a\\b", "..")) assertFalse(validProject(bad))
    }

    @Test fun onlyTheSingleDescriptionAcceptsCards() {
        val home = note("1", "Дом.md", "type" to "project", "project" to "Дом")
        val card = note("2", "Полка.md", "type" to "task", "project" to "Дом", "status" to "open")
        val index = knowledgeIndex(listOf(home, card))
        assertEquals("Дом", index.projectName(home.version))
        assertNull(index.projectName(card.version.copy(noteId = "3")))
        assertNull(index.projectName(home.version.copy(revision = "2")))
        assertEquals(listOf(card), index.cards("Дом"))

        // Another case and a decomposed й are the same project.
        val twin = note("3", "дом 2.md", "type" to "project", "project" to "ДОМ")
        assertNull(index.updated(twin).projectName(home.version))
        assertEquals(projectKey("Чай"), projectKey("чаи\u0306"))
    }

    @Test fun namesForEverySystem() {
        assertEquals("а-б.md", FolderNames.portable("а:б.md"))
        assertEquals("-скрыто", FolderNames.portable(".скрыто"))
        assertTrue(FolderNames.valid("Заметка.md"))
        for (bad in listOf("a?.md", ".md", "a.", "")) assertFalse(FolderNames.valid(bad), bad)
    }
}
