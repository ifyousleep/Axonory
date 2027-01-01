package com.ifyou.axonory.knowledge

import com.ifyou.axonory.vault.Version
import kotlin.native.HiddenFromObjC

public sealed class Property {
    public object Missing : Property()
    public object Invalid : Property()
    public data class Scalar(val value: String) : Property()
    public data class Sequence(val values: List<String>) : Property()
    public data class Mapping(val values: Map<String, Property>) : Property()
}

public enum class NoteKind { PROJECT, TASK, NOTE }

public enum class TaskStatus(public val token: String) {
    OPEN("open"),
    ACTIVE("in-progress"),
    BLOCKED("blocked"),
    DONE("done"),
}

/** From the most to the least urgent: the order of the entries is the order of the lists. */
public enum class Priority(public val token: String) { URGENT("P0"), HIGH("P1"), MEDIUM("P2"), LOW("P3") }

/** Older notes spell the priority as a word in lower case. P0 came later and never had one. */
@HiddenFromObjC
public fun priorityOf(raw: String): Priority? = when (raw) {
    "high" -> Priority.HIGH
    "medium" -> Priority.MEDIUM
    "low" -> Priority.LOW
    else -> Priority.entries.find { it.token == raw }
}

/** A task with a recognized status. A missing project still allows repair in the raw editor. */
public class TaskSnapshot internal constructor(public val note: KnowledgeNote, public val status: TaskStatus) {
    public val open: Boolean get() = status != TaskStatus.DONE

    override fun equals(other: Any?): Boolean = other is TaskSnapshot && note == other.note && status == other.status
    override fun hashCode(): Int = 31 * note.hashCode() + status.hashCode()
}

internal fun taskSnapshotOf(note: KnowledgeNote): TaskSnapshot? {
    if (note.kind != NoteKind.TASK) return null
    return TaskSnapshot(note, note.status ?: return null)
}

/** Only notes with both a project and a recognized task status can open a project card. */
public class ProjectTask internal constructor(public val task: TaskSnapshot, public val project: String) {
    public val note: KnowledgeNote get() = task.note
    public val status: TaskStatus get() = task.status

    override fun equals(other: Any?): Boolean = other is ProjectTask && task == other.task && project == other.project
    override fun hashCode(): Int = 31 * task.hashCode() + project.hashCode()
}

internal fun projectTaskOf(note: KnowledgeNote): ProjectTask? {
    val project = note.project ?: return null
    return ProjectTask(note.taskSnapshot ?: return null, project)
}

