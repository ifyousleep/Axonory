package com.ifyou.axonory.cards

import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.NoteKind
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.presentation.Attempt
import com.ifyou.axonory.presentation.Feature
import com.ifyou.axonory.presentation.run
import com.ifyou.axonory.presentation.store
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.views.Backlog
import com.ifyou.axonory.views.BoardResult
import com.ifyou.axonory.window.Altered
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
import com.ifyou.axonory.window.without
import com.ifyou.axonory.workflow.AssignProject
import com.ifyou.axonory.workflow.ChangePriority
import com.ifyou.axonory.workflow.ChangeStatus
import com.ifyou.axonory.workflow.WorkflowCommand

/** The question which project a note belongs to. */
class Asking(val note: KnowledgeNote, val board: Backlog)

/** A chosen priority. Null is a choice, too: the task gets none. */
data class Level(val priority: Priority?)

/** Unconfirmed edits of one card, shown immediately while the single writer commits them in order. */
data class PendingCard(val id: String, val status: TaskStatus? = null, val priority: Level? = null, val project: String? = null) {
    val active: Boolean get() = status != null || priority != null || project != null
    internal fun with(next: PendingCard) =
        copy(status = next.status ?: status, priority = next.priority ?: priority, project = next.project ?: project)
}

/** Pending has every card with unconfirmed edits by its id. */
data class CardState(val asking: Asking? = null, val pending: Map<String, PendingCard> = emptyMap())

sealed interface CardIntent {
    class Status(val note: KnowledgeNote, val status: TaskStatus) : CardIntent

    /** Null takes the priority away. */
    class Urgency(val note: KnowledgeNote, val priority: Priority?) : CardIntent

    /** Takes back the change that the window tells about. */
    data object Undo : CardIntent

    /** The same command for the card, the menus and a drop on a project. */
    class Assign(val id: String, val project: String) : CardIntent

    /** The projects are read before the question. */
    class Ask(val version: Version) : CardIntent
    data object Keep : CardIntent
}

sealed interface CardLabel {
    /** Closed: this very change has made the task done. */
    data class Saved(val closed: Boolean) : CardLabel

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

    class Pending(val pending: Map<String, PendingCard>) : CardMessage
    data object Reset : CardMessage
}

internal class CardSteps(window: WindowSteps) : VaultSteps<CardIntent, CardState, CardMessage, CardLabel>(window) {
    private val desk = window.desk
    private var running: PendingCard? = null

    /** Edits that wait for the running one. Seen is the revision that the user has acted on.
     * It is null for a note that this store itself has just been changing. */
    private class Waiting(val card: PendingCard, val seen: Version?, val to: Place?)
    private val waiting = linkedMapOf<String, Waiting>()

    override fun forget() {
        running = null
        waiting.clear()
        dispatch(CardMessage.Reset)
    }

    override fun executeIntent(intent: CardIntent) = when (intent) {
        is CardIntent.Status -> onStatus(intent.note, intent.status)

        is CardIntent.Urgency -> onUrgency(intent.note, intent.priority)

        CardIntent.Undo -> undo()

        is CardIntent.Assign -> {
            dispatch(CardMessage.Asked(null))
            assign(intent.id, intent.project)
        }

        is CardIntent.Ask -> ask(intent.version)

        CardIntent.Keep -> dispatch(CardMessage.Asked(null))
    }

    private fun onStatus(note: KnowledgeNote, status: TaskStatus) {
        val edit = PendingCard(note.version.noteId, status = status)
        if (running != null) return enqueue(edit, note.version)
        if (note.status != status) change(note, ChangeStatus(note.version, status), pending = edit)
    }

    private fun onUrgency(note: KnowledgeNote, priority: Priority?) {
        val edit = PendingCard(note.version.noteId, priority = Level(priority))
        if (running != null) return enqueue(edit, note.version)
        if (note.priority != priority) change(note, ChangePriority(note.version, priority), pending = edit)
    }

    /** The command names the revision that the change has left, so an edit made since then stays. */
    private fun undo() {
        val altered = window.now.altered ?: return
        if (desk.busy || running != null) return
        val (note, before) = altered.note to altered.before
        val id = note.version.noteId
        val status = before.status
        if (status != null && status != note.status) {
            change(note, ChangeStatus(note.version, status), pending = PendingCard(id, status = status), undone = altered)
        } else {
            val pending = PendingCard(id, priority = Level(before.priority))
            change(note, ChangePriority(note.version, before.priority), pending = pending, undone = altered)
        }
    }

    private fun enqueue(edit: PendingCard, seen: Version, to: Place? = null) {
        val base = waiting[edit.id]
        waiting[edit.id] = Waiting(
            base?.card?.with(edit) ?: edit,
            if (base != null) base.seen else seen.takeIf { running?.id != edit.id },
            to ?: base?.to,
        )
        publishPending()
    }

    private fun publishPending() {
        val cards = linkedMapOf<String, PendingCard>()
        running?.let { cards[it.id] = it }
        for ((id, next) in waiting) cards[id] = cards[id]?.with(next.card) ?: next.card
        dispatch(CardMessage.Pending(cards))
    }

    private fun clearPending() {
        running = null
        waiting.clear()
        dispatch(CardMessage.Pending(emptyMap()))
    }

    private fun assignDestination(place: Place, now: WindowState, id: String, task: Boolean, project: String): Place = when {
        place.card != id -> place
        now.columns -> now.without(place)
        task -> place.copy(route = Route.Project(project))
        else -> place
    }

