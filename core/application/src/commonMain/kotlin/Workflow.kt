package com.ifyou.axonory.workflow

import com.ifyou.axonory.knowledge.*
import com.ifyou.axonory.vault.*
import kotlin.native.HiddenFromObjC
import kotlin.uuid.Uuid

sealed interface WorkflowCommand
data class ChangeStatus(val expected: Version, val target: TaskStatus) : WorkflowCommand
data class StatusChanged(val command: ChangeStatus, val previous: TaskStatus, val saved: Version)
data class StatusChangeResult(val status: Status, val event: StatusChanged? = null)

/** Retain noteId and destination across retries. A collision never counts as success. */
data class CreateProject(
    val destination: DocumentId, val name: String, val noteId: String = Uuid.random().toString()
) : WorkflowCommand
data class CreateTask(
    val destination: DocumentId, val project: Version, val title: String, val priority: Priority,
    val noteId: String = Uuid.random().toString()
) : WorkflowCommand
/** An empty note of a project, ready to be written. */
data class CreateNote(
    val destination: DocumentId, val project: Version, val title: String, val noteId: String = Uuid.random().toString()
) : WorkflowCommand
data class ChangePriority(val expected: Version, val target: Priority) : WorkflowCommand
/** For tasks and notes. A thought from the Inbox needs a Triage. */
data class AssignProject(val expected: Version, val project: Version) : WorkflowCommand
data class Capture(val vaultId: String, val text: String, val noteId: String = Uuid.random().toString()) : WorkflowCommand
/** The key belongs to the text. An unconfirmed thought is sent again with the same one, so a retry never makes a twin. */
@HiddenFromObjC
fun captureAgain(vaultId: String, text: String, unconfirmed: Capture?) =
    unconfirmed?.takeIf { it.vaultId == vaultId && it.text == text } ?: Capture(vaultId, text)
enum class Classification { TASK, NOTE }
/** With a path the note also gets a new name. Null leaves the file where it is. */
data class Triage(
    val expected: Version, val project: Version, val kind: Classification, val title: String,
    val priority: Priority? = null, val path: String? = null
) : WorkflowCommand
data class WriteResult(val status: Status, val saved: Version? = null)

/** What takes notes out of the lists and brings them back. */
sealed interface Removal
/** Nothing is deleted along with a project. With a target its cards first move there, one file after another. */
data class Delete(val expected: Version, val target: Version? = null) : Removal
data class Restore(val expected: Version) : Removal
data class Purge(val expected: Version) : Removal
class RemovalResult(val status: Status, val outcome: RemovalOutcome)

/** How a removal ended. A refusal changes nothing, except for the cards that it names as moved. */
sealed interface RemovalOutcome {
    class Deleted(val moved: Moved?) : RemovalOutcome
    class NotDeleted(val problem: Problem?, val moved: Moved?) : RemovalOutcome
    data object CardsUnread : RemovalOutcome
    data object ProjectChanged : RemovalOutcome
    /** The project stays, the cards before this one have moved. */
    class CardNotMoved(val path: String, val done: Int, val total: Int) : RemovalOutcome
    class Restored(val path: String, val renamed: Boolean) : RemovalOutcome
    class NotRestored(val problem: Problem?, val folder: String) : RemovalOutcome
    data object NamesUnread : RemovalOutcome
    /** A second description would block the work with the project. */
    class ProjectExists(val project: String) : RemovalOutcome
    data object Purged : RemovalOutcome
    class NotPurged(val problem: Problem?) : RemovalOutcome
}
class Moved(val project: String, val cards: Int)

enum class NoteKind { PROJECT, TASK, NOTE }

