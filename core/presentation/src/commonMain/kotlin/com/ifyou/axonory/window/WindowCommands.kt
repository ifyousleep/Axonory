package com.ifyou.axonory.window

import com.ifyou.axonory.presentation.Attempt
import com.ifyou.axonory.presentation.run
import com.ifyou.axonory.trash.Removing
import com.ifyou.axonory.views.Backlog
import com.ifyou.axonory.views.BoardResult
import com.ifyou.axonory.workflow.CreateNote
import com.ifyou.axonory.workflow.Purge
import com.ifyou.axonory.workflow.Removal
import com.ifyou.axonory.workflow.Restore
import com.ifyou.axonory.workflow.WorkflowCommand

/** Commands of the core and where the window goes after them. The stores of all functions run them here. */
internal class WindowCommands(private val window: WindowSteps) {
    /** Runs one command. The window moves to the next place only when the core has confirmed it.
     * Proof finds what an unconfirmed command has done after all. An open text stays although its row leaves the list. */
    fun run(
        change: WorkflowCommand,
        to: Place? = null,
        attempt: Attempt = Attempt.CHANGE,
        stays: Boolean = false,
        proof: (Backlog) -> Boolean = { false },
        failed: () -> Unit = {},
        done: (refused: BoardResult?) -> Unit = {},
    ) {
        val services = window.services ?: return
        val place = window.now.place ?: return
        val scenarios = services.scenarios ?: return
        val reader = window.reader() ?: return
        val next = to ?: place
        val same = next == place || keepsText(place, next)
        val whole = window.desk.document?.source == true && same
        val scope = window.now.scope
        // Something new takes the place of the open text. An edit of the text itself waits for its own step.
        val leaving = if (attempt == Attempt.CREATE && next != place) Leaving(window) else null
        val settling = if (settles(change, place)) Leaving(window) else null
        val currentDetails = window.now.details.takeIf { preservesCard(change) && it?.obstacle == null }
        window.desk.run(attempt, {
            executeRun(scenarios, reader, change, place, next, scope, whole, leaving, settling, currentDetails, proof)
        }, {
            if (window.services !== services) return@run
            leaving?.stay()
            settling?.stay()
            failed()
        }) { (result, rejected, screen) ->
            if (window.services !== services) return@run
            if (screen == null) leaving?.stay()
            if (screen == null || rejected) settling?.stay()
            applyRunResult(change, result, rejected, screen, same, stays, done)
        }
    }

    private fun executeRun(
        scenarios: com.ifyou.axonory.views.BoardController,
        reader: Reader,
        change: WorkflowCommand,
        place: Place,
        next: Place,
        scope: String?,
        whole: Boolean,
        leaving: Leaving?,
        settling: Leaving?,
        currentDetails: Details?,
        proof: (Backlog) -> Boolean,
    ): Triple<BoardResult, Boolean, Screen?> {
        val first = scenarios.show(next.project ?: scope, settling?.before(change) ?: change)
        val result = if (first.board == null) scenarios.glance(place.project ?: scope) else first
        val rejected = !first.confirmed && result.board?.let(proof) != true
        // The command is over by now. Trouble with the lists must not look like its failure.
        val keep = currentDetails.takeIf { !rejected && first.confirmed }
        // The command knows the versions of the lists, so the text is saved after it.
        val lists = if (leaving == null || rejected) result else leaving.save(result) { scenarios.glance(next.project ?: scope) }
        return Triple(lists, rejected, reader.again(lists, if (rejected) place else next, whole, keepDetails = keep))
    }

    /** A task may take its open text along into another project. */
    private fun keepsText(place: Place, next: Place) = place.source && next.source && place.card.let { it != null && it == next.card }

    /** The text of a card is edited next to its properties. A note of its own is saved by the user. */
    private fun settles(change: WorkflowCommand, place: Place) = change.expected != null && place.source && place.route is Route.Project

    private fun preservesCard(change: WorkflowCommand): Boolean = change.expected != null

    private fun applyRunResult(
        change: WorkflowCommand,
        result: BoardResult,
        rejected: Boolean,
        screen: Screen?,
        samePlace: Boolean,
        stays: Boolean,
        done: (refused: BoardResult?) -> Unit,
    ) {
        if (rejected && window.desk.document != null) {
            window.see(Seen.Accepted(result)) // the open note stays as it is, together with its cursor
        } else if (screen != null) {
            window.show(
                screen,
                again = rejected || result.pending,
                kept = window.desk.document != null && samePlace,
                stays = stays,
                writes = change is CreateNote,
            )
        } else {
            window.see(Seen.Accepted(result))
            window.tell(WindowLabel.Unread)
        }
        if (rejected) window.tell(WindowLabel.Refused(change, result))
        done(result.takeIf { rejected })
    }

    /** Something was written while the window stayed where it is. */
    fun beside(result: BoardResult, files: Listing?) {
        window.see(Seen.Accepted(result))
        if (files != null && window.now.place?.route is Route.Folder) window.see(Seen.Listed(files))
        window.see(Seen.Settled(window.desk.document != null))
    }

    /** A note leaves the lists or comes back. */
    fun remove(attempt: Attempt, command: Removal, removing: Removing?) {
        val services = window.services ?: return
        val place = window.now.place ?: return
        val scenarios = services.scenarios ?: return
        if (window.desk.busy) return
        val reader = window.reader() ?: return
        val next = if (removing != null) after(removing, place) else after(command, place)
        val scope = window.now.scope
        window.see(Seen.Blamed(null))
        window.quiet()
        window.desk.run(attempt, {
            val removed = scenarios.remove(next.project ?: scope, command)
            removed to reader.again(removed.result, if (removed.done) next else place)
        }) { (removed, screen) ->
            if (window.services !== services) return@run
            if (!removed.done && window.desk.document != null) {
                window.see(Seen.Accepted(removed.result))
            } else if (screen != null) {
                window.show(screen)
            } else {
                window.desk.show(null, false)
                window.page.close()
                window.see(Seen.Accepted(removed.result))
                window.see(Seen.Placed(place.copy(pick = null, source = false)))
            }
            if (removed.done) window.focus(Column.LIST)
            window.tell(WindowLabel.Gone(removed, command))
        }
    }

    private fun after(removing: Removing, place: Place): Place {
        val impact = removing.impact
        return when {
            impact != null && place.project == impact.project -> if (!window.now.columns) {
                Place(Route.Projects)
            } else {
                Place(Route.Project(impact.targets.find { it.version == removing.target }?.project ?: impact.project))
            }

            place.card == removing.version.noteId -> place.linked ?: place.from?.takeIf { place.route != Route.Trash }?.list
                ?: window.now.without(place)

            place.pick == Pick.Note(removing.version.address.path) -> place.linked ?: place.list

            else -> place
        }
    }

    private fun after(command: Removal, place: Place): Place {
        val id = (command as? Restore)?.expected?.noteId ?: (command as? Purge)?.expected?.noteId
        // A row may be restored from its menu while another one is selected.
        return if (id != null && place.card == id) window.now.without(place) else place
    }
}