    /** Where the window goes when a note leaves its project. With columns the neighbour is next, otherwise a card stays
     * open in its new project, read or edited, and an open note above the list it was opened from. */
    fun assign(id: String, project: String, to: Place? = null) {
        val now = window.now
        val place = now.place ?: return
        val note = now.board?.note(id)
        val target = now.receiving(project)
        val busyOther = desk.busy && running?.id != id
        val canAssign = !busyOther && note != null && target != null && now.assignable(id, project)
        if (!canAssign) return publish(CardLabel.Unassigned)
        val next = to ?: assignDestination(place, now, id, note.kind == NoteKind.TASK, project)
        if (running?.id == id) return enqueue(PendingCard(id, project = project), note.version, to)
        val columns = now.columns
        change(note, AssignProject(note.version, target), next, pending = PendingCard(id, project = project)) {
            afterAssign(note, project, place, next, columns, to)
        }
    }

    private fun afterAssign(note: KnowledgeNote, project: String, origin: Place, next: Place, columns: Boolean, explicit: Place?) {
        val id = note.version.noteId
        val task = note.kind == NoteKind.TASK
        when {
            !columns -> if (!task || explicit != null) publish(CardLabel.Assigned(project, note.bare))

            // In a folder the file stays where it is.
            origin.route is Route.Folder -> publish(CardLabel.Assigned(project, note.bare))

            // A list is gone together with its last row, unless it is a project with a description.
            window.now.place?.route != next.route ->
                window.go(Place(if (task) Route.Project(project) else Route.Notes(project), Pick.Card(id)), Column.LIST)

            else -> {
                window.see(Seen.Told(Relocated(id, project, task, note.bare)))
                window.focus(Column.LIST)
            }
        }
    }

    /** The same card goes first, then the others in the order of their first edits. */
    private fun drainQueue(id: String) {
        running = null
        if (desk.busy) return clearPending()
        while (true) {
            val next = waiting[id] ?: waiting.values.firstOrNull() ?: return clearPending()
            waiting -= next.card.id
            val fresh = window.now.board?.note(next.card.id)
            if (fresh != null && proceed(fresh, next)) return
        }
    }

    /** False when nothing is left to change. */
    private fun proceed(fresh: KnowledgeNote, next: Waiting): Boolean {
        val card = next.card
        val expected = next.seen ?: fresh.version
        fun later(rest: PendingCard) {
            if (rest.active) waiting[rest.id] = Waiting(rest, null, next.to)
        }
        when {
            card.status != null && fresh.status != card.status -> {
                later(card.copy(status = null))
                change(fresh, ChangeStatus(expected, card.status), pending = PendingCard(card.id, status = card.status))
            }

            card.priority != null && fresh.priority != card.priority.priority -> {
                later(card.copy(priority = null))
                change(fresh, ChangePriority(expected, card.priority.priority), pending = PendingCard(card.id, priority = card.priority))
            }

            card.project != null && fresh.project != card.project -> drainProject(fresh, card.project, next.to)

            else -> return false
        }
        return true
    }

    private fun drainProject(fresh: KnowledgeNote, project: String, to: Place?) {
        val id = fresh.version.noteId
        val now = window.now
        val origin = now.place
        val target = now.receiving(project)
        if (origin == null || target == null || !now.assignable(id, project)) {
            clearPending()
            publish(CardLabel.Unassigned)
            return
        }
        val columns = now.columns
        val next = to ?: assignDestination(origin, now, id, fresh.kind == NoteKind.TASK, project)
        change(fresh, AssignProject(fresh.version, target), next, pending = PendingCard(id, project = project)) {
            afterAssign(fresh, project, origin, next, columns, to)
        }
    }

    private fun change(
        note: KnowledgeNote,
        command: WorkflowCommand,
        to: Place? = null,
        pending: PendingCard? = null,
        undone: Altered? = null,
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
            failed = { refuse(id, undone) },
        ) { refused ->
            if (refused == null) {
                publish(CardLabel.Saved((command as? ChangeStatus)?.target == TaskStatus.DONE))
                done()
                if (undone == null) offer(note, command)
                drainQueue(id)
                return@run
            }
            refuse(id, undone)
            val blamed = window.now.place?.card == id && window.now.failure == null
            if (blamed) window.see(Seen.Blamed(Blame(id, refused.refusal)))
            publish(CardLabel.Unsaved(blamed))
        }
    }

    /** Everything that waited goes back, too, so that the reason of the refusal stays in sight.
     * An undo can be repeated while the note is the one that it knows. */
    private fun refuse(id: String, undone: Altered?) {
        clearPending()
        if (undone != null && window.now.board?.note(id)?.version == undone.note.version) {
            window.see(Seen.Changed(Altered(undone.note, undone.before)))
        }
    }

    /** An open card shows its state and the way back by itself. */
    private fun offer(before: KnowledgeNote, command: WorkflowCommand) {
        val id = before.version.noteId
        val property = command is ChangeStatus || command is ChangePriority
        if (!property || window.now.place?.card == id) return
        val note = window.now.board?.note(id) ?: return
        window.see(Seen.Changed(Altered(note, before)))
    }

    private fun ask(version: Version) {
        val reader = window.reader() ?: return
        val project = window.now.place?.project
        if (desk.busy || !window.now.working) return
        window.quiet()
        desk.run(Attempt.READ_LISTS, { checkNotNull(reader.glance(project)) }) { result ->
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
