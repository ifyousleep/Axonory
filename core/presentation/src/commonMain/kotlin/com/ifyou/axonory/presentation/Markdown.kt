package com.ifyou.axonory.presentation

import com.ifyou.axonory.notes.TextLink
import com.ifyou.axonory.notes.textLinks
import com.ifyou.axonory.views.MarkdownLink

enum class MarkdownKind { TEXT, HEADING, BULLET, NUMBER, CHECK, QUOTE, CODE, RULE }

/** Letters that look the same. */
data class MarkdownRun(
    val text: String,
    val strong: Boolean = false,
    val emphasis: Boolean = false,
    val struck: Boolean = false,
    val code: Boolean = false,
    val link: MarkdownLink? = null,
) {
    val isLink: Boolean get() = link != null

    internal fun sameStyle(other: MarkdownRun): Boolean = strong == other.strong &&
        emphasis == other.emphasis &&
        struck == other.struck &&
        code == other.code &&
        link == other.link
}

/**
 * A part of a text that stands on lines of its own.
 * [level] is the rank of a heading from 1 to 6, or how deep an item of a list lies, from 0.
 * [number] is what stands before an item of a numbered list, and [done] belongs to a check.
 */
data class MarkdownBlock(
    val kind: MarkdownKind,
    val runs: List<MarkdownRun> = emptyList(),
    val level: Int = 0,
    val number: String = "",
    val done: Boolean = false,
) {
    val text get() = runs.joinToString("") { it.text }
}

/**
 * A text for reading only. The file is never written from it, so what is not known here stays as it is written:
 * tables, HTML and footnotes are plain lines. A link shows its name, and the index of the vault knows the same links.
 */
fun markdown(source: String): List<MarkdownBlock> = MarkdownReader(textLinks(source)).read(source)

private val HEADING = Regex("""^ {0,3}(#{1,6})[ \t]+(.*)$""")
private val ITEM = Regex("""^([ \t]*)([-*+]|\d{1,9}[.)])[ \t]+(.*)$""")
private val CHECK = Regex("""^\[([ xX])](?:[ \t]+(.*)|)$""")
private val QUOTE = Regex("""^ {0,3}>[ \t]?(.*)$""")
private val FENCE = Regex("""^[ \t]*(`{3,}|~{3,})([^`]*)$""")

/** Three equal signs or more, and nothing else but spaces. */
private fun isRule(line: String): Boolean {
    val signs = line.filterNot { it == ' ' || it == '\t' }
    return signs.length > 2 && signs[0] in "-*_" && signs.all { it == signs[0] }
}

/** The signs that close a heading are not a part of it. */
private fun headingText(raw: String): String {
    val text = raw.trim()
    val bare = text.trimEnd('#')
    return if (bare.isEmpty() || bare.last().isWhitespace()) bare.trimEnd() else text
}

/** A line of a block, and where it begins in the source. */
private class Piece(val text: String, val at: Int)

/** A link by its places in the text of a block. */
private class Spot(val first: Int, val name: IntRange, val last: Int, val link: MarkdownLink) {
    /** Null when the pair of signs around the text ends inside the link. */
    fun span(text: String, base: Int) = if (last - base >= text.length) {
        null
    } else {
        Span(text.substring(name.first - base, name.last + 1 - base), name.first - base, last + 1 - base, link = link)
    }
}

private class MarkdownReader(found: List<TextLink>) {
    private val blocks = mutableListOf<MarkdownBlock>()

    /** The block that the next line may go on with, without its runs, and its lines. */
    private var open: MarkdownBlock? = null
    private val lines = mutableListOf<Piece>()

    /** Where the current line begins in the source. */
    private var offset = 0

    /** The links in the order of their first signs, and the first one that no block has had yet. */
    private val links = found.sortedBy { it.whole.first }
    private var next = 0

    /** What closes the block of code. */
    private var fence: String? = null

    /** The indents of the lists around the last item. */
    private val indents = mutableListOf<Int>()

    fun read(source: String): List<MarkdownBlock> {
        while (offset <= source.length) {
            val end = source.indexOf('\n', offset).let { if (it < 0) source.length else it }
            line(source.substring(offset, end).removeSuffix("\r"))
            offset = end + 1
        }
        close()
        return blocks
    }

    private fun line(line: String) {
        val marker = fence
        when {
            marker != null -> if (closes(line, marker)) close() else lines += Piece(line, offset)
            line.isBlank() -> close()
            else -> start(line)
        }
    }

    private fun closes(line: String, marker: String) = line.trim().let { it.length >= marker.length && it.all { c -> c == marker[0] } }

