package com.ifyou.axonory.window

import com.ifyou.axonory.notes.Document
import com.ifyou.axonory.presentation.Attempt
import com.ifyou.axonory.presentation.Steps
import com.ifyou.axonory.presentation.run
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.views.BoardController
import kotlin.concurrent.Volatile

/** Steps to another place. What does not choose a place belongs to one of the parts. */
internal class WindowSteps(val desk: Desk) : Steps<WindowIntent, WindowState, Seen, WindowLabel>() {
    val now get() = state

    /** The open vault itself. The state has only facts about it. */
    @Volatile var services: Services? = null
    internal var previousServices: Services? = null
    internal val pendingThoughtDrops = mutableListOf<BoardController>()
    val scenarios get() = services?.scenarios
    internal val guests = mutableListOf<() -> Unit>()
    internal val stayed = mutableListOf<() -> Unit>()
    internal val indexed = mutableListOf<() -> Unit>()
    internal val moved = mutableListOf<(Place?) -> Unit>()
    internal val backHandlers = mutableListOf<() -> Boolean>()
    val commands = WindowCommands(this)
    val note = OpenNote(this)
    val page = NotePage(this)
    private val links = Links(this)
    private val checks = Checks(this)
    private val entrance = Entrance(this, checks)

    override fun executeIntent(intent: WindowIntent) = when (intent) {
        is WindowIntent.Go -> go(intent.place, intent.focus)

        WindowIntent.Back -> back()

        is WindowIntent.Turn -> state.start(intent.area)?.let { go(it, Column.LIST) } ?: Unit

        is WindowIntent.Open -> open(intent.path)

        WindowIntent.Flip -> state.place?.takeIf { state.flips && !desk.busy }?.let { go(it.copy(source = !it.source), Column.DETAIL) }
            ?: Unit

        is WindowIntent.Follow -> links.follow(intent.link)

        is WindowIntent.Read -> if (intent.on) page.read() else page.close()

        WindowIntent.Landed -> see(Seen.Landed(null))

        is WindowIntent.Reveal -> reveal(intent.path)

        WindowIntent.CloseFiles -> if (state.place?.route !is Route.Folder) {
            see(Seen.Hidden)
        } else {
            go(state.last[Area.PROJECTS] ?: Place(Route.Inbox), Column.LIST) { see(Seen.Hidden) }
        }

        WindowIntent.Reload -> reload()

        WindowIntent.Discard -> discard()

        is WindowIntent.Expand -> see(Seen.Expanded(intent.folder, intent.open))

        is WindowIntent.Filter -> see(Seen.Tagged(intent.tag))

        is WindowIntent.Focus -> focus(intent.column)

        WindowIntent.Quiet -> quiet()

        WindowIntent.Returned -> see(Seen.Returned)

        is WindowIntent.Look -> checks.look(intent.returned)

        is WindowIntent.DecideFiles -> checks.decide(intent)

        WindowIntent.Stop -> checks.stop()

        WindowIntent.Resume -> checks.resume()

        is WindowIntent.Enter -> entrance.enter(intent.door)

        WindowIntent.Leave -> entrance.leave()

        is WindowIntent.Written -> note.written(intent.outcome, intent.around)
    }

    /** Another vault comes, or none. What was begun in this one ends here for every store, whatever the platform does. */
    fun part(previous: Services? = null) {
        previousServices = previous
        try {
            header = false
            checks.forget()
            guests.toList().forEach { it() }
        } finally {
            previousServices = null
        }
    }

    /** What comes back takes the guest away again. */
    fun whenParted(forget: () -> Unit): () -> Unit {
        guests += forget
        return { guests -= forget }
    }

    fun stayed() = stayed.toList().forEach { it() }

    fun whenStayed(stay: () -> Unit): () -> Unit {
        stayed += stay
        return { stayed -= stay }
    }

    fun notifyIndexed() = indexed.toList().forEach { it() }

    fun whenIndexed(listener: () -> Unit): () -> Unit {
        indexed += listener
        return { indexed -= listener }
    }

    fun whenMoved(listener: (Place?) -> Unit): () -> Unit {
        moved += listener
        return { moved -= listener }
    }

    fun whenBack(handler: () -> Boolean): () -> Unit {
        backHandlers += handler
        return { backHandlers -= handler }
    }

    /** The writer may outlive the window and must not read for it any more. */
    override fun dispose() = desk.whenIdle(null)

