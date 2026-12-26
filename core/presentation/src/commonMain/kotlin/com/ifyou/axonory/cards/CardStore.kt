package com.ifyou.axonory.cards

import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.NoteKind
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.knowledge.projects
import com.ifyou.axonory.presentation.Attempt
import com.ifyou.axonory.presentation.Feature
import com.ifyou.axonory.presentation.run
import com.ifyou.axonory.presentation.store
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.views.Backlog
import com.ifyou.axonory.views.BoardResult
import com.ifyou.axonory.window.Blame
import com.ifyou.axonory.window.Column
import com.ifyou.axonory.window.Pick
import com.ifyou.axonory.window.Place
import com.ifyou.axonory.window.Relocated
import com.ifyou.axonory.window.Route
import com.ifyou.axonory.window.Seen
import com.ifyou.axonory.window.VaultSteps
import com.ifyou.axonory.window.WindowState
import com.ifyou.axonory.window.WindowSteps
import com.ifyou.axonory.window.WindowStore
import com.ifyou.axonory.window.above
import com.ifyou.axonory.window.without
import com.ifyou.axonory.workflow.AssignProject
import com.ifyou.axonory.workflow.ChangePriority
import com.ifyou.axonory.workflow.ChangeStatus
import com.ifyou.axonory.workflow.WorkflowCommand

/** The question which project a note belongs to. */
class Asking(val note: KnowledgeNote, val board: Backlog)

/** Unconfirmed card edits shown immediately while the single writer commits them in order. */
data class PendingCard(val id: String, val status: TaskStatus? = null, val priority: Priority? = null, val project: String? = null) {
    val active: Boolean get() = status != null || priority != null || project != null
}

data class CardState(val asking: Asking? = null, val pending: PendingCard? = null)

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
class CardStore private constructor(internal val steps: CardSteps) :
    Feature<CardIntent, CardState, CardLabel>(
        store("Cards", CardState(), { steps }) { message ->
            when (message) {
                is CardMessage.Asked -> copy(asking = message.asking)
                is CardMessage.Pending -> copy(pending = message.pending)
                CardMessage.Reset -> CardState()
            }
        },
    ) {
    constructor(window: WindowStore) : this(CardSteps(window.steps))
}

internal sealed interface CardMessage {
    /** Null takes the question away. */
    class Asked(val asking: Asking?) : CardMessage

    /** Null clears unconfirmed pending edits. */
    class Pending(val pending: PendingCard?) : CardMessage
    data object Reset : CardMessage
}

internal class CardSteps(window: WindowSteps) : VaultSteps<CardIntent, CardState, CardMessage, CardLabel>(window) {
    private val desk = window.desk
    private var running: PendingCard? = null
    private var queued: PendingCard? = null
    private var queuedPlace: Place? = null

    override fun forget() {
        running = null
        queued = null
        queuedPlace = null
        dispatch(CardMessage.Reset)
    }

    override fun executeIntent(intent: CardIntent) = when (intent) {
        is CardIntent.Status -> onStatus(intent.note, intent.status)

        is CardIntent.Urgency -> onUrgency(intent.note, intent.priority)

        is CardIntent.Assign -> {
            dispatch(CardMessage.Asked(null))
            assign(intent.id, intent.project)
        }

        is CardIntent.Ask -> ask(intent.version)

        CardIntent.Keep -> dispatch(CardMessage.Asked(null))
    }

    private fun onStatus(note: KnowledgeNote, status: TaskStatus) {
        val id = note.version.noteId
        if (running?.id == id) return enqueue(id, status = status)
        if (note.status != status) change(note, ChangeStatus(note.version, status), pending = PendingCard(id, status = status))
    }

    private fun onUrgency(note: KnowledgeNote, priority: Priority) {
        val id = note.version.noteId
        if (running?.id == id) return enqueue(id, priority = priority)
        if (note.priority != priority) change(note, ChangePriority(note.version, priority), pending = PendingCard(id, priority = priority))
    }

    private fun enqueue(id: String, status: TaskStatus? = null, priority: Priority? = null, project: String? = null, to: Place? = null) {
        val base = queued?.takeIf { it.id == id } ?: PendingCard(id)
        queued = base.copy(
            status = status ?: base.status,
            priority = priority ?: base.priority,
            project = project ?: base.project,
        )
        if (to != null) queuedPlace = to
        publishPending()
    }

    private fun publishPending() {
        val active = running ?: return dispatch(CardMessage.Pending(null))
        val next = queued?.takeIf { it.id == active.id }
        val merged = PendingCard(
            id = active.id,
            status = next?.status ?: active.status,
            priority = next?.priority ?: active.priority,
            project = next?.project ?: active.project,
        )
        dispatch(CardMessage.Pending(merged.takeIf { it.active }))
    }