    private fun start(line: String) {
        val code = FENCE.find(line)
        if (code != null) {
            indents.clear()
            begin(MarkdownBlock(MarkdownKind.CODE))
            fence = code.groupValues[1]
            return
        }
        val heading = HEADING.find(line)
        if (heading != null) {
            indents.clear()
            val text = heading.groupValues[2].trimStart()
            begin(MarkdownBlock(MarkdownKind.HEADING, level = heading.groupValues[1].length), rest(line, text, headingText(text)))
            close()
            return
        }
        if (isRule(line)) {
            indents.clear()
            begin(MarkdownBlock(MarkdownKind.RULE))
            close()
            return
        }
        val item = ITEM.find(line)
        if (item != null) {
            begin(line, item)
            return
        }
        val quote = QUOTE.find(line)
        if (quote != null) {
            indents.clear()
            if (open?.kind != MarkdownKind.QUOTE) begin(MarkdownBlock(MarkdownKind.QUOTE))
            lines += rest(line, quote.groupValues[1])
            return
        }
        if (open == null) {
            indents.clear()
            begin(MarkdownBlock(MarkdownKind.TEXT))
        }
        lines += rest(line, line.trimStart(), line.trim())
    }

    /** The end of the line from some place on. It may be shown without its last signs. */
    private fun rest(line: String, end: String, shown: String = end) = Piece(shown, offset + line.length - end.length)

    private fun begin(line: String, item: MatchResult) {
        val (space, sign, rest) = item.destructured
        val indent = space.sumOf { if (it == '\t') TAB else 1 }
        while (indents.isNotEmpty() && indents.last() > indent) indents.removeAt(indents.lastIndex)
        if (indents.isEmpty() || indents.last() < indent) indents += indent
        val level = (indents.size - 1).coerceAtMost(DEPTH)
        if (sign[0].isDigit()) {
            begin(MarkdownBlock(MarkdownKind.NUMBER, level = level, number = sign), rest(line, rest))
            return
        }
        val check = CHECK.find(rest)
        if (check != null) {
            begin(MarkdownBlock(MarkdownKind.CHECK, level = level, done = check.groupValues[1] != " "), rest(line, check.groupValues[2]))
        } else {
            begin(MarkdownBlock(MarkdownKind.BULLET, level = level), rest(line, rest))
        }
    }

    private fun begin(block: MarkdownBlock, first: Piece? = null) {
        close()
        open = block
        if (first != null) lines += first
    }

    private fun close() {
        val block = open ?: return
        val text = lines.joinToString("\n") { it.text }
        val spots = spots()
        open = null
        fence = null
        lines.clear()
        starts.clear()
        if (block.kind == MarkdownKind.CODE && text.isEmpty()) return
        val runs = when {
            text.isEmpty() -> emptyList()
            block.kind == MarkdownKind.CODE -> listOf(MarkdownRun(text, code = true))
            else -> merged(inline(text, MarkdownRun(""), spots))
        }
        blocks += block.copy(runs = runs)
    }

    /** The links of the open block by their first sign. What the page leaves out, such as the mark of a quote, may break one. */
    private fun spots(): Map<Int, Spot> {
        val end = lines.lastOrNull()?.let { it.at + it.text.length } ?: return emptyMap()
        while (next < links.size && links[next].whole.first < lines.first().at) next++
        val spots = mutableMapOf<Int, Spot>()
        while (next < links.size && links[next].whole.first < end) {
            val link = links[next++]
            val places = with(link) { listOf(whole.first, name.first, name.last, whole.last) }.mapNotNull(::within)
            if (places.size < PLACES) continue
            spots[places[0]] = Spot(places[0], places[1]..places[2], places[3], MarkdownLink(link.link, link.heading))
        }
        return spots
    }

    /** Where every line of the open block begins in its text. */
    private val starts = mutableListOf<Int>()

    /** The place in the text of the block. Null for what the page leaves out. */
    private fun within(place: Int): Int? {
        while (starts.size < lines.size) starts += starts.lastOrNull()?.let { it + lines[starts.lastIndex].text.length + 1 } ?: 0
        val at = lines.binarySearchBy(place) { it.at }.let { if (it >= 0) it else -it - 2 }
        val line = lines.getOrNull(at) ?: return null
        return if (place - line.at < line.text.length) starts[at] + place - line.at else null
    }

    private companion object {
        const val PLACES = 4
        const val TAB = 4
        const val DEPTH = 5
    }
}

private fun merged(runs: List<MarkdownRun>): List<MarkdownRun> {
    if (runs.isEmpty()) return emptyList()
    return buildList {
        var current = runs.first()
        val text = StringBuilder(current.text)
        for (i in 1 until runs.size) {
            val run = runs[i]
            if (current.sameStyle(run)) {
                text.append(run.text)
            } else {
                add(current.copy(text = text.toString()))
                current = run
                text.clear()
                text.append(run.text)
            }
        }
        add(current.copy(text = text.toString()))
    }
}

private const val ESCAPED = "\\`*_{}[]()#+-.!|~>"
private const val NESTING = 8
private val SIGNS = listOf("**", "__", "~~", "*", "_")

/** Per-pass index keeping backtick runs linear on unclosed inputs. */
private class InlineScan(val text: String) {
    val failedSigns = mutableSetOf<String>()
    private var backticks: Map<Int, List<Int>>? = null

