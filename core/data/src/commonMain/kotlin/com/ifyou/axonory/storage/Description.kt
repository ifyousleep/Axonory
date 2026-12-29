package com.ifyou.axonory.storage

import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.Property
import com.ifyou.axonory.knowledge.leadLine
import com.ifyou.axonory.notes.bodyStart
import com.ifyou.axonory.notes.textLinks
import com.ifyou.axonory.vault.Version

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
    return KnowledgeNote(version, fields, header == null, textLinks(source, start).mapNotNull { it.link }, inboxPreview, lead)
}

/** The text with other targets for some of its links, which are counted as in KnowledgeNote.links. Nothing else changes.
 * Null when the text is not the one that the note describes, or would not say exactly this afterwards. */
internal fun retargeted(source: String, note: KnowledgeNote, targets: Map<Int, String>): String? {
    val spans = textLinks(source, textStart(source, parseHeader(source))).filter { it.link != null }
    if (targets.isEmpty() || targets.keys.any { it !in spans.indices } || spans.map { it.link } != note.links) return null
    val text = StringBuilder(source)
    for ((at, target) in targets.entries.sortedByDescending { it.key }) {
        val place = spans[at].target
        text.setRange(place.first, place.last + 1, target)
    }
    val links = note.links.mapIndexed { i, link -> targets[i]?.let { link.copy(target = it) } ?: link }
    return text.toString().takeIf {
        val now = describe(note.version, it)
        now.links == links && now.properties == note.properties && now.invalidHeader == note.invalidHeader
    }
}
