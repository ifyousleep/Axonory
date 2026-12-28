package com.ifyou.axonory.views

enum class MarkdownKind { TEXT, HEADING, BULLET, NUMBER, CHECK, QUOTE, CODE, RULE }

/** Letters that look the same. */
data class MarkdownRun(
    val text: String,
    val strong: Boolean = false,
    val emphasis: Boolean = false,
    val struck: Boolean = false,
    val code: Boolean = false,
    val link: Boolean = false,
)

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
 * tables, HTML and footnotes are plain lines. A link shows its name.
 */
fun markdown(source: String): List<MarkdownBlock> = MarkdownReader().read(source)

private val HEADING = Regex("""^ {0,3}(#{1,6})[ \t]+(.*)$""")
private val ITEM = Regex("""^([ \t]*)([-*+]|\d{1,9}[.)])[ \t]+(.*)$""")
private val CHECK = Regex("""^\[([ xX])][ \t]+(.*)$""")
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
        val heading = HEADING.find(line)
        val item = ITEM.find(line)
        val quote = QUOTE.find(line)
        when {
            code != null -> {
                begin(MarkdownBlock(MarkdownKind.CODE))
                fence = code.groupValues[1]
            }

            heading != null -> {
                begin(MarkdownBlock(MarkdownKind.HEADING, level = heading.groupValues[1].length), headingText(heading.groupValues[2]))
                close()
            }

            isRule(line) -> {
                begin(MarkdownBlock(MarkdownKind.RULE))
                close()
            }

            item != null -> begin(item)

            quote != null -> {
                if (open?.kind != MarkdownKind.QUOTE) begin(MarkdownBlock(MarkdownKind.QUOTE))
                lines += quote.groupValues[1]
            }

            else -> {
                if (open == null) begin(MarkdownBlock(MarkdownKind.TEXT))
                lines += line.trim()
            }
        }
        if (item == null && !line[0].isWhitespace()) indents.clear()
    }

    private fun begin(item: MatchResult) {
        val (space, sign, rest) = item.destructured
        val indent = space.sumOf { if (it == '\t') TAB else 1 }
        while (indents.isNotEmpty() && indents.last() > indent) indents.removeAt(indents.lastIndex)
        if (indents.isEmpty() || indents.last() < indent) indents += indent
        val level = (indents.size - 1).coerceAtMost(DEPTH)
        val check = CHECK.find(rest)
        when {
            check != null -> begin(
                MarkdownBlock(MarkdownKind.CHECK, level = level, done = check.groupValues[1] != " "),
                check.groupValues[2],
            )

            sign[0].isDigit() -> begin(MarkdownBlock(MarkdownKind.NUMBER, level = level, number = sign), rest)

            else -> begin(MarkdownBlock(MarkdownKind.BULLET, level = level), rest)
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
        val runs = when {
            text.isEmpty() -> emptyList()
            block.kind == MarkdownKind.CODE -> listOf(MarkdownRun(text, code = true))
            else -> merged(inline(text, MarkdownRun("")))
        }
        blocks += block.copy(runs = runs)
        open = null
        fence = null
        lines.clear()
    }

    private companion object {
        const val TAB = 4
        const val DEPTH = 5
    }
}

private fun merged(runs: List<MarkdownRun>): List<MarkdownRun> = runs.fold(mutableListOf()) { result, run ->
    val last = result.lastOrNull()
    if (last != null &&
        last.copy(text = run.text) == run
    ) {
        result[result.lastIndex] = run.copy(text = last.text + run.text)
    } else {
        result += run
    }
    result
}

private const val ESCAPED = "\\`*_{}[]()#+-.!|~>"
private const val NESTING = 8
private const val LINKED = "["
private val SIGNS = listOf("**", "__", "~~", "*", "_")
private val WIKI = Regex("""!?\[\[([^\[\]|\n]+)(?:\|([^\[\]\n]+))?]]""")
private val LINK = Regex("""!?\[([^\[\]\n]+)]\([^()\s]*(?:[ \t]+"[^"\n]*")?\)""")

/** The runs inside [text], which all look at least like [style]. An unpaired sign is a letter like any other. */
private fun inline(text: String, style: MarkdownRun, depth: Int = 0): List<MarkdownRun> = buildList {
    val plain = StringBuilder()
    fun flush() {
        if (plain.isNotEmpty()) add(style.copy(text = plain.toString()))
        plain.clear()
    }
    var i = 0
    while (i < text.length) {
        val span = if (depth < NESTING) span(text, i) else null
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
                if (span.code) add(style.copy(text = span.inner, code = true)) else addAll(inline(span.inner, span.on(style), depth + 1))
                i = span.end
            }
        }
    }
    flush()
}

/** What a pair of signs holds, and where the text goes on. */
private class Span(val inner: String, val end: Int, val sign: String = "") {
    val code get() = sign == "`"
    fun on(style: MarkdownRun) = when (sign) {
        "**", "__" -> style.copy(strong = true)
        "*", "_" -> style.copy(emphasis = true)
        "~~" -> style.copy(struck = true)
        LINKED -> style.copy(link = true)
        else -> style
    }
}

private fun runEnd(text: String, start: Int): Int {
    var end = start
    while (end < text.length && text[end] == text[start]) end++
    return end
}

private fun span(text: String, i: Int): Span? = when (text[i]) {
    '`' -> codeSpan(text, i)

    '[', '!' -> WIKI.matchAt(text, i)?.let { Span(it.groupValues[2].ifEmpty { it.groupValues[1] }.trim(), it.range.last + 1, LINKED) }
        ?: LINK.matchAt(text, i)?.let { Span(it.groupValues[1], it.range.last + 1, LINKED) }

    '*', '_', '~' -> SIGNS.firstNotNullOfOrNull { sign -> if (text.startsWith(sign, i)) signSpan(text, i, sign) else null }

    else -> null
}

private fun codeSpan(text: String, i: Int): Span? {
    val start = runEnd(text, i)
    val size = start - i
    var at = text.indexOf('`', start)
    while (at >= 0) {
        val end = runEnd(text, at)
        if (end - at == size) {
            val inner = text.substring(start, at)
            val padded = inner.length > 2 && inner.first() == ' ' && inner.last() == ' ' && inner.isNotBlank()
            return Span(if (padded) inner.substring(1, inner.length - 1) else inner, end, "`")
        }
        at = text.indexOf('`', end)
    }
    return null
}

private fun signSpan(text: String, i: Int, sign: String): Span? {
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

            text[at] == '`' -> at = codeSpan(text, at)?.end ?: runEnd(text, at)

            text[at] == sign[0] -> {
                val end = runEnd(text, at)
                // A longer run closes the inner pair first, so the outer one takes its end.
                val fits = if (sign.length == 1) (end - at) % 2 == 1 else end - at >= 2
                val closing = end - sign.length
                val apart = !word || end == text.length || !text[end].isLetterOrDigit()
                val holds = closing > start && !text[at - 1].isWhitespace()
                if (fits && holds && apart) return Span(text.substring(start, closing), end, sign)
                at = end
            }

            else -> at++
        }
    }
    return null
}
