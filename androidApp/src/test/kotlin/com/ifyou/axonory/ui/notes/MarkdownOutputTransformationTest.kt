package com.ifyou.axonory.ui.notes

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.isSpecified
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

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
            ## Second
            ### Third
            - [ ] Task with [[Link|Alias]] and `code`
            - [x] Finished task
            - Bullet with **bold** and *italic*
        """.trimIndent()

        val spans = MarkdownHighlighter(palette).highlight(sample)
        fun textOf(span: MarkdownSpan) = sample.substring(span.start, span.end)

        assertTrue(spans.any { it.style.fontFamily == FontFamily.Monospace && textOf(it).startsWith("---") })
        assertTrue(spans.any { it.style.fontWeight == FontWeight.Bold && textOf(it) == "Heading" })
        assertTrue(spans.any { it.style.fontSize == 1.5.em && textOf(it) == "# Heading" })
        assertTrue(spans.any { it.style.fontSize == 1.25.em && textOf(it) == "## Second" })
        assertFalse(spans.any { it.style.fontSize.isSpecified && textOf(it) == "### Third" })
        assertTrue(spans.any { it.style.fontFamily == FontFamily.Monospace && textOf(it) == "- [ ]" })
        assertTrue(spans.any { it.style.color == palette.muted && textOf(it) == " Finished task" })
        assertTrue(spans.any { it.style.textDecoration == TextDecoration.Underline && textOf(it) == "[[Link|Alias]]" })
        assertTrue(spans.any { it.style.background == palette.codeBackground && textOf(it) == "`code`" })
        assertTrue(spans.any { it.style.fontWeight == FontWeight.Bold && textOf(it) == "**bold**" })
        assertEquals(2, spans.count { it.style.color == palette.muted && textOf(it) == "**" })
        assertTrue(spans.any { it.style.fontStyle == FontStyle.Italic && textOf(it) == "*italic*" })
    }

    @Test fun typingWorksOutOnlyTheChangedLine() {
        val highlighter = MarkdownHighlighter(palette)
        val before = List(500) { "- [ ] Task $it with [[Link $it]]" }
        highlighter.highlight(before.joinToString("\n"))
        assertEquals(500, highlighter.computed)
        val after = before.toMutableList().also { it[250] += " and **more**" }
        highlighter.highlight(after.joinToString("\n"))
        assertEquals(501, highlighter.computed)
        highlighter.highlight(after.filterIndexed { index, _ -> index != 10 }.joinToString("\n"))
        assertEquals("a line that is gone moves the others and changes none", 501, highlighter.computed)
    }

    /** Whatever was typed before, the spans are those of the text alone. */
    @Test fun historyOfEditsLeavesNoTrace() {
        val random = Random(20261226)
        val pieces = listOf("---\n", "title: a\n", "\n", "\r\n", "# ", "- [x] ", "* ", "**", "*", "`", "[[", "]]", "слово ", "a", " ")
        val highlighter = MarkdownHighlighter(palette)
        var text = "---\ntitle: a\n---\n# Heading\n"
        repeat(3000) {
            val start = random.nextInt(text.length + 1)
            val end = (start + random.nextInt(4)).coerceAtMost(text.length)
            text = text.replaceRange(start, end, pieces.random(random))
            assertEquals(text, MarkdownHighlighter(palette).highlight(text), highlighter.highlight(text))
        }
    }

    @Test fun unchangedTextKeepsItsSpans() {
        val transformation = MarkdownOutputTransformation(palette)
        val first = transformation.spansFor("# Hello [[World]]")
        assertSame(first, transformation.spansFor("# Hello [[World]]"))
        assertTrue(transformation.spansFor("# Updated").any { it.style.fontWeight == FontWeight.Bold })
    }
}
