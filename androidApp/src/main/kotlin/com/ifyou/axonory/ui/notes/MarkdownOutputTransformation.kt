package com.ifyou.axonory.ui.notes

import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration

internal data class MarkdownHighlightPalette(
    val accent: Color,
    val muted: Color,
    val codeBackground: Color,
    val link: Color,
    val frontmatter: Color,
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

/**
 * Pure Markdown syntax span extractor that never mutates text bytes or character offsets.
 */
internal fun highlightMarkdown(raw: String, palette: MarkdownHighlightPalette): List<MarkdownSpan> {
    if (raw.isEmpty()) return emptyList()
    val spans = mutableListOf<MarkdownSpan>()

    // Optional YAML frontmatter block at the top of the file.
    var bodyStart = 0
    val frontmatterMatch = FRONTMATTER_REGEX.find(raw)
    if (frontmatterMatch != null) {
        bodyStart = frontmatterMatch.range.last + 1
        spans += MarkdownSpan(
            style = SpanStyle(
                color = palette.frontmatter,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Normal,
            ),
            start = frontmatterMatch.range.first,
            end = bodyStart,
        )
    }

    appendLineSpans(raw, bodyStart, palette, spans)
    appendInlineSpans(raw, bodyStart, palette, spans)
    return spans
}

private fun appendLineSpans(raw: String, bodyStart: Int, palette: MarkdownHighlightPalette, spans: MutableList<MarkdownSpan>) {
    var lineStart = bodyStart
    while (lineStart < raw.length) {
        val lineEnd = raw.indexOf('\n', lineStart).let { if (it < 0) raw.length else it }
        val line = raw.substring(lineStart, lineEnd)
        val heading = HEADING_REGEX.find(line)
        val task = if (heading == null) TASK_REGEX.find(line) else null
        val bullet = if (heading == null && task == null) BULLET_REGEX.find(line) else null
        when {
            heading != null -> {
                val markerEnd = lineStart + heading.groupValues[1].length
                spans += MarkdownSpan(SpanStyle(color = palette.muted, fontWeight = FontWeight.Medium), lineStart, markerEnd)
                spans += MarkdownSpan(SpanStyle(color = palette.accent, fontWeight = FontWeight.SemiBold), markerEnd, lineEnd)
            }

            task != null -> {
                spans += MarkdownSpan(
                    SpanStyle(color = palette.accent, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium),
                    lineStart + task.range.first,
                    lineStart + task.range.last + 1,
                )
            }

            bullet != null -> {
                spans += MarkdownSpan(
                    SpanStyle(color = palette.accent, fontWeight = FontWeight.Bold),
                    lineStart + bullet.range.first,
                    lineStart + bullet.range.last + 1,
                )
            }
        }
        lineStart = lineEnd + 1
    }
}

private fun appendInlineSpans(raw: String, bodyStart: Int, palette: MarkdownHighlightPalette, spans: MutableList<MarkdownSpan>) {
    appendRegexSpans(raw, bodyStart, CODE_REGEX, SpanStyle(fontFamily = FontFamily.Monospace, background = palette.codeBackground), spans)
    appendRegexSpans(raw, bodyStart, WIKI_LINK_REGEX, SpanStyle(color = palette.link, textDecoration = TextDecoration.Underline), spans)
    appendRegexSpans(raw, bodyStart, BOLD_REGEX, SpanStyle(fontWeight = FontWeight.Bold), spans)
    appendRegexSpans(raw, bodyStart, ITALIC_REGEX, SpanStyle(fontStyle = FontStyle.Italic), spans)
}

private fun appendRegexSpans(raw: String, startIndex: Int, regex: Regex, style: SpanStyle, spans: MutableList<MarkdownSpan>) {
    for (match in regex.findAll(raw, startIndex)) {
        spans += MarkdownSpan(style, match.range.first, match.range.last + 1)
    }
}

/**
 * State-based [OutputTransformation] highlighting Markdown syntax while caching spans for
 * unchanged text so cursor moves and recompositions avoid re-running regular expressions.
 */
internal class MarkdownOutputTransformation(private val palette: MarkdownHighlightPalette) : OutputTransformation {
    private var lastText: String? = null
    private var lastSpans: List<MarkdownSpan> = emptyList()
    internal var computeCount: Int = 0
        private set

    internal fun spansFor(raw: String): List<MarkdownSpan> {
        if (raw == lastText) return lastSpans
        computeCount++
        val computed = highlightMarkdown(raw, palette)
        lastText = raw
        lastSpans = computed
        return computed
    }

    override fun TextFieldBuffer.transformOutput() {
        val raw = asCharSequence().toString()
        val spans = spansFor(raw)
        for (span in spans) {
            if (span.start < span.end && span.end <= length) {
                addStyle(span.style, span.start, span.end)
            }
        }
    }
}
