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

/** A part of a text that stands on lines of its own.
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

    /** Where its first line begins in the source. Blocks that look the same are equal wherever they stand. */
    var start: Int = 0
        internal set

    /** Where the shown content ends in the source. */
    var end: Int = 0
        internal set

    private var shownPts: IntArray = EMPTY
    private var sourcePts: IntArray = EMPTY

    val mapSize: Int get() = shownPts.size
    fun mapShown(index: Int): Int = shownPts[index]
    fun mapSource(index: Int): Int = sourcePts[index]

    internal fun bounds(start: Int, end: Int) {
        this.start = start
        this.end = end
    }

    internal fun mapped(start: Int, end: Int, shown: IntArray, source: IntArray) {
        this.start = start
        this.end = end
        shownPts = shown
        sourcePts = source
    }

    /** The source offset corresponding to [offset] inside [text]. */
    fun sourceOf(offset: Int): Int {
        val k = lastAtOrBefore(shownPts, offset)
        if (k < 0) return start
        val next = if (k + 1 < sourcePts.size) sourcePts[k + 1] else end
        return minOf(sourcePts[k] + (offset - shownPts[k]), maxOf(sourcePts[k], next))
    }

    /** The offset inside [text] corresponding to source offset [place]. */
    fun shownOf(place: Int): Int {
        val k = lastAtOrBefore(sourcePts, place)
        if (k < 0) return 0
        val next = if (k + 1 < shownPts.size) shownPts[k + 1] else text.length
        return minOf(shownPts[k] + (place - sourcePts[k]), maxOf(shownPts[k], next))
    }

    private companion object {
        val EMPTY = IntArray(0)

        fun lastAtOrBefore(points: IntArray, target: Int): Int {
            var low = 0
            var high = points.size
            while (low < high) {
                val mid = (low + high) ushr 1
                if (points[mid] <= target) low = mid + 1 else high = mid
            }
            return low - 1
        }
    }
}

/** A whole inline span in source coordinates, even when it crosses line breaks. */
internal class InlineSpan(val kind: MarkdownMarkKind, val start: Int, val end: Int, val innerStart: Int, val innerEnd: Int)

/**
 * A text for reading only. The file is never written from it, so what is not known here stays as it is written:
 * tables, HTML and footnotes are plain lines. A link shows its name, and the index of the vault knows the same links.
 */
fun markdown(source: String): List<MarkdownBlock> = MarkdownReader(textLinks(source)).read(source)

// The last group goes up to the very end, whatever stands there: a dot and $ would leave out a separator such as U+2028.
private val HEADING = Regex("""^ {0,3}(#{1,6})[ \t]+([\s\S]*)$""")
private val ITEM = Regex("""^([ \t]*)([-*+]|\d{1,9}[.)])[ \t]+([\s\S]*)$""")
private val CHECK = Regex("""^\[([ xX])](?:[ \t]+([\s\S]*)|)$""")
private val QUOTE = Regex("""^ {0,3}>[ \t]?([\s\S]*)$""")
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

/** What a heading of the first level says, with the signs inside of it. Null for any other line, as the reader of a page sees it. */
internal fun titleOf(line: String): String? =
    HEADING.find(line)?.takeIf { it.groupValues[1].length == 1 }?.let { headingText(it.groupValues[2].trimStart()) }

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

