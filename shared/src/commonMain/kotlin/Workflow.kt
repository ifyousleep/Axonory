package com.ifyou.axonory.workflow

import com.ifyou.axonory.knowledge.*
import com.ifyou.axonory.vault.*

data class ChangeStatus(val expected: Version, val target: TaskStatus)
data class StatusChanged(val command: ChangeStatus, val previous: TaskStatus, val saved: Version)
data class StatusChangeResult(val status: Status, val event: StatusChanged? = null)

/** Confined with WorkingVault to one serial worker. Hand immutable projections to the UI. */
class Workspace(private val vault: WorkingVault) {
    var index: KnowledgeIndex? = null
        private set
    /** The note that made the last rebuild fail, when it is known. */
    var problem: Problem? = null
        private set

    fun rebuild(): Status {
        val notes = mutableMapOf<String, KnowledgeNote>()
        val result = vault.scan { version, source -> notes[version.noteId] = describe(version, source) }
        index = if (result.status == Status.OK) KnowledgeIndex(notes) else null
        problem = result.problem
        return result.status
    }

    fun execute(command: ChangeStatus): StatusChangeResult {
        val expected = command.expected
        val snapshot = index ?: return StatusChangeResult(Status.FAILED)
        val note = snapshot.get(expected.noteId)
        if (note?.version != expected) return StatusChangeResult(Status.CONFLICT)
        val previous = note.status ?: return StatusChangeResult(Status.FAILED)
        if (note.type != "task" || previous == command.target) return StatusChangeResult(Status.FAILED)

        var patched: String? = null
        val result = vault.replaceCommitted(expected) { source ->
            val header = parseHeader(source) ?: return@replaceCommitted null
            if (header.values["type"] != Property.Scalar("task") ||
                header.values["status"] != Property.Scalar(previous.token)) return@replaceCommitted null
            header.patch(source, "status", command.target.token).also { patched = it }
        }
        val saved = result.document?.version
        if (result.status != Status.OK || saved == null) {
            // Publication may have stopped between Markdown and registry commits.
            index = null
            return StatusChangeResult(result.status)
        }
        val event = StatusChanged(command, previous, saved)
        index = snapshot.updated(describe(event.saved, checkNotNull(patched)))
        return StatusChangeResult(Status.OK, event)
    }
}
