package com.ifyou.axonory.ui.notes

import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.em
import com.ifyou.axonory.notes.bodyStart
import com.ifyou.axonory.presentation.MarkdownMark
import com.ifyou.axonory.presentation.MarkdownMarkKind
import com.ifyou.axonory.presentation.markdownMarks
import com.ifyou.axonory.window.PAGE_LIMIT
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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

private val HEADING_SIZES = listOf(1.5.em, 1.25.em, 1.1.em)

/** The same looks without overlaps. A field takes much longer to lay out with every span that it is given. */
private fun flat(nested: List<MarkdownSpan>): List<MarkdownSpan> {
    val result = mutableListOf<MarkdownSpan>()
    val open = mutableListOf<MarkdownSpan>()
    var at = 0
    fun paint(end: Int) {
        val style = open.lastOrNull()?.style
        if (style != null && end > at) {
            val last = result.lastOrNull()
            if (last?.end == at && last.style == style) {
                result[result.lastIndex] = last.copy(end = end)
            } else {
                result += MarkdownSpan(style, at, end)
            }
        }
        at = maxOf(at, end)
    }
    fun close(until: Int) {
        while (open.isNotEmpty() && open.last().end <= until) {
            paint(open.last().end)
            open.removeAt(open.lastIndex)
        }
    }
    for (span in nested) {
        close(span.start)
        paint(span.start)
        val around = open.lastOrNull()?.style
        open += span.copy(style = (around?.merge(span.style) ?: span.style).bare())
    }
    close(Int.MAX_VALUE)
    return result
}

/** Says nothing that the field does anyway. */
private fun SpanStyle.bare() = copy(
    fontWeight = fontWeight.takeIf { it != FontWeight.Normal },
    fontStyle = fontStyle.takeIf { it != FontStyle.Normal },
    textDecoration = textDecoration.takeIf { it != TextDecoration.None },
)

/** What was found for a text. */
private class Reading(val text: String, val spans: List<MarkdownSpan>) {
    /** The same for the text after an edit, until it is read itself: what stands behind the edit moves with its letters. */
    fun moved(next: String): Reading {
        val shorter = minOf(text.length, next.length)
        var first = 0
        while (first < shorter && text[first] == next[first]) first++
        var tail = 0
        while (tail < shorter - first && text[text.length - tail - 1] == next[next.length - tail - 1]) tail++
        val last = text.length - tail
        val shift = next.length - text.length
        return Reading(
            next,
            spans.mapNotNull {
                val start = if (it.start >= last) it.start + shift else minOf(it.start, first)
                val end = if (it.end >= last && it.end > first) it.end + shift else minOf(it.end, first)
                if (start < end) it.copy(start = start, end = end) else null
            },
        )
    }
}

/**
 * Shows the syntax of Markdown and never changes the text or its offsets. The marks come from the reader that also makes
 * the page, so both agree about what is bold or a link. With [source] the text is a whole file that may have a header.
 *
 * A short text is read between two keys. A longer one keeps its spans while [follow] reads it on another thread.
 */