/** Marks and spans are collected only for an editor. */
internal class MarkdownReader(
    found: List<TextLink>,
    private val marks: MutableList<MarkdownMark>? = null,
    private val spans: MutableList<InlineSpan>? = null,
    private val mapped: Boolean = true,
) {
    private val blocks = mutableListOf<MarkdownBlock>()

    /** The block that the next line may go on with, without its runs, and its lines. */
    private var open: MarkdownBlock? = null
    private var begun = 0
    private var ended = 0
    private val lines = mutableListOf<Piece>()

    /** Where the current line begins in the source. */
    private var offset = 0

    /** The links in the order of their first signs, and the first one that no block has had yet. */
    private val links = found.sortedBy { it.whole.first }
    private var next = 0

    /** What closes the block of code, and the sign that has opened it. */
    private var fence: String? = null
    private var opening: MarkdownMark? = null

    /** The indents of the lists around the last item. */
    private val indents = mutableListOf<Int>()

    fun read(source: String, start: Int = 0): List<MarkdownBlock> {
        offset = start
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
            marker != null -> code(line, closes(line, marker))
            line.isBlank() -> close()
            else -> start(line)
        }
    }

    private fun code(line: String, last: Boolean) {
        mark(MarkdownMarkKind.CODE_BLOCK, offset, offset + line.length)
        if (last) {
            val end = offset + line.length
            opening = opening?.of(begun, end)
            mark(MarkdownMarkKind.SIGN, offset, end)?.of(begun, end)
            close()
        } else {
            lines += Piece(line, offset)
        }
    }

    private fun closes(line: String, marker: String) = line.trim().let { it.length >= marker.length && it.all { c -> c == marker[0] } }

    private fun start(line: String) {
        val code = FENCE.find(line)
        if (code != null) {
            indents.clear()
            begin(MarkdownBlock(MarkdownKind.CODE))
            fence = code.groupValues[1]
            mark(MarkdownMarkKind.CODE_BLOCK, offset, offset + line.length)
            opening = mark(MarkdownMarkKind.SIGN, offset, offset + line.length)?.of(offset, offset + line.length)
            return
        }
        val heading = HEADING.find(line)
        if (heading != null) {
            indents.clear()
            val text = heading.groupValues[2].trimStart()
            val level = heading.groupValues[1].length
            val shown = rest(line, text, headingText(text))
            begin(MarkdownBlock(MarkdownKind.HEADING, level = level), shown)
            signed(MarkdownMarkKind.HEADING, line, shown, level)
            val closing = mark(MarkdownMarkKind.SIGN, shown.at + shown.text.length, offset + line.length)
            if (shown.text.isNotBlank()) closing?.of(offset, offset + line.length)
            close()
            return
        }
        if (isRule(line)) {
            indents.clear()
            begin(MarkdownBlock(MarkdownKind.RULE))
            ended = offset + line.trimEnd().length
            mark(MarkdownMarkKind.RULE, offset + line.indent(), ended)?.of(offset, offset + line.length)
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
            val shown = rest(line, quote.groupValues[1])
            lines += shown
            signed(MarkdownMarkKind.QUOTE, line, shown)
            return
        }
        if (open == null) {
            indents.clear()
            begin(MarkdownBlock(MarkdownKind.TEXT))
        }
        // A quote goes on without its sign, too.
        if (open?.kind == MarkdownKind.QUOTE) mark(MarkdownMarkKind.QUOTE, offset + line.indent(), offset + line.length)
        lines += rest(line, line.trimStart(), line.trim())
    }

    /** A line that begins with a sign of its block. */
    private fun signed(kind: MarkdownMarkKind, line: String, shown: Piece, level: Int = 0) {
        val first = offset + line.indent()
        mark(kind, first, offset + line.length, level)
        val sign = mark(MarkdownMarkKind.SIGN, first, shown.at)
        // Of a heading without words the sign is all that there is to see.
        if (kind == MarkdownMarkKind.QUOTE || shown.text.isNotBlank()) sign?.of(offset, offset + line.length)
    }

    private fun String.indent() = indexOfFirst { it != ' ' && it != '\t' }

    private fun mark(kind: MarkdownMarkKind, start: Int, end: Int, level: Int = 0, done: Boolean = false): MarkdownMark? {
        if (marks == null || start >= end) return null
        return MarkdownMark(kind, start, end, level, done).also { marks += it }
    }

    /** The end of the line from some place on. It may be shown without its last signs. */
    private fun rest(line: String, end: String, shown: String = end) = Piece(shown, offset + line.length - end.length)

    private fun begin(line: String, item: MatchResult) {
        val (space, sign, rest) = item.destructured
        val indent = space.sumOf { if (it == '\t') TAB else 1 }
        while (indents.isNotEmpty() && indents.last() > indent) indents.removeAt(indents.lastIndex)
        if (indents.isEmpty() || indents.last() < indent) indents += indent
        val level = (indents.size - 1).coerceAtMost(DEPTH)
        val first = offset + space.length
        if (sign[0].isDigit()) {
            mark(MarkdownMarkKind.NUMBER, first, first + sign.length)
            begin(MarkdownBlock(MarkdownKind.NUMBER, level = level, number = sign), rest(line, rest))
            return
        }
        val bullet = mark(MarkdownMarkKind.BULLET, first, first + sign.length)?.of(first, first + sign.length)
        val check = CHECK.find(rest)
        if (check != null) {
            val done = check.groupValues[1] != " "
            val box = offset + line.length - rest.length
            begin(MarkdownBlock(MarkdownKind.CHECK, level = level, done = done), rest(line, check.groupValues[2]))
            bullet?.of(first, box + BOX)
            mark(MarkdownMarkKind.CHECK, box, box + BOX, done = done)?.of(first, box + BOX)
        } else {
            begin(MarkdownBlock(MarkdownKind.BULLET, level = level), rest(line, rest))
        }
    }

    private fun begin(block: MarkdownBlock, first: Piece? = null) {
        close()
        open = block
        begun = offset
        ended = first?.let { it.at + it.text.length } ?: offset
        if (first != null) lines += first
    }

    private fun close() {
        val block = open ?: return
        val text = lines.joinToString("\n") { it.text }
        val spots = spots()
        measure()
        val map = if (mapped) SourceMap(lines, starts) else null
        val blockEnd = lines.lastOrNull()?.let { it.at + it.text.length } ?: ended
        // Nothing has closed the code, so it goes on until the end.
        opening?.let { if (it.to < blockEnd) it.of(begun, blockEnd) }
        opening = null
        val runs = when {
            text.isEmpty() -> emptyList()

            block.kind == MarkdownKind.CODE -> {
                map?.add(0, text.length)
                listOf(MarkdownRun(text, code = true))
            }

            else -> merged(
                inline(
                    text,
                    MarkdownRun(""),
                    Inside(
                        spots,
                        if (marks == null) null else ::markInside,
                        if (spans == null) null else ::recordSpan,
                        map?.let { it::add },
                    ),
                ),
            )
        }
        open = null
        fence = null
        lines.clear()
        starts.clear()
        if (block.kind == MarkdownKind.CODE && text.isEmpty()) return
        blocks += block.copy(runs = runs).also {
            if (map != null) it.mapped(begun, blockEnd, map.shown(), map.source()) else it.bounds(begun, blockEnd)
        }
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
            spots[places[0]] = Spot(places[0], places[1]..places[2], places[3], MarkdownLink(link.link, link.heading, link.externalTarget))
        }
        return spots
    }

    /** Where every line of the open block begins in its text. */
    private val starts = mutableListOf<Int>()

    private fun measure() {
        while (starts.size < lines.size) starts += starts.lastOrNull()?.let { it + lines[starts.lastIndex].text.length + 1 } ?: 0
    }

    private fun sourcePos(place: Int): Int {
        measure()
        val at = starts.binarySearch(place).let { if (it >= 0) it else -it - 2 }.coerceIn(0, lines.lastIndex)
        return lines[at].at + (place - starts[at])
    }

    private fun recordSpan(kind: MarkdownMarkKind, start: Int, end: Int, innerStart: Int, innerEnd: Int) {
        val dst = spans ?: return
        val srcStart = sourcePos(start)
        val srcEnd = sourcePos(end - 1) + 1
        val srcInnerStart = sourcePos(innerStart)
        val srcInnerEnd = if (innerEnd > innerStart) sourcePos(innerEnd - 1) + 1 else srcInnerStart
        dst += InlineSpan(kind, srcStart, srcEnd, srcInnerStart, srcInnerEnd)
    }

    /** Marks a part of the text of the block in every line of the source that it touches. A sign belongs to [owner]. */
    private fun markInside(kind: MarkdownMarkKind, start: Int, end: Int, owner: IntRange?, spot: Spot?) {
        measure()
        val from = owner?.let { sourcePos(it.first) } ?: 0
        val to = owner?.let { sourcePos(it.last) + 1 } ?: 0
        var at = starts.binarySearch(start).let { if (it >= 0) it else -it - 2 }
        while (at < lines.size && starts[at] < end) {
            val line = lines[at]
            val first = maxOf(start - starts[at], 0)
            val mark = mark(kind, line.at + first, line.at + minOf(end - starts[at], line.text.length))
            if (owner != null) mark?.of(from, to)
            if (mark != null && spot?.link?.webUrl != null) {
                mark.web = spot.link
                mark.labelStart = maxOf(mark.start, sourcePos(spot.name.first))
                mark.labelEnd = minOf(mark.end, sourcePos(spot.name.last) + 1)
            }
            at++
        }
    }

    /** The place in the text of the block. Null for what the page leaves out. */
    private fun within(place: Int): Int? {
        measure()
        val at = lines.binarySearchBy(place) { it.at }.let { if (it >= 0) it else -it - 2 }
        val line = lines.getOrNull(at) ?: return null
        return if (place - line.at < line.text.length) starts[at] + place - line.at else null
    }

    private companion object {
        const val PLACES = 4
        const val TAB = 4
        const val DEPTH = 5

        /** The length of [ ]. */
        const val BOX = 3
    }
}

