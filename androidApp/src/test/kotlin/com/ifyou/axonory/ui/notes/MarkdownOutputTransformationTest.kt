package com.ifyou.axonory.ui.notes

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownOutputTransformationTest {
    private val palette = MarkdownHighlightPalette(
        accent = Color(0xFF2447C4),
        muted = Color(0xFF4E5668),
        codeBackground = Color(0xFFE6EAF4),
        link = Color(0xFF2447C4),
        frontmatter = Color(0xFF4E5668),
    )

    @Test fun highlightsFrontmatterHeadingsTasksLinksCodeBoldAndItalic() {
        val sample = """
            ---
            title: Demo
            ---
            # Heading
            - [ ] Task with [[Link|Alias]] and `code`
            - Bullet with **bold** and *italic*
        """.trimIndent()

        val spans = highlightMarkdown(sample, palette)
        fun textOf(span: MarkdownSpan) = sample.substring(span.start, span.end)

        assertTrue(spans.any { it.style.fontFamily == FontFamily.Monospace && textOf(it).startsWith("---") })
        assertTrue(spans.any { it.style.fontWeight == FontWeight.SemiBold && textOf(it) == "Heading" })
        assertTrue(spans.any { it.style.fontFamily == FontFamily.Monospace && textOf(it) == "- [ ]" })
        assertTrue(spans.any { it.style.textDecoration == TextDecoration.Underline && textOf(it) == "[[Link|Alias]]" })
        assertTrue(spans.any { it.style.background == palette.codeBackground && textOf(it) == "`code`" })
        assertTrue(spans.any { it.style.fontWeight == FontWeight.Bold && textOf(it) == "**bold**" })
        assertTrue(spans.any { it.style.fontStyle == FontStyle.Italic && textOf(it) == "*italic*" })
    }

    @Test fun cachesComputedSpansForUnchangedText() {
        val transformation = MarkdownOutputTransformation(palette)
        val first = transformation.spansFor("# Hello [[World]]")
        val second = transformation.spansFor("# Hello [[World]]")
        val third = transformation.spansFor("# Updated")

        assertEquals(first, second)
        assertEquals(2, transformation.computeCount)
        assertTrue(third.any { it.style.fontWeight == FontWeight.SemiBold })
    }
}
