package com.ifyou.axonory.trash

import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.presentation.Attempt
import com.ifyou.axonory.presentation.Feature
import com.ifyou.axonory.presentation.run
import com.ifyou.axonory.presentation.store
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.views.BoardResult
import com.ifyou.axonory.views.Impact
import com.ifyou.axonory.window.Seen
import com.ifyou.axonory.window.VaultSteps
import com.ifyou.axonory.window.WindowSteps
import com.ifyou.axonory.window.WindowStore
import com.ifyou.axonory.workflow.Delete
import com.ifyou.axonory.workflow.Purge
import com.ifyou.axonory.workflow.Removal
import com.ifyou.axonory.workflow.Restore
import com.ifyou.axonory.workflow.Trashed

/** A note on its way to the trash. The target is the project that takes the cards of a deleted one. */
data class Removing(val note: KnowledgeNote, val impact: Impact?, val target: Version? = null) {
    val version get() = note.version
}

data class TrashState(
    /** The question before a note goes to the trash. */
    val removing: Removing? = null,
    /** The question before a note is gone for good. */
    val purging: Trashed? = null,
)

sealed interface TrashIntent {
    /** The question names what a deletion touches, so the lists are read first. */
    class Ask(val version: Version) : TrashIntent

    /** Null leaves the cards in the project. */
    class Aim(val target: Version?) : TrashIntent
    data object Delete : TrashIntent
    class AskPurge(val item: Trashed) : TrashIntent

    /** Erases the note of the open question. Without the question nothing is erased. */
    data object Purge : TrashIntent
    class Restore(val item: Trashed) : TrashIntent

    /** Closes both questions. */
    data object Keep : TrashIntent
}

sealed interface TrashLabel {
    /** The lists that the question was made from. */
    class Read(val result: BoardResult) : TrashLabel

    /** The note is not the one that the user has seen. */
    data object Changed : TrashLabel
}

/** The questions before a note is deleted. The core decides, and the window goes where the note has left it. */
class TrashStore(window: WindowStore) :
    Feature<TrashIntent, TrashState, TrashLabel>(
        store(
            "Trash",
            TrashState(),
            { TrashSteps(window.steps) },
        ) { question: Question ->
            TrashState(question.removing, question.purging)
        },
    )

private class Question(val removing: Removing? = null, val purging: Trashed? = null)

private class TrashSteps(window: WindowSteps) : VaultSteps<TrashIntent, TrashState, Question, TrashLabel>(window) {
    override fun forget() = dispatch(Question())

    override fun executeIntent(intent: TrashIntent) = when (intent) {
        is TrashIntent.Ask -> ask(intent.version)
        is TrashIntent.Aim -> state.removing?.let { dispatch(Question(it.copy(target = intent.target))) } ?: Unit
        TrashIntent.Delete -> state.removing?.let { change(Attempt.DELETE, Delete(it.version, it.target), it) } ?: Unit
        is TrashIntent.AskPurge -> dispatch(Question(purging = intent.item))
        TrashIntent.Purge -> state.purging?.let { change(Attempt.CHANGE_TRASH, Purge(it.version)) } ?: Unit
        is TrashIntent.Restore -> change(Attempt.CHANGE_TRASH, Restore(intent.item.version))
        TrashIntent.Keep -> dispatch(Question())
    }

    private fun ask(version: Version) {
        val services = window.services ?: return
        val scenarios = services.scenarios ?: return
        val project = window.now.place?.project ?: window.now.scope
        if (window.desk.busy) return
        window.desk.run(Attempt.ASK_DELETE, { scenarios.glance(project) }) { result ->
            if (window.services !== services) return@run
            if (result.board != null) window.see(Seen.Accepted(result))
            publish(TrashLabel.Read(result))
            val note = result.board?.note(version.noteId)
            when {
                result.board == null -> Unit
                note?.version != version -> publish(TrashLabel.Changed)
                else -> dispatch(Question(Removing(note, result.board?.impact(version.noteId))))
            }
        }
    }

    private fun change(attempt: Attempt, command: Removal, removing: Removing? = null) {
        if (window.desk.busy) return
        dispatch(Question())
        window.commands.remove(attempt, command, removing)
    }
}
