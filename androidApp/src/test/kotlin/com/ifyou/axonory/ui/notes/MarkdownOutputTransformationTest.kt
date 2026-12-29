package com.ifyou.axonory.ui.notes

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.em
import com.ifyou.axonory.window.PAGE_LIMIT
import kotlinx.coroutines.runBlocking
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

    private fun looks(text: String, source: Boolean = false) =
        MarkdownHighlighter(palette, source).highlight(text).map { text.substring(it.start, it.end) to it.style }

    private fun List<Pair<String, SpanStyle>>.has(text: String, look: (SpanStyle) -> Boolean) =
        assertTrue("$text in $this", any { it.first == text && look(it.second) })

    @Test fun signsStepBackBehindTheirWords() {
        val looks = looks(
            """
                # Heading
                ## Second
                ### Third
                - [ ] Task with [[Link|Alias]] and `code`
                - [x] Finished task
                - Bullet with **bold**, *italic*, _slanted_ and ~~struck~~
                12. Number
                > Quote
            """.trimIndent(),
        )
        looks.has("Heading") { it.fontSize == 1.5.em && it.fontWeight == FontWeight.Bold }
        looks.has("Second") { it.fontSize == 1.25.em }
        looks.has("Third") { it.fontSize == 1.1.em && it.fontWeight == FontWeight.Bold }
        for (sign in listOf("# ", "**", "*", "_", "~~", "[[Link|", "]]", "> Quote")) {
            looks.has(sign) { it.color == palette.muted && it.fontWeight == null && it.textDecoration == null }
        }
        looks.has("[ ]") { it.fontFamily == FontFamily.Monospace && it.color == palette.accent }
        looks.has(" Finished task") { it.color == palette.muted }
        looks.has("Alias") { it.textDecoration == TextDecoration.Underline && it.color == palette.link }
        looks.has("`code`") { it.background == palette.codeBackground }
        looks.has("bold") { it.fontWeight == FontWeight.Bold }
        looks.has("italic") { it.fontStyle == FontStyle.Italic }
        looks.has("slanted") { it.fontStyle == FontStyle.Italic }
        looks.has("struck") { it.textDecoration == TextDecoration.LineThrough }
        looks.has("12.") { it.color == palette.accent }
    }

    /** A field gets slow with many spans, so none lies over another and neighbours that look the same are one. */
    @Test fun spansNeverOverlap() {
        val text = "# A **b *c* [[d|e]]** ~~f `g`~~\n- [x] h ***i*** _j_\n> k **l**\n12. [m **n**](o.md)\n"
        val spans = MarkdownHighlighter(palette).highlight(text)
        for ((one, next) in spans.zipWithNext()) {
            assertTrue(one.end <= next.start)
            assertFalse(one.end == next.start && one.style == next.style)
        }
        val inner = spans.single { text.substring(it.start, it.end) == "c" }.style
        assertEquals(1.5.em, inner.fontSize)
        assertEquals(FontWeight.Bold, inner.fontWeight)
        assertEquals(FontStyle.Italic, inner.fontStyle)
        val done = spans.single { text.substring(it.start, it.end) == "i" }.style
        assertEquals(palette.muted, done.color)
        assertEquals(FontWeight.Bold, done.fontWeight)
    }

    @Test fun blocksOfCodeHoldNothingElse() {
        val looks = looks("```kotlin\n# no heading\n**no bold** [[no link]]\n```\n**bold**")
        looks.has("# no heading") { it.fontFamily == FontFamily.Monospace }
        assertEquals(listOf("bold"), looks.filter { it.second.fontWeight == FontWeight.Bold }.map { it.first })
        assertFalse(looks.any { it.second.color == palette.link })
    }

    @Test fun onlyAWholeFileHasAHeader() {
        val text = "---\ntitle: \"**a**\"\n---\n**b**"
        val whole = looks(text, source = true)
        assertEquals("---\ntitle: \"**a**\"\n---\n", whole.first().first)
        assertEquals(FontFamily.Monospace, whole.first().second.fontFamily)
        assertEquals(listOf("b"), whole.filter { it.second.fontWeight == FontWeight.Bold }.map { it.first })
        assertEquals(listOf("a", "b"), looks(text).filter { it.second.fontWeight == FontWeight.Bold }.map { it.first })
    }

    @Test fun unchangedTextKeepsItsSpans() {
        val highlighter = MarkdownHighlighter(palette)
        val first = highlighter.spansFor("# Hello [[World]]")
        assertSame(first, highlighter.spansFor("# Hello [[World]]"))
        assertTrue(highlighter.spansFor("# Updated").any { it.style.fontWeight == FontWeight.Bold })
    }

    /** Typing in a long text moves the spans at once, and reading it puts them right. */
    @Test fun longTextIsReadBehind() = runBlocking {
        val part = "## Step\n\nPlant the **cedar** and water it.\n\n"
        val text = part.repeat(MarkdownHighlighter.QUICK / part.length + 2)
        val highlighter = MarkdownHighlighter(palette)
        // First frame stays plain until follow() reads the long note off the main thread.
        assertTrue(highlighter.spansFor(text).isEmpty())
        highlighter.follow(text)
        assertEquals(highlighter.highlight(text), highlighter.spansFor(text))
        val random = Random(20261229)
        repeat(200) {
            // Letters inside of words change no sign.
            val at = text.indexOf("lant the", random.nextInt(text.length - 2 * part.length)) + 1
            val typed = text.replaceRange(at, at + random.nextInt(3), "x".repeat(random.nextInt(4)))
            assertEquals(highlighter.highlight(typed), highlighter.spansFor(typed))
        }
        val beside = "a" + text
        assertEquals("A letter before a heading does not get its size", 1, highlighter.spansFor(beside).first().start)
        val at = text.indexOf("Plant") + part.length
        val signed = text.replaceRange(at, at + 5, "**Plant**")
        fun bold() = highlighter.spansFor(signed).any { it.start == at + 2 && it.style.fontWeight == FontWeight.Bold }
        assertFalse(bold())
        highlighter.follow(signed)
        assertTrue(bold())
        assertEquals(highlighter.highlight(signed), highlighter.spansFor(signed))
        for (next in listOf("", "short", text)) {
            for (span in highlighter.spansFor(next)) {
                assertTrue(span.start < span.end && span.end <= next.length)
            }
        }
    }

    @Test fun textThatIsTooMuchForTheFieldIsPlain() {
        val highlighter = MarkdownHighlighter(palette)
        assertTrue(highlighter.spansFor("a".repeat(PAGE_LIMIT) + " **b**").isEmpty())
        val most = "`a` ".repeat(MarkdownHighlighter.MOST)
        assertEquals(MarkdownHighlighter.MOST, MarkdownHighlighter(palette).spansFor(most).size)
        assertTrue(MarkdownHighlighter(palette).spansFor("$most`b`").isEmpty())
    }
}
