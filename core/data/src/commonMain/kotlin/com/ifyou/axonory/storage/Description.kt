package com.ifyou.axonory.storage

import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.Property
import com.ifyou.axonory.knowledge.WikiLink
import com.ifyou.axonory.knowledge.leadLine
import com.ifyou.axonory.vault.Version

private val wiki = Regex("""\[\[([^\[\]\r\n]+)]]""")

/** Raise the format of NoteCache when the same text gets another description. */
internal fun describe(version: Version, source: String): KnowledgeNote {
    val header = parseHeader(source)
    // A header that cannot be read is still not a part of the text.
    val start = header?.body ?: bodyStart(source)
    // An embedded file is not a link, and a link to a heading of the same note has no target.
    val links = wiki.findAll(source, start).filter { source.getOrNull(it.range.first - 1) != '!' }.map {
        val raw = it.groupValues[1]
        WikiLink(raw.substringBefore('|').substringBefore('#').trim(), raw.substringAfter('|', "").ifEmpty { null })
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