    fun nextBacktickRun(from: Int, size: Int): Int? {
        val runs = (backticks ?: indexBackticks().also { backticks = it })[size] ?: return null
        val index = runs.binarySearch(from)
        val hit = if (index >= 0) index else -index - 1
        return runs.getOrNull(hit)
    }

    private fun indexBackticks(): Map<Int, List<Int>> {
        val map = mutableMapOf<Int, MutableList<Int>>()
        var at = text.indexOf('`')
        while (at >= 0) {
            val end = runEnd(text, at)
            map.getOrPut(end - at) { mutableListOf() } += at
            at = text.indexOf('`', end)
        }
        return map
    }
}

/** The runs inside [text], which all look at least like [style]. An unpaired sign is a letter like any other.
 * The links are known by their places in the block, where the text stands at [base]. */
private fun inline(text: String, style: MarkdownRun, links: Map<Int, Spot>, base: Int = 0, depth: Int = 0): List<MarkdownRun> = buildList {
    val plain = StringBuilder()
    val scan = InlineScan(text)
    fun flush() {
        if (plain.isNotEmpty()) add(style.copy(text = plain.toString()))
        plain.clear()
    }
    var i = 0
    while (i < text.length) {
        val span = if (depth < NESTING) links[base + i]?.span(text, base) ?: span(scan, i) else null
        when {
            text[i] == '\\' && i + 1 < text.length && text[i + 1] in ESCAPED -> {
                plain.append(text[i + 1])
                i += 2
            }

            span == null -> {
                // A run of the same sign that pairs with nothing is passed at once.
                val end = if (text[i] in "`*_~") runEnd(text, i) else i + 1
                plain.append(text, i, end)
                i = end
            }

            else -> {
                flush()
                if (span.code) {
                    add(style.copy(text = span.inner, code = true))
                } else {
                    addAll(inline(span.inner, span.on(style), links, base + span.start, depth + 1))
                }
                i = span.end
            }
        }
    }
    flush()
}

/** What a pair of signs holds, where it stands, and where the text goes on. */
private class Span(val inner: String, val start: Int, val end: Int, val sign: String = "", val link: MarkdownLink? = null) {
    val code get() = sign == "`"
    fun on(style: MarkdownRun) = when (sign) {
        "**", "__" -> style.copy(strong = true)

        "*", "_" -> style.copy(emphasis = true)

        "~~" -> style.copy(struck = true)

        // A picture inside a link leads where the link does.
        else -> style.copy(link = style.link ?: link)
    }
}

private fun runEnd(text: String, start: Int): Int {
    var end = start
    while (end < text.length && text[end] == text[start]) end++
    return end
}

private fun span(scan: InlineScan, i: Int): Span? = when (scan.text[i]) {
    '`' -> codeSpan(scan, i)

    '*', '_', '~' -> SIGNS.firstNotNullOfOrNull { sign ->
        if (sign !in scan.failedSigns && scan.text.startsWith(sign, i)) signSpan(scan, i, sign) else null
    }

    else -> null
}

private fun codeSpan(scan: InlineScan, i: Int): Span? {
    val text = scan.text
    val start = runEnd(text, i)
    val size = start - i
    val at = scan.nextBacktickRun(start, size) ?: return null
    val inner = text.substring(start, at)
    val padded = inner.length > 2 && inner.first() == ' ' && inner.last() == ' ' && inner.isNotBlank()
    return Span(if (padded) inner.substring(1, inner.length - 1) else inner, start, at + size, "`")
}

private fun signSpan(scan: InlineScan, i: Int, sign: String): Span? {
    val text = scan.text
    val start = i + sign.length
    // The whole run opens at a letter, so that a line of equal signs is no pair.
    val letters = runEnd(text, i)
    if (letters >= text.length || text[letters].isWhitespace()) return null
    val word = sign[0] == '_'
    if (word && i > 0 && text[i - 1].isLetterOrDigit()) return null
    var at = letters
    while (at < text.length) {
        when {
            text[at] == '\\' -> at += 2

            text[at] == '`' -> at = codeSpan(scan, at)?.end ?: runEnd(text, at)

            text[at] == sign[0] -> {
                val end = runEnd(text, at)
                val closing = closingMatch(text, at, end, start, sign, word)
                if (closing != null) return Span(text.substring(start, closing), start, end, sign)
                at = end
            }

            else -> at++
        }
    }
    scan.failedSigns += sign
    return null
}

private fun closingMatch(text: String, at: Int, end: Int, start: Int, sign: String, word: Boolean): Int? {
    // A longer run closes the inner pair first, so the outer one takes its end.
    val fits = if (sign.length == 1) (end - at) % 2 == 1 else end - at >= 2
    val closing = end - sign.length
    val apart = !word || end == text.length || !text[end].isLetterOrDigit()
    val holds = closing > start && !text[at - 1].isWhitespace()
    return if (fits && holds && apart) closing else null
}
