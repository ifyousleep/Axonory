package com.ifyou.axonory.storage

import com.ifyou.axonory.knowledge.*
import com.ifyou.axonory.vault.*

private val wiki = Regex("""\[\[([^\[\]\r\n]+)]]""")

/** Without links a long text costs no more than its beginning. */
internal fun describe(version: Version, source: String, linked: Boolean = true): KnowledgeNote {
    val header = parseHeader(source)
    val links = if (!linked) emptyList() else wiki.findAll(source, header?.body ?: 0).map {
        val raw = it.groupValues[1]
        WikiLink(raw.substringBefore('|').substringBefore('#').trim(), raw.substringAfter('|', "").ifEmpty { null })
    }.toList()
    val fields = header?.values.orEmpty()
    val inboxPreview = if (header != null && fields["type"] == Property.Scalar("note") &&
        fields["status"] == Property.Scalar("inbox")) {
        val start = header.body
        val end = start + 512
        if (source.length <= end) source.substring(start)
        else source.substring(start, if (source[end].isLowSurrogate()) end - 1 else end) + "…"
    } else null
    // A header that cannot be read is still not a part of the text.
    val start = header?.body ?: bodyStart(source)
    val lead = leadLine(source.substring(start, minOf(source.length, start + 4096)))
    return KnowledgeNote(version, fields, header == null, links, inboxPreview, lead)
}
