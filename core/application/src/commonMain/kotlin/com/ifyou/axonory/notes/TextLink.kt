package com.ifyou.axonory.notes

import com.ifyou.axonory.knowledge.LinkForm
import com.ifyou.axonory.knowledge.NoteLink
import com.ifyou.axonory.knowledge.decodedTarget
import kotlin.native.HiddenFromObjC

private const val BLANK = " \t"

/** The name of a Markdown link is looked for on this way back only. */
private const val MAX_NAME = 1024

/** Another program opens these. */
private val external = Regex("""[A-Za-z][A-Za-z0-9+.-]*:|//""")

/** An item or a heading begins in this line, so the name of a link does not go on in it. */
private val another = Regex("""[ \t>]*([-*+]|\d{1,9}[.)]|#{1,6})[ \t]""")

/** A link and its places in the source. */
@HiddenFromObjC
class TextLink(
    /** Null when it leads to no file of the vault: to a heading of the same note, or out of the app when there is no heading either. */
    val link: NoteLink?,
    /** What stands behind the # of the target. */
    val heading: String?,
    val target: IntRange,
    /** What the reader sees of the link. */
    val name: IntRange,
    val whole: IntRange,
    val externalTarget: String? = null,
)

/** Every link of the text, in the order of the targets. Code, comments and escaped brackets are only text.
 * The index of the vault and the pages for reading both go by it, so they never disagree about what a link is. */
@HiddenFromObjC
fun textLinks(source: String, start: Int = 0): List<TextLink> {
    var middle = source.indexOf("](", start)
    var open = source.indexOf("[[", start)
    if (middle < 0 && open < 0) return emptyList()
    val literal = literalText(source, start)
    val found = mutableListOf<TextLink>()
    val targets = PlainTargets(source)
    while (open >= 0) {
        val last = source.wikiEnd(open)
        if (last != null && open !in literal && last !in literal) wikiSpan(source, start, open, last)?.let(found::add)
        open = source.indexOf("[[", if (last == null) open + 1 else last + 1)
    }
    while (middle >= 0) {
        if (middle !in literal) markdownSpan(source, start, middle, literal, targets)?.let(found::add)
        middle = source.indexOf("](", middle + 2)
    }
    return found.sortedBy { it.target.first }
}

private fun String.embeds(start: Int, open: Int) = open > start && this[open - 1] == '!' && !escaped(open - 1)

/** Find the closing pair without allocating a regex matcher for each unfinished opening. */
private fun String.wikiEnd(open: Int): Int? {
    val first = open + 2
    var i = first
    while (i < length && this[i] !in "[]\r\n") i++
    return if (i > first && getOrNull(i) == ']' && getOrNull(i + 1) == ']') i + 1 else null
}

private fun wikiSpan(source: String, start: Int, open: Int, last: Int): TextLink? {
    if (source.escaped(open) || source.escaped(last - 1)) return null
    val embed = source.embeds(start, open)
    val raw = source.substring(open + 2, last - 1)
    // In a table the sign in front of an alias is escaped.
    val said = raw.substringBefore('|').let { if ('|' in raw) it.removeSuffix("\\") else it }
    val target = said.substringBefore('#').trim()
    val heading = said.substringAfter('#', "").trim().ifEmpty { null }
    if (target.isEmpty() && heading == null) return null
    val alias = raw.substringAfter('|', "").trim().ifEmpty { null }
    val inside = open + 2
    val first = inside + said.indexOf(target.ifEmpty { "#" })
    val name = source.trimmed(
        if (alias == null) inside until inside + said.length else inside + raw.indexOf('|') + 1 until last - 1,
    )
    return TextLink(
        if (target.isEmpty()) null else NoteLink(target, alias, LinkForm.WIKI, embed),
        heading,
        first until first + target.length,
        name,
        open - (if (embed) 1 else 0)..last,
    )
}

private fun String.trimmed(range: IntRange): IntRange {
    var (first, last) = range.first to range.last
    while (first <= last && this[first].isWhitespace()) first++
    while (last >= first && this[last].isWhitespace()) last--
    return first..last
}

