package com.ifyou.axonory.window

import com.arkivanov.mvikotlin.core.store.Reducer
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.notes.*
import com.ifyou.axonory.presentation.*
import com.ifyou.axonory.trash.*
import com.ifyou.axonory.vault.*
import com.ifyou.axonory.views.*
import com.ifyou.axonory.workflow.*
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

sealed interface WindowIntent {
    /** The same place again only moves the keyboard. */
    class Go(val place: Place, val focus: Column?) : WindowIntent
    /** One step back, for a window that shows one thing at a time. */
    data object Back : WindowIntent
    class Turn(val area: Area) : WindowIntent
    /** A file by its path: in the open list of notes when that has it, otherwise in its folder. */
    class Open(val path: String) : WindowIntent
    /** A card and the text of its file are two views of the same row. */
    data object Flip : WindowIntent
    /** From any card or list to its file among the others of the folder. */
    class Reveal(val path: String) : WindowIntent
    data object CloseFiles : WindowIntent
    /** Reads the lists and the open note again. */
    data object Reload : WindowIntent
    /** Gives up the text after the last written draft. */
    data object Discard : WindowIntent

    class Expand(val folder: String, val open: Boolean) : WindowIntent
    class Filter(val tag: String?) : WindowIntent
    /** Null once the window has given the keyboard to the column. */
    class Focus(val column: Column?) : WindowIntent
    /** The notices about finished actions go away. */
    data object Quiet : WindowIntent
    /** The list has given the focus back. From now on it stays where the user scrolls it. */
    data object Returned : WindowIntent

    /** Looks for edits from outside. Returned: the user may have been in another app. */
    class Look(val returned: Boolean) : WindowIntent
    data object Stop : WindowIntent
    data object Resume : WindowIntent

    class Enter(val door: Door) : WindowIntent
    data object Leave : WindowIntent
    /** The open note was saved, or its conflict settled. */
    class Written(val outcome: Outcome, val around: Around) : WindowIntent
}

sealed interface WindowLabel {
    /** The lists were read. Text: a note is open, and the window has no place for more words. */
    class Read(val result: BoardResult, val text: Boolean) : WindowLabel
    class Missed(val miss: Miss, val path: String?) : WindowLabel
    /** The command was not confirmed. The lists may have come after it. */
    class Refused(val change: WorkflowCommand, val result: BoardResult) : WindowLabel
    /** The command is confirmed, but the window could not be read again. */
    data object Unread : WindowLabel
    class Gone(val removed: Removed, val command: Removal) : WindowLabel
    /** A vault that was new on this device has been read. */
    class Greeted(val greeting: String, val board: Backlog) : WindowLabel
}

/** Lists around the open note after its file has changed. Failure to read them does not undo the change.
 * Made on the main thread, read away from it. */
class Around internal constructor(private val reader: Reader, private val document: Document, private val project: String?) {
    internal var files: Listing? = null
        private set
    internal var result: BoardResult? = null
        private set

    fun read() {
        result = reader.glance(project)
        // The text may have taken the last note of a project away. Then the lists of its new project are needed.
        val board = result?.board
        if (project != null && board != null && project !in board.projects)
            document.version?.let { board.note(it.noteId) }?.project?.let { result = reader.glance(it) }
        files = runCatching { reader.files(document.id.folder) }.getOrNull()
    }
}

/** The place of the window and what was read for it. Every step to another place goes through here.
 * Columns: the lists stay in sight next to the open row. */
class WindowStore private constructor(internal val steps: WindowSteps, columns: Boolean) : Feature<WindowIntent, WindowState, WindowLabel>(
    store("Window", WindowState(columns = columns), { steps }, Reducer { reduce(it) })
) {
    constructor(desk: Desk, columns: Boolean) : this(WindowSteps(desk), columns)

    fun around(document: Document) = steps.around(document)
}

internal sealed interface Seen {
    class Entered(val arrival: Arrival) : Seen
    data object Left : Seen
    /** A step has succeeded. Origin is the row that the window comes back from. */
    class Shown(val screen: Screen, val origin: String? = null, val revealed: String? = null, val stays: Boolean = false) : Seen
    /** Read again, the window stays where it is. */
    class Took(val screen: Screen) : Seen
    class Placed(val place: Place) : Seen
    /** The files have changed while nobody was waiting. */
    class Settled(val open: Boolean) : Seen
    class Accepted(val result: BoardResult) : Seen
    class Listed(val files: Listing) : Seen
    class Progress(val reading: Reading?) : Seen
    class Expanded(val folder: String, val open: Boolean) : Seen
    data object Hidden : Seen
    class Tagged(val tag: String?) : Seen
    class Wanted(val column: Column?) : Seen
    class Told(val moved: Relocated?) : Seen
    class Captured(val id: String) : Seen
    data object Quiet : Seen
    class Blamed(val blame: Blame?) : Seen
    class Preferred(val project: String, val notes: Boolean) : Seen
    data object Returned : Seen
}