/** A deleted note. It is damaged when its text is gone or was changed outside, then it cannot be restored. */
class Trashed internal constructor(val version: Version, val removed: Long, note: KnowledgeNote?) {
    val path get() = version.address.path
    val damaged = note == null
    /** The project that this note describes. */
    val project = note?.takeIf { it.type == "project" }?.project
    val type = when {
        project != null -> NoteKind.PROJECT
        note?.type == "task" -> NoteKind.TASK
        else -> NoteKind.NOTE
    }
    /** As KnowledgeNote.heading. */
    val heading = if (note == null) FileNames.readable(version.address.name) else note.heading
}
/** Null items mean that the trash could not be read. */
class TrashList(val items: List<Trashed>?)

/** Confined with its store to one serial worker. Hand immutable projections to the UI. */
class Workspace(private val store: NoteStore) {
    var index: KnowledgeIndex? = null
        private set
    var problem: Problem? = null
        private set
    /** Notes that the last scan could not read while the rest of the vault stayed usable. */
    var skipped = emptyList<Problem>()
        private set

    /** The last scan was stopped. It has changed nothing here. */
    var stopped = false
        private set

    fun rebuild(watch: ((done: Int, total: Int) -> Boolean)? = null): Status {
        val notes = mutableListOf<KnowledgeNote>()
        val result = store.scan(watch) { notes += it }
        stopped = result.problem?.reason == Reason.STOPPED
        if (stopped) return result.status
        begun = true
        index = if (result.status == Status.OK) knowledgeIndex(notes) else null
        problem = result.problem
        skipped = result.skipped
        return result.status
    }

    private var begun = false

    /** Nobody has read the notes yet, and there is nothing to recall them from. Only a scan helps, which may take long. */
    fun unread(): Boolean {
        if (begun) return false
        val notes = mutableListOf<KnowledgeNote>()
        if (!store.recall { notes += it }) return true
        begun = true
        index = knowledgeIndex(notes)
        return false
    }

    /** The index with everything that the store itself has changed, by any way. Edits from outside are met by the store:
     * it compares every note that a command touches, and the next scan shows the others. */
    fun refresh(): Status {
        val snapshot = index ?: if (begun || unread()) return rebuild() else index!!
        val changed = mutableListOf<KnowledgeNote>()
        val gone = mutableSetOf<String>()
        val result = store.update({ changed += it }, { gone += it })
        if (result.status != Status.OK) return rebuild()
        index = snapshot.updated(changed, gone)
        skipped = result.skipped
        return Status.OK
    }

    /** Before a command that refers to a project. Whatever looks outdated is read again. */
    private fun prepare(project: Version? = null, note: Version? = null): Status {
        val status = refresh()
        if (status != Status.OK) return status
        val known = (project == null || resolve(project) != null && store.holds(project)) &&
            (note == null || index!!.get(note.noteId)?.version == note)
        return if (known) status else rebuild()
    }

    // The name of a new project must be free among all notes, also those that were edited outside a moment ago.
    fun execute(command: CreateProject): WriteResult {
        val name = command.name
        if (!validProject(name)) return WriteResult(Status.FAILED)
        val status = rebuild()
        if (status != Status.OK) return WriteResult(status)
        if (index!!.projects(name).isNotEmpty()) return WriteResult(Status.CONFLICT)
        return create(command.destination, command.noteId, NewNote.Project(name))
    }

    fun execute(command: CreateTask): WriteResult {
        if (!validLabel(command.title)) return WriteResult(Status.FAILED)
        val status = prepare(command.project)
        if (status != Status.OK) return WriteResult(status)
        val project = resolve(command.project) ?: return WriteResult(Status.CONFLICT)
        return create(command.destination, command.noteId, NewNote.Task(command.title, project, command.priority))
    }

    fun execute(command: CreateNote): WriteResult {
        if (!validLabel(command.title)) return WriteResult(Status.FAILED)
        val status = prepare(command.project)
        if (status != Status.OK) return WriteResult(status)
        val project = resolve(command.project) ?: return WriteResult(Status.CONFLICT)
        return create(command.destination, command.noteId, NewNote.Filed(command.title, project))
    }