/** Middle is where the name ends and the target begins. Everything that is not finished in its line is only text. */
private fun markdownSpan(source: String, start: Int, middle: Int, literal: LiteralText, targets: PlainTargets): TextLink? {
    var first = source.skipBlanks(middle + 2)
    val angle = source.getOrNull(first) == '<'
    if (angle) first++
    val end = if (angle) source.angleEnd(first) else targets.end(first)
    if (end <= first) return null
    val last = source.closing(if (angle) end + 1 else end)
    if (last < 0) return null
    val open = source.nameStart(start, middle, literal) ?: return null
    val said = source.substring(first, end)
    val foreign = external.matchesAt(said, 0)
    val target = if (foreign) said else said.substringBefore('#')
    val heading = if (foreign) null else decodedTarget(said.substringAfter('#', "")).trim().ifEmpty { null }
    if (target.isEmpty() && heading == null) return null
    val name = source.trimmed(open + 1 until middle)
    val embed = source.embeds(start, open)
    return TextLink(
        if (foreign || target.isEmpty()) {
            null
        } else {
            NoteLink(target, source.substring(name).ifEmpty { null }, LinkForm.MARKDOWN, embed)
        },
        heading,
        first until first + target.length,
        name.takeUnless { it.isEmpty() } ?: (first until end),
        (if (embed) open - 1 else open)..last,
        said.takeIf { foreign && !embed },
    )
}

private fun String.escaped(at: Int): Boolean {
    var signs = 0
    while (at - signs > 0 && this[at - signs - 1] == '\\') signs++
    return signs % 2 == 1
}

private fun String.skipBlanks(from: Int): Int {
    var i = from
    while (i < length && this[i] in BLANK) i++
    return i
}

/** Whether a blank line, an item or a heading keeps a name from going on over this line break. */
private fun String.endsBlock(start: Int, at: Int): Boolean {
    val lineEnd = if (at > start && this[at - 1] == '\r') at - 1 else at
    if (lineEnd > start && this[lineEnd - 1] in "\r\n") return true
    // Only the line: on Android every match copies all of the text that it is given.
    val end = indexOf('\n', at + 1).let { if (it < 0) length else it }
    return another.matchesAt(substring(at + 1, end), 0)
}

private fun String.nameStart(start: Int, end: Int, literal: LiteralText): Int? {
    if (escaped(end)) return null
    var depth = 0
    for (i in end downTo maxOf(start, end - MAX_NAME)) {
        val sign = this[i]
        if (sign == '\n' && endsBlock(start, i)) return null
        if (sign !in "[]" || escaped(i) || i in literal) continue
        depth += if (sign == ']') 1 else -1
        if (depth == 0) return i
    }
    return null
}

/** The end of a target between < and >, or -1. */
private fun String.angleEnd(from: Int): Int {
    for (i in from until length) {
        if (this[i] in "<\r\n") return -1
        if (this[i] == '>' && !escaped(i)) return i
    }
    return -1
}

/** Where plain targets end. Such a target has no blanks, and its brackets come in pairs. The brackets of one run of letters
 * are paired only once, so many links that are not closed take no longer than any other text. */
private class PlainTargets(private val source: String) {
    private var start = 0

    /** The closing bracket for every place of the run, or -1. */
    private var pairs = IntArray(0)

    /** The last bracket that stays open. */
    private var open = -1

    /** The end of the target that begins here, or -1 when one of its brackets stays open. */
    fun end(from: Int): Int {
        val bracket = from - 1
        if (source[bracket] != '(') {
            // Behind a blank there is a run of its own.
            read(from)
            return pairs.indexOf(SINGLE).let {
                if (it >= 0) {
                    from + it
                } else if (open < 0) {
                    from + pairs.size
                } else {
                    -1
                }
            }
        }
        if (bracket !in start until start + pairs.size) read(bracket)
        val pair = pairs[bracket - start]
        return if (pair >= 0) {
            pair
        } else if (open == bracket) {
            start + pairs.size
        } else {
            -1
        }
    }

    private fun read(from: Int) {
        var end = from
        while (end < source.length && source[end] !in " \t\r\n") end++
        start = from
        pairs = IntArray(end - from) { NONE }
        val waiting = mutableListOf<Int>()
        for (i in from until end) {
            if (source[i] !in "()" || source.escaped(i)) continue
            when {
                source[i] == '(' -> waiting += i
                waiting.isEmpty() -> pairs[i - from] = SINGLE
                else -> pairs[waiting.removeAt(waiting.lastIndex) - from] = i
            }
        }
        open = waiting.lastOrNull() ?: -1
    }

    private companion object {
        const val NONE = -1

        /** A closing bracket that nothing has opened. */
        const val SINGLE = -2
    }
}

/** There may be a title in quotes, and then the bracket closes. Its place, or -1. */
private fun String.closing(from: Int): Int {
    var i = skipBlanks(from)
    val sign = getOrNull(i) ?: return -1
    if (i > from && sign in "'\"") {
        val end = quoteEnd(i + 1, sign)
        if (end < 0) return -1
        i = skipBlanks(end + 1)
    }
    return if (getOrNull(i) == ')') i else -1
}

private fun String.quoteEnd(from: Int, quote: Char): Int {
    for (i in from until length) {
        if (this[i] in "\r\n") return -1
        if (this[i] == quote && !escaped(i)) return i
    }
    return -1
}
