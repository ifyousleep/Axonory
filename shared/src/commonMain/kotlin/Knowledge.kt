package com.ifyou.axonory.knowledge

import com.ifyou.axonory.vault.*

enum class TaskStatus(val token: String) {
    OPEN("open"), ACTIVE("in-progress"), BLOCKED("blocked"), DONE("done")
}

enum class Priority(val token: String) { HIGH("P1"), MEDIUM("P2"), LOW("P3") }

data class WikiLink(val target: String, val alias: String?)
private val wiki = Regex("""\[\[([^\[\]\r\n]+)]]""")

data class KnowledgeNote(
    val version: Version,
    val properties: Map<String, Property>,
    val invalidHeader: Boolean,
    val links: List<WikiLink>,
    val inboxPreview: String? = null
) {
    val path get() = version.address.path
    fun property(key: String) = if (invalidHeader) Property.Invalid else properties[key] ?: Property.Missing
    private fun scalar(key: String) = (property(key) as? Property.Scalar)?.value?.takeUnless { it.isBlank() }
    val type = scalar("type")
    val title = scalar("title")
    val project = scalar("project")
    val status = TaskStatus.entries.find { it.token == scalar("status") }
    val priority = Priority.entries.find { it.token == scalar("priority") || it.name.lowercase() == scalar("priority") }
    val tags = when (val tags = property("tags")) {
        is Property.Sequence -> tags.values
        is Property.Scalar -> listOf(tags.value)
        else -> emptyList()
    }

    val issue: String? get() = when {
        invalidHeader -> "Ошибка или неподдерживаемый YAML"
        type == "project" && project == null -> "Проверьте project"
        type == "task" && project == null -> "Проверьте project"
        type == "task" && status == null -> "Проверьте status"
        type == "task" && priority == null && property("priority") != Property.Missing -> "Проверьте priority"
        else -> null
    }
}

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

data class NoteQuery(
    val project: String? = null, val type: String? = null,
    val status: TaskStatus? = null, val priority: Priority? = null
)

enum class Resolution { FOUND, MISSING, AMBIGUOUS }
data class LinkResult(val candidates: List<Version>) {
    val resolution = when (candidates.size) {
        0 -> Resolution.MISSING
        1 -> Resolution.FOUND
        else -> Resolution.AMBIGUOUS
    }
}

class KnowledgeIndex internal constructor(private val notes: Map<String, KnowledgeNote>) {
    fun get(noteId: String) = notes[noteId]

    fun query(filter: NoteQuery = NoteQuery()) = notes.values.filter {
        (filter.project == null || it.project == filter.project) &&
            (filter.type == null || it.type == filter.type) &&
            (filter.status == null || it.status == filter.status) &&
            (filter.priority == null || it.priority == filter.priority)
    }.sortedWith(compareBy({ it.priority?.ordinal ?: Int.MAX_VALUE }, { it.path }))

    fun resolve(link: WikiLink): LinkResult {
        val name = link.target.removePrefix("/")
        val path = if (name.endsWith(".md", true)) name else "$name.md"
        val key = nfc(path).lowercase()
        return LinkResult(notes.values.filter {
            val candidate = if ('/' in link.target) it.path else it.version.address.name
            nfc(candidate).lowercase() == key
        }.sortedBy { it.path }.map { it.version })
    }

    internal fun updated(note: KnowledgeNote) = KnowledgeIndex(notes + (note.version.noteId to note))
}