    fun execute(command: Capture): WriteResult {
        if (command.vaultId != store.identity) return WriteResult(Status.CONFLICT)
        if (command.text.isBlank()) return WriteResult(Status.FAILED)
        val address = Paths.document(store.identity, "Inbox-${command.noteId}.md") ?: return WriteResult(Status.FAILED)
        // A thought refers to no other note, so it does not wait until all of them are read.
        val status = if (unread()) Status.OK else prepare()
        if (status != Status.OK) return WriteResult(status)
        return create(address, command.noteId, NewNote.Thought(command.text))
    }

    fun execute(command: Triage): WriteResult {
        val task = command.kind == Classification.TASK
        if (!validLabel(command.title) || !task && command.priority != null) return WriteResult(Status.FAILED)
        val status = prepare(command.project, command.expected)
        if (status != Status.OK) return WriteResult(status)
        val project = resolve(command.project) ?: return WriteResult(Status.CONFLICT)
        val note = index!!.get(command.expected.noteId)
        if (note?.version != command.expected) return WriteResult(Status.CONFLICT)
        if (note.inboxPreview == null || note.properties.values.any { it == Property.Invalid } ||
            note.property("priority") != Property.Missing && note.priority == null ||
            note.property("project") != Property.Missing && note.project == null ||
            note.property("title") != Property.Missing && note.title == null
        ) return WriteResult(Status.FAILED)

        val changes = buildMap {
            if (task) put(NoteField.TYPE, "task")
            put(NoteField.STATUS, if (task) "open" else "filed")
            put(NoteField.PROJECT, project)
            put(NoteField.TITLE, command.title)
            command.priority?.let { put(NoteField.PRIORITY, it.token) }
        }
        val path = command.path?.takeIf { it != note.path } ?: return replace(note, changes)
        if (!validPath(path) || !store.accepts(note, changes)) return WriteResult(Status.FAILED)
        // The name goes first. Whatever stops the command after it, the thought is still in the Inbox and can be sent again.
        val moved = store.move(note.version, path)
        val renamed = moved.note
        if (moved.status != Status.OK || renamed == null) return finish(moved)
        return replace(renamed, changes)
    }

    private fun validPath(path: String) =
        Paths.document(store.identity, path)?.let { validLabel(it.name.dropLast(3)) } == true

    fun execute(command: Removal): RemovalResult = when (command) {
        is Delete -> delete(command)
        is Restore -> restore(command)
        is Purge -> store.purge(command.expected).let {
            if (it.status == Status.OK) RemovalResult(Status.OK, RemovalOutcome.Purged)
            else RemovalResult(it.status, RemovalOutcome.NotPurged(it.problem))
        }
    }

    private fun delete(command: Delete): RemovalResult {
        val moved = command.target?.let { target ->
            val status = rebuild()
            if (status != Status.OK) return RemovalResult(status, RemovalOutcome.CardsUnread)
            // A project that is gone was deleted by this very command, or the vault will refuse.
            val listed = index!!.get(command.expected.noteId) ?: return@let null
            val project = listed.takeIf { it.version == command.expected && it.type == "project" }
            val destination = resolve(target)
            val name = project?.project
            if (name == null || destination == null || destination == name) {
                return RemovalResult(Status.CONFLICT, RemovalOutcome.ProjectChanged)
            }
            val cards = index!!.cards(name)
            for ((done, card) in cards.withIndex()) {
                val result = replace(card, mapOf(NoteField.PROJECT to destination))
                if (result.status != Status.OK) return RemovalResult(result.status,
                    RemovalOutcome.CardNotMoved(card.path, done, cards.size))
            }
            if (cards.isEmpty()) null else Moved(destination, cards.size)
        }
        val result = store.delete(command.expected)
        if (result.status != Status.OK) index = null
        return if (result.status == Status.OK) RemovalResult(Status.OK, RemovalOutcome.Deleted(moved))
            else RemovalResult(result.status, RemovalOutcome.NotDeleted(result.problem, moved))
    }

