package com.ifyou.axonory.ui.notes

import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.em

internal data class MarkdownHighlightPalette(
    val accent: Color,
    val muted: Color,
    val codeBackground: Color,
    val link: Color,
    val frontmatter: Color,
    val matchBackground: Color = link.copy(alpha = 0.25f),
    val activeMatchBackground: Color = accent.copy(alpha = 0.45f),
)

internal data class MarkdownSpan(val style: SpanStyle, val start: Int, val end: Int)

private val FRONTMATTER_REGEX = Regex("""^\uFEFF?---\r?\n[\s\S]*?\r?\n(?:---|\.\.\.)(?:\r?\n|$)""")
private val HEADING_REGEX = Regex("""^(#{1,6}\s+)""")
private val TASK_REGEX = Regex("""^\s*[-*+]\s\[[ xX]]""")
private val BULLET_REGEX = Regex("""^\s*[-*+](?=\s)""")
private val CODE_REGEX = Regex("`[^`\\n]+`")
private val WIKI_LINK_REGEX = Regex("""\[\[[^\]\n]+]]""")
private val BOLD_REGEX = Regex("""\*\*[^*\n]+\*\*""")
private val ITALIC_REGEX = Regex("""(?<!\*)\*[^*\n]+\*(?!\*)""")

private val HEADING_SIZES = listOf(1.5.em, 1.25.em)

/**
 * Finds the syntax of Markdown and never changes the text or its offsets.
 *
 * Except for the header every pattern ends with its line, so a line is worked out once and kept while the text has it.
 * Typing costs the patterns of one line and not of the whole note.
 */
internal class MarkdownHighlighter(private val palette: MarkdownHighlightPalette) {
    /** Spans of the lines of the last text, counted from the start of the line. */
    private var lines: Map<String, List<MarkdownSpan>> = emptyMap()

    /** Lines that had to be worked out so far. */
    internal var computed = 0
        private set

    fun highlight(raw: String): List<MarkdownSpan> {
        val spans = mutableListOf<MarkdownSpan>()
        val header = FRONTMATTER_REGEX.matchAt(raw, 0)
        var start = 0
        if (header != null) {
            start = header.range.last + 1
            val style = SpanStyle(color = palette.frontmatter, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Normal)
            spans += MarkdownSpan(style, 0, start)
        }
        val next = HashMap<String, List<MarkdownSpan>>()
        while (start < raw.length) {
            val end = raw.indexOf('\n', start).let { if (it < 0) raw.length else it }
            if (end > start) {
                val line = raw.substring(start, end)
                val found = next.getOrPut(line) { lines[line] ?: spansOf(line) }
                found.mapTo(spans) { MarkdownSpan(it.style, start + it.start, start + it.end) }
            }
            start = end + 1
        }
        lines = next
        return spans
    }

    private fun spansOf(line: String): List<MarkdownSpan> {
        computed++
        return buildList {
            addMarker(line)
            val codeMatches = CODE_REGEX.findAll(line).map { it.range }.toList()
            for (range in codeMatches) {
                add(
                    MarkdownSpan(
                        SpanStyle(fontFamily = FontFamily.Monospace, background = palette.codeBackground),
                        range.first,
                        range.last + 1,
                    ),
                )
            }
            fun outsideCode(range: IntRange) = codeMatches.none { range.first <= it.last && range.last >= it.first }
            addAll(line, WIKI_LINK_REGEX, SpanStyle(color = palette.link, textDecoration = TextDecoration.Underline), ::outsideCode)
            // The signs step back behind the text that they change.
            val boldStyle = SpanStyle(fontWeight = FontWeight.Bold)
            val quietStyle = SpanStyle(color = palette.muted, fontWeight = FontWeight.Normal)
            for (match in BOLD_REGEX.findAll(line)) {
                val range = match.range
                if (outsideCode(range)) {
                    add(MarkdownSpan(boldStyle, range.first, range.last + 1))
                    add(MarkdownSpan(quietStyle, range.first, range.first + 2))
                    add(MarkdownSpan(quietStyle, range.last - 1, range.last + 1))
                }
            }
            addAll(line, ITALIC_REGEX, SpanStyle(fontStyle = FontStyle.Italic), ::outsideCode)
        }
    }

    /** A heading, a task or a bullet at the start of the line. */
    private fun MutableList<MarkdownSpan>.addMarker(line: String) {
        val heading = HEADING_REGEX.find(line)?.range
        if (heading != null) {
            val text = heading.last + 1
            add(MarkdownSpan(SpanStyle(color = palette.muted, fontWeight = FontWeight.Medium), 0, text))
            add(MarkdownSpan(SpanStyle(fontWeight = FontWeight.Bold), text, line.length))
            // The sign grows with its heading. The lines keep their height, so nothing jumps while a heading is typed.
            val size = HEADING_SIZES.getOrNull(line.indexOfFirst { it != '#' } - 1)
            if (size != null) add(MarkdownSpan(SpanStyle(fontSize = size), 0, line.length))
            return
        }
        val task = TASK_REGEX.find(line)?.range
        if (task != null) {
            val style = SpanStyle(color = palette.accent, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium)
            add(MarkdownSpan(style, task.first, task.last + 1))
            if (line[task.last - 1] != ' ') add(MarkdownSpan(SpanStyle(color = palette.muted), task.last + 1, line.length))
            return
        }
        val bullet = BULLET_REGEX.find(line)?.range
        if (bullet != null) {
            val style = SpanStyle(color = palette.accent, fontWeight = FontWeight.Bold)
            add(MarkdownSpan(style, bullet.first, bullet.last + 1))
        }
    }

    private fun MutableList<MarkdownSpan>.addAll(line: String, regex: Regex, style: SpanStyle, accept: (IntRange) -> Boolean = { true }) {
        for (match in regex.findAll(line)) {
            if (accept(match.range)) add(MarkdownSpan(style, match.range.first, match.range.last + 1))
        }
    }
}

/** Shows the syntax in the field. The caret and a redrawn screen find the spans ready. */
internal class MarkdownOutputTransformation(
    private val palette: MarkdownHighlightPalette,
    private val highlighter: MarkdownHighlighter = MarkdownHighlighter(palette),
    private val findMatches: List<IntRange> = emptyList(),
    private val activeMatch: IntRange? = null,
) : OutputTransformation {
    private var lastText: String? = null
    private var lastSpans: List<MarkdownSpan> = emptyList()

    internal fun spansFor(raw: String): List<MarkdownSpan> {
        if (raw != lastText) {
            lastSpans = highlighter.highlight(raw)
            lastText = raw
        }
        return lastSpans
    }

    override fun TextFieldBuffer.transformOutput() {
        for (span in spansFor(asCharSequence().toString())) {
            if (span.start < span.end && span.end <= length) addStyle(span.style, span.start, span.end)
        }
        for (range in findMatches) {
            val end = range.last + 1
            if (range.first >= 0 && range.first < end && end <= length) {
                val color = if (range == activeMatch) palette.activeMatchBackground else palette.matchBackground
                addStyle(SpanStyle(background = color), range.first, end)
            }
        }
    }
}
