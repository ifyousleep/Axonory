package com.ifyou.axonory.knowledge

import com.ifyou.axonory.vault.*

private val wiki = Regex("""\[\[([^\[\]\r\n]+)]]""")

internal fun describe(version: Version, source: String): KnowledgeNote {
    val header = parseHeader(source)
    val links = wiki.findAll(source, header?.body ?: 0).map {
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
    return KnowledgeNote(version, fields, header == null, links, inboxPreview)
}

/** Properties of the registered text behind an editor. Unsaved changes do not count. */
fun Document.describe(): KnowledgeNote? = version?.takeUnless { conflict }?.let { describe(it, registered) }