internal class MarkdownHighlighter(
    palette: MarkdownHighlightPalette,
    private val source: Boolean = false,
    private val reader: CoroutineDispatcher = Dispatchers.Default,
) {
    private var known: Reading? = null
    private var shown: Reading? = null

    /** The text field asks again when a long text has been read. */
    private var turns by mutableIntStateOf(0)

    fun spansFor(raw: String): List<MarkdownSpan> {
        turns
        shown?.let { if (it.text == raw) return it.spans }
        val before = known
        val next = when {
            raw.length <= QUICK -> read(raw).also { known = it }
            before == null -> Reading(raw, emptyList())
            else -> before.moved(raw)
        }
        shown = next
        return next.spans
    }

    suspend fun follow(raw: String) {
        if (raw.length <= QUICK || known?.text == raw) return
        val next = withContext(reader) { read(raw) }
        known = next
        // Most letters change no sign, and then the field has nothing to lay out again.
        if (shown?.text == raw && shown?.spans == next.spans) return
        shown = next
        turns++
    }

    /** A text without a page stays plain here, too, and so does one with more looks than the field can lay out in time. */
    private fun read(raw: String): Reading {
        val spans = if (raw.length > PAGE_LIMIT) emptyList() else highlight(raw)
        return Reading(raw, if (spans.size > MOST) emptyList() else spans)
    }

    fun highlight(raw: String): List<MarkdownSpan> = flat(nested(raw))

    /** In the order of their starts, the outer ones first. */
    private fun nested(raw: String) = buildList {
        val body = if (source) bodyStart(raw) else 0
        if (body > 1) add(MarkdownSpan(header, 0, body))
        var code = 0
        for (mark in markdownMarks(raw, body)) {
            // The ground already tells where code begins and ends.
            if (mark.kind == MarkdownMarkKind.SIGN && mark.end <= code) continue
            if (mark.kind == MarkdownMarkKind.CODE) code = mark.end
            add(MarkdownSpan(style(mark), mark.start, mark.end))
            if (mark.kind == MarkdownMarkKind.CHECK && mark.done) {
                val end = raw.indexOf('\n', mark.end).let { if (it < 0) raw.length else it }
                if (end > mark.end) add(MarkdownSpan(quiet, mark.end, end))
            }
        }
    }

    private val header = SpanStyle(color = palette.frontmatter, fontFamily = FontFamily.Monospace)
    private val quiet = SpanStyle(color = palette.muted)
    private val mono = SpanStyle(fontFamily = FontFamily.Monospace)
    private val item = SpanStyle(color = palette.accent, fontWeight = FontWeight.Bold)
    private val check = SpanStyle(color = palette.accent, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium)
    private val strong = SpanStyle(fontWeight = FontWeight.Bold)
    private val emphasis = SpanStyle(fontStyle = FontStyle.Italic)
    private val struck = SpanStyle(textDecoration = TextDecoration.LineThrough)
    private val code = mono.copy(background = palette.codeBackground)
    private val link = SpanStyle(color = palette.link, textDecoration = TextDecoration.Underline)

    /** The signs step back behind the text that they change. */
    private val sign = SpanStyle(
        color = palette.muted,
        fontWeight = FontWeight.Normal,
        fontStyle = FontStyle.Normal,
        textDecoration = TextDecoration.None,
    )

    /** The sign grows with its heading. The lines keep their height, so nothing jumps while a heading is typed. */
    private val headings = HEADING_SIZES.map { strong.copy(fontSize = it) }

    private fun style(mark: MarkdownMark) = when (mark.kind) {
        MarkdownMarkKind.HEADING -> headings.getOrElse(mark.level - 1) { strong }
        MarkdownMarkKind.QUOTE, MarkdownMarkKind.RULE -> quiet
        MarkdownMarkKind.CODE_BLOCK -> mono
        MarkdownMarkKind.BULLET, MarkdownMarkKind.NUMBER -> item
        MarkdownMarkKind.CHECK -> check
        MarkdownMarkKind.LINK -> link
        MarkdownMarkKind.STRONG -> strong
        MarkdownMarkKind.EMPHASIS -> emphasis
        MarkdownMarkKind.STRUCK -> struck
        MarkdownMarkKind.CODE -> code
        MarkdownMarkKind.SIGN -> sign
    }

    companion object {
        /** Up to here a text is read at once. */
        const val QUICK = 10_000

        /** With every key Android goes through all the spans of the field, so the time grows faster than their number. */
        const val MOST = 2_000
    }
}

/** Shows the syntax in the field. The caret and a redrawn screen find the spans ready. */
internal class MarkdownOutputTransformation(
    private val palette: MarkdownHighlightPalette,
    private val highlighter: MarkdownHighlighter = MarkdownHighlighter(palette),
    private val findMatches: List<IntRange> = emptyList(),
    private val activeMatch: IntRange? = null,
) : OutputTransformation {
    override fun TextFieldBuffer.transformOutput() {
        for (span in highlighter.spansFor(asCharSequence().toString())) {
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
