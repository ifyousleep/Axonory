package com.ifyou.axonory.ui.notes

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownToolbarTest {
    @Test fun wrapsSelectionAndPrefixesLines() {
        assertEquals(
            TextFieldValue("hello **world**", TextRange(8, 13)),
            applyMarkdownAction(TextFieldValue("hello world", TextRange(6, 11)), MarkdownAction.BOLD),
        )
        assertEquals(
            TextFieldValue("****", TextRange(2)),
            applyMarkdownAction(TextFieldValue("", TextRange(0)), MarkdownAction.BOLD),
        )
        assertEquals(
            TextFieldValue("## title", TextRange(3, 8)),
            applyMarkdownAction(TextFieldValue("title", TextRange(0, 5)), MarkdownAction.HEADING),
        )
        assertEquals(
            TextFieldValue("a\n- [ ] b", TextRange(8, 9)),
            applyMarkdownAction(TextFieldValue("a\nb", TextRange(2, 3)), MarkdownAction.CHECKBOX),
        )
        assertEquals(
            TextFieldValue("[[Note]]", TextRange(0, 8)),
            applyMarkdownAction(TextFieldValue("Note", TextRange(0, 4)), MarkdownAction.WIKI_LINK),
        )
    }

    @Test fun checksAreTicked() {
        val text = "- [ ] a\n- [x] b"
        assertEquals(TextFieldValue("- [x] a\n- [x] b", TextRange(15)), ticked(TextFieldValue(text, TextRange(15)), 2))
        assertEquals(TextFieldValue("- [ ] a\n- [ ] b", TextRange(0)), ticked(TextFieldValue(text, TextRange(0)), 10))
        val stale = TextFieldValue("- a\n- x[ ] b\n```\n- [ ] c\n```\nplain", TextRange(5))
        for (place in listOf(0, 2, 7, 19, 30, -1, stale.text.length)) {
            assertEquals(stale, ticked(stale, place))
        }
        val open = TextFieldValue(text, TextRange(6, 7))
        assertEquals(TextFieldValue("- [x] a\n- [x] b", TextRange(6, 7)), applyMarkdownAction(open, MarkdownAction.CHECKBOX))
        assertEquals(open, applyMarkdownAction(applyMarkdownAction(open, MarkdownAction.CHECKBOX), MarkdownAction.CHECKBOX))
        val multiline = TextFieldValue("[first\nsecond](https://example.com)", TextRange(10))
        assertEquals(multiline, applyMarkdownAction(multiline, MarkdownAction.CHECKBOX))
        val code = TextFieldValue("`first\nsecond`", TextRange(10))
        assertEquals(code, applyMarkdownAction(code, MarkdownAction.CHECKBOX))
        val crlfFence = TextFieldValue("```\r\na\r\n```\r\n", TextRange(12))
        assertEquals(crlfFence, applyMarkdownAction(crlfFence, MarkdownAction.CHECKBOX))
    }

    /** The core has the rule and its tests. Here the selection may go backwards, and a file may have a header. */
    @Test fun boldAndItalicAreTakenBack() {
        val plain = TextFieldValue("- кедр\n- сосна", TextRange(14, 0))
        val italic = applyMarkdownAction(plain, MarkdownAction.ITALIC)
        assertEquals(TextFieldValue("- *кедр*\n- *сосна*", TextRange(3, 17)), italic)
        assertEquals(TextFieldValue(plain.text, TextRange(2, 14)), applyMarkdownAction(italic, MarkdownAction.ITALIC))
        val file = TextFieldValue("---\ntitle: кедр\n---\n", TextRange(12, 14))
        assertEquals(file, applyMarkdownAction(file, MarkdownAction.BOLD, source = true))
    }
}