    /** Reads the vault only, the index stays as it is. */
    fun trash(): TrashList {
        val items = mutableListOf<Trashed>()
        val result = store.trash { version, removed, note -> items += Trashed(version, removed, note) }
        return TrashList(items.takeIf { result.status == Status.OK })
    }

    private fun restore(command: Restore): RemovalResult {
        // Whether the note describes a project is known only from the trash.
        val items = trash().items ?: return RemovalResult(Status.FAILED, RemovalOutcome.NamesUnread)
        val project = items.find { it.version == command.expected }?.project
        val status = if (project == null) Status.OK else if (unread()) Status.FAILED else rebuild()
        if (status != Status.OK) return RemovalResult(status, RemovalOutcome.NamesUnread)
        if (project != null && index!!.projects(project).isNotEmpty()) {
            return RemovalResult(Status.CONFLICT, RemovalOutcome.ProjectExists(project))
        }
        val result = store.restore(command.expected)
        if (result.status != Status.OK) index = null
        val path = result.note?.path
        if (result.status != Status.OK || path == null) {
            return RemovalResult(result.status.takeIf { it != Status.OK } ?: Status.FAILED,
                RemovalOutcome.NotRestored(result.problem, command.expected.address.folder))
        }
        return RemovalResult(Status.OK, RemovalOutcome.Restored(path, path != command.expected.address.path))
    }

    private fun resolve(version: Version) = index!!.projectName(version)

    private fun create(id: DocumentId, noteId: String, content: NewNote): WriteResult {
        if (id.vault != store.identity) return WriteResult(Status.CONFLICT)
        if (!validLabel(id.name.dropLast(3))) return WriteResult(Status.FAILED)
        return finish(store.create(noteId, id.path, content))
    }

    fun execute(command: AssignProject): WriteResult {
        val status = prepare(command.project, command.expected)
        if (status != Status.OK) return WriteResult(status)
        val target = resolve(command.project) ?: return WriteResult(Status.CONFLICT)
        return edit(command.expected, NoteField.PROJECT, target)
    }

    fun execute(command: ChangePriority): WriteResult {
        val status = prepare(note = command.expected)
        if (status != Status.OK) return WriteResult(status)
        val note = index?.get(command.expected.noteId)
        if (note?.version == command.expected && note.priority == command.target) return WriteResult(Status.FAILED)
        return edit(command.expected, NoteField.PRIORITY, command.target.token)
    }

    fun execute(command: ChangeStatus): StatusChangeResult {
        val status = prepare(note = command.expected)
        if (status != Status.OK) return StatusChangeResult(status)
        val previous = index?.get(command.expected.noteId)?.status
        val result = edit(command.expected, NoteField.STATUS, command.target.token)
        return StatusChangeResult(result.status, result.saved?.let { StatusChanged(command, checkNotNull(previous), it) })
    }

    private fun edit(expected: Version, field: NoteField, target: String): WriteResult {
        val snapshot = index ?: return WriteResult(Status.FAILED)
        val note = snapshot.get(expected.noteId)
        if (note?.version != expected) return WriteResult(Status.CONFLICT)
        val fits = note.type == "task" && note.status != null || field == NoteField.PROJECT && note.assignable
        if (!fits || note.property(field.key) == Property.Scalar(target) ||
            field == NoteField.PRIORITY && note.priority == null && note.property(field.key) != Property.Missing ||
            field == NoteField.PROJECT && note.oddProject
        ) return WriteResult(Status.FAILED)

        return replace(note, mapOf(field to target))
    }

    private fun replace(note: KnowledgeNote, changes: Map<NoteField, String>) = finish(store.change(note, changes))

    private fun finish(result: Written): WriteResult {
        val note = result.note
        if (result.status != Status.OK || note == null) {
            // Publication may have stopped halfway, so nothing read before counts any more.
            index = null
            problem = result.problem
            return WriteResult(if (result.status == Status.OK) Status.FAILED else result.status)
        }
        // The write is confirmed, whether or not the lists can follow it.
        if (begun) refresh()
        return WriteResult(Status.OK, note.version)
    }
}
