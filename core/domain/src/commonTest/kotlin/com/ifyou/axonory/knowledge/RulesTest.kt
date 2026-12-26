package com.ifyou.axonory.knowledge

import com.ifyou.axonory.vault.FolderNames
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Version
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class RulesTest {
    private fun note(id: String, path: String, vararg fields: Pair<String, String>) = KnowledgeNote(
        Version(Paths.document("vault", path)!!, id, "1"),
        fields.associate { (key, value) -> key to Property.Scalar(value) },
        false,
        emptyList(),
    )

    @Test fun labelsHoldOneTrimmedLine() {
        for (good in listOf("Чай", "a: 'b' # [c] 🍵", "я".repeat(1024))) assertTrue(validLabel(good), good)
        for (bad in listOf("", " ", " Чай", "Чай ", "а\nб", "а\u2028б", "\uFEFFа", "\uD83C", "я".repeat(1025))) assertFalse(validLabel(bad))
        assertTrue(validProject("Дом 1"))
        for (bad in listOf("a/b", "a\\b", "..")) assertFalse(validProject(bad))
    }

    @Test fun pathIsAsDeepAsTheRegistryTakes() {
        assertNotNull(Paths.document("vault", "a/".repeat(63) + "b.md"))
        assertNull(Paths.document("vault", "a/".repeat(64) + "b.md"))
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
        assertNull(index.updated(listOf(twin), emptySet()).projectName(home.version))
        assertEquals(projectKey("Чай"), projectKey("чаи\u0306"))
    }

    @Test fun headingPrefersWordsOfThePersonAndNeverShowsAnId() {
        val inbox = "Inbox-0f8fad5b-d9cb-469f-a165-70867728950e.md"
        assertEquals("Чай", note("1", inbox, "title" to "Чай").copy(lead = "первая").heading)
        assertEquals("Дом", note("1", inbox, "type" to "project", "project" to "Дом").copy(lead = "первая").heading)
        assertEquals("первая", note("1", "файл.md", "title" to "  ", "project" to "Дом").copy(lead = "первая").heading)
        assertEquals("файл", note("1", "Лес/файл.md").heading)
        assertNull(note("1", inbox).heading)
        assertTrue(FileNames.technical(inbox) && FileNames.technical("0F8FAD5B-D9CB-469F-A165-70867728950E.md"))
        assertFalse(FileNames.technical("Inbox-план.md") || FileNames.technical("план 0f8fad5b-d9cb-469f-a165-70867728950e.md"))
    }

    @Test fun leadIsTheFirstLineThatSaysSomething() {
        val leads = mapOf(
            "" to null, " \n---\n***\n" to null, "\n\n## Маршрут на озеро\nтекст" to "Маршрут на озеро",
            "- [ ] **Купить** `лампу`" to "Купить лампу", "> 1. пункт\r\nещё" to "пункт", "#тег" to "#тег", "🌿" to "🌿",
            "см. [[Лес/План|план]], [[Сад]] и [карту](https://a.b/c)" to "см. план, Сад и карту",
            "```\nкод" to "код", "2026 год" to "2026 год", "a_b * c" to "a_b * c",
        )
        for ((text, lead) in leads) assertEquals(lead, leadLine(text), text)
        assertEquals("я".repeat(120), leadLine("я".repeat(5000)))
        assertEquals("a".repeat(119), leadLine("a".repeat(119) + "🌿"))
    }

    @Test fun namesForEverySystem() {
        assertEquals("а-б.md", FolderNames.portable("а:б.md"))
        assertEquals("-скрыто", FolderNames.portable(".скрыто"))
        assertTrue(FolderNames.valid("Заметка.md"))
        for (bad in listOf("a?.md", ".md", "a.", "")) assertFalse(FolderNames.valid(bad), bad)
    }

    @Test fun classificationPreservesUnknownTypesAndRepairableTasks() {
        val custom = note("a", "a.md", "type" to "recipe")
        assertEquals(NoteKind.NOTE, custom.kind)
        assertTrue(custom.plain)
        assertEquals("recipe", custom.type)
        val task = note("b", "b.md", "type" to "task", "project" to "P")
        assertEquals(NoteKind.TASK, task.kind)
        assertEquals(Issue.STATUS, task.issue)
        assertFalse(task.isCard)
        val repair = task.copy(
            properties = task.properties + mapOf(
                "status" to Property.Scalar("open"),
                "priority" to Property.Scalar("custom"),
            ),
        )
        assertTrue(repair.isCard)
        assertEquals(Issue.PRIORITY, repair.issue)
        assertEquals(Issue.HEADER, repair.copy(invalidHeader = true).issue)
    }

    @Test fun taskProjectionsDistinguishRawMetadataFromAnEditableCard() {
        val raw = note("a", "a.md", "type" to "recipe", "status" to "done", "project" to "P")
        assertNull(raw.taskSnapshot)
        val orphan = note("b", "b.md", "type" to "task", "status" to "done")
        assertFalse(assertNotNull(orphan.taskSnapshot).open)
        assertNull(orphan.projectTask)
        for (status in TaskStatus.entries) {
            val input = note("c", "c.md", "type" to "task", "project" to "P", "status" to status.token)
            val card = assertNotNull(input.projectTask)
            assertSame(input, card.note)
            assertEquals(status, card.status)
            assertEquals("P", card.project)
            assertEquals(status != TaskStatus.DONE, card.task.open)
        }
    }

    @Test fun projectKeysNormalizeCaseAndUnicodeWithoutChangingNames() {
        assertEquals(projectKey("École"), projectKey("e\u0301cole"))
        assertEquals(1, setOf(projectKey("École"), projectKey("e\u0301cole")).size)
        assertNotEquals(projectKey("École"), projectKey("Ecole"))
    }
}
