package com.ifyou.axonory.cards

import com.ifyou.axonory.knowledge.*
import com.ifyou.axonory.presentation.*
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.views.*
import com.ifyou.axonory.window.*
import com.ifyou.axonory.workflow.*

/** The question which project a note belongs to. */
class Asking(val note: KnowledgeNote, val board: Backlog)

data class CardState(val asking: Asking? = null)

sealed interface CardIntent {
    class Status(val note: KnowledgeNote, val status: TaskStatus) : CardIntent
    class Urgency(val note: KnowledgeNote, val priority: Priority) : CardIntent
    /** The same command for the card, the menus and a drop on a project. */
    class Assign(val id: String, val project: String) : CardIntent
    /** The projects are read before the question. */
    class Ask(val version: Version) : CardIntent
    data object Keep : CardIntent
}

sealed interface CardLabel {
    data object Saved : CardLabel
    /** Blamed: the reason stands on the card itself. */
    class Unsaved(val blamed: Boolean) : CardLabel
    /** Told in words because the note did not leave a list. */
    class Assigned(val project: String, val bare: Boolean) : CardLabel
    data object Unassigned : CardLabel
    class Read(val result: BoardResult) : CardLabel
    /** The note is not the one that the user has seen. */
    data object Changed : CardLabel
}

/** Tasks and the projects that take them. */
class CardStore private constructor(internal val steps: CardSteps) : Feature<CardIntent, CardState, CardLabel>(
    store("Cards", CardState(), { steps }) { CardState(it.asking) }
) {
    constructor(window: WindowStore) : this(CardSteps(window.steps))
}

/** Null takes the question away. */
internal class Asked(val asking: Asking?)

internal class CardSteps(window: WindowSteps) : VaultSteps<CardIntent, CardState, Asked, CardLabel>(window) {
    private val desk = window.desk

    override fun forget() = dispatch(Asked(null))

    override fun executeIntent(intent: CardIntent) = when (intent) {
        is CardIntent.Status -> if (intent.note.status != intent.status) change(intent.note, ChangeStatus(intent.note.version, intent.status)) else Unit
        is CardIntent.Urgency -> if (intent.note.priority != intent.priority) change(intent.note, ChangePriority(intent.note.version, intent.priority)) else Unit
        is CardIntent.Assign -> {
            dispatch(Asked(null))
            assign(intent.id, intent.project)
        }
        is CardIntent.Ask -> ask(intent.version)
        CardIntent.Keep -> dispatch(Asked(null))
    }

    /** Where the window goes when a note leaves its project. With columns the neighbour is next, otherwise a card stays
     * open in its new project and an open text above the list it was opened from. */
    fun assign(id: String, project: String, to: Place? = null) {
        val now = window.now
        val place = now.place ?: return
        val note = now.board?.note(id)
        val target = now.receiving(project)
        val canAssign = !desk.busy && note != null && target != null && now.assignable(id, project)
        if (!canAssign) return publish(CardLabel.Unassigned)
        val task = note.type == "task"
        val next = to ?: when {
            place.card != id -> place
            now.columns -> now.without(place)
            task && !place.source -> place.copy(route = Route.Project(project))
            else -> place
        }
        change(note, AssignProject(note.version, target), next) {
            when {
                !now.columns -> if (!task || to != null) publish(CardLabel.Assigned(project, note.bare))
                // In a folder the file stays where it is.
                place.route is Route.Folder -> publish(CardLabel.Assigned(project, note.bare))
                // A list is gone together with its last row, unless it is a project with a description.
                window.now.place?.route != place.route ->
                    window.go(Place(if (task) Route.Project(project) else Route.Notes(project), Pick.Card(id)), Column.LIST)
                else -> {
                    window.see(Seen.Told(Relocated(id, project, task, note.bare)))
                    window.focus(Column.LIST)
                }
            }
        }
    }

    private fun change(note: KnowledgeNote, command: WorkflowCommand, to: Place? = null, done: () -> Unit = {}) {
        if (desk.busy) return
        val id = note.version.noteId
        val project = (command as? AssignProject)?.let { window.now.board?.note(it.project.noteId)?.project }
        window.see(Seen.Blamed(null))
        window.quiet()
        window.commands.run(command, to, if (command is AssignProject) Attempt.ASSIGN else Attempt.CHANGE, stays = !window.now.columns,
            // A refusal only means that nothing was confirmed. The lists may show that the file was written after all.
            proof = { project != null && it.note(id)?.project == project }) { refused ->
            if (refused == null) {
                publish(CardLabel.Saved)
                return@run done()
            }
            val blamed = window.now.place?.card == id && window.now.failure == null
            if (blamed) window.see(Seen.Blamed(Blame(id, refused.refusal)))
            publish(CardLabel.Unsaved(blamed))
        }
    }

    private fun ask(version: Version) {
        val reader = window.reader() ?: return
        val project = window.now.place?.project
        if (desk.busy || !window.now.working) return
        window.quiet()
        desk.run(Attempt.READ_LISTS, { reader.glance(project)!! }) { result ->
            window.see(Seen.Accepted(result))
            val board = result.board
            val note = board?.note(version.noteId)
            when {
                board == null -> publish(CardLabel.Read(result))
                note?.version != version || !note.assignable -> publish(CardLabel.Changed)
                else -> dispatch(Asked(Asking(note, board)))
            }
        }
    }
}
