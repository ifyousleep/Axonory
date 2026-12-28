package com.ifyou.axonory.storage

import com.ifyou.axonory.knowledge.LinkForm
import com.ifyou.axonory.knowledge.NoteLink

private const val BLANK = " \t"

/** The name of a Markdown link is looked for on this way back only. */
private const val MAX_NAME = 1024
private val wiki = Regex("""\[\[([^\[\]\r\n]+)]]""")

/** Another program opens these. */
private val external = Regex("""[A-Za-z][A-Za-z0-9+.-]*:|//""")

/** A link and the place of its target in the source. */
internal class LinkSpan(val link: NoteLink, val place: IntRange)

/** Links of the text to files of the vault, in their order. Code has none, and neither has a link to a heading of the same note. */
internal fun linkSpans(source: String, start: Int): List<LinkSpan> {
    val found = mutableListOf<LinkSpan>()
    wiki.findAll(source, start).mapNotNullTo(found) { wikiSpan(it, source.embeds(start, it.range.first)) }
    var at = source.indexOf("](", start)
    while (at >= 0) {
        markdownSpan(source, start, at)?.let(found::add)
        at = source.indexOf("](", at + 2)
    }
    if (found.isEmpty()) return found
    val ignored = codeRanges(source, start)
    return found.filter { span -> ignored.none { span.place.first in it } }.sortedBy { it.place.first }
}

private fun String.embeds(start: Int, open: Int) = open > start && this[open - 1] == '!'

private fun wikiSpan(match: MatchResult, embed: Boolean): LinkSpan? {
    val raw = match.groupValues[1]
    // In a table the sign in front of an alias is escaped.
    val said = raw.substringBefore('|').let { if ('|' in raw) it.removeSuffix("\\") else it }.substringBefore('#')
    val target = said.trim()
    if (target.isEmpty()) return null
    val alias = raw.substringAfter('|', "").trim().ifEmpty { null }
    val first = match.range.first + 2 + said.indexOf(target)
    return LinkSpan(NoteLink(target, alias, LinkForm.WIKI, embed), first until first + target.length)
}

/** Middle is where the name ends and the target begins. Everything that is not finished in its line is only text. */
private fun markdownSpan(source: String, start: Int, middle: Int): LinkSpan? {
    var first = source.skipBlanks(middle + 2)
    val angle = source.getOrNull(first) == '<'
    if (angle) first++
    val end = if (angle) source.angleEnd(first) else source.plainEnd(first)
    if (end <= first || !source.closes(if (angle) end + 1 else end)) return null
    val target = source.substring(first, end).substringBefore('#')
    if (target.isEmpty() || external.matchesAt(target, 0)) return null
    val open = source.nameStart(start, middle) ?: return null
    val alias = source.substring(open + 1, middle).trim().ifEmpty { null }
    return LinkSpan(NoteLink(target, alias, LinkForm.MARKDOWN, source.embeds(start, open)), first until first + target.length)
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

private fun String.nameStart(start: Int, end: Int): Int? {
    if (escaped(end)) return null
    var depth = 0
    for (i in end downTo maxOf(start, end - MAX_NAME)) {
        val sign = this[i]
        if (sign == '\n' && i > start && this[i - 1] in "\r\n") return null
        if (sign !in "[]" || escaped(i)) continue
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

/** A plain target has no blanks, and its brackets come in pairs. */
private fun String.plainEnd(from: Int): Int {
    var depth = 0
    var i = from
    while (i < length && this[i] !in " \t\r\n") {
        if (!escaped(i)) {
            if (this[i] == '(') depth++
            if (this[i] == ')' && depth-- == 0) break
        }
        i++
    }
    return if (depth > 0) -1 else i
}

/** There may be a title in quotes, and then the bracket closes. */
private fun String.closes(from: Int): Boolean {
    val i = skipBlanks(from)
    val sign = getOrNull(i) ?: return false
    if (i == from || sign !in "'\"") return sign == ')'
    val end = quoteEnd(i + 1, sign)
    return end >= 0 && getOrNull(skipBlanks(end + 1)) == ')'
}

private fun String.quoteEnd(from: Int, quote: Char): Int {
    for (i in from until length) {
        if (this[i] in "\r\n") return -1
        if (this[i] == quote && !escaped(i)) return i
    }
    return -1
}
