package com.ifyou.axonory.ui.notes

import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.em
import com.ifyou.axonory.notes.bodyStart
import com.ifyou.axonory.presentation.MarkdownMark
import com.ifyou.axonory.presentation.MarkdownMarkKind
import com.ifyou.axonory.presentation.markdownMarks
import com.ifyou.axonory.views.MarkdownLink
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

/** What stands for the signs that are out of the way, and what lies behind the text. */
internal enum class LiveKind { DOT, OPEN, DONE, RULE, PLATE, BAR }

internal data class LivePart(val kind: LiveKind, val start: Int, val end: Int)

/** How a text looks at one place of the cursor. */
internal class MarkdownLooks(val spans: List<MarkdownSpan>, val parts: List<LivePart>) {
    companion object {
        val PLAIN = MarkdownLooks(emptyList(), emptyList())
    }
}

/** How a sign looks until [end], and what is drawn there, while no selection touches the text from [from] until [to]. */
private data class Aside(val style: SpanStyle, val end: Int, val from: Int, val to: Int, val kind: LiveKind? = null) {
    fun touched(places: List<TextRange>) = places.any { it.max >= from && it.min <= to }
}

/** A part of the source with its look. Null looks like the text around it. */
private data class Piece(val style: SpanStyle?, val start: Int, val end: Int, val aside: Aside? = null)

/** What was found for a text, wherever the cursor is. Pieces stand in the order of their starts, the outer ones first. */
private class Reading(val text: String, val pieces: List<Piece>, val grounds: List<LivePart>, val links: List<MarkdownMark> = emptyList()) {
    private var last: Pair<List<Int>, MarkdownLooks>? = null

    /** The same looks as before unless other signs come back. */
    fun looks(places: List<TextRange>): MarkdownLooks {
        val back = pieces.indices.filter { pieces[it].aside?.touched(places) == true }
        last?.let { if (it.first == back) return it.second }
        val parts = grounds.toMutableList()
        val nested = pieces.mapNotNull {
            val aside = it.aside
            if (aside == null || aside.touched(places)) {
                it.style?.let { style -> MarkdownSpan(style, it.start, it.end) }
            } else {
                if (aside.kind != null) parts += LivePart(aside.kind, it.start, aside.end)
                MarkdownSpan(aside.style, it.start, aside.end)
            }
        }
        return MarkdownLooks(flat(nested), parts).also { last = back to it }
    }

    /** The same for the text after an edit, until it is read itself: what stands behind the edit moves with its letters. */
    fun moved(next: String): Reading {
        val shorter = minOf(text.length, next.length)
        var first = 0
        while (first < shorter && text[first] == next[first]) first++
        var tail = 0
        while (tail < shorter - first && text[text.length - tail - 1] == next[next.length - tail - 1]) tail++
        val last = text.length - tail
        val shift = next.length - text.length
        fun start(place: Int) = if (place >= last) place + shift else minOf(place, first)
        fun end(place: Int) = if (place >= last && place > first) place + shift else minOf(place, first)
        return Reading(
            next,
            pieces.mapNotNull {
                val aside = it.aside?.run { copy(end = end(end), from = start(from), to = end(to)) }
                it.copy(start = start(it.start), end = end(it.end), aside = aside).takeIf { piece -> piece.start < piece.end }
            },
            grounds.mapNotNull { it.copy(start = start(it.start), end = end(it.end)).takeIf { part -> part.start < part.end } },
        )
    }

    fun same(other: Reading) = pieces == other.pieces && grounds == other.grounds
}

