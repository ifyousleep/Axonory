package com.ifyou.axonory.storage

import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.Property
import com.ifyou.axonory.knowledge.WikiLink
import com.ifyou.axonory.knowledge.leadLine
import com.ifyou.axonory.vault.Version

private val wiki = Regex("""\[\[([^\[\]\r\n]+)]]""")

private fun fenceMarker(line: String): String? = when {
    line.startsWith("```") -> line.takeWhile { it == '`' }
    line.startsWith("~~~") -> line.takeWhile { it == '~' }
    else -> null
}

private fun addInlineCodeRanges(source: String, offset: Int, end: Int, ranges: MutableList<IntRange>) {
    var i = offset
    while (i < end) {
        if (source[i] != '`') {
            i++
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

private fun codeRanges(source: String, start: Int): List<IntRange> {
    val ranges = mutableListOf<IntRange>()
    var offset = start
    var fence: String? = null
    var fenceStart = 0
    while (offset < source.length) {
        val end = source.indexOf('\n', offset).let { if (it < 0) source.length else it }
        val line = source.substring(offset, end).trimStart(' ', '\t')
        if (fence == null) {
            val marker = fenceMarker(line)
            if (marker != null) {
                fence = marker
                fenceStart = offset
            } else {
                addInlineCodeRanges(source, offset, end, ranges)
            }
        } else if (line.startsWith(fence) && line.drop(fence.length).trimEnd('\r', ' ', '\t').isEmpty()) {
            ranges += fenceStart..end
            fence = null
        }
        offset = if (end < source.length) end + 1 else source.length
    }
    if (fence != null) ranges += fenceStart..source.length
    return ranges
}

/** Raise the format of NoteCache when the same text gets another description. */
internal fun describe(version: Version, source: String): KnowledgeNote {
    val header = parseHeader(source)
    // A header that cannot be read is still not a part of the text.
    val start = header?.body ?: bodyStart(source)
    val ignored = codeRanges(source, start)
    // An embedded file is not a link, and a link to a heading of the same note has no target.
    val links = wiki.findAll(source, start).filter { match ->
        source.getOrNull(match.range.first - 1) != '!' && ignored.none { match.range.first in it }
    }.map {
        val raw = it.groupValues[1]
        val alias = raw.substringAfter('|', "").trim().ifEmpty { null }
        WikiLink(raw.substringBefore('|').substringBefore('#').trim(), alias)
    }.filter { it.target.isNotEmpty() }.toList()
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
    return KnowledgeNote(version, fields, header == null, links, inboxPreview, lead)
}