private fun WindowState.reduce(seen: Seen): WindowState = when (seen) {
    is Seen.Entered -> WindowState(seen.arrival.vault, seen.arrival.board, columns = columns, atNotes = seen.arrival.atNotes,
        last = seen.arrival.others.associateBy { it.route.area })
    Seen.Left -> WindowState(columns = columns)
    is Seen.Shown -> shown(seen.screen, seen.stays).copy(origin = seen.origin, revealed = seen.revealed)
    is Seen.Took -> took(seen.screen)
    is Seen.Placed -> placed(seen.place)
    is Seen.Settled -> place?.let { copy(place = held(it, seen.open)) } ?: this
    is Seen.Accepted -> accepted(seen.result)
    is Seen.Listed -> copy(files = seen.files)
    is Seen.Progress -> copy(reading = seen.reading)
    is Seen.Expanded -> copy(expanded = if (seen.open) expanded + seen.folder else expanded - seen.folder)
    Seen.Hidden -> copy(browsing = false)
    is Seen.Tagged -> copy(tag = seen.tag)
    is Seen.Wanted -> copy(wanted = seen.column)
    is Seen.Told -> copy(moved = seen.moved)
    is Seen.Captured -> copy(captured = seen.id)
    Seen.Quiet -> copy(moved = null, captured = null)
    is Seen.Blamed -> copy(trouble = seen.blame)
    is Seen.Preferred -> copy(atNotes = if (seen.notes) atNotes + seen.project else atNotes - seen.project)
    Seen.Returned -> copy(origin = null)
}

private fun WindowState.accepted(result: BoardResult) = copy(
    board = result.board, refusal = result.refusal, failure = result.takeIf { it.board == null && !it.pending },
    reading = if (result.pending) reading ?: Reading() else null,
    scope = if (columns) null else result.board?.project ?: scope
)

private fun WindowState.took(screen: Screen) = (screen.result?.let { accepted(it) } ?: this)
    .copy(details = screen.details, trash = screen.trash, branches = screen.branches ?: branches, files = screen.files)

private fun WindowState.shown(screen: Screen, stays: Boolean): WindowState {
    val turned = screen.place.route != place?.route
    val next = copy(moved = moved.takeUnless { turned }, tag = tag.takeUnless { turned },
        trouble = trouble.takeIf { screen.place == place }).took(screen)
    // Unsaved text stays in sight even when its file has left the list.
    val to = if (screen.place.source && (screen.page?.document?.unsettled == true || stays && screen.page != null)) screen.place else next.settled(screen.place)
    // A new note may lack the tag, and its row has to be in sight.
    val hidden = next.tag?.let { tag -> to.card?.let { next.board?.note(it) }?.let { tag !in it.tags } } == true
    return next.placed(to).visited(to.route).let { if (hidden) it.copy(tag = null) else it }
}

private fun WindowState.placed(to: Place) = copy(place = to, chosen = to,
    last = if (to.route in listOf(Route.Problems, Route.Trash, Route.Loose)) last else last + (to.route.area to to))

/** How a list was left decides how it opens again. */
private fun WindowState.visited(route: Route) = when (route) {
    is Route.Notes -> copy(atNotes = atNotes + route.name)
    is Route.Project -> copy(atNotes = atNotes - route.name)
    is Route.Folder -> copy(browsing = true, expanded = expanded + above(route.path))
    else -> this
}

/** An open source keeps its row while it is in the window. */
internal fun WindowState.held(place: Place, open: Boolean): Place {
    val next = settled(place)
    return if (place.source && open && next.pick == null) place else next
}

internal class WindowSteps(val desk: Desk) : Steps<WindowIntent, WindowState, Seen, WindowLabel>() {
    val now get() = state

