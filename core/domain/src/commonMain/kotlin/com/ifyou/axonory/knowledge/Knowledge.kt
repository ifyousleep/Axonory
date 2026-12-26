package com.ifyou.axonory.knowledge

import com.ifyou.axonory.vault.*
import kotlin.native.HiddenFromObjC

sealed class Property {
    object Missing : Property()
    object Invalid : Property()
    data class Scalar(val value: String) : Property()
    data class Sequence(val values: List<String>) : Property()
    data class Mapping(val values: Map<String, Property>) : Property()
}

enum class NoteKind { PROJECT, TASK, NOTE }

enum class TaskStatus(val token: String) {
    OPEN("open"), ACTIVE("in-progress"), BLOCKED("blocked"), DONE("done")
}

enum class Priority(val token: String) { HIGH("P1"), MEDIUM("P2"), LOW("P3") }

data class WikiLink(val target: String, val alias: String?)

data class KnowledgeNote(
    val version: Version,
    val properties: Map<String, Property>,
    val invalidHeader: Boolean,
    val links: List<WikiLink>,
    val inboxPreview: String? = null,
    /** The first line that says something, see leadLine. */
    val lead: String? = null
) {
    val path get() = version.address.path
    fun property(key: String) = if (invalidHeader) Property.Invalid else properties[key] ?: Property.Missing
    private fun scalar(key: String) = (property(key) as? Property.Scalar)?.value?.takeUnless { it.isBlank() }
    val type = scalar("type")
    /** The raw type is retained for custom YAML queries and lossless edits. */
    val kind = when (type) {
        "task" -> NoteKind.TASK
        "project" -> NoteKind.PROJECT
        else -> NoteKind.NOTE
    }
    val title = scalar("title")
    val project = scalar("project")
    val status = TaskStatus.entries.find { it.token == scalar("status") }
    val priority = Priority.entries.find { it.token == scalar("priority") || it.name.lowercase() == scalar("priority") }
    /** A malformed priority is reported separately and does not hide the card. */
    val isCard get() = kind == NoteKind.TASK && project != null && status != null
    val tags = when (val tags = property("tags")) {
        is Property.Sequence -> tags.values
        is Property.Scalar -> listOf(tags.value)
        else -> emptyList()
    }

    /** What to call the note wherever a person sees it. Null when it has no title, no text and only a technical name.
     * It is neither an address nor an identity: several notes may share it. */
    val heading get() = title ?: project?.takeIf { kind == NoteKind.PROJECT } ?: lead ?: FileNames.readable(version.address.name)

    /** Neither a thing of its own list nor a file that cannot be understood. An unknown type is a note, too. */
    val plain get() = kind == NoteKind.NOTE && inboxPreview == null && !invalidHeader

    /** The header has a project that is not one line of text, or spells the key in another case.
     * No command replaces it, only the user may. */
    val oddProject get() = project == null && (invalidHeader || properties.keys.any { it.equals("project", ignoreCase = true) })

    /** AssignProject takes it. A task has the same choice in its card. */
    val assignable get() = plain && !oddProject

    /** There are no properties at all, so the first one also brings the header. */
    val bare get() = !invalidHeader && properties.isEmpty()

    /** The first property that keeps the note out of the lists or makes them wrong. */
    val issue: Issue? get() = when {
        invalidHeader -> Issue.HEADER
        kind != NoteKind.NOTE && project == null -> Issue.PROJECT
        kind == NoteKind.TASK && status == null -> Issue.STATUS
        kind == NoteKind.TASK && priority == null && property("priority") != Property.Missing -> Issue.PRIORITY
        else -> null
    }
}

enum class Issue { HEADER, PROJECT, STATUS, PRIORITY }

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

    /** The version alone does not tell: a note with a draft keeps it although its file has another text by now. */
    @HiddenFromObjC
    fun same(other: KnowledgeIndex) = notes == other.notes

    @HiddenFromObjC
    fun updated(changed: List<KnowledgeNote>, gone: Set<String>) = if (changed.isEmpty() && gone.isEmpty()) this
        else KnowledgeIndex(notes - gone + changed.associateBy { it.version.noteId })
}

@HiddenFromObjC
fun knowledgeIndex(notes: List<KnowledgeNote>) = KnowledgeIndex(notes.associateBy { it.version.noteId })
