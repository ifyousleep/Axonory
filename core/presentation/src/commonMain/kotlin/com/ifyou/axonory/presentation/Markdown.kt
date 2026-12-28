package com.ifyou.axonory.presentation

enum class MarkdownKind { TEXT, HEADING, BULLET, NUMBER, CHECK, QUOTE, CODE, RULE }

/** Target of a link kept for navigation once the reader opens links. */
sealed interface MarkdownLink {
    data class Wiki(val target: String) : MarkdownLink
    data class External(val url: String) : MarkdownLink
}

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
 * tables, HTML and footnotes are plain lines. A link shows its name and keeps its target.
 */
fun markdown(source: String): List<MarkdownBlock> = MarkdownReader().read(source)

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

private class MarkdownReader {
    private val blocks = mutableListOf<MarkdownBlock>()

    /** The block that the next line may go on with, without its runs, and its lines. */
    private var open: MarkdownBlock? = null
    private val lines = mutableListOf<String>()

    /** What closes the block of code. */
    private var fence: String? = null

    /** The indents of the lists around the last item. */
    private val indents = mutableListOf<Int>()

    fun read(source: String): List<MarkdownBlock> {
        source.lineSequence().forEach { line(it.removeSuffix("\r")) }
        close()
        return blocks
    }

    private fun line(line: String) {
        val marker = fence
        when {
            marker != null -> if (closes(line, marker)) close() else lines += line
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
            begin(MarkdownBlock(MarkdownKind.HEADING, level = heading.groupValues[1].length), headingText(heading.groupValues[2]))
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
            begin(item)
            return
        }
        val quote = QUOTE.find(line)
        if (quote != null) {
            indents.clear()
            if (open?.kind != MarkdownKind.QUOTE) begin(MarkdownBlock(MarkdownKind.QUOTE))
            lines += quote.groupValues[1]
            return
        }
        if (open == null) {
            indents.clear()
            begin(MarkdownBlock(MarkdownKind.TEXT))
        }
        lines += line.trim()
    }

    private fun begin(item: MatchResult) {
        val (space, sign, rest) = item.destructured
        val indent = space.sumOf { if (it == '\t') TAB else 1 }
        while (indents.isNotEmpty() && indents.last() > indent) indents.removeAt(indents.lastIndex)
        if (indents.isEmpty() || indents.last() < indent) indents += indent
        val level = (indents.size - 1).coerceAtMost(DEPTH)
        if (sign[0].isDigit()) {
            begin(MarkdownBlock(MarkdownKind.NUMBER, level = level, number = sign), rest)
            return
        }
        val check = CHECK.find(rest)
        if (check != null) {
            begin(MarkdownBlock(MarkdownKind.CHECK, level = level, done = check.groupValues[1] != " "), check.groupValues[2])
        } else {
            begin(MarkdownBlock(MarkdownKind.BULLET, level = level), rest)
        }
    }

    private fun begin(block: MarkdownBlock, first: String? = null) {
        close()
        open = block
        if (first != null) lines += first
    }

    private fun close() {
        val block = open ?: return
        val text = lines.joinToString("\n")
        open = null
        fence = null
        lines.clear()
        if (block.kind == MarkdownKind.CODE && text.isEmpty()) return
        val runs = when {
            text.isEmpty() -> emptyList()
            block.kind == MarkdownKind.CODE -> listOf(MarkdownRun(text, code = true))
            else -> merged(inline(text, MarkdownRun("")))
        }
        blocks += block.copy(runs = runs)
    }

    private companion object {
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
private val WIKI = Regex("""\[\[([^\[\]|\n]+)(?:\|([^\[\]\n]+))?]]""")
private val EMPTY_INTS = IntArray(0)

private fun isDestinationBreak(ch: Char): Boolean = ch == ' ' || ch == '\t' || ch == '\n'

/** Per-pass index keeping backtick runs and balanced link parentheses linear on unclosed inputs. */
private class InlineScan(val text: String) {
    val failedSigns = mutableSetOf<String>()
    private var backticks: Map<Int, List<Int>>? = null
    private var tokenStart = 0
    private var tokenEnd = 0
    private var closeParen = EMPTY_INTS
    private var topOpen = -1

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

    fun parseDestination(openParen: Int): Pair<String, Int>? {
        if (openParen !in tokenStart until tokenEnd) indexToken(openParen)
        val close = closeParen[openParen - tokenStart]
        if (close >= 0) return text.substring(openParen + 1, close) to (close + 1)
        val boundary = text.getOrNull(tokenEnd)
        return if (openParen == topOpen && (boundary == ' ' || boundary == '\t')) {
            parseTitledEnd(text, openParen + 1, tokenEnd)
        } else {
            null
        }
    }

    private fun indexToken(start: Int) {
        var end = start
        while (end < text.length && !isDestinationBreak(text[end])) end++
        val length = end - start
        val close = IntArray(length) { -1 }
        val stack = IntArray(length)
        var top = 0
        for (offset in 0 until length) {
            when (text[start + offset]) {
                '(' -> stack[top++] = offset

                ')' -> if (top > 0) {
                    close[stack[--top]] = start + offset
                }
            }
        }
        tokenStart = start
        tokenEnd = end
        closeParen = close
        topOpen = if (top > 0) start + stack[top - 1] else -1
    }
}

/** The runs inside [text], which all look at least like [style]. An unpaired sign is a letter like any other. */
private fun inline(text: String, style: MarkdownRun, depth: Int = 0): List<MarkdownRun> = buildList {
    val plain = StringBuilder()
    val scan = InlineScan(text)
    fun flush() {
        if (plain.isNotEmpty()) add(style.copy(text = plain.toString()))
        plain.clear()
    }
    var i = 0
    while (i < text.length) {
        val span = if (depth < NESTING) span(scan, i) else null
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
                emitSpan(span, style, depth)
                i = span.end
            }
        }
    }
    flush()
}