    override fun executeIntent(intent: WindowIntent) = when (intent) {
        is WindowIntent.Go -> go(intent.place, intent.focus)
        WindowIntent.Back -> back()
        is WindowIntent.Turn -> state.start(intent.area)?.let { go(it, Column.LIST) } ?: Unit
        is WindowIntent.Open -> open(intent.path)
        WindowIntent.Flip -> state.place?.takeIf { state.flips && !desk.busy }?.let { go(it.copy(source = !it.source), Column.DETAIL) } ?: Unit
        is WindowIntent.Reveal -> reveal(intent.path)
        WindowIntent.CloseFiles -> if (state.place?.route !is Route.Folder) see(Seen.Hidden)
            else go(state.last[Area.PROJECTS] ?: Place(Route.Inbox), Column.LIST) { see(Seen.Hidden) }
        WindowIntent.Reload -> reload()
        WindowIntent.Discard -> discard()
        is WindowIntent.Expand -> see(Seen.Expanded(intent.folder, intent.open))
        is WindowIntent.Filter -> see(Seen.Tagged(intent.tag))
        is WindowIntent.Focus -> focus(intent.column)
        WindowIntent.Quiet -> quiet()
        WindowIntent.Returned -> see(Seen.Returned)
        is WindowIntent.Look -> look(intent.returned)
        WindowIntent.Stop -> {
            desk.whenIdle(null)
            see(Seen.Progress(state.reading?.copy(stopped = true)))
        }
        WindowIntent.Resume -> {
            see(Seen.Progress(state.reading?.copy(stopped = false)))
            look()
        }
        is WindowIntent.Enter -> enter(intent.door)
        WindowIntent.Leave -> {
            forget()
            desk.show(null, false)
            see(Seen.Left)
        }
        is WindowIntent.Written -> written(intent.outcome, intent.around)
    }

    fun see(seen: Seen) = dispatch(seen)
    fun tell(label: WindowLabel) = publish(label)
    fun focus(column: Column?) = see(Seen.Wanted(column))
    fun quiet() = see(Seen.Quiet)

    fun reader() = state.vault?.let { Reader(it.notes, state.scenarios, state.columns, state.board, state.scope) }

    // Steps to another place

    /** The file that a card was opened from was shown with its header. */
    private var header = false

    fun go(place: Place, focus: Column? = null, revealed: String? = null, then: () -> Unit = {}) = desk.next {
        val next = place.whole
        val here = state.place
        val reader = reader() ?: return@next
        val open = desk.document
        if (next == here && (state.columns || open != null)) {
            focus?.let { focus(it) }
            return@next then()
        }
        val returns = here?.from == next
        if (next.from == here && here != null) header = open?.source == true
        val whole = returns && header
        if (!state.columns) quiet()
        val origin = if (next.source || next.pick is Pick.Note) null else revealed ?: origin(here, next, open)
        fun shown(screen: Screen) {
            show(screen, origin = origin, revealed = revealed, kept = returns)
            focus?.let { focus(it) }
            then()
        }
        if (ready(next)) {
            desk.message = ""
            return@next shown(Screen(next))
        }
        // Entering a list shows it at once and then looks for edits from outside. Moving inside it does not.
        val look = if (next.route is Route.Folder || state.columns && here?.route == next.route) Look.NONE else Look.GLANCE
        val leaving = !state.columns && open != null
        desk.run(attempt(next), { reader.read(next, look, whole = whole, leaving = leaving) }) { shown(it) }
    }

    /** The lists behind a row are still there when nothing was open above them, and so are both lists of a project.
     * The same list is read again. */
    private fun ready(next: Place): Boolean {
        val here = state.place ?: return false
        val project = next.project
        if (state.columns || next == here || desk.document != null || state.board == null || project != null && state.board?.project != project) return false
        return when (next.route) {
            Route.Inbox -> here.route == Route.Inbox && !next.source
            Route.Projects, is Route.Project, is Route.Notes, Route.Loose -> next.pick == null &&
                (here.back(true) == next || here.pick == null && project != null && here.project == project)
            else -> false
        }
    }

    private fun origin(here: Place?, next: Place, open: Document?): String? {
        if (next.route !is Route.Folder) return open?.version?.noteId
        val folder = (here?.route as? Route.Folder)?.path
        return open?.id?.name ?: folder?.takeIf { it.isNotEmpty() && Paths.parent(it) == next.route.path }?.substringAfterLast('/')
    }

