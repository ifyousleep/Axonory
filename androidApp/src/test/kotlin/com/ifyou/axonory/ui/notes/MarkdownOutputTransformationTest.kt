package com.ifyou.axonory.ui.notes

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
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

    @Test fun multilineLinkHasTwoLabelsAndOneSelectionRange() {
        val url = "https://example.org/docs"
        val text = "Before [\none🌲\ntwo\n]($url)"
        val highlighter = MarkdownHighlighter(palette)
        highlighter.looksFor(text, emptyList())
        val first = text.indexOf("one")
        val second = text.indexOf("two")
        assertEquals(url, highlighter.webAt(text, first, null)?.webUrl)
        assertEquals(url, highlighter.webAt(text, second, null)?.webUrl)
        assertEquals(null, highlighter.webAt(text, second, TextRange(first)))
        assertEquals(null, highlighter.webAt(text, text.indexOf('['), null))
        assertEquals(null, highlighter.webAt(text, text.indexOf(url), null))
    }

    /** Everything is selected, so all signs are there. */
    private fun MarkdownHighlighter.spans(text: String) = looksFor(text, listOf(TextRange(0, text.length))).spans

    private fun fresh(text: String) = MarkdownHighlighter(palette).run {
        runBlocking { follow(text) }
        spans(text)
    }

    private fun looks(text: String, source: Boolean = false) =
        MarkdownHighlighter(palette, source).spans(text).map { text.substring(it.start, it.end) to it.style }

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
        val spans = MarkdownHighlighter(palette).spans(text)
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
        val first = highlighter.spans("# Hello [[World]]")
        assertSame(first, highlighter.spans("# Hello [[World]]"))
        assertTrue(highlighter.spans("# Updated").any { it.style.fontWeight == FontWeight.Bold })
    }

    /** Typing in a long text moves the spans at once, and reading it puts them right. */
    @Test fun longTextIsReadBehind() = runBlocking {
        val part = "## Step\n\nPlant the **cedar** and water it.\n\n"
        val text = part.repeat(MarkdownHighlighter.QUICK / part.length + 2)
        val highlighter = MarkdownHighlighter(palette)
        // First frame stays plain until follow() reads the long note off the main thread.
        assertTrue(highlighter.spans(text).isEmpty())
        highlighter.follow(text)
        assertEquals(fresh(text), highlighter.spans(text))
        val random = Random(20261229)
        repeat(200) {
            // Letters inside of words change no sign.
            val at = text.indexOf("lant the", random.nextInt(text.length - 2 * part.length)) + 1
            val typed = text.replaceRange(at, at + random.nextInt(3), "x".repeat(random.nextInt(4)))
            assertEquals(fresh(typed), highlighter.spans(typed))
        }
        val beside = "a" + text
        assertEquals("A letter before a heading does not get its size", 1, highlighter.spans(beside).first().start)
        val at = text.indexOf("Plant") + part.length
        val signed = text.replaceRange(at, at + 5, "**Plant**")
        fun bold() = highlighter.spans(signed).any { it.start == at + 2 && it.style.fontWeight == FontWeight.Bold }
        assertFalse(bold())
        highlighter.follow(signed)
        assertTrue(bold())
        assertEquals(fresh(signed), highlighter.spans(signed))
        for (next in listOf("", "short", text)) {
            for (span in highlighter.spans(next)) {
                assertTrue(span.start < span.end && span.end <= next.length)
            }
        }
    }

    private fun live(text: String, places: List<TextRange> = emptyList()) = MarkdownHighlighter(palette).looksFor(text, places)
    private fun MarkdownLooks.gone(text: String) =
        spans.filter { it.style.fontSize.isEm && it.style.fontSize.value < 0.01f }.map { text.substring(it.start, it.end) }

    @Test fun signsTakeNoRoomUntilTheCursorComes() {
        val text = "# Лес\n**кедр** `код` [[Почва|там]]\n> цитата"
        assertEquals(listOf("# ", "**", "**", "`", "`", "[[Почва|", "]]", "> "), live(text).gone(text))
        val at = text.indexOf("едр")
        assertEquals(listOf("# ", "`", "`", "[[Почва|", "]]", "> "), live(text, listOf(TextRange(at))).gone(text))
        // The word that a search stands at counts like the cursor.
        assertEquals(listOf("`", "`", "[[Почва|", "]]", "> "), live(text, listOf(TextRange(at), TextRange(2))).gone(text))
        assertTrue(live(text, listOf(TextRange(text.length, 0))).gone(text).isEmpty())
        assertTrue(MarkdownHighlighter(palette, source = true).looksFor(text, emptyList()).run { gone(text).isEmpty() && parts.isEmpty() })
        val headed = live(text).spans.single { text.substring(it.start, it.end) == "Лес" }
        assertEquals(1.5.em, headed.style.fontSize)
    }

    @Test fun picturesStandForSigns() {
        val text = "- а\n- [ ] б\n- [x] в\n---\n> г\n```\nд\n\nе\n```"
        fun parts(places: List<TextRange> = emptyList()) = live(text, places).parts.sortedBy { it.start }.map {
            it.kind to
                text.substring(it.start, it.end)
        }
        val grounds = listOf(LiveKind.BAR to "> г", LiveKind.PLATE to "```\nд\n\nе\n```")
        assertEquals(listOf(LiveKind.DOT to "-", LiveKind.OPEN to "[ ]", LiveKind.DONE to "[x]", LiveKind.RULE to "---") + grounds, parts())
        assertEquals(grounds, parts(listOf(TextRange(0, text.length))))
        assertEquals(LiveKind.OPEN to "[ ]", parts(listOf(TextRange(0)))[0])
        // The dash goes with its room, so the box stands where a bullet does.
        assertEquals(listOf("- ", "- ", "> "), live(text).gone(text))
    }

    /** The same signs are the same looks, or the field would lay out its text with every step of the cursor. */
    @Test fun cursorInsideOfAWordChangesNothing() {
        val text = "Сажаем **кедр** и сосну"
        val highlighter = MarkdownHighlighter(palette)
        val first = highlighter.looksFor(text, listOf(TextRange(0)))
        assertSame(first, highlighter.looksFor(text, listOf(TextRange(3))))
        val inside = highlighter.looksFor(text, listOf(TextRange(10)))
        assertFalse(first.spans == inside.spans)
        assertSame(inside, highlighter.looksFor(text, listOf(TextRange(11))))
    }

    /** With the signs of code out of the way there are more looks. Then they stay, and the text keeps its colours. */
    @Test fun denseTextKeepsItsSigns() {
        val text = "`a` ".repeat(MarkdownHighlighter.MOST - 1)
        assertEquals(MarkdownHighlighter.MOST - 1, live(text).spans.size)
        assertTrue(live(text).gone(text).isEmpty())
    }

    @Test fun textThatIsTooMuchForTheFieldIsPlain() {
        val highlighter = MarkdownHighlighter(palette)
        assertTrue(highlighter.spans("a".repeat(PAGE_LIMIT) + " **b**").isEmpty())
        val most = "`a` ".repeat(MarkdownHighlighter.MOST)
        assertEquals(MarkdownHighlighter.MOST, MarkdownHighlighter(palette).spans(most).size)
        assertTrue(MarkdownHighlighter(palette).spans("$most`b`").isEmpty())
    }
}
