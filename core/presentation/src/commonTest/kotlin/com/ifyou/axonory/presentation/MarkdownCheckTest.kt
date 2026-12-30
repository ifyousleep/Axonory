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
            "```\r|",
            "```\r\na\r\n```\r|\n",
            "```\r\na\r\n```\r|",
            "```\r\n|\r\n```\r\n",
            "~~~\nа\n\n|",
            "--|-",
            "``|`\nа\n```",
            "# а|",
            "> а|",
            "> а\nб|",
            "1. а|",
        )) {
            assertNull(check(text), text)
        }
        assertEquals("```\nа\n```\n- [ ] б|", check("```\nа\n```\nб|"))
        assertEquals("```\r\nа\r\n```\r\n- [ ] б|", check("```\r\nа\r\n```\r\nб|"))
        assertNull(check("---\ntit|le: а\n---\nб", body = 17))
        assertNull(check("---\ntitle: а\n---|", body = 16))
        assertNull(markdownCheck("а".repeat(PAGE_LIMIT + 1), 0, 0))
        assertNull(markdownCheck("а", 2, 2))
    }

    @Test fun multilineInlineSpansAreKeptIntact() {
        for (text in listOf(
            "`a\nb|`",
            "[first\nsecond|](https://example.com)",
            "**a\nb|**",
            "*a\nb|*",
            "~~a\nb|~~",
        )) {
            assertNull(check(text), text)
        }
        assertEquals("- [ ] `a|\nb`", check("`a|\nb`"))
        assertEquals("- [ ] [first|\nsecond](https://example.com)", check("[first|\nsecond](https://example.com)"))
    }

    @Test fun crlfLinesKeepTheirEndings() {
        assertEquals("a\r\n- [ ] |\r\nb", check("a\r\n|\r\nb"))
        assertEquals("- [ ] |\r\n", check("- |\r\n"))
        assertEquals("  - [ ] |\r\n", check("  |\r\n"))
    }

    @Test fun tickOnlyTogglesExistingCheckboxes() {
        val text = "- [ ] а\r\n- [x] б\r\n- [X] в\r\n- г\r\n- x[ ] д\r\n```\n- [ ] е\n```\nпросто"
        for (offset in 0 until 3) {
            val place = text.indexOf("[ ]") + offset
            val edit = markdownTick(text, place)!!
            assertEquals(MarkdownEdit(text.indexOf("[ ]") + 1, text.indexOf("[ ]") + 2, "x", place, place), edit)
        }
        val doneX = text.indexOf("[x]")
        assertEquals(MarkdownEdit(doneX + 1, doneX + 2, " ", doneX, doneX), markdownTick(text, doneX))
        val doneUpper = text.indexOf("[X]")
        assertEquals(MarkdownEdit(doneUpper + 1, doneUpper + 2, " ", doneUpper, doneUpper), markdownTick(text, doneUpper))
        for (bad in listOf(
            -1,
            text.length,
            text.indexOf("- г"),
            text.indexOf("x[ ]") + 1,
            text.indexOf("- [ ] е") + 2,
            text.indexOf("просто"),
        )) {
            assertNull(markdownTick(text, bad), "offset=$bad")
        }
        assertNull(markdownTick("---\ntitle: a\n---\n- [ ] b", 5, body = 16))
        assertNull(markdownTick("а".repeat(PAGE_LIMIT + 1), 0))
    }

    @Test fun selectionStaysAtItsWords() {
        val edit = markdownCheck("кедр", 0, 4)!!
        assertEquals(MarkdownEdit(0, 0, "- [ ] ", 6, 10), edit)
    }
}