    private fun attempt(next: Place) = when {
        next.pick is Pick.Note -> Attempt.OPEN_NOTE
        next.opensText && next.source -> Attempt.OPEN_NOTE
        next.source -> Attempt.OPEN_FILE
        next.route is Route.Folder -> Attempt.OPEN_FOLDER
        next.route == Route.Trash -> Attempt.READ_TRASH
        next.route is Route.Project && next.pick != null -> Attempt.OPEN_CARD
        next.project != null -> Attempt.OPEN_PROJECT
        next.route == Route.Loose -> Attempt.OPEN_LOOSE
        else -> Attempt.READ_LISTS
    }

    private fun back() {
        if (!desk.busy) state.place?.back(state.working)?.let { go(it) }
    }

    private fun open(path: String) {
        if (path == desk.document?.id?.path) return
        val place = state.place
        val id = if (place?.project != null || place?.route == Route.Loose)
            state.board?.let { board -> board.rows(if (place.opensText) place.route else Route.Notes(place.project!!), null).find { board.note(it)?.path == path } }
        else null
        go(when {
            id == null || place == null -> Place(Route.Folder(Paths.parent(path)), Pick.Note(path))
            place.opensText -> Place(place.route, Pick.Card(id))
            else -> Place(Route.Notes(place.project!!), Pick.Card(id))
        })
    }

    private fun reveal(path: String) {
        val folder = Route.Folder(Paths.parent(path))
        if (state.columns) go(Place(folder, Pick.Note(path)), Column.DETAIL) else go(Place(folder), revealed = path.substringAfterLast('/'))
    }

    /** Again looks for edits from outside, which a check has just done. */
    fun show(screen: Screen, again: Boolean = true, origin: String? = null, revealed: String? = null, kept: Boolean = false, stays: Boolean = false) {
        see(Seen.Shown(screen, origin, revealed, stays))
        val place = state.place
        val page = screen.page.takeIf { place?.pick != null }
        desk.show(page, kept)
        val result = screen.result
        if (result != null) publish(WindowLabel.Read(result, page != null))
        val miss = screen.miss ?: when {
            result?.board == null || place == null -> null
            screen.place.project != null && place.project == null -> Miss.PROJECT
            screen.place.card == null || place.card != null -> null
            screen.place.route == Route.Inbox -> Miss.ENTRY
            else -> Miss.TASK
        }
        if (miss != null) publish(WindowLabel.Missed(miss, screen.path))
        // Lists that cannot be read have just been tried with every file. Another look would fail and lead here again.
        if (result != null && (again && result.board != null || result.pending)) look()
    }

    /** Unsaved text comes back from its draft and may turn out to be in conflict. */
    private fun reload() {
        val reader = reader() ?: return
        val place = state.place ?: return
        if (desk.busy) return
        val text = desk.text()
        // The open note is read separately.
        val lists = place.copy(source = false, pick = place.pick.takeUnless { it is Pick.Note || place.opensText })
        see(Seen.Blamed(null))
        val document = desk.document
        val own = desk.locked
        // The first reading shows its progress instead.
        val look = if (state.columns && state.reading == null) Look.FILES else Look.GLANCE
        if (state.reading?.stopped == true) see(Seen.Progress(state.reading?.copy(stopped = false)))
        desk.run(Attempt.READ_LISTS, {
            val screen = reader.read(lists, look)
            fun again() = document?.let { runCatching { reader.page(it.id.path, it.source) }.getOrNull() }
            val fresh = again()
            // The file is gone, and only this session still knows its header. A draft that differs keeps both.
            val alone = document != null && fresh != null && fresh.document.missing && !fresh.document.hasDraft && !document.missing
            screen to if (alone && document.checkpoint(text + "\n")) again() else fresh
        }) { (screen, fresh) ->
            see(Seen.Took(screen))
            if (place.source && !own && state.settled(place).pick == null) desk.show(null, false)
            see(Seen.Placed(state.held(place, desk.document != null)))
            screen.result?.let { publish(WindowLabel.Read(it, desk.document != null)) }
            if (state.reading != null || !state.columns) look()
            if (fresh != null && desk.document != null) desk.refresh(fresh)
        }
    }

    private fun discard() {
        if (desk.busy) return
        val place = state.place
        // Behind the text there is a card, unless the row is a note.
        if (place != null) see(Seen.Placed(if (!place.source || place.opensText) place.list else place.copy(source = false)))
        desk.show(null, false)
        reload()
    }

    // Commands

