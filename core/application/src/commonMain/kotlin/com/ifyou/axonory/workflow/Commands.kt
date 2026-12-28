package com.ifyou.axonory.workflow

import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.vault.DocumentId
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.vault.Version
import kotlin.native.HiddenFromObjC
import kotlin.uuid.Uuid

sealed interface WorkflowCommand
data class ChangeStatus(val expected: Version, val target: TaskStatus) : WorkflowCommand
data class StatusChanged(val command: ChangeStatus, val previous: TaskStatus, val saved: Version)
data class StatusChangeResult(val status: Status, val event: StatusChanged? = null)

/** Retain noteId and destination across retries. A collision never counts as success. */
data class CreateProject(val destination: DocumentId, val name: String, val noteId: String = Uuid.random().toString()) : WorkflowCommand
data class CreateTask(
    val destination: DocumentId,
    val project: Version,
    val title: String,
    val priority: Priority? = null,
    val noteId: String = Uuid.random().toString(),
) : WorkflowCommand

/** An empty note of a project, ready to be written. */
data class CreateNote(val destination: DocumentId, val project: Version, val title: String, val noteId: String = Uuid.random().toString()) :
    WorkflowCommand

/** Null takes the priority away. */
data class ChangePriority(val expected: Version, val target: Priority?) : WorkflowCommand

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
    val expected: Version,
    val project: Version,
    val kind: Classification,
    val title: String,
    val priority: Priority? = null,
    val path: String? = null,
) : WorkflowCommand

/** The entry goes back to the Inbox as it was before its Triage. Expected is what the Triage has left, path is where the entry was.
 * Whatever has changed since then stays, and the command is refused. */
data class UndoTriage(val expected: Version, val path: String) : WorkflowCommand
data class WriteResult(val status: Status, val saved: Version? = null)