    fun see(seen: Seen) {
        val before = state.place
        dispatch(seen)
        val after = state.place
        if (after != before) moved.toList().forEach { it(after) }
    }
    fun tell(label: WindowLabel) = publish(label)
    fun focus(column: Column?) = see(Seen.Wanted(column))
    fun quiet() = see(Seen.Quiet)

    fun reader() = services?.let {
        Reader(it.vault.notes, it.scenarios, state.columns, state.board, state.scope, state.pages, desk.document)
    }

    /** The open text belongs to a card, or to none. */
    fun fitting(like: Document? = null): Fitting {
        val task = state.task ?: return Fitting(state.place?.route is Route.Project && like != null, null, like)
        return Fitting(task.isCard, task.title, like)
    }

    /** The file that a card was opened from was shown with its header. */
    private var header = false

    private fun readAndShow(
        reader: Reader,
        next: Place,
        here: Place?,
        open: Document?,
        returns: Boolean,
        failed: () -> Unit,
        shown: (Screen) -> Unit,
    ) {
        // Entering a list shows it at once and then looks for edits from outside. Moving inside it does not.
        val still = next.route is Route.Folder || (state.columns && here?.route == next.route)
        val look = if (still) Look.NONE else Look.GLANCE
        val whole = returns && header
        val services = services ?: return
        val alone = !state.columns && open != null
        val leaving = Leaving(this)
        // A step changes no folder. An open text does, and edits from outside have waited for its end.
        val known = if (open == null) state.folders else emptyMap()
        // The page of the trash comes at once and fills when it is read. Nothing below it has to be saved first.
        if (next.route == Route.Trash && !state.columns && open == null) see(Seen.Placed(next))
        desk.run(attempt(next), {
            val saved = leaving.save()
            reader.read(leaving.follow(next), if (saved) Look.GLANCE else look, whole = whole, leaving = alone, known = known)
        }, {
            if (this.services === services) {
                leaving.stay()
                failed()
            }
        }) { screen ->
            if (this.services === services) shown(screen)
        }
    }

    fun go(place: Place, focus: Column? = null, revealed: String? = null, failed: () -> Unit = {}, then: () -> Unit = {}) = desk.next {
        val here = state.place
        // With columns the row of the list may be chosen again. That is no other way to it.
        val next = place.whole.let { if (state.columns && it.from == null && it == here?.copy(from = null)) here else it }
        val reader = reader() ?: return@next
        val open = desk.document
        if (next == here && (state.columns || open != null)) {
            focus?.let { focus(it) }
            return@next then()
        }
        val returns = here?.returnsTo(next) == true
        if (next.from == here && open != null) header = open.source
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
        readAndShow(reader, next, here, open, returns, failed, ::shown)
    }

    /** The lists behind a row are still there when nothing was open above them, and so are both lists of a project.
     * The same list is read again. */
    private fun ready(next: Place): Boolean {
        val here = state.place ?: return false
        val project = next.project
        val sameContext = !state.columns && next != here && desk.document == null && state.board != null
        val sameProject = project == null || state.board?.project == project
        if (!sameContext || !sameProject) return false
        return when (next.route) {
            Route.Inbox -> here.route == Route.Inbox && !next.source

            Route.Projects, is Route.Project, is Route.Notes, Route.Loose ->
                next.pick == null &&
                    (here.back(true) == next || (here.pick == null && project != null && here.project == project))

            else -> false
        }
    }

    private fun origin(here: Place?, next: Place, open: Document?): String? {
        if (next.route is Route.Notes) {
            // From a folder to the list that has its row.
            val left = (here?.route as? Route.Notes)?.takeIf { it.name == next.route.name && it != next.route }?.folder
            return open?.version?.noteId ?: left?.path
        }
        if (next.route !is Route.Folder) return open?.version?.noteId
        val folder = (here?.route as? Route.Folder)?.path
        return open?.id?.name ?: folder?.takeIf { it.isNotEmpty() && Paths.parent(it) == next.route.path }?.substringAfterLast('/')
    }

    fun attempt(next: Place) = when {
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
        if (desk.busy) return
        if (backHandlers.toList().any { it() }) return
        state.place?.back(state.working)?.let { go(it) }
    }

    private fun open(path: String) {
        if (path == desk.document?.id?.path) return
        val place = state.place
        val project = place?.project
        val all = if (project != null) Route.Notes(project) else Route.Loose.takeIf { place?.route == it }
        val id = all?.let { state.board?.rows(it, null) }?.find { state.board?.note(it)?.path == path }
        go(
            when {
                id == null -> Place(Route.Folder(Paths.parent(path)), Pick.Note(path))

                // The open folder stays when it has the note.
                place?.route is Route.Notes && place.inside == Paths.parent(path) -> Place(place.route, Pick.Card(id))

                else -> Place(all, Pick.Card(id))
            },
        )
    }