    /** Runs one command. The window moves to the next place only when the core has confirmed it.
     * Proof finds what an unconfirmed command has done after all. An open text stays although its row leaves the list. */
    fun run(
        change: WorkflowCommand, to: Place? = null, attempt: Attempt = Attempt.CHANGE, stays: Boolean = false,
        proof: (Backlog) -> Boolean = { false }, failed: () -> Unit = {}, done: (refused: BoardResult?) -> Unit = {}
    ) {
        val place = state.place ?: return
        val scenarios = state.scenarios ?: return
        val reader = reader() ?: return
        val next = to ?: place
        val whole = desk.document?.source == true && next == place
        val scope = state.scope
        desk.run(attempt, {
            val first = scenarios.show(next.project ?: scope, change)
            val result = if (first.board == null) scenarios.glance(place.project ?: scope) else first
            val rejected = !first.confirmed && result.board?.let(proof) != true
            // The command is over by now. Trouble with the lists must not look like its failure.
            Triple(result, rejected, reader.again(result, if (rejected) place else next, whole))
        }, failed) { (result, rejected, screen) ->
            if (rejected && desk.document != null) see(Seen.Accepted(result)) // the open note stays as it is, together with its cursor
            else if (screen != null) show(screen, kept = desk.document != null && next == place, stays = stays)
            else {
                see(Seen.Accepted(result))
                publish(WindowLabel.Unread)
            }
            if (rejected) publish(WindowLabel.Refused(change, result))
            done(result.takeIf { rejected })
        }
    }

    /** Something was written while the window stayed where it is. */
    fun beside(result: BoardResult, files: Listing?) {
        see(Seen.Accepted(result))
        if (files != null && state.place?.route is Route.Folder) see(Seen.Listed(files))
        see(Seen.Settled(desk.document != null))
    }

    /** A note leaves the lists or comes back. */
    fun remove(attempt: Attempt, command: Removal, removing: Removing?) {
        val place = state.place ?: return
        val scenarios = state.scenarios ?: return
        if (desk.busy) return
        val reader = reader() ?: return
        val next = if (removing != null) after(removing, place) else after(command, place)
        val scope = state.scope
        see(Seen.Blamed(null))
        quiet()
        desk.run(attempt, {
            val removed = scenarios.remove(next.project ?: scope, command)
            removed to reader.again(removed.result, if (removed.done) next else place)
        }) { (removed, screen) ->
            if (!removed.done && desk.document != null) see(Seen.Accepted(removed.result))
            else if (screen != null) show(screen)
            else {
                desk.show(null, false)
                see(Seen.Accepted(removed.result))
                see(Seen.Placed(place.copy(pick = null, source = false)))
            }
            if (removed.done) focus(Column.LIST)
            publish(WindowLabel.Gone(removed, command))
        }
    }

    private fun after(removing: Removing, place: Place): Place {
        val impact = removing.impact
        return when {
            impact != null && place.project == impact.project -> if (!state.columns) Place(Route.Projects) else
                Place(Route.Project(impact.targets.find { it.version == removing.target }?.project ?: impact.project))
            place.card == removing.version.noteId -> place.from?.takeIf { place.route != Route.Trash }?.list ?: state.without(place)
            place.pick == Pick.Note(removing.version.address.path) -> place.list
            else -> place
        }
    }

    private fun after(command: Removal, place: Place): Place {
        val id = (command as? Restore)?.expected?.noteId ?: (command as? Purge)?.expected?.noteId
        // A row may be restored from its menu while another one is selected.
        return if (id != null && place.card == id) state.without(place) else place
    }

    // The open note

    fun around(document: Document) = Around(checkNotNull(reader()), document, state.place?.project)

    private fun written(outcome: Outcome, around: Around) {
        around.result?.let { see(Seen.Accepted(it)) }
        if (state.place?.route is Route.Folder) around.files?.let { see(Seen.Listed(it)) }
        if (outcome.success) follow(outcome.document.takeUnless { outcome.removed }) // a conflict may have opened a copy
    }

