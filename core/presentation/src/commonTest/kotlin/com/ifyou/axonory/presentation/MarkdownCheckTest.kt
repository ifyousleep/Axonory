package com.ifyou.axonory.presentation

import com.ifyou.axonory.window.PAGE_LIMIT
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MarkdownCheckTest {
    /** The cursor is a line in the text, before and after. */
    private fun check(marked: String, body: Int = 0): String? {
        val place = marked.indexOf('|')
        val source = marked.removeRange(place, place + 1)
        val edit = markdownCheck(source, place, place, body) ?: return null
        assertEquals(edit.from, edit.to)
        return source.replaceRange(edit.start, edit.end, edit.text).let { it.replaceRange(edit.from, edit.from, "|") }
    }

    @Test fun ticksAndTakesBack() {
        assertEquals("- [x] по|лить\r\n- [ ] б", check("- [ ] по|лить\r\n- [ ] б"))
        assertEquals("- [ ] по|лить", check("- [X] по|лить"))
        assertEquals("а\n  * [x]|", check("а\n  * [ ]|"))
        assertEquals("|- [x] а", check("|- [ ] а"))
    }

    @Test fun anyLineBecomesATask() {
        assertEquals("- [ ] |", check("|"))
        assertEquals("а\n- [ ] б|в\nг", check("а\nб|в\nг"))
        assertEquals("- [ ] а|", check("- а|"))
        assertEquals("  * [ ] |а", check("  * |а"))
        assertEquals("|- [ ] а", check("|- а"))
        assertEquals("\uFEFF- [ ] а|", check("\uFEFFа|", body = 1))
    }

    @Test fun codeRulesAndTheHeaderStay() {
        for (text in listOf(
            "```\n- [ ] а|\n```",
            "```\n|\n```",
            "```|",
            "~~~\nа\n\n|",
            "--|-",
            "``|`\nа\n```",
        )) {
            assertNull(check(text), text)
        }
        assertEquals("```\nа\n```\n- [ ] б|", check("```\nа\n```\nб|"))
        assertNull(check("---\ntit|le: а\n---\nб", body = 17))
        assertNull(markdownCheck("а".repeat(PAGE_LIMIT + 1), 0, 0))
    }

    @Test fun selectionStaysAtItsWords() {
        val edit = markdownCheck("кедр", 0, 4)!!
        assertEquals(MarkdownEdit(0, 0, "- [ ] ", 6, 10), edit)
    }
}
