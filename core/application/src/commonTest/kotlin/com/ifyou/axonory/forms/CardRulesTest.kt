package com.ifyou.axonory.forms

import com.ifyou.axonory.contract.MemoryStore
import com.ifyou.axonory.knowledge.TitleFlaw
import com.ifyou.axonory.knowledge.validProject
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.views.BoardController
import com.ifyou.axonory.workflow.Capture
import com.ifyou.axonory.workflow.CreateProject
import com.ifyou.axonory.workflow.captureAgain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CardRulesTest {
    private val store = MemoryStore()
    private val board = BoardController(store).run {
        show(null, CreateProject(Paths.document(store.identity, "Дом.md")!!, "Дом")).board!!
    }

    private fun title(value: String, project: Boolean = true) = CardRules.titleFlaw(value, project, board)
    private fun path(value: String, strict: Boolean = true, portable: Boolean = true, moving: Version? = null) =
        CardRules.pathFlaw(store.identity, value, strict, portable, board, moving)

    @Test fun proposedTitleIsShortAndValid() {
        assertEquals("Полить ёлку", CardRules.suggestedTitle("Полить ёлку"))
        for (nothing in listOf(null, "", " \t", "\uFEFF")) assertEquals("", CardRules.suggestedTitle(nothing))
        assertEquals("a b", CardRules.suggestedTitle("a\tb\u2028"))
        val words = CardRules.suggestedTitle("слово, ".repeat(17))
        assertTrue(words.length <= 80 && words.endsWith("слово"), words)
        assertEquals("я".repeat(80), CardRules.suggestedTitle("я".repeat(120)))
        // Nothing is torn from its symbol, neither a half of a pair nor a part of a family.
        assertEquals("a".repeat(79), CardRules.suggestedTitle("a".repeat(79) + "🌿".repeat(5)))
        assertEquals("a".repeat(78), CardRules.suggestedTitle("a".repeat(78) + "👩\u200D🌾".repeat(5)))
    }

    @Test fun titleIsExplainedBeforeTheCommandRefusesIt() {
        val flaws = mapOf(
            "" to null, " " to TitleFlaw.BLANK, "x".repeat(1025) to TitleFlaw.LONG, "a\nb" to TitleFlaw.SEVERAL_LINES,
            "a\u2028b" to TitleFlaw.SEVERAL_LINES, "a\uFEFFb" to TitleFlaw.BAD_SYMBOL, "a\uD83Db" to TitleFlaw.BAD_SYMBOL,
            "a/b" to TitleFlaw.SEPARATOR, ".." to TitleFlaw.BAD_NAME, " ДОМ " to TitleFlaw.PROJECT_EXISTS, " Сад " to null,
        )
        for ((value, flaw) in flaws) {
            assertEquals(flaw, title(value), value)
            if (value.isNotEmpty() && flaw != TitleFlaw.PROJECT_EXISTS) {
                assertEquals(flaw == null, validProject(CardRules.label(value)), value)
            }
        }
        assertNull(title("a/b", project = false))
        assertNull(title("Дом", project = false))
    }

    @Test fun suggestedNameIsAlwaysAccepted() {
        assertEquals("", CardRules.suggestedName("  ", "Дом"))
        assertEquals("Дом — Проверить - фонарь.md", CardRules.suggestedName("  Проверить / фонарь ", "Дом"))
        val family = "👨\u200D👩\u200D👧\u200D👦"
        for (title in listOf(
            "a?", ".скрытое", "конец.", "a\u2028b", "x".repeat(1000), "слово ".repeat(60), "ё".repeat(200),
            "е\u0308".repeat(80), family.repeat(9), "e" + "\u0301".repeat(300),
        )) {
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

    @Test fun onlyATechnicalNameGivesWayToTheTitle() {
        fun version(path: String) = Version(Paths.document(store.identity, path)!!, "n", "1")
        val inbox = version("Лес/Inbox-0f8fad5b-d9cb-469f-a165-70867728950e.md")
        fun name(title: String, project: String? = null, note: Version = inbox) = CardRules.filedName(title, project, note, board)
        assertEquals("", name(" "))
        assertEquals("Дом.md", name(" Дом "))
        assertEquals("Сад — Дом.md", name("Дом", "Сад"))
        assertEquals("мысль.md", name("Дом", note = version("мысль.md")))
        // The root has this name already.
        val root = version("Inbox-0f8fad5b-d9cb-469f-a165-70867728950e.md")
        assertEquals("Дом 2.md", name("Дом", note = root))
        val long = "ё".repeat(200)
        val first = name(long, note = root)
        val control = BoardController(store)
        val taken = control.show(null, CreateProject(Paths.document(store.identity, first)!!, "Длинный")).board!!
        val second = CardRules.filedName(long, null, root, taken)
        assertTrue(second.endsWith("ё 2.md") && second.encodeToByteArray().size <= 120, second)
        assertNull(CardRules.nameFlaw(second, root, true, taken))
    }

    @Test fun nameInItsFolderIsChecked() {
        val note = Version(Paths.document(store.identity, "план .md")!!, "n", "1")
        fun flaw(name: String) = CardRules.nameFlaw(name, note, true, board)
        assertNull(flaw("план .md")) // it may be older than the rules
        assertNull(flaw("Новый план"))
        assertNull(flaw(""))
        for ((name, flaw) in mapOf(
            "а/б" to PathFlaw.SEPARATOR,
            "дом" to PathFlaw.TAKEN,
            "а?" to PathFlaw.NOT_PORTABLE,
            "ё".repeat(60) to PathFlaw.LONG_NAME,
            ".md" to PathFlaw.NO_NAME,
        )) {
            assertEquals(flaw, flaw(name), name)
        }
        assertEquals(listOf("а.md", "а.MD", ""), listOf(" а ", "а.MD", " ").map(CardRules::fileName))
    }

    @Test fun pathNamesItsFlaw() {
        val flaws = mapOf(
            "" to null,
            "Лес/" to PathFlaw.NO_NAME,
            "Лес/.md" to PathFlaw.NO_NAME,
            "ё".repeat(60) + ".md" to PathFlaw.LONG_NAME,
            "Лес/план" to PathFlaw.NOT_A_PATH,
            "ab" to PathFlaw.NOT_A_PATH,
            "../a.md" to PathFlaw.NOT_A_PATH,
            "a\\b.md" to PathFlaw.BAD_NAME,
            "a .md" to PathFlaw.TRAILING_SPACE, " a.md" to PathFlaw.BAD_NAME, "a?.md" to PathFlaw.NOT_PORTABLE,
            "дом.MD" to PathFlaw.TAKEN, "Лес/Дом.md" to null,
        )
        for ((value, flaw) in flaws) assertEquals(flaw, path(value), value)
        assertNull(path("a .md", strict = false))
        assertNull(path("a?.md", portable = false))
        val own = board.description("Дом")!!.version
        assertNull(path("дом.md", portable = false, moving = own))
        assertNull(path("Дом.md", moving = own))
        assertEquals(PathFlaw.ONLY_CASE, path("дом.md", moving = own))
        assertEquals(PathFlaw.TAKEN, path("дом.md", moving = Version(Paths.document(store.identity, "b.md")!!, "b", "1")))
    }

    @Test fun retriedThoughtKeepsItsKey() {
        val sent = Capture("a", "мысль")
        assertSame(sent, captureAgain("a", "мысль", sent))
        assertNotEquals(sent.noteId, captureAgain("b", "мысль", sent).noteId)
        assertNotEquals(sent.noteId, captureAgain("a", "другая", sent).noteId)
    }
}