    /** Keeps the row of a file that has just been written, possibly as a new one. */
    private fun follow(document: Document?) {
        val place = state.place ?: return
        val id = document?.version?.noteId
        var next = when {
            place.route is Route.Folder -> place.copy(pick = document?.let { Pick.Note(it.id.path) })
            id != null -> place.copy(pick = Pick.Card(id))
            else -> place.list
        }
        val board = state.board
        val note = id?.let { board?.note(it) }
        // The text may have named another project, and the old one may be gone with it.
        if (place.route !is Route.Folder && board != null && note != null) {
            val here = next.project
            val project = note.project
            if (here != null && here !in board.projects) home(note)?.let { next = next.copy(route = it) }
            else if (state.columns && project != null && project != here && (here != null || next.route == Route.Loose) &&
                note.type != "project" && note.inboxPreview == null)
                see(Seen.Told(Relocated(id, project, note.type == "task", bare = false)))
        }
        if (next.route != place.route) see(Seen.Tagged(null))
        (next.route as? Route.Notes)?.let { see(Seen.Preferred(it.name, notes = true)) }
        see(Seen.Placed(next))
    }

    /** The list a note belongs to by its text. Null when the text cannot be understood. */
    private fun home(note: KnowledgeNote): Route? {
        if (note.inboxPreview != null) return Route.Inbox
        val project = note.project ?: return if (note.plain) Route.Loose else null
        return if (note.type == "task") Route.Project(project) else Route.Notes(project)
    }

    // Vaults

    private fun enter(door: Door) {
        val columns = state.columns
        desk.run(Attempt.ENTER, {
            door.open().arrival?.let { it to Reader(it.vault.notes, it.board, columns).read(it.place, Look.GLANCE, lenient = true, whole = it.whole) }
        }, door::failed) { found ->
            if (found == null) return@run door.entered(null, null)
            val (arrival, screen) = found
            door.leaving()
            forget()
            see(Seen.Entered(arrival))
            show(screen, kept = true)
            if (state.reading != null) greeting = arrival.greeting
            door.entered(arrival, screen.result)
        }
    }

    /** Another vault has notes of its own. */
    private fun forget() {
        desk.whenIdle(null)
        greeting = null
        owed = false
        took = Duration0
    }

    // Edits from outside. Every step of the user goes first, then the reading goes on from where it was.

    /** What was opened, until its notes are counted. */
    private var greeting: String? = null
    /** The last check has found something that the window does not show yet. */
    @Volatile private var owed = false
    private var took = Duration0
    private var ended = TimeSource.Monotonic.markNow()

    /** A check of a large vault is not repeated with every step between the lists, unless the user may have been elsewhere. */
    private fun look(returned: Boolean = false) {
        if (state.scenarios == null || state.reading?.stopped == true) return
        if (!returned && state.reading == null && took > LONG && ended.elapsedNow() < PAUSE) return
        desk.whenIdle(Check())
    }

    private inner class Check : Idle {
        private var scenarios: BoardController? = null
        private var project: String? = null

        override fun prepare() {
            // Any other project would need a step, and a step comes first.
            scenarios = state.scenarios
            project = state.place?.project ?: state.scope
        }

        override fun read(go: Go): Then? {
            val scenarios = scenarios ?: return null
            val begun = TimeSource.Monotonic.markNow()
            val found = try {
                scenarios.check(project) { done, total ->
                    desk.post {
                        if (state.scenarios === scenarios && state.reading?.stopped == false) see(Seen.Progress(Reading(done, total)))
                    }
                    go.on()
                } ?: if (owed) scenarios.glance(project) else null
            } catch (_: Exception) {
                // Otherwise the window would wait for this reading for ever.
                BoardResult(null, BoardReply.UNREAD, Status.FAILED)
            }
            if (found?.pending == true) return null
            owed = found != null
            val spent = begun.elapsedNow()
            return Then(null) {
                took = spent
                ended = TimeSource.Monotonic.markNow()
                owed = false
                see(Seen.Progress(null))
                if (found != null) adopt(found)
            }
        }
    }

    /** The files behind the lists have changed while nobody was waiting. An open text is left alone. */
    private fun adopt(result: BoardResult) {
        see(Seen.Accepted(result))
        publish(WindowLabel.Read(result, desk.document != null))
        val board = result.board
        val greeting = greeting
        this.greeting = null
        if (greeting != null && board != null) publish(WindowLabel.Greeted(greeting, board))
        val reader = reader() ?: return
        val place = state.place ?: return
        if (desk.document != null) return see(Seen.Settled(open = true))
        val words = desk.message
        // The card and the folder of the window may have changed, too.
        desk.run(attempt(place), { reader.read(place, Look.GLANCE, lenient = true) }) {
            show(it, again = false)
            if (words.isNotEmpty()) desk.message = words
        }
    }

    private companion object {
        val Duration0 = 0.milliseconds
        val LONG = 500.milliseconds
        val PAUSE = 30.seconds
    }
}
