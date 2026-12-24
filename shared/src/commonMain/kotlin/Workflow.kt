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

private fun validLabel(value: String) = value.isNotBlank() && value == value.trim() &&
    value.length <= 1024 && value.encodeToByteArray().decodeToString() == value &&
    value.none { it.isISOControl() || it in "\u2028\u2029\uFEFF\uFFFE\uFFFF" }

internal fun projectKey(name: String) = nfc(name).lowercase()

/** Descriptions whose keys differ only in case or Unicode form collide. */
internal fun KnowledgeIndex.projects(name: String): List<KnowledgeNote> {
    val normalized = projectKey(name)
    return query(NoteQuery(type = "project")).filter { it.project?.let(::projectKey) == normalized }
}

internal fun validProject(name: String) = validLabel(name) && Paths.validName(name)

/** The only rule for a project that commands accept. Views use it to offer the same projects. */
internal fun KnowledgeIndex.projectName(version: Version): String? {
    val note = get(version.noteId) ?: return null
    return note.project?.takeIf { note.version == version && validProject(it) &&
        projects(it).singleOrNull()?.version == version }
}

/** Confined with WorkingVault to one serial worker. Hand immutable projections to the UI. */
class Workspace(private val vault: WorkingVault) {
    var index: KnowledgeIndex? = null
        private set
    var problem: Problem? = null
        private set
    /** Notes that the last scan could not read while the rest of the vault stayed usable. */
    var skipped = emptyList<Problem>()
        private set

    fun rebuild(): Status {
        val notes = mutableMapOf<String, KnowledgeNote>()
        val result = vault.scan { version, source -> notes[version.noteId] = describe(version, source) }
        index = if (result.status == Status.OK) KnowledgeIndex(notes) else null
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

    fun execute(command: Capture): WriteResult {
        if (command.vaultId != vault.identity) return WriteResult(Status.CONFLICT)
        if (command.text.isBlank()) return WriteResult(Status.FAILED)
        val address = Paths.document(vault.identity, "Inbox-${command.noteId}.md") ?: return WriteResult(Status.FAILED)
        val status = rebuild()
        if (status != Status.OK) return WriteResult(status)
        return create(address, command.noteId, "---\ntype: note\nstatus: inbox\n---\n" + command.text)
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
            if (task) put("type", "task")
            put("status", if (task) "open" else "filed")
            put("project", project)
            put("title", command.title)
            command.priority?.let { put("priority", it.token) }
        }
        return replace(note, changes)
    }

    private fun resolve(version: Version) = index!!.projectName(version)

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

        return replace(note, mapOf(field to target))
    }

    // Validate each scalar against the preceding patch, then publish the whole document once.
    private fun replace(note: KnowledgeNote, changes: Map<String, String>): WriteResult {
        var patched: String? = null
        val result = vault.replaceCommitted(note.version) { source ->
            val header = parseHeader(source) ?: return@replaceCommitted null
            if (header.values != note.properties) return@replaceCommitted null
            var text = source
            for ((field, target) in changes) {
                val current = if (text === source) header else parseHeader(text) ?: return@replaceCommitted null
                text = current.patch(text, field, target) ?: return@replaceCommitted null
            }
            patched = text
            text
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
