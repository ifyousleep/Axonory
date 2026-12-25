package com.ifyou.axonory.forms

import com.ifyou.axonory.knowledge.*
import com.ifyou.axonory.vault.*
import com.ifyou.axonory.views.BoardController
import com.ifyou.axonory.workflow.*
import kotlin.test.*

class CardRulesTest {
    private val store = MemoryStore()
    private val board = BoardController(store).run {
        show(null, CreateProject(Paths.document(store.identity, "Дом.md")!!, "Дом")).board!!
    }

    private fun title(value: String, project: Boolean = true) = CardRules.titleFlaw(value, project, board)
    private fun path(value: String, strict: Boolean = true, portable: Boolean = true, moving: Version? = null) =
        CardRules.pathFlaw(store.identity, value, strict, portable, board, moving)

    @Test fun titleIsExplainedBeforeTheCommandRefusesIt() {
        val flaws = mapOf("" to null, " " to TitleFlaw.BLANK, "x".repeat(1025) to TitleFlaw.LONG, "a\nb" to TitleFlaw.SEVERAL_LINES,
            "a\u2028b" to TitleFlaw.SEVERAL_LINES, "a\uFEFFb" to TitleFlaw.BAD_SYMBOL, "a\uD83Db" to TitleFlaw.BAD_SYMBOL,
            "a/b" to TitleFlaw.SEPARATOR, ".." to TitleFlaw.BAD_NAME, " ДОМ " to TitleFlaw.PROJECT_EXISTS, " Сад " to null)
        for ((value, flaw) in flaws) {
            assertEquals(flaw, title(value), value)
            if (value.isNotEmpty() && flaw != TitleFlaw.PROJECT_EXISTS)
                assertEquals(flaw == null, validProject(CardRules.label(value)), value)
        }
        assertNull(title("a/b", project = false))
        assertNull(title("Дом", project = false))
    }

    @Test fun suggestedNameIsAlwaysAccepted() {
        assertEquals("", CardRules.suggestedName("  ", "Дом"))
        assertEquals("Дом — Проверить - фонарь.md", CardRules.suggestedName("  Проверить / фонарь ", "Дом"))
        val family = "👨\u200D👩\u200D👧\u200D👦"
        for (title in listOf("a?", ".скрытое", "конец.", "a\u2028b", "x".repeat(1000), "слово ".repeat(60), "ё".repeat(200),
            "е\u0308".repeat(80), family.repeat(9), "e" + "\u0301".repeat(300))) {
            for (project in listOf(null, "Дом", "я".repeat(300))) {
                val name = CardRules.suggestedName(title, project)
                assertNull(path(name), name)
                assertTrue(name.encodeToByteArray().size <= 120, name)
            }
        }
        // A pasted text must not freeze the form.
        assertEquals("x".repeat(117) + ".md", CardRules.suggestedName("x".repeat(3_000_000), null))
        assertEquals("ё".repeat(58) + ".md", CardRules.suggestedName("ё".repeat(200), null))
        assertEquals("е\u0308".repeat(29) + ".md", CardRules.suggestedName("е\u0308".repeat(80), null))
        assertEquals(family.repeat(4) + ".md", CardRules.suggestedName(family.repeat(9), null))
    }

    @Test fun pathNamesItsFlaw() {
        val flaws = mapOf("" to null, "Лес/" to PathFlaw.NO_NAME, "Лес/.md" to PathFlaw.NO_NAME, "ё".repeat(60) + ".md" to PathFlaw.LONG_NAME,
            "Лес/план" to PathFlaw.NOT_A_PATH, "ab" to PathFlaw.NOT_A_PATH, "../a.md" to PathFlaw.NOT_A_PATH, "a\\b.md" to PathFlaw.BAD_NAME,
            "a .md" to PathFlaw.TRAILING_SPACE, " a.md" to PathFlaw.BAD_NAME, "a?.md" to PathFlaw.NOT_PORTABLE,
            "дом.MD" to PathFlaw.TAKEN, "Лес/Дом.md" to null)
        for ((value, flaw) in flaws) assertEquals(flaw, path(value), value)
        assertNull(path("a .md", strict = false))
        assertNull(path("a?.md", portable = false))
        val own = board.description("Дом")!!.version
        assertNull(path("дом.md", moving = own))
        assertEquals(PathFlaw.TAKEN, path("дом.md", moving = Version(Paths.document(store.identity, "b.md")!!, "b", "1")))
    }

    @Test fun retriedThoughtKeepsItsKey() {
        val sent = Capture("a", "мысль")
        assertSame(sent, captureAgain("a", "мысль", sent))
        assertNotEquals(sent.noteId, captureAgain("b", "мысль", sent).noteId)
        assertNotEquals(sent.noteId, captureAgain("a", "другая", sent).noteId)
    }
}