public data class KnowledgeNote(
    val version: Version,
    val properties: Map<String, Property>,
    val invalidHeader: Boolean,
    /** In the order of the text, embedded files included. Where they lead is told by LinkIndex. */
    val links: List<NoteLink>,
    val inboxPreview: String? = null,
    /** The first line that says something, see leadLine. */
    val lead: String? = null,
) {
    public val path: String get() = version.address.path
    public fun property(key: String): Property = if (invalidHeader) Property.Invalid else properties[key] ?: Property.Missing
    private fun scalar(key: String) = (property(key) as? Property.Scalar)?.value?.takeUnless { it.isBlank() }
    public val type: String? = scalar("type")

    /** The raw type is retained for custom YAML queries and lossless edits. */
    public val kind: NoteKind = when (type) {
        "task" -> NoteKind.TASK
        "project" -> NoteKind.PROJECT
        else -> NoteKind.NOTE
    }
    public val title: String? = scalar("title")
    public val project: String? = scalar("project")
    public val status: TaskStatus? = scalar("status")?.let { raw -> TaskStatus.entries.find { it.token == raw } }
    public val priority: Priority? = scalar("priority")?.let(::priorityOf)

    /** When the note was written and last edited, as far as it says so itself. Null when it does not or nobody can tell what it says. */
    public val created: NoteDate? get() = noteDate(property("created"))
    public val updated: NoteDate? get() = noteDate(property("updated"))
    public val taskSnapshot: TaskSnapshot? get() = taskSnapshotOf(this)
    public val projectTask: ProjectTask? get() = projectTaskOf(this)

    /** A malformed priority is reported separately and does not hide the card. */
    public val isCard: Boolean get() = projectTask != null
    public val tags: List<String> = when (val tags = property("tags")) {
        is Property.Sequence -> tags.values
        is Property.Scalar -> listOf(tags.value)
        else -> emptyList()
    }

    /** What to call the note wherever a person sees it. Null when it has no title, no text and only a technical name.
     * It is neither an address nor an identity: several notes may share it. */
    public val heading: String? get() = title ?: project?.takeIf { kind == NoteKind.PROJECT } ?: lead
        ?: FileNames.readable(version.address.name)

    /** Neither a thing of its own list nor a file that cannot be understood. An unknown type is a note, too. */
    public val plain: Boolean get() = kind == NoteKind.NOTE && inboxPreview == null && !invalidHeader

    /** The header has a project that is not one line of text, or spells the key in another case.
     * No command replaces it, only the user may. */
    public val oddProject: Boolean get() = project == null &&
        (invalidHeader || properties.keys.any { it.equals("project", ignoreCase = true) })

    /** AssignProject takes it. A task has the same choice in its card. */
    public val assignable: Boolean get() = plain && !oddProject

    /** There are no properties at all, so the first one also brings the header. */
    public val bare: Boolean get() = !invalidHeader && properties.isEmpty()

    /** The first property that keeps the note out of the lists or makes them wrong. */
    public val issue: Issue? get() = when {
        invalidHeader -> Issue.HEADER
        kind != NoteKind.NOTE && project == null -> Issue.PROJECT
        kind == NoteKind.TASK && status == null -> Issue.STATUS
        kind == NoteKind.TASK && priority == null && property("priority") != Property.Missing -> Issue.PRIORITY
        else -> null
    }
}

public enum class Issue { HEADER, PROJECT, STATUS, PRIORITY }

public data class NoteQuery(
    val project: String? = null,
    val type: String? = null,
    val status: TaskStatus? = null,
    val priority: Priority? = null,
)

public class KnowledgeIndex internal constructor(internal val notes: Map<String, KnowledgeNote>) {
    public fun get(noteId: String): KnowledgeNote? = notes[noteId]

    public fun query(filter: NoteQuery = NoteQuery()): List<KnowledgeNote> = notes.values.filter {
        (filter.project == null || it.project == filter.project) &&
            (filter.type == null || it.type == filter.type) &&
            (filter.status == null || it.status == filter.status) &&
            (filter.priority == null || it.priority == filter.priority)
    }.sortedWith(compareBy({ it.priority?.ordinal ?: Int.MAX_VALUE }, { it.path }))

    /** Indexed notes in these folders only, without sorting the whole index. */
    @HiddenFromObjC
    public fun folderNotes(folders: Set<String>): Map<String, List<KnowledgeNote>> =
        notes.values.filter { it.version.address.folder in folders }.groupBy { it.version.address.folder }

    /** The version alone does not tell: a note with a draft keeps it although its file has another text by now. */
    @HiddenFromObjC
    public fun same(other: KnowledgeIndex): Boolean = notes == other.notes

    @HiddenFromObjC
    public fun updated(changed: List<KnowledgeNote>, gone: Set<String>): KnowledgeIndex = if (changed.isEmpty() && gone.isEmpty()) {
        this
    } else {
        KnowledgeIndex(
            buildMap(notes.size + changed.size) {
                putAll(notes)
                for (id in gone) remove(id)
                for (note in changed) put(note.version.noteId, note)
            },
        )
    }
}

@HiddenFromObjC
public fun knowledgeIndex(notes: List<KnowledgeNote>): KnowledgeIndex = KnowledgeIndex(notes.associateBy { it.version.noteId })
