package com.ifyou.axonory.workflow

import com.ifyou.axonory.knowledge.*
import com.ifyou.axonory.vault.*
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
data class ChangePriority(val expected: Version, val target: Priority) : WorkflowCommand
data class AssignProject(val expected: Version, val project: Version) : WorkflowCommand
data class Capture(val vaultId: String, val text: String, val noteId: String = Uuid.random().toString()) : WorkflowCommand
enum class Classification { TASK, NOTE }
data class Triage(
    val expected: Version, val project: Version, val kind: Classification, val title: String,
    val priority: Priority? = null
) : WorkflowCommand
data class WriteResult(val status: Status, val saved: Version? = null)

/** What takes notes out of the lists and brings them back. */
sealed interface Removal
/** Nothing is deleted along with a project. With a target its cards first move there, one file after another. */
data class Delete(val expected: Version, val target: Version? = null) : Removal
data class Restore(val expected: Version) : Removal
data class Purge(val expected: Version) : Removal
/** The message is meant for the user. */
data class RemovalResult(val status: Status, val message: String)

/** A deleted note. It is damaged when its text is gone or was changed outside, then it cannot be restored. */
class Trashed internal constructor(val version: Version, val removed: Long, note: KnowledgeNote?) {
    val path get() = version.address.path
    val damaged = note == null
    /** The project that this note describes. */
    val project = note?.takeIf { it.type == "project" }?.project
    val kind = when {
        project != null -> "Проект"
        note?.type == "task" -> "Задача"
        else -> "Заметка"
    }
    val title = note?.title ?: project
        ?: note?.inboxPreview?.lineSequence()?.map { it.trim() }?.firstOrNull { it.isNotEmpty() }?.take(120)
        ?: version.address.name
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

    fun rebuild(): Status {
        val notes = mutableListOf<KnowledgeNote>()
        val result = store.scan { notes += it }
        index = if (result.status == Status.OK) knowledgeIndex(notes) else null
        problem = result.problem
        skipped = result.skipped
        return result.status
    }

