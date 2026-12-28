package com.ifyou.axonory.storage

import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.Property
import com.ifyou.axonory.knowledge.leadLine
import com.ifyou.axonory.vault.Version

/** A list item or a row of a table begins a block of its own. */
private val begins = Regex("""\||([-*+]|\d{1,9}[.)])([ \t]|$)""")

/** A heading, a rule or the line under a heading belongs neither to the text above nor to the one below. */
private val alone = Regex("""#{1,6}([ \t]|$)|(=+|-+|\*{3,}|_{3,})$""")

/** The run that opens a block of code. A backtick behind a run of them makes it inline code. */
private fun fenceMarker(text: String): String? {
    val sign = text.firstOrNull()?.takeIf { it == '`' || it == '~' } ?: return null
    val marker = text.takeWhile { it == sign }
    return marker.takeIf { it.length >= 3 && (sign == '~' || sign !in text.drop(it.length)) }
}

/** An open block of code and the quotes around it. */
private class Fence(val marker: String, val quotes: Int) {
    /** The closing run has the same sign, may be longer, and nothing follows it. */
    fun closedBy(text: String) = text.length >= marker.length && text.all { it == marker[0] }
}

/** What a line says behind the marks of its quotes. In a block of code only the quotes around the block count. */
private class QuotedLine(line: String, most: Int = Int.MAX_VALUE) {
    val quotes: Int
    val text: String

    init {
        var rest = line.trim(' ', '\t', '\r')
        var count = 0
        while (count < most && rest.startsWith('>')) {
            rest = rest.drop(1).trimStart(' ', '\t')
            count++
        }
        quotes = count
        text = rest
    }
}

private fun addInlineCodeRanges(source: String, offset: Int, end: Int, ranges: MutableList<IntRange>) {
    var i = offset
    while (i < end) {
        if (source[i] != '`') {
            // An escaped backtick opens nothing.
            i += if (source[i] == '\\') 2 else 1
            continue
        }
        val ticks = i
        while (i < end && source[i] == '`') i++
        val count = i - ticks
        val closed = findClosingTicks(source, i, end, count)
        if (closed > 0) {
            ranges += ticks until closed
            i = closed
        }
    }
}

private fun findClosingTicks(source: String, from: Int, end: Int, count: Int): Int {
    var j = from
    while (j < end) {
        if (source[j] != '`') {
            j++
            continue
        }
        val closeStart = j
        while (j < end && source[j] == '`') j++
        if (j - closeStart == count) return j
    }
    return -1
}

/** Finds blocks of code, and inline code, which may go on in the next line but never leaves its block. */
private class CodeFinder(private val source: String, private var block: Int) {
    val ranges = mutableListOf<IntRange>()
    private var fence: Fence? = null
    private var quotes = 0

    fun line(start: Int, end: Int, next: Int) {
        val raw = source.substring(start, end)
        val open = fence
        if (open != null) {
            val line = QuotedLine(raw, open.quotes)
            if (line.quotes == open.quotes) {
                if (open.closedBy(line.text)) closeFence(end, next)
                return
            }
            // The quote is over, and the code in it, too.
            closeFence(start - 1, start)
        }
        text(QuotedLine(raw), start, end, next)
    }

    private fun closeFence(last: Int, next: Int) {
        ranges += block..last
        fence = null
        block = next
    }

    private fun text(line: QuotedLine, start: Int, end: Int, next: Int) {
        fence = fenceMarker(line.text)?.let { Fence(it, line.quotes) }
        val single = line.text.isEmpty() || alone.matchesAt(line.text, 0)
        // Fewer marks than before may still go on with the same paragraph.
        val starts = line.quotes > quotes || begins.matchesAt(line.text, 0)
        if (fence != null || single || starts) endBlock(start, start)
        if (single) endBlock(end, next)
        quotes = line.quotes
    }

    private fun endBlock(end: Int, next: Int) {
        addInlineCodeRanges(source, block, end, ranges)
        block = next
    }

    fun finish() {
        if (fence != null) ranges += block..source.length else endBlock(source.length, source.length)
    }
}

internal fun codeRanges(source: String, start: Int): List<IntRange> {
    // Most notes have no code at all.
    if (source.indexOf('`', start) < 0 && source.indexOf("~~~", start) < 0) return emptyList()
    val finder = CodeFinder(source, start)
    var offset = start
    while (offset < source.length) {
        val end = source.indexOf('\n', offset).let { if (it < 0) source.length else it }
        val next = minOf(end + 1, source.length)
        finder.line(offset, end, next)
        offset = next
    }
    finder.finish()
    return finder.ranges
}

/** A header that cannot be read is still not a part of the text. */
private fun textStart(source: String, header: Header?) = header?.body ?: bodyStart(source)

/** Raise the format of NoteCache when the same text gets another description. */
internal fun describe(version: Version, source: String): KnowledgeNote {
    val header = parseHeader(source)
    val start = textStart(source, header)
    val fields = header?.values.orEmpty()
    val inboxPreview = if (header != null && fields["type"] == Property.Scalar("note") &&
        fields["status"] == Property.Scalar("inbox")
    ) {
        val end = start + 512
        if (source.length <= end) {
            source.substring(start)
        } else {
            source.substring(start, if (source[end].isLowSurrogate()) end - 1 else end) + "…"
        }
    } else {
        null
    }
    val lead = leadLine(source.substring(start, minOf(source.length, start + 4096)))
    return KnowledgeNote(version, fields, header == null, linkSpans(source, start).map { it.link }, inboxPreview, lead)
}

/** The text with other targets for some of its links, which are counted as in KnowledgeNote.links. Nothing else changes.
 * Null when the text is not the one that the note describes, or would not say exactly this afterwards. */
internal fun retargeted(source: String, note: KnowledgeNote, targets: Map<Int, String>): String? {
    val spans = linkSpans(source, textStart(source, parseHeader(source)))
    if (targets.isEmpty() || targets.keys.any { it !in spans.indices } || spans.map { it.link } != note.links) return null
    val text = StringBuilder(source)
    for ((at, target) in targets.entries.sortedByDescending { it.key }) {
        val place = spans[at].place
        text.setRange(place.first, place.last + 1, target)
    }
    val links = note.links.mapIndexed { i, link -> targets[i]?.let { link.copy(target = it) } ?: link }
    return text.toString().takeIf {
        val now = describe(note.version, it)
        now.links == links && now.properties == note.properties && now.invalidHeader == note.invalidHeader
    }
}
