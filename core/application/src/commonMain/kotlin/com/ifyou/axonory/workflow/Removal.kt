package com.ifyou.axonory.workflow

import com.ifyou.axonory.knowledge.FileNames
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.NoteKind
import com.ifyou.axonory.knowledge.cards
import com.ifyou.axonory.vault.Problem
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.vault.Version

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

/** A deleted note. It is damaged when its text is gone or was changed outside, then it cannot be restored. */
class Trashed internal constructor(val version: Version, val removed: Long, note: KnowledgeNote?) {
    val path get() = version.address.path
    val damaged = note == null

    /** The project that this note describes. */
    val project = note?.takeIf { it.kind == NoteKind.PROJECT }?.project
    val type = when {
        project != null -> NoteKind.PROJECT
        note?.kind == NoteKind.TASK -> NoteKind.TASK
        else -> NoteKind.NOTE
    }

    /** As KnowledgeNote.heading. */
    val heading = if (note == null) FileNames.readable(version.address.name) else note.heading
}

/** Null items mean that the trash could not be read. */
class TrashList(val items: List<Trashed>?)
