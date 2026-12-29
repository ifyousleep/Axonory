package com.ifyou.axonory.contract

import com.arkivanov.mvikotlin.core.utils.isAssertOnMainThreadEnabled
import com.ifyou.axonory.notes.Document
import com.ifyou.axonory.notes.Notes
import com.ifyou.axonory.presentation.Attempt
import com.ifyou.axonory.presentation.Then
import com.ifyou.axonory.storage.FileValue
import com.ifyou.axonory.storage.ImportSource
import com.ifyou.axonory.storage.WorkingFiles
import com.ifyou.axonory.storage.WorkingVault
import com.ifyou.axonory.vault.Item
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.views.BoardResult
import com.ifyou.axonory.window.Arrival
import com.ifyou.axonory.window.Browser
import com.ifyou.axonory.window.Desk
import com.ifyou.axonory.window.Door
import com.ifyou.axonory.window.Found
import com.ifyou.axonory.window.Go
import com.ifyou.axonory.window.Idle
import com.ifyou.axonory.window.Page
import com.ifyou.axonory.window.Pick
import com.ifyou.axonory.window.Place
import com.ifyou.axonory.window.Route
import com.ifyou.axonory.window.WindowIntent
import com.ifyou.axonory.window.WindowLabel
import com.ifyou.axonory.window.WindowStore
import kotlin.native.HiddenFromObjC
import kotlin.uuid.Uuid

/** The files of a private vault in memory. */
@HiddenFromObjC
class Disk(override val identity: String = Uuid.random().toString()) : WorkingFiles {
    override val visible = false
    val files = mutableMapOf<String, String>()
    var full = false
    var refuses: (String) -> Boolean = { false }
    override fun mkdir(path: String) = Status.OK
    override fun digest(text: String) = text.hashCode().toString()
    override fun fetch(name: String) = FileValue(files[name])
    override fun put(name: String, expected: String?, value: String?) = when {
        files[name] != expected -> Status.CONFLICT
        full || refuses(name) -> Status.ACCESS
        else -> Status.OK.also { if (value == null) files.remove(name) else files[name] = value }
    }
}

/** A vault cannot make a folder by itself, so it begins with one. */
@HiddenFromObjC
object Forest : ImportSource {
    override fun legacy(path: String) = FileValue(null)
    override fun childrenAt(folder: String) = if (folder.isEmpty()) listOf(Item("Лес", true)) else emptyList()
    override fun load(path: String, binary: Boolean) = error(path)
}

@HiddenFromObjC
class Shelf(val disk: Disk) : Browser {
    val vault = WorkingVault(disk)
    override val key get() = disk.identity
    override val label = "vault"
    override val notes: Notes get() = vault
    override val portable = true
}

/** The writer of a window, run by hand. It keeps the text of the open note as an app does. */
@HiddenFromObjC
class TestDesk : Desk {
    // A test has no main thread of its own.
    init {
        isAssertOnMainThreadEnabled = false
    }

    override var busy = false
        private set
    override var document: Document? = null
        private set
    var draft = ""
    override val locked get() = document?.let { it.conflict || draft != it.body } == true
    override var message = ""
    val failures = mutableListOf<Attempt>()
    val steps = mutableListOf<Attempt>()

    /** Reading beside the steps, once a test wants to end it by itself. */
    var beside: MutableList<() -> Unit>? = null
    var pauseShow = false
    private val heldShows = mutableListOf<() -> Unit>()
    private val queue = ArrayDeque<() -> Unit>()
    private var keptRevision = 0
    private var idle: Idle? = null

    override fun text() = draft
    override fun show(page: Page?, kept: Boolean) {
        document = page?.document
        draft = document?.initial.orEmpty()
    }
    override fun refresh(page: Page) = show(page, true)

