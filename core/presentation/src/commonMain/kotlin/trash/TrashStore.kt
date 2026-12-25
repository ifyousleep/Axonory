package com.ifyou.axonory.trash

import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.presentation.*
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.views.*
import com.ifyou.axonory.workflow.*

/** A note on its way to the trash. The target is the project that takes the cards of a deleted one. */
data class Removing(val note: KnowledgeNote, val impact: Impact?, val target: Version? = null) {
    val version get() = note.version
}

data class TrashState(
    /** The question before a note goes to the trash. */
    val removing: Removing? = null,
    /** The question before a note is gone for good. */
    val purging: Trashed? = null,
    /** Null until the trash is opened. Its items are null when it cannot be read. */
    val trash: TrashList? = null
)

sealed interface TrashIntent {
    /** The question names what a deletion touches, so the lists are read first. */
    class Ask(val version: Version) : TrashIntent
    /** Null leaves the cards in the project. */
    class Aim(val target: Version?) : TrashIntent
    data object Delete : TrashIntent
    class AskPurge(val item: Trashed) : TrashIntent
    class Purge(val item: Trashed) : TrashIntent
    class Restore(val item: Trashed) : TrashIntent
    /** Closes both questions. */
    data object Keep : TrashIntent
    data object Open : TrashIntent
    data object Close : TrashIntent
    /** Another vault has a trash of its own. */
    data object Forget : TrashIntent
}

sealed interface TrashLabel {
    /** The lists that the question was made from. */
    class Read(val result: BoardResult) : TrashLabel
    /** The note is not the one that the user has seen. */
    data object Changed : TrashLabel
    data object Unread : TrashLabel
    data object Closed : TrashLabel
}

/** The window behind the trash. */
interface TrashWindow : Queue {
    /** Null for the demo and without a vault. */
    val board: BoardController?
    /** The project that the lists are read for. */
    val project: String?
    /** Where the window goes with a command. */
    fun way(command: Removal, removing: Removing?): Way
}

/** The lists are read for the project. Look runs right after the command, away from the main thread. */
class Way(val project: String?, val look: (Removed) -> Then)

/** Deletion and the trash. The core decides, the questions are asked before. */
class TrashStore(window: TrashWindow) : Feature<TrashIntent, TrashState, TrashLabel>(store("Trash", TrashState(), { TrashSteps(window) }) {
    when (it) {
        is Message.Question -> copy(removing = it.removing, purging = it.purging)
        is Message.Listed -> copy(trash = it.trash)
    }
})

private sealed interface Message {
    class Question(val removing: Removing? = null, val purging: Trashed? = null) : Message
    class Listed(val trash: TrashList?) : Message
}

private class TrashSteps(private val window: TrashWindow) : Steps<TrashIntent, TrashState, Message, TrashLabel>() {
    override fun executeIntent(intent: TrashIntent) {
        when (intent) {
            is TrashIntent.Ask -> ask(intent.version)
            is TrashIntent.Aim -> state.removing?.let { dispatch(Message.Question(it.copy(target = intent.target))) }
            TrashIntent.Delete -> state.removing?.let { change(Attempt.DELETE, Delete(it.version, it.target), it) }
            is TrashIntent.AskPurge -> dispatch(Message.Question(purging = intent.item))
            is TrashIntent.Purge -> change(Attempt.CHANGE_TRASH, Purge(intent.item.version))
            is TrashIntent.Restore -> change(Attempt.CHANGE_TRASH, Restore(intent.item.version))
            TrashIntent.Keep -> dispatch(Message.Question())
            TrashIntent.Open -> open()
            TrashIntent.Close -> if (!window.busy) {
                dispatch(Message.Listed(null))
                publish(TrashLabel.Closed)
            }
            TrashIntent.Forget -> {
                dispatch(Message.Question())
                dispatch(Message.Listed(null))
            }
        }
    }

    private fun ask(version: Version) {
        val board = window.board ?: return
        val project = window.project
        if (window.busy) return
        window.run(Attempt.ASK_DELETE, { board.glance(project) }) { result ->
            publish(TrashLabel.Read(result))
            val note = result.board?.note(version.noteId)
            when {
                result.board == null -> Unit
                note?.version != version -> publish(TrashLabel.Changed)
                else -> dispatch(Message.Question(Removing(note, result.board?.impact(version.noteId))))
            }
        }
    }

    private fun open() {
        val board = window.board ?: return
        if (window.busy) return
        window.run(Attempt.READ_TRASH, { board.trash() }) {
            dispatch(Message.Listed(it))
            if (it.items == null) publish(TrashLabel.Unread)
        }
    }

    private fun change(attempt: Attempt, command: Removal, removing: Removing? = null) {
        val board = window.board ?: return
        if (window.busy) return
        val way = window.way(command, removing)
        val listed = state.trash != null
        dispatch(Message.Question())
        window.run(attempt, {
            val removed = board.remove(way.project, command)
            Pair(if (listed) board.trash() else null, way.look(removed))
        }) { (trash, then) ->
            if (listed) dispatch(Message.Listed(trash))
            then.show()
        }
    }
}