/** Records piecewise-constant offset deltas between shown block text and source offsets. */
private class SourceMap(private val lines: List<Piece>, private val starts: List<Int>) {
    private val shownPts = mutableListOf<Int>()
    private val sourcePts = mutableListOf<Int>()
    private var lineIdx = 0
    private var shownCount = 0
    private var lastDelta = Int.MIN_VALUE

    fun add(rawStart: Int, length: Int) {
        if (length <= 0 || lines.isEmpty()) return
        var pos = rawStart
        var remaining = length
        while (remaining > 0 && lineIdx < lines.size) {
            while (lineIdx + 1 < lines.size && starts[lineIdx + 1] <= pos) lineIdx++
            val line = lines[lineIdx]
            val offsetInLine = pos - starts[lineIdx]
            val src = line.at + offsetInLine
            record(src)
            if (offsetInLine == line.text.length) {
                shownCount++
                pos++
                remaining--
                lineIdx++
            } else {
                val take = minOf(remaining, line.text.length - offsetInLine)
                shownCount += take
                pos += take
                remaining -= take
            }
        }
    }

    private fun record(src: Int) {
        val delta = src - shownCount
        if (delta != lastDelta) {
            shownPts += shownCount
            sourcePts += src
            lastDelta = delta
        }
    }

    fun shown(): IntArray = shownPts.toIntArray()
    fun source(): IntArray = sourcePts.toIntArray()
}