    // Refresh before resolving a cross-document reference, including recovery of pending creates.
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
        val status = rebuild()
        if (status != Status.OK) return WriteResult(status)
        val project = resolve(command.project) ?: return WriteResult(Status.CONFLICT)
        return create(command.destination, command.noteId, NewNote.Task(command.title, project, command.priority))
    }

    fun execute(command: Capture): WriteResult {
        if (command.vaultId != store.identity) return WriteResult(Status.CONFLICT)
        if (command.text.isBlank()) return WriteResult(Status.FAILED)
        val address = Paths.document(store.identity, "Inbox-${command.noteId}.md") ?: return WriteResult(Status.FAILED)
        val status = rebuild()
        if (status != Status.OK) return WriteResult(status)
        return create(address, command.noteId, NewNote.Thought(command.text))
    }

    fun execute(command: Triage): WriteResult {
        val task = command.kind == Classification.TASK
        if (!validLabel(command.title) || !task && command.priority != null) return WriteResult(Status.FAILED)
        val status = rebuild()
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
        return replace(note, changes)
    }

    fun execute(command: Removal): RemovalResult = when (command) {
        is Delete -> delete(command)
        is Restore -> restore(command)
        is Purge -> store.purge(command.expected).let {
            if (it.status == Status.OK) RemovalResult(Status.OK, "Удалено навсегда")
            else RemovalResult(it.status, "Удаление не подтверждено" + it.reason())
        }
    }

    private fun Written.reason() = problem?.let { ". $it" } ?: ". Проверьте доступ к хранилищу и повторите."

    private fun delete(command: Delete): RemovalResult {
        val moved = command.target?.let { target ->
            val status = rebuild()
            if (status != Status.OK) return RemovalResult(status, "Не удалось прочитать карточки проекта. Ничего не изменено.")
            // A project that is gone was deleted by this very command, or the vault will refuse.
            val listed = index!!.get(command.expected.noteId) ?: return@let ""
            val project = listed.takeIf { it.version == command.expected && it.type == "project" }
            val destination = resolve(target)
            val name = project?.project
            if (name == null || destination == null || destination == name) {
                return RemovalResult(Status.CONFLICT, "Проект изменился, пока окно было открыто. Ничего не изменено.")
            }
            val cards = index!!.cards(name)
            for ((done, card) in cards.withIndex()) {
                val result = replace(card, mapOf(NoteField.PROJECT to destination))
                if (result.status != Status.OK) return RemovalResult(result.status, "Перенесено карточек: $done из ${cards.size}. " +
                    "Не удалось изменить ${card.path}, проверьте файл и черновик. Проект не удалён.")
            }
            if (cards.isEmpty()) "" else " Карточек перенесено в «$destination»: ${cards.size}."
        }.orEmpty()
        val result = store.delete(command.expected)
        index = null
        return if (result.status == Status.OK) RemovalResult(Status.OK, "Перемещено в корзину.$moved")
            else RemovalResult(result.status, "Не удалено" + result.reason() + moved)
    }

    /** Reads the vault only, the index stays as it is. */
    fun trash(): TrashList {
        val items = mutableListOf<Trashed>()
        val result = store.trash { version, removed, note -> items += Trashed(version, removed, note) }
        return TrashList(items.takeIf { result.status == Status.OK })
    }

    private fun restore(command: Restore): RemovalResult {
        val project = trash().items?.find { it.version == command.expected }?.project
        val status = if (project == null) Status.OK else rebuild()
        if (status != Status.OK) return RemovalResult(status, "Не удалось проверить, нет ли проекта с таким именем. Ничего не изменено.")
        if (project != null && index!!.projects(project).isNotEmpty()) {
            return RemovalResult(Status.CONFLICT, "Проект «$project» уже есть. Второе описание помешало бы работать с ним. Ничего не изменено.")
        }
        val result = store.restore(command.expected)
        index = null
        val path = result.note?.path
        return when {
            result.status != Status.OK || path == null -> RemovalResult(result.status.takeIf { it != Status.OK } ?: Status.FAILED,
                "Не восстановлено" + (result.problem?.let { ". $it" } ?: ". Проверьте доступ к хранилищу" +
                    command.expected.address.folder.let { if (it.isEmpty()) "." else " и папку «$it»." }))
            path != command.expected.address.path -> RemovalResult(Status.OK, "Прежнее имя занято. Восстановлено как $path")
            else -> RemovalResult(Status.OK, "Восстановлено · $path")
        }
    }

    private fun resolve(version: Version) = index!!.projectName(version)

    private fun create(id: DocumentId, noteId: String, content: NewNote): WriteResult {
        if (id.vault != store.identity) return WriteResult(Status.CONFLICT)
        if (!validLabel(id.name.dropLast(3))) return WriteResult(Status.FAILED)
        return finish(store.create(noteId, id.path, content))
    }

    fun execute(command: AssignProject): WriteResult {
        val status = rebuild()
        if (status != Status.OK) return WriteResult(status)
        val target = resolve(command.project) ?: return WriteResult(Status.CONFLICT)
        return edit(command.expected, NoteField.PROJECT, target)
    }

    fun execute(command: ChangePriority): WriteResult {
        val note = index?.get(command.expected.noteId)
        if (note?.version == command.expected && note.priority == command.target) return WriteResult(Status.FAILED)
        return edit(command.expected, NoteField.PRIORITY, command.target.token)
    }

    fun execute(command: ChangeStatus): StatusChangeResult {
        val previous = index?.get(command.expected.noteId)?.status
        val result = edit(command.expected, NoteField.STATUS, command.target.token)
        return StatusChangeResult(result.status, result.saved?.let { StatusChanged(command, checkNotNull(previous), it) })
    }

    private fun edit(expected: Version, field: NoteField, target: String): WriteResult {
        val snapshot = index ?: return WriteResult(Status.FAILED)
        val note = snapshot.get(expected.noteId)
        if (note?.version != expected) return WriteResult(Status.CONFLICT)
        if (note.type != "task" || note.status == null || note.property(field.key) == Property.Scalar(target) ||
            field == NoteField.PRIORITY && note.priority == null && note.property(field.key) != Property.Missing ||
            field == NoteField.PROJECT && note.project == null && note.property(field.key) != Property.Missing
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
        index = index!!.updated(note)
        return WriteResult(Status.OK, note.version)
    }
}