/**
 * Shows the syntax of Markdown and never changes the text or its offsets. The marks come from the reader that also makes
 * the page, so both agree about what is bold or a link. The signs take no room until the cursor comes to their words.
 * With [source] the text is a whole file: it may have a header, and all of its signs stay.
 *
 * A short text is read between two keys. A longer one keeps its looks while [follow] reads it on another thread.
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

    /** The looks of the text while the cursor or something else that must be seen is at [places]. */
    fun looksFor(raw: String, places: List<TextRange>): MarkdownLooks {
        turns
        shown?.let { if (it.text == raw) return it.looks(places) }
        val before = known
        val next = when {
            raw.length <= QUICK -> read(raw).also { known = it }
            before == null -> Reading(raw, emptyList(), emptyList())
            else -> before.moved(raw)
        }
        shown = next
        return next.looks(places)
    }

    fun webAt(raw: String, offset: Int, selection: TextRange?): MarkdownLink? {
        val reading = known?.takeIf { it.text == raw } ?: return null
        return reading.links.firstOrNull {
            offset in it.labelStart until it.labelEnd && (selection == null || selection.max < it.webStart || selection.min > it.webEnd)
        }?.web
    }

    suspend fun follow(raw: String) {
        if (raw.length <= QUICK || known?.text == raw) return
        val next = withContext(reader) { read(raw) }
        known = next
        // Most letters change no sign, and then the field has nothing to lay out again.
        val before = shown
        if (before?.text == raw && before.same(next)) return
        shown = next
        turns++
    }

    /**
     * A text without a page stays plain here, too, and so does one with more looks than the field can lay out in time.
     * Code has two looks more without its signs, so the signs of a text in between just stay.
     */
    private fun read(raw: String): Reading {
        if (raw.length > PAGE_LIMIT) return Reading(raw, emptyList(), emptyList())
        val live = pieces(raw)
        if (live.looks(emptyList()).spans.size <= MOST) return live
        val still = Reading(raw, live.pieces.mapNotNull { if (it.style == null) null else it.copy(aside = null) }, live.grounds)
        return if (still.looks(emptyList()).spans.size <= MOST) still else Reading(raw, emptyList(), emptyList())
    }

    private fun pieces(raw: String): Reading {
        val pieces = mutableListOf<Piece>()
        val grounds = mutableListOf<LivePart>()
        val links = mutableListOf<MarkdownMark>()
        val body = if (source) bodyStart(raw) else 0
        if (body > 1) pieces += Piece(header, 0, body)
        var code = 0
        var block = 0
        for (mark in markdownMarks(raw, body)) {
            val sign = mark.kind == MarkdownMarkKind.SIGN
            if (mark.kind == MarkdownMarkKind.CODE) code = mark.end
            if (mark.kind == MarkdownMarkKind.CODE_BLOCK) block = mark.end
            val fence = sign && mark.end <= block
            // The ground already tells where code begins and ends.
            val look = if (sign && mark.end <= code) null else style(mark)
            val aside = if (mark.hides && !source) aside(mark, fence) else null
            if (look != null || aside != null) pieces += Piece(look, mark.start, mark.end, aside)
            if (source) continue
            if (mark.web != null) links += mark
            ground(mark, fence)?.let { grounds += it }
            if (mark.kind == MarkdownMarkKind.CHECK && mark.done) quiet(raw, mark.end)?.let { pieces += it }
        }
        return Reading(raw, pieces, grounds, links)
    }

    private fun ground(mark: MarkdownMark, fence: Boolean) = when {
        fence && mark.from == mark.start -> LivePart(LiveKind.PLATE, mark.from, mark.to)
        mark.kind == MarkdownMarkKind.QUOTE -> LivePart(LiveKind.BAR, mark.start, mark.end)
        else -> null
    }

    private fun quiet(raw: String, start: Int): Piece? {
        val end = raw.indexOf('\n', start).let { if (it < 0) raw.length else it }
        return if (end > start) Piece(quiet, start, end) else null
    }

    private fun aside(mark: MarkdownMark, fence: Boolean) = when (mark.kind) {
        // The room between a dash and its box is a part of the sign.
        MarkdownMarkKind.BULLET if mark.to > mark.end -> Aside(gone, mark.to - BOX, mark.from, mark.to)

        MarkdownMarkKind.BULLET -> Aside(clear, mark.end, mark.from, mark.to, LiveKind.DOT)

        MarkdownMarkKind.CHECK -> Aside(box, mark.end, mark.from, mark.to, if (mark.done) LiveKind.DONE else LiveKind.OPEN)

        MarkdownMarkKind.RULE -> Aside(clear, mark.end, mark.from, mark.to, LiveKind.RULE)

        else -> Aside(if (fence) clear else gone, mark.end, mark.from, mark.to)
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

    /** Sizes of zero are no sizes for every Android, but nobody sees a thousandth of a letter. */
    private val gone = sign.copy(color = Color.Transparent, fontSize = 0.001.em)
    private val clear = sign.copy(color = Color.Transparent)

    /** The box is narrower than the brackets that it stands for. */
    private val box = clear.copy(fontFamily = FontFamily.Monospace, letterSpacing = (-0.17).em)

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

        /** The length of [ ]. */
        private const val BOX = 3
    }
}

/** Shows the syntax in the field. The caret and a redrawn screen find the looks ready. */
internal class MarkdownOutputTransformation(
    private val palette: MarkdownHighlightPalette,
    private val highlighter: MarkdownHighlighter = MarkdownHighlighter(palette),
    private val findMatches: List<IntRange> = emptyList(),
    private val activeMatch: IntRange? = null,
    /** The keyboard is in the text. Without it the cursor brings no sign back. */
    private val focused: () -> Boolean = { true },
) : OutputTransformation {
    /** What is drawn for the signs of the text and behind it. The word that a search stands at is always seen. */
    fun looks(raw: String, selection: TextRange): MarkdownLooks = highlighter.looksFor(
        raw,
        listOfNotNull(selection.takeIf { focused() }, activeMatch?.let { TextRange(it.first, it.last + 1) }),
    )

    override fun TextFieldBuffer.transformOutput() {
        for (span in looks(asCharSequence().toString(), originalSelection).spans) {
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