    private fun reveal(path: String) {
        val folder = Route.Folder(Paths.parent(path))
        if (state.columns) go(Place(folder, Pick.Note(path)), Column.DETAIL) else go(Place(folder), revealed = path.substringAfterLast('/'))
    }

    /** Again looks for edits from outside, which a check has just done. Writes: the note is new, so it opens in the editor. */
    fun show(
        screen: Screen,
        again: Boolean = true,
        origin: String? = null,
        revealed: String? = null,
        kept: Boolean = false,
        stays: Boolean = false,
        writes: Boolean = false,
    ) {
        see(Seen.Shown(screen, origin, revealed, stays))
        val place = state.place
        val page = screen.page.takeIf { place?.pick != null }
        this.page.show(page?.document, screen.text.takeUnless { writes })
        // The same text goes on, so its cursor and the way back to earlier edits stay.
        if (page != null && kept && opened(page)) desk.refresh(page) else desk.show(page, kept)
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
        val unreadable = result != null && ((again && result.board != null) || result.pending)
        if (unreadable) checks.look()
    }

    private fun opened(page: Page) = desk.document?.let { it.key == page.document.key && it.source == page.document.source } == true

    private fun readReloaded(
        reader: Reader,
        lists: Place,
        look: Look,
        document: Document?,
        fitting: Fitting,
        text: String,
    ): Pair<Screen, Page?> {
        val screen = reader.read(lists, look)
        fun again() = document?.let { runCatching { reader.page(it.id.path, it.source, fitting) }.getOrNull() }
        val fresh = again()
        // The file is gone, and only this session still knows its header. A draft that differs keeps both.
        val alone = document != null && fresh != null && fresh.document.missing && !fresh.document.hasDraft && !document.missing
        return screen to if (alone && document.checkpoint(text + "\n")) again() else fresh
    }

    /** Unsaved text comes back from its draft and may turn out to be in conflict. */
    private fun reload() {
        val services = services ?: return
        val reader = reader() ?: return
        val place = state.place ?: return
        if (desk.busy) return
        val text = desk.text()
        // The open note is read separately.
        val lists = place.copy(source = false, pick = place.pick.takeUnless { it is Pick.Note || place.opensText })
        see(Seen.Blamed(null))
        val document = desk.document
        val own = desk.locked
        val fitting = fitting(document)
        // The first reading shows its progress instead.
        val look = if (state.columns && state.reading == null) Look.FILES else Look.GLANCE
        if (state.reading?.stopped == true) see(Seen.Progress(state.reading?.copy(stopped = false)))
        desk.run(Attempt.READ_LISTS, { readReloaded(reader, lists, look, document, fitting, text) }) { (screen, fresh) ->
            if (this.services !== services) return@run
            see(Seen.Took(screen))
            if (place.source && !own && state.settled(place).pick == null) desk.show(null, false)
            see(Seen.Placed(state.held(place, desk.document != null)))
            screen.result?.let { publish(WindowLabel.Read(it, desk.document != null)) }
            if (state.reading != null || !state.columns) checks.look()
            if (fresh != null && desk.document != null) desk.refresh(fresh)
            page.again()
        }
    }

    private fun discard() {
        if (desk.busy) return
        val place = state.place
        // A page behind the text is opened again like any other note.
        val linked = place?.linked?.takeIf { it.showsNote && place.showsNote }
        if (place != null && linked != null) {
            see(Seen.Placed(place.list))
            desk.show(null, false)
            page.close()
            return go(linked)
        }
        // Behind the text there is a card, unless the row is a note.
        if (place != null) {
            val left = if (!place.source || place.opensText) place.linked ?: place.list else place.copy(source = false)
            see(Seen.Placed(left))
        }
        desk.show(null, false)
        page.close()
        reload()
    }
}

/** The steps of a function that works in the vault of the window. Its questions and forms do not outlive that vault. */
internal abstract class VaultSteps<Intent : Any, State : Any, Message : Any, Label : Any>(protected val window: WindowSteps) :
    Steps<Intent, State, Message, Label>() {
    private val leave = window.whenParted { forget() }
    private val stay = window.whenStayed { stayed() }
    override fun dispose() {
        leave()
        stay()
    }
    protected abstract fun forget()
    protected open fun stayed() = Unit
}