private fun MutableList<MarkdownRun>.emitSpan(span: Span, style: MarkdownRun, depth: Int) {
    when {
        span.image -> if (span.inner.isNotEmpty()) add(style.copy(text = span.inner))
        span.code -> add(style.copy(text = span.inner, code = true))
        else -> addAll(inline(span.inner, span.on(style), depth + 1))
    }
}

/** What a pair of signs holds, and where the text goes on. */
private class Span(val inner: String, val end: Int, val sign: String = "", val link: MarkdownLink? = null, val image: Boolean = false) {
    val code get() = sign == "`"
    fun on(style: MarkdownRun) = when (sign) {
        "**", "__" -> style.copy(strong = true)
        "*", "_" -> style.copy(emphasis = true)
        "~~" -> style.copy(struck = true)
        LINKED -> style.copy(link = link)
        else -> style
    }
}

private const val LINKED = "["

private fun runEnd(text: String, start: Int): Int {
    var end = start
    while (end < text.length && text[end] == text[start]) end++
    return end
}

private fun span(scan: InlineScan, i: Int): Span? = when (scan.text[i]) {
    '`' -> codeSpan(scan, i)

    '[' -> wikiSpan(scan.text, i, image = false) ?: markdownLink(scan, i, image = false)

    '!' -> if (scan.text.getOrNull(i + 1) == '[') {
        wikiSpan(scan.text, i + 1, image = true) ?: markdownLink(scan, i + 1, image = true)
    } else {
        null
    }

    '*', '_', '~' -> SIGNS.firstNotNullOfOrNull { sign ->
        if (sign !in scan.failedSigns && scan.text.startsWith(sign, i)) signSpan(scan, i, sign) else null
    }

    else -> null
}

private fun wikiSpan(text: String, start: Int, image: Boolean): Span? {
    val match = WIKI.matchAt(text, start) ?: return null
    val target = match.groupValues[1].trim()
    val label = match.groupValues[2].ifEmpty { target }.trim()
    val end = match.range.last + 1
    return if (image) Span(label, end, image = true) else Span(label, end, LINKED, MarkdownLink.Wiki(target))
}

private fun markdownLink(scan: InlineScan, start: Int, image: Boolean): Span? {
    val text = scan.text
    val closeBracket = findLabelEnd(text, start) ?: return null
    if (!image && closeBracket == start + 1) return null
    if (text.getOrNull(closeBracket + 1) != '(') return null
    val (url, end) = scan.parseDestination(closeBracket + 1) ?: return null
    val label = text.substring(start + 1, closeBracket)
    return if (image) {
        Span(label.ifEmpty { url }, end, image = true)
    } else {
        Span(label, end, LINKED, MarkdownLink.External(url))
    }
}

private fun findLabelEnd(text: String, start: Int): Int? {
    var i = start + 1
    while (i < text.length) {
        when (text[i]) {
            ']' -> return i
            '\n', '[' -> return null
            else -> i++
        }
    }
    return null
}

private fun parseTitledEnd(text: String, urlStart: Int, urlEnd: Int): Pair<String, Int>? {
    var k = urlEnd
    while (k < text.length && (text[k] == ' ' || text[k] == '\t')) k++
    if (text.getOrNull(k) != '"') return null
    k++
    while (k < text.length && text[k] != '"' && text[k] != '\n') k++
    if (text.getOrNull(k) != '"') return null
    k++
    while (k < text.length && (text[k] == ' ' || text[k] == '\t')) k++
    if (text.getOrNull(k) != ')') return null
    return text.substring(urlStart, urlEnd) to (k + 1)
}

private fun codeSpan(scan: InlineScan, i: Int): Span? {
    val text = scan.text
    val start = runEnd(text, i)
    val size = start - i
    val at = scan.nextBacktickRun(start, size) ?: return null
    val inner = text.substring(start, at)
    val padded = inner.length > 2 && inner.first() == ' ' && inner.last() == ' ' && inner.isNotBlank()
    return Span(if (padded) inner.substring(1, inner.length - 1) else inner, at + size, "`")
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
                if (closing != null) return Span(text.substring(start, closing), end, sign)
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