    private fun clearPending() {
        running = null
        queued = null
        queuedPlace = null
        dispatch(CardMessage.Pending(null))
    }

    private fun assignDestination(place: Place, now: WindowState, id: String, task: Boolean, project: String): Place = when {
        place.card != id -> place
        now.columns -> now.without(place)
        task && !place.source -> place.copy(route = Route.Project(project))
        else -> place
    }

    /** Where the window goes when a note leaves its project. With columns the neighbour is next, otherwise a card stays
     * open in its new project and an open text above the list it was opened from. */
    fun assign(id: String, project: String, to: Place? = null) {
        val now = window.now
        val place = now.place ?: return
        val note = now.board?.note(id)
        val target = now.receiving(project)
        val busyOther = desk.busy && running?.id != id
        val canAssign = !busyOther && note != null && target != null && now.assignable(id, project)
        if (!canAssign) return publish(CardLabel.Unassigned)
        val next = to ?: assignDestination(place, now, id, note.kind == NoteKind.TASK, project)
        if (running?.id == id) return enqueue(id, project = project, to = to)
        val columns = now.columns
        change(note, AssignProject(note.version, target), next, pending = PendingCard(id, project = project)) {
            afterAssign(note, project, place, columns, to)
        }
    }

    private fun afterAssign(note: KnowledgeNote, project: String, origin: Place, columns: Boolean, explicit: Place?) {
        val id = note.version.noteId
        val task = note.kind == NoteKind.TASK
        when {
            !columns -> if (!task || explicit != null) publish(CardLabel.Assigned(project, note.bare))

            // In a folder the file stays where it is.
            origin.route is Route.Folder -> publish(CardLabel.Assigned(project, note.bare))

            // A list is gone together with its last row, unless it is a project with a description.
            window.now.place?.route != origin.route ->
                window.go(Place(if (task) Route.Project(project) else Route.Notes(project), Pick.Card(id)), Column.LIST)

            else -> {
                window.see(Seen.Told(Relocated(id, project, task, note.bare)))
                window.focus(Column.LIST)
            }
        }
    }

    private fun drainQueue(id: String) {
        val next = queued?.takeIf { it.id == id }
        val to = queuedPlace
        running = null
        if (next == null || desk.busy) return clearPending()
        val fresh = window.now.board?.note(id) ?: return clearPending()
        when {
            next.status != null && fresh.status != next.status -> {
                queued = next.copy(status = null).takeIf { it.active }
                if (queued == null) queuedPlace = null
                change(fresh, ChangeStatus(fresh.version, next.status), pending = PendingCard(id, status = next.status))
            }

            next.priority != null && fresh.priority != next.priority -> {
                queued = next.copy(priority = null).takeIf { it.active }
                if (queued == null) queuedPlace = null
                change(fresh, ChangePriority(fresh.version, next.priority), pending = PendingCard(id, priority = next.priority))
            }

            next.project != null && fresh.project != next.project -> drainProject(fresh, next.project, to)

            else -> clearPending()
        }
    }

    private fun drainProject(fresh: KnowledgeNote, project: String, to: Place?) {
        val id = fresh.version.noteId
        val now = window.now
        val origin = now.place
        queued = null
        queuedPlace = null
        val target = now.receiving(project)
        if (origin == null || target == null || !now.assignable(id, project)) {
            clearPending()
            publish(CardLabel.Unassigned)
            return
        }
        val columns = now.columns
        val next = to ?: assignDestination(origin, now, id, fresh.kind == NoteKind.TASK, project)
        change(fresh, AssignProject(fresh.version, target), next, pending = PendingCard(id, project = project)) {
            afterAssign(fresh, project, origin, columns, to)
        }
    }

    private fun change(
        note: KnowledgeNote,
        command: WorkflowCommand,
        to: Place? = null,
        pending: PendingCard? = null,
        done: () -> Unit = {},
    ) {
        if (desk.busy) return clearPending()
        val id = note.version.noteId
        val project = (command as? AssignProject)?.let { window.now.board?.note(it.project.noteId)?.project }
        running = pending
        publishPending()
        window.see(Seen.Blamed(null))
        window.quiet()
        window.commands.run(
            command,
            to,
            if (command is AssignProject) Attempt.ASSIGN else Attempt.CHANGE,
            stays = !window.now.columns,
            // A refusal only means that nothing was confirmed. The lists may show that the file was written after all.
            proof = { project != null && it.note(id)?.project == project },
            failed = { clearPending() },
        ) { refused ->
            if (refused == null) {
                publish(CardLabel.Saved)
                done()
                drainQueue(id)
                return@run
            }
            clearPending()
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
                else -> dispatch(CardMessage.Asked(Asking(note, board)))
            }
        }
    }
}
