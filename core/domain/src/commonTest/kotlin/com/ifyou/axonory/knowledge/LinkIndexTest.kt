package com.ifyou.axonory.knowledge

import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Version
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LinkIndexTest {
    private fun note(path: String, vararg links: NoteLink) =
        KnowledgeNote(Version(Paths.document("vault", path)!!, path, "1"), emptyMap(), false, links.toList())

    private fun wiki(target: String) = NoteLink(target, null)
    private fun way(target: String) = NoteLink(target, null, LinkForm.MARKDOWN)
    private val files = listOf("Вложения/схема.png", "Лес/схема.png", "Вложения/смета 100%.pdf", "Чертёж", "a\uD83C\uDF31.png").map {
        FileRef(it, it)
    }
    private val notes = listOf(
        "Дом.md", "Лес/План.md", "Лес/Мой ёж.md", "Сад/План.md", "Сад/Лук (1).md", "Чертёж.md", "Сад/C#.md", "Сад/a[b].md", "Сад/конец .md",
    )
    private val index = LinkIndex(knowledgeIndex(notes.map { note(it) }), files)
    private fun paths(link: NoteLink, from: String = "Лес/Полив.md") = index.resolve(link, from).candidates.map { it.path }

    @Test fun wikiLinksNameAFileAnywhere() {
        for ((target, found) in listOf(
            "Дом" to "Дом.md", "дОМ.MD" to "Дом.md", "Мой е\u0308ж" to "Лес/Мой ёж.md", "/Дом" to "Дом.md", "Лес/План" to "Лес/План.md",
            "/лес//./План.md" to "Лес/План.md", "Лес/../Сад/План" to "Сад/План.md", "./План" to "Лес/План.md",
            "../Сад/План" to "Сад/План.md",
            "Вложения/схема.png" to "Вложения/схема.png", "смета 100%.pdf" to "Вложения/смета 100%.pdf",
        )) {
            assertEquals(listOf(found), paths(wiki(target)), target)
        }
        for (target in listOf("Нет", "Лес", "../../Дом", "схема", "%D0%94%D0%BE%D0%BC")) {
            assertEquals(Resolution.MISSING, index.resolve(wiki(target), "Лес/Полив.md").resolution, target)
        }
    }

    @Test fun nobodyChoosesBetweenSeveralFiles() {
        assertEquals(listOf("Лес/План.md", "Сад/План.md"), paths(wiki("План")))
        assertEquals(listOf("Вложения/схема.png", "Лес/схема.png"), paths(wiki("схема.png")))
        // The ending of a note may be left out, so this may be either.
        assertEquals(listOf("Чертёж", "Чертёж.md"), paths(wiki("Чертёж")))
        assertEquals(listOf("Чертёж.md"), paths(wiki("Чертёж.md")))
        assertNull(index.resolve(wiki("План"), "Лес/Полив.md").found)
    }

    @Test fun markdownLinksStartFromTheirFolder() {
        for ((target, found) in listOf(
            "План.md" to "Лес/План.md", "./План.md" to "Лес/План.md", "../Сад/План.md" to "Сад/План.md", "/Дом.md" to "Дом.md",
            "../%D0%94%D0%BE%D0%BC.md" to "Дом.md", "../Сад/Лук%20(1).md" to "Сад/Лук (1).md", "../Сад/Лук \\(1\\).md" to "Сад/Лук (1).md",
            "../Вложения/смета%20100%.pdf" to "Вложения/смета 100%.pdf", "схема.png" to "Лес/схема.png",
            "../a\uD83C\uDF31%2Epng" to "a\uD83C\uDF31.png",
        )) {
            assertEquals(listOf(found), paths(way(target)), target)
        }
        // Neither the folder nor the ending is guessed, and a broken escape is taken as it is.
        for (target in listOf(
            "Дом.md",
            "План",
            "../../Дом.md",
            "%FF.md",
            "%D0",
            "%zz.md",
        )) {
            assertEquals(emptyList(), paths(way(target)), target)
        }
    }

    @Test fun targetsStayShortAndAlwaysLeadToTheFile() {
        fun target(link: NoteLink, to: String, steady: Boolean = false) = index.target(link, "Лес/Полив.md", FileRef(to, to), steady)
        assertEquals("Дом", target(wiki("x"), "Дом.md"))
        assertEquals("Дом.md", target(wiki("x.md"), "Дом.md"))
        assertEquals("Сад/План", target(wiki("x"), "Сад/План.md"))
        assertEquals("Лес/Мой ёж", target(wiki("Сад/x"), "Лес/Мой ёж.md"))
        assertEquals("/Лес/Мой ёж", target(wiki("/x"), "Лес/Мой ёж.md"))
        assertEquals("/Дом", target(wiki("../x"), "Дом.md"))
        assertEquals("Чертёж.md", target(wiki("x.md"), "Чертёж.md"))
        // Only the ending tells this note from the attachment beside it.
        assertEquals("/Чертёж.md", target(wiki("x"), "Чертёж.md"))
        for (name in listOf("C#", "a[b]", "конец ")) assertNull(target(wiki("x"), "Сад/$name.md"), name)
        assertEquals("План.md", target(way("x"), "Лес/План.md"))
        assertEquals("../Дом.md", target(way("x"), "Дом.md"))
        assertEquals("../Сад/Лук%20%281%29.md", target(way("x"), "Сад/Лук (1).md"))
        assertEquals("../Сад/C%23.md", target(way("x"), "Сад/C#.md"))
        assertEquals("../Вложения/смета%20100%25.pdf", target(way("x"), "Вложения/смета 100%.pdf"))
        assertEquals("/Лес/План.md", target(way("/x"), "Лес/План.md"))
        assertEquals("/Лес/План.md", target(way("x"), "Лес/План.md", steady = true))
        assertNull(target(way("x"), "Нет.md"))
    }

    @Test fun backlinksNameOtherNotesOnce() {
        val notes = listOf(
            note("Дом.md", wiki("Дом"), wiki("План")),
            note("Б.md", wiki("Дом"), way("Дом.md"), wiki("Нет")),
            note("А.md", way("Дом.md"), way("Вложения/схема.png")),
            note("Лес/План.md"),
            note("Сад/План.md", way("Дом.md")),
        )
        val index = LinkIndex(knowledgeIndex(notes), files)
        assertEquals(listOf("А.md", "Б.md"), index.backlinks("Дом.md").map { it.path })
        assertEquals(listOf("А.md"), index.backlinks("Вложения/схема.png").map { it.path })
        assertEquals(emptyList(), index.backlinks("Лес/План.md"))
        assertEquals(emptyList(), index.backlinks("нет"))
    }
}
