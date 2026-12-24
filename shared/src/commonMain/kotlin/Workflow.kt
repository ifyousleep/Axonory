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
data class WriteResult(val status: Status, val saved: Version? = null)

private fun validLabel(value: String) = value.isNotBlank() && value == value.trim() &&
    value.length <= 1024 && value.encodeToByteArray().decodeToString() == value &&
    value.none { it.isISOControl() || it in "\u2028\u2029\uFEFF\uFFFE\uFFFF" }

private fun key(name: String) = nfc(name).lowercase()

/** Confined with WorkingVault to one serial worker. Hand immutable projections to the UI. */
class Workspace(private val vault: WorkingVault) {
    var index: KnowledgeIndex? = null
        private set
    var problem: Problem? = null
        private set

    fun rebuild(): Status {
        val notes = mutableMapOf<String, KnowledgeNote>()
        val result = vault.scan { version, source -> notes[version.noteId] = describe(version, source) }
        index = if (result.status == Status.OK) KnowledgeIndex(notes) else null
        problem = result.problem
        return result.status
    }

    // Refresh before resolving a cross-document reference, including recovery of pending creates.
    fun execute(command: CreateProject): WriteResult {
        val name = command.name
        if (!validLabel(name) || !Paths.validName(name)) return WriteResult(Status.FAILED)
        val status = rebuild()
        if (status != Status.OK) return WriteResult(status)
        if (projects(name).isNotEmpty()) return WriteResult(Status.CONFLICT)
        return create(command.destination, command.noteId,
            "---\ntype: project\nproject: ${yamlString(name)}\n---\n# $name\n")
    }

    fun execute(command: CreateTask): WriteResult {
        if (!validLabel(command.title)) return WriteResult(Status.FAILED)
        val status = rebuild()
        if (status != Status.OK) return WriteResult(status)
        val project = resolve(command.project) ?: return WriteResult(Status.CONFLICT)
        val text = "---\ntype: task\ntitle: ${yamlString(command.title)}\nproject: ${yamlString(project)}\n" +
            "status: open\npriority: ${command.priority.token}\n---\n# ${command.title}\n"
        return create(command.destination, command.noteId, text)
    }

    private fun projects(name: String): List<KnowledgeNote> {
        val normalized = key(name)
        return index!!.query(NoteQuery(type = "project")).filter { it.project?.let(::key) == normalized }
    }

    private fun resolve(version: Version): String? {
        val note = index!!.get(version.noteId) ?: return null
        val name = note.project ?: return null
        return name.takeIf { note.version == version && validLabel(it) && Paths.validName(it) &&
            projects(it).singleOrNull()?.version == version }
    }

    private fun create(id: DocumentId, noteId: String, text: String): WriteResult {
        if (id.vault != vault.identity) return WriteResult(Status.CONFLICT)
        if (!validLabel(id.name.dropLast(3)) || parseHeader(text) == null) return WriteResult(Status.FAILED)
        return finish(vault.createCommitted(noteId, id.path, text), text)
    }

    fun execute(command: AssignProject): WriteResult {
        val status = rebuild()
        if (status != Status.OK) return WriteResult(status)
        val target = resolve(command.project) ?: return WriteResult(Status.CONFLICT)
        return edit(command.expected, "project", target)
    }

    fun execute(command: ChangePriority): WriteResult {
        val note = index?.get(command.expected.noteId)
        if (note?.version == command.expected && note.priority == command.target) return WriteResult(Status.FAILED)
        return edit(command.expected, "priority", command.target.token)
    }

    fun execute(command: ChangeStatus): StatusChangeResult {
        val previous = index?.get(command.expected.noteId)?.status
        val result = edit(command.expected, "status", command.target.token)
        return StatusChangeResult(result.status, result.saved?.let { StatusChanged(command, checkNotNull(previous), it) })
    }

    private fun edit(expected: Version, field: String, target: String): WriteResult {
        val snapshot = index ?: return WriteResult(Status.FAILED)
        val note = snapshot.get(expected.noteId)
        if (note?.version != expected) return WriteResult(Status.CONFLICT)
        if (note.type != "task" || note.status == null || note.property(field) == Property.Scalar(target) ||
            field == "priority" && note.priority == null && note.property(field) != Property.Missing ||
            field == "project" && note.project == null && note.property(field) != Property.Missing
        ) return WriteResult(Status.FAILED)

        var patched: String? = null
        val result = vault.replaceCommitted(expected) { source ->
            val header = parseHeader(source) ?: return@replaceCommitted null
            if (header.values != note.properties) return@replaceCommitted null
            header.patch(source, field, target).also { patched = it }
        }
        return finish(result, patched)
    }

    private fun finish(result: VaultResult, text: String?): WriteResult {
        val saved = result.document?.version
        if (result.status != Status.OK || saved == null || text == null) {
            // Publication may have stopped between Markdown and registry commits.
            index = null
            problem = result.problem
            return WriteResult(if (result.status == Status.OK) Status.FAILED else result.status)
        }
        index = index!!.updated(describe(saved, text))
        return WriteResult(Status.OK, saved)
    }
}
