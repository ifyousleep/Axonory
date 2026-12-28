package com.ifyou.axonory.views

import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.Property
import com.ifyou.axonory.knowledge.knowledgeIndex
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Version
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The rules of a view on their own, without YAML. */
class SavedViewRowsTest {
    private fun text(value: String) = Property.Scalar(value)
    private fun list(vararg values: String) = Property.Sequence(values.toList())
    private fun note(name: String, vararg fields: Pair<String, Property>, broken: Boolean = false) =
        KnowledgeNote(Version(Paths.document("test", "$name.md")!!, name, "1"), fields.toMap(), broken, emptyList())
    private fun rows(notes: List<KnowledgeNote>, view: SavedView) = ViewRows(knowledgeIndex(notes), view)
    private fun ViewRows.names() = page(0, ViewRows.MAX_PAGE).map { it.note.version.noteId }

    @Test fun orderIsTheSameEverywhere() {
        val notes = listOf(
            note("а", "n" to text("10")),
            note("б", "n" to text("9")),
            note("в", "n" to text("-1.5")),
            note("г", "n" to text("десять")),
            note("д", "n" to text("Е\u0308ж")),
            note("е", "n" to text("ёж")),
            note("ж", "n" to list()),
            note("з"),
            note("и", "n" to Property.Invalid),
            note("к", "n" to text("2026-01-02")),
            note("л", "n" to text("2026-01-02T10:00")),
            note("м", "n" to text("1"), broken = true),
        )
        fun sorted(descending: Boolean) = rows(notes, SavedView(emptyMap(), listOf(ViewSort("n", descending)))).names()
        val order = listOf("в", "б", "а", "к", "л", "г", "д", "е")
        // Those without a value come last in both directions, by their paths.
        assertEquals(order + listOf("ж", "з", "и", "м"), sorted(false))
        assertEquals(order.reversed() + listOf("ж", "з", "и", "м"), sorted(true))
        // What cannot be compared is neither there nor missing.
        assertEquals(listOf("ж", "з"), rows(notes, SavedView(mapOf("n" to emptySet()))).names())
        assertEquals(listOf("д"), rows(notes, SavedView(mapOf("n" to setOf("Ёж")))).names())
        val states = listOf("done", "ждёт", "open", "blocked", "in-progress").map { note(it, "status" to text(it)) }
        assertEquals(
            listOf("open", "in-progress", "blocked", "done", "ждёт"),
            rows(states, SavedView(emptyMap(), listOf(ViewSort("status")))).names(),
        )
    }

    @Test fun aNoteStandsInTheGroupOfEachValue() {
        val notes = listOf(
            note("а", "tags" to list("сад", "лес", "сад"), "priority" to text("P1"), "project" to text("Лес")),
            note("б", "tags" to text("лес"), "priority" to text("high"), "project" to text("лес")),
            note("в", "priority" to text("срочно")),
        )
        val rows = rows(notes, SavedView(emptyMap(), group = "tags"))
        assertEquals(
            listOf("лес" to "а", "лес" to "б", "сад" to "а", null to "в"),
            rows.page(0, 10).map { it.group to it.note.version.noteId },
        )
        assertEquals(listOf("лес" to 2, "сад" to 1, null to 1), rows.groups.map { it.name to it.count })
        assertEquals(4, rows.total)
        assertEquals(listOf(2, 1), rows(notes, SavedView(emptyMap(), group = "priority")).groups.map { it.count })
        assertEquals(listOf("а", "б"), rows(notes, SavedView(mapOf("project" to setOf("ЛЕС"), "priority" to setOf("high")))).names())
        assertTrue(rows(notes, SavedView(mapOf("tags" to setOf("нет")), group = "tags")).groups.isEmpty())
    }

    @Test fun pagesOfOneAnswerFitTogether() {
        val rows = rows(List(25) { note("$it", "n" to text("${it % 3}")) }, SavedView(emptyMap(), listOf(ViewSort("n"))))
        val pages = (0..rows.total step 7).flatMap { from -> rows.page(from, 7) }
        assertEquals(rows.names(), pages.map { it.note.version.noteId })
        assertEquals(25, pages.distinctBy { it.note.version }.size)
        assertTrue(rows.page(1000, 7).isEmpty() && rows.page(Int.MAX_VALUE, ViewRows.MAX_PAGE).isEmpty())
        for ((from, size) in listOf(-1 to 1, 0 to 0, 0 to ViewRows.MAX_PAGE + 1)) {
            assertFailsWith<IllegalArgumentException> { rows.page(from, size) }
        }
    }

    /** A wrong answer is worse than none. */
    @Test fun aQuestionThatIsNotKnownHereHasNoAnswer() {
        fun read(vararg fields: Pair<String, Property>, type: String = "view") = savedView(note("вид", "type" to text(type), *fields))
        assertEquals(SavedView(emptyMap()), read())
        assertEquals(
            SavedView(mapOf("a" to emptySet(), "b" to setOf("x")), listOf(ViewSort("c", true), ViewSort("d")), "e"),
            read(
                "filter" to Property.Mapping(mapOf("a" to list(), "b" to text("x"))),
                "sort" to list("-c", "d"),
                "group" to text("e"),
                "layout" to text("board"),
            ),
        )
        assertNull(read(type = "note"))
        assertNull(savedView(note("вид", "type" to text("view"), broken = true)))
        fun filter(key: String, value: Property) = "filter" to Property.Mapping(mapOf(key to value))
        for (bad in listOf(
            "filter" to text("x"),
            filter("a", Property.Invalid),
            filter("a", text("< 5")),
            filter("a", list("b", "!c")),
            filter("a", text("")),
            filter("file.name", text("x")),
            "sort" to text("file.name"),
            "sort" to text("-"),
            "sort" to Property.Invalid,
            "group" to list("a", "b"),
            "group" to text("file.folder"),
            "group" to text(""),
        )) {
            assertNull(read(bad), bad.toString())
        }
    }
}
