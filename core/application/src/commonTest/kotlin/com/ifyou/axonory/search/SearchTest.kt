package com.ifyou.axonory.search

import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.knowledge.Property
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.knowledge.knowledgeIndex
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Version
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SearchTest {
    private fun note(
        id: String,
        path: String,
        props: Map<String, Property> = emptyMap(),
        invalid: Boolean = false,
        inboxPreview: String? = null,
        lead: String? = null,
    ): KnowledgeNote = KnowledgeNote(
        version = Version(checkNotNull(Paths.document("v", path)), id, "1"),
        properties = props,
        invalidHeader = invalid,
        links = emptyList(),
        inboxPreview = inboxPreview,
        lead = lead,
    )

    private fun scalarProps(vararg pairs: Pair<String, String>): Map<String, Property> =
        pairs.associate { (k, v) -> k to Property.Scalar(v) }

    @Test fun ranksTitleAboveProjectTagPropertyPathAndBody() {
        val exact = note("exact", "a.md", scalarProps("type" to "task", "title" to "Релиз", "project" to "Axonory", "status" to "open"))
        val prefix =
            note("prefix", "b.md", scalarProps("type" to "task", "title" to "Релиз 2.0", "project" to "Axonory", "status" to "open"))
        val proj = note("proj", "p.md", scalarProps("type" to "project", "project" to "Релиз"))
        val tagged = note(
            "tag",
            "t.md",
            mapOf(
                "type" to Property.Scalar("note"),
                "title" to Property.Scalar("План"),
                "tags" to Property.Sequence(listOf("релиз", "ux")),
            ),
        )
        val prop = note(
            "prop",
            "pr.md",
            scalarProps("type" to "note", "title" to "Заметка", "custom" to "релизный цикл"),
        )
        val byPath = note("path", "Архив/Релиз/запись.md", scalarProps("type" to "note", "title" to "Итоги"))
        val byBody = note("body", "other.md", scalarProps("type" to "note", "title" to "Дневник"), lead = "Подготовка к следующему релизу")

        val index = knowledgeIndex(listOf(byBody, byPath, prop, tagged, proj, prefix, exact))
        val bodies = BodyMatches(setOf("body"), indexed = 7, total = 7)
        val answer = searchIndex(index, SearchQuery("релиз"), bodies, mapOf("body" to "Подготовка к релизу"))

        assertEquals(7, answer.total)
        assertFalse(answer.partial)
        // Project note whose name and heading both equal the query ranks at the top alongside the exact task title.
        assertEquals(listOf("proj", "exact"), answer.hits.take(2).map { it.version.noteId })
        assertEquals("body", answer.hits.last().version.noteId)
        assertEquals(MatchSource.BODY, answer.hits.last().source)
        assertEquals("Подготовка к релизу", answer.hits.last().snippet)
        assertTrue(answer.hits.any { it.version.noteId == "tag" && it.source == MatchSource.TAG && it.snippet == "#релиз" })
        assertTrue(answer.hits.any { it.version.noteId == "prop" && it.source == MatchSource.PROPERTY })
        assertTrue(answer.hits.any { it.version.noteId == "path" && it.source == MatchSource.PATH })
    }

    @Test fun theDatesOfANoteAreFoundByTheirDayAndNotByEveryNumber() {
        val dated = note(
            "dated",
            "a.md",
            scalarProps("type" to "note", "title" to "План", "created" to "2026-12-31T10:15:00Z", "updated" to "2027-01-01T08:20:00Z"),
        )
        val told = note("told", "b.md", scalarProps("type" to "note", "title" to "Встреча в 10:15"))
        val index = knowledgeIndex(listOf(dated, told))
        fun found(text: String) = searchIndex(index, SearchQuery(text), null, emptyMap()).hits.map { it.version.noteId }

        for (term in listOf("10", "2027", "z", "updated", "created")) assertFalse("dated" in found(term), term)
        assertEquals(listOf("told"), found("10:15"))
        for (term in listOf("2026-12", "2027-01-01", "created:2026", "updated:2027-01")) assertEquals(listOf("dated"), found(term), term)
    }

    @Test fun filtersByKindProjectOpenOnlyAndSortsDeterministically() {
        val proj = note("p1", "Forest/Forest.md", scalarProps("type" to "project", "project" to "Forest"))
        val openTask = note(
            "t1",
            "Forest/zeta.md",
            scalarProps("type" to "task", "title" to "Alpha", "project" to "Forest", "status" to "open", "priority" to "P1"),
        )
        val doneTask = note(
            "t2",
            "Forest/alpha.md",
            scalarProps("type" to "task", "title" to "Beta", "project" to "Forest", "status" to "done"),
        )
        val otherTask = note(
            "t3",
            "Garden/task.md",
            scalarProps("type" to "task", "title" to "Gamma", "project" to "Garden", "status" to "open"),
        )
        val inbox = note("i1", "Inbox-1.md", scalarProps("type" to "note", "status" to "inbox"), inboxPreview = "Buy seeds")
        val index = knowledgeIndex(listOf(proj, openTask, doneTask, otherTask, inbox))

        val openForest = searchIndex(index, SearchQuery(filter = SearchFilter(SearchKind.TASK, "forest", openOnly = true)))
        assertEquals(listOf("t1"), openForest.hits.map { it.version.noteId })
        assertEquals(Priority.HIGH, openForest.hits.single().priority)
        assertEquals(TaskStatus.OPEN, openForest.hits.single().status)

        val byTitle = searchIndex(index, SearchQuery(filter = SearchFilter(project = "Forest"), sort = SearchSort.TITLE))
        assertEquals(listOf("Alpha", "Beta", "Forest"), byTitle.hits.map { it.title })

        val byPath = searchIndex(index, SearchQuery(filter = SearchFilter(project = "Forest"), sort = SearchSort.PATH))
        assertEquals(listOf("Forest/alpha.md", "Forest/Forest.md", "Forest/zeta.md"), byPath.hits.map { it.path })

        val inboxOnly = searchIndex(index, SearchQuery(filter = SearchFilter(kind = SearchKind.INBOX)))
        assertEquals(listOf("i1"), inboxOnly.hits.map { it.version.noteId })
    }

    @Test fun handlesEmptyQueryContextAndPartialMetadataCandidates() {
        val projA = note("pa", "A.md", scalarProps("type" to "project", "project" to "Alpha"))
        val projB = note("pb", "B.md", scalarProps("type" to "project", "project" to "Beta"))
        val taskB = note("tb", "B/1.md", scalarProps("type" to "task", "title" to "Полив", "project" to "Beta", "status" to "open"))
        val noteA = note("na", "A/note.md", scalarProps("type" to "note", "title" to "План", "project" to "Alpha"))
        val index = knowledgeIndex(listOf(projA, projB, taskB, noteA))

        val empty = searchIndex(index, SearchQuery(""), recentIds = listOf("na"), currentProject = "Beta")
        assertEquals(listOf("na", "pb", "tb", "pa"), empty.hits.map { it.version.noteId })

        // Cross-field AND query: "Beta" matches metadata, "лейка" must come from body index.
        val plan = planBodyLookup(index, SearchQuery("Beta лейка"))
        assertEquals(mapOf("tb" to listOf("лейка"), "pb" to listOf("лейка")), plan)

        val matched = searchIndex(index, SearchQuery("Beta лейка"), BodyMatches(setOf("tb"), indexed = 2, total = 4))
        assertTrue(matched.partial)
        assertEquals(listOf("tb"), matched.hits.map { it.version.noteId })
    }

    @Test fun extractsSnippetsWithUnicodeAndRespectsKeyValuePropertyQuery() {
        assertNull(extractSnippet("   \n\t  ", listOf("test")))
        val long = "начало " + "слово ".repeat(40) + "цель важный результат " + "конец ".repeat(30)
        val snippet = extractSnippet(long, listOf("цель", "результат"), phrase = "цель важный", maxLength = 60)
        assertNotNull(snippet)
        assertTrue(snippet.contains("цель важный"))
        assertTrue(snippet.startsWith("…") || snippet.endsWith("…"))

        val propNote = note("p", "p.md", scalarProps("type" to "note", "title" to "Specs", "owner" to "Artem"))
        val index = knowledgeIndex(listOf(propNote))
        val answer = searchIndex(index, SearchQuery("owner:artem"))
        assertEquals(listOf("p"), answer.hits.map { it.version.noteId })
        assertEquals("owner: Artem", answer.hits.single().snippet)

        val tokens = indexTokens("Привет, café! A я и 42 森")
        assertTrue("привет" in tokens && "café" in tokens && "42" in tokens && "森" in tokens)
        assertTrue("a" in tokens && "я" in tokens && "и" in tokens)
        assertTrue(tooShortForBodies(listOf("и")))
        assertFalse(tooShortForBodies(listOf("森")))
        assertFalse(tooShortForBodies(listOf("версия", "2")))
    }

    @Test fun normalizesNfcAndNfdForCyrillicAndLatin() {
        val nfcNote = note("nfc", "чай.md", scalarProps("type" to "note", "title" to "Зелёный чай и café"))
        val index = knowledgeIndex(listOf(nfcNote))
        val nfdQuery = "зеле\u0308ныи\u0306 чаи\u0306 cafe\u0301"
        val answer = searchIndex(index, SearchQuery(nfdQuery))
        assertEquals(listOf("nfc"), answer.hits.map { it.version.noteId })
    }
}
