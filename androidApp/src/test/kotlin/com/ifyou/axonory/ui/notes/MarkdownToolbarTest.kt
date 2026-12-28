package com.ifyou.axonory.ui.notes

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownToolbarTest {
    @Test fun wrapsSelectionAndPrefixesLines() {
        assertEquals(
            TextFieldValue("hello **world**", TextRange(6, 15)),
            applyMarkdownAction(TextFieldValue("hello world", TextRange(6, 11)), MarkdownAction.BOLD),
        )
        assertEquals(
            TextFieldValue("**", TextRange(2)).text + "**",
            applyMarkdownAction(TextFieldValue("", TextRange(0)), MarkdownAction.BOLD).text,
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
}