    override fun step(attempt: Attempt, work: () -> Then, failed: () -> Unit) {
        check(!busy)
        busy = true
        steps += attempt
        message = ""
        queue.addLast {
            val then = if (document?.checkpoint(draft) == false) Then(IllegalStateException("draft")) {} else work()
            val finish = {
                busy = false
                if (then.cause != null) {
                    failures += attempt
                    failed()
                } else {
                    then.show()
                }
            }
            if (pauseShow && then.cause == null) heldShows += finish else finish()
        }
    }
    override fun beside(attempt: Attempt, work: () -> Then, failed: () -> Unit) = step(attempt, work, failed)
    override fun aside(work: () -> Then) {
        val then = work()
        beside?.add(then.show) ?: then.show()
    }
    override fun keep(work: () -> Then) {
        val version = ++keptRevision
        queue.addLast {
            if (version != keptRevision) return@addLast
            val then = work()
            if (then.cause == null) then.show()
        }
    }
    override fun next(step: () -> Unit) {
        if (!busy) step()
    }
    override fun whenIdle(work: Idle?) {
        idle = work
    }
    override fun post(change: () -> Unit) = change()

    fun flushShows() {
        while (heldShows.isNotEmpty()) heldShows.removeFirst()()
    }

    fun settle() {
        while (true) {
            val next = queue.removeFirstOrNull()
            if (next != null) {
                next()
            } else {
                val work = idle ?: return
                work.prepare()
                val then = work.read(object : Go {
                    override fun on() = true
                }) ?: return
                idle = null
                then.show()
            }
        }
    }
}

@HiddenFromObjC
class TestWindow(columns: Boolean, private val shelf: Shelf = Shelf(Disk()), private val pages: Boolean = false) {
    val disk = shelf.disk
    val vault = shelf.vault
    val desk = TestDesk()
    val store = WindowStore(desk, columns, pages)
    val labels = mutableListOf<WindowLabel>()
    val state get() = store.state
    val place get() = state.place
    val board get() = checkNotNull(state.board)

    init {
        store.watch({}, { labels += it })
        if (disk.files.isEmpty()) check(vault.initialize(Forest).status == Status.OK)
    }

    fun enter(
        place: Place = Place(Route.Inbox),
        others: List<Place> = emptyList(),
        atNotes: Set<String> = emptySet(),
        shelf: Shelf = this.shelf,
    ) = send(
        WindowIntent.Enter(object : Door {
            override fun open() = Found(Arrival(shelf, shelf.vault.store, place, others, atNotes, whole = false, greeting = null))
            override fun leaving() = Unit
            override fun entered(arrival: Arrival?, lists: BoardResult?) = Unit
            override fun failed() = Unit
        }),
    )

    fun send(intent: WindowIntent) {
        store.accept(intent)
        desk.settle()
    }
    fun go(route: Route, pick: Pick? = null, source: Boolean = false, from: Place? = null) =
        send(WindowIntent.Go(Place(route, pick, source, from), null))
    fun back() = send(WindowIntent.Back)

    /** Another start of the app. Only the files and the place are left. */
    fun restart(columns: Boolean = state.columns) =
        TestWindow(columns, Shelf(disk), pages).also { it.enter(checkNotNull(place), state.last.values.toList(), state.atNotes) }

    fun note(path: String, text: String): Version = checkNotNull(vault.create(path, text).document?.version).also { fresh() }
    fun project(name: String) = note("$name.md", "---\ntype: project\nproject: $name\n---\n")
    fun task(title: String, project: String) =
        note("$title.md", "---\ntype: task\ntitle: $title\nproject: $project\nstatus: open\n---\n# $title\nтекст $title")
    fun thought(text: String) = note("$text.md", "---\ntype: note\nstatus: inbox\n---\n$text")
    private fun fresh() {
        if (state.vault != null) desk.settle()
    }

    /** Another program changes the file behind the note. */
    fun outside(version: Version, change: (String) -> String?) {
        val name = version.noteId + ".md"
        val next = change(disk.files.getValue(name))
        if (next == null) disk.files.remove(name) else disk.files[name] = next
    }
}