internal fun merged(runs: List<MarkdownRun>): List<MarkdownRun> {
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

/** What is known about a block besides its text: the links by their places in it, and who wants to hear of the places of the signs. */
private class Inside(
    val links: Map<Int, Spot>,
    private val mark: ((kind: MarkdownMarkKind, start: Int, end: Int, owner: IntRange?, spot: Spot?) -> Unit)?,
    private val span: ((kind: MarkdownMarkKind, start: Int, end: Int, innerStart: Int, innerEnd: Int) -> Unit)?,
    val emit: ((rawStart: Int, length: Int) -> Unit)?,
) {
    fun found(found: Span, start: Int, base: Int) {
        val end = base + found.end
        val innerStart = base + found.start
        val innerEnd = innerStart + found.inner.length
        span?.invoke(found.kind, start, end, innerStart, innerEnd)
        val mark = mark ?: return
        // Signs around nothing but spaces are all that there is to see.
        val owner = (start until end).takeIf { found.inner.isNotBlank() }
        mark(found.kind, start, end, null, if (found.link == null) null else links[start])
        mark(MarkdownMarkKind.SIGN, start, innerStart, owner, null)
        mark(MarkdownMarkKind.SIGN, innerEnd, end, owner, null)
    }

    fun escape(at: Int) {
        mark?.invoke(MarkdownMarkKind.SIGN, at, at + 1, at..at + 1, null)
    }
}

/** The runs inside [text], which all look at least like [style]. An unpaired sign is a letter like any other.
 * The links are known by their places in the block, where the text stands at [base]. */
private fun inline(text: String, style: MarkdownRun, block: Inside, base: Int = 0, depth: Int = 0): List<MarkdownRun> = buildList {
    val plain = StringBuilder()
    val scan = InlineScan(text)
    val emit = block.emit
    var chunkStart = 0
    var chunkLen = 0
    fun flushChunk() {
        if (chunkLen > 0) {
            emit?.invoke(chunkStart, chunkLen)
            chunkLen = 0
        }
    }
    fun flush() {
        flushChunk()
        if (plain.isNotEmpty()) add(style.copy(text = plain.toString()))
        plain.clear()
    }
    var i = 0
    while (i < text.length) {
        val span = if (depth < NESTING) block.links[base + i]?.span(text, base) ?: span(scan, i) else null
        when {
            text[i] == '\\' && i + 1 < text.length && text[i + 1] in ESCAPED -> {
                flushChunk()
                block.escape(base + i)
                emit?.invoke(base + i + 1, 1)
                plain.append(text[i + 1])
                i += 2
            }

            span == null -> {
                // A run of the same sign that pairs with nothing is passed at once.
                val end = if (text[i] in "`*_~") runEnd(text, i) else i + 1
                if (emit != null) {
                    if (chunkLen == 0) chunkStart = base + i
                    chunkLen += end - i
                }
                plain.append(text, i, end)
                i = end
            }

            else -> {
                flush()
                block.found(span, base + i, base)
                if (span.code) {
                    emit?.invoke(base + span.start, span.inner.length)
                    add(style.copy(text = span.inner, code = true))
                } else {
                    addAll(inline(span.inner, span.on(style), block, base + span.start, depth + 1))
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
    val kind get() = when (sign) {
        "**", "__" -> MarkdownMarkKind.STRONG
        "*", "_" -> MarkdownMarkKind.EMPHASIS
        "~~" -> MarkdownMarkKind.STRUCK
        "`" -> MarkdownMarkKind.CODE
        else -> MarkdownMarkKind.LINK
    }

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
    return if (padded) Span(inner.substring(1, inner.length - 1), start + 1, at + size, "`") else Span(inner, start, at + size, "`")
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
