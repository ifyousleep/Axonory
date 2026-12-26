package com.ifyou.axonory.trash

import com.ifyou.axonory.contract.TestWindow
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.presentation.Attempt
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.views.BoardController
import com.ifyou.axonory.window.Pick
import com.ifyou.axonory.window.Place
import com.ifyou.axonory.window.Route
import com.ifyou.axonory.window.WindowLabel
import com.ifyou.axonory.window.rows
import com.ifyou.axonory.window.run
import com.ifyou.axonory.workflow.ChangeStatus
import com.ifyou.axonory.workflow.Delete
import com.ifyou.axonory.workflow.Purge
import com.ifyou.axonory.workflow.Restore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class TrashStoreTest {
    private lateinit var window: TestWindow
    private lateinit var store: TrashStore
    private val labels = mutableListOf<TrashLabel>()
    private val home by lazy { window.board.description("Дом")!!.version }

    private fun open(columns: Boolean = true, fill: TestWindow.() -> Unit = {}) {
        window = TestWindow(columns).apply {
            project("Дом")
            project("Сад")
            fill()
            enter()
        }
        store = TrashStore(window.store)
        store.watch({}, { labels += it })
    }
    private fun send(intent: TrashIntent) {
        store.accept(intent)
        window.desk.settle()
    }
    private fun delete(version: Version) {
        send(TrashIntent.Ask(version))
        send(TrashIntent.Delete)
    }
    private val removed get() = window.labels.filterIsInstance<WindowLabel.Gone>().map { it.removed.done }

    @Test fun questionTellsWhatADeletionTouches() {
        open { task("Полив", "Дом") }
        store.accept(TrashIntent.Ask(home))
        assertNull(store.state.removing)
        window.desk.settle()
        assertEquals(1, store.state.removing?.impact?.tasks)
        assertEquals(listOf<String?>("Сад"), store.state.removing?.impact?.targets?.map { it.project })
        send(TrashIntent.Keep)
        assertNull(store.state.removing)
        assertEquals(emptyList(), removed)
    }

    @Test fun windowFollowsTheCardsOfADeletedProject() {
        open { task("Полив", "Дом") }
        window.go(Route.Project("Дом"))
        send(TrashIntent.Ask(home))
        send(TrashIntent.Aim(store.state.removing!!.impact!!.targets.single().version))
        send(TrashIntent.Delete)
        assertNull(store.state.removing)
        assertEquals(Place(Route.Project("Сад")), window.place)
        assertEquals(1, window.board.openTasks.size)
    }

    @Test fun narrowWindowReturnsToTheList() {
        open(columns = false) {
            task("Полив", "Дом")
            task("Окна", "Дом")
        }
        window.go(Route.Project("Дом"), Pick.Card(tasks("Дом").first()))
        delete(window.state.task!!.version)
        assertEquals(Place(Route.Project("Дом")), window.place)
        delete(home)
        assertEquals(Place(Route.Projects), window.place)
    }

    @Test fun cardOpenedFromItsFileLeavesTheFolder() {
        open(columns = false) { task("Полив", "Дом") }
        val task = tasks("Дом").single()
        window.go(Route.Folder(""), Pick.Note("Полив.md"))
        window.go(Route.Project("Дом"), Pick.Card(task), from = window.place)
        delete(window.state.task!!.version)
        assertEquals(Place(Route.Folder("")), window.place)
        assertFalse(window.state.files.items!!.any { it.name == "Полив.md" })
    }

    @Test fun neighbourTakesThePlaceOfADeletedRow() {
        open { for (name in listOf("А", "Б", "В")) task(name, "Дом") }
        val rows = tasks("Дом")
        window.go(Route.Project("Дом"), Pick.Card(rows[1]))
        delete(window.state.task!!.version)
        assertEquals(rows[2], window.place?.card)
        delete(window.state.task!!.version)
        assertEquals(rows[0], window.place?.card)
        delete(window.state.task!!.version)
        assertEquals(Place(Route.Project("Дом")), window.place)
    }

    @Test fun oldQuestionIsNotAsked() {
        open()
        val old = window.task("Полив", "Дом")
        window.run(ChangeStatus(old, TaskStatus.DONE))
        send(TrashIntent.Ask(old))
        assertNull(store.state.removing)
        assertIs<TrashLabel.Changed>(labels.last())
    }

    @Test fun trashCoversThePlaceAndFollowsItsCommands() {
        open(columns = false)
        window.go(Route.Folder(""))
        delete(home)
        window.go(Route.Trash, from = window.place)
        send(TrashIntent.Restore(window.state.trash!!.items!!.single()))
        assertEquals(emptyList(), window.state.trash!!.items)
        window.back()
        assertEquals(Place(Route.Folder("")), window.place)
        assertTrue(window.state.files.items!!.any { it.name == "Дом.md" })
        delete(window.board.description("Дом")!!.version)
        window.go(Route.Trash, from = window.place)
        val item = window.state.trash!!.items!!.single()
        send(TrashIntent.AskPurge(item))
        assertSame(item, store.state.purging)
        send(TrashIntent.Purge)
        assertNull(store.state.purging)
        assertEquals(emptyList(), window.state.trash!!.items)
    }

    /** Nothing brings an erased note back, so only an answered question may erase it. */
    @Test fun nothingIsErasedWithoutAQuestion() {
        open { task("Полив", "Дом") }
        val garden = window.board.description("Сад")!!.version
        delete(home)
        delete(garden)
        window.go(Route.Trash)
        val items = window.state.trash!!.items!!
        fun kept() = assertEquals(items.map { it.version }, window.state.trash!!.items!!.map { it.version })
        send(TrashIntent.Purge)
        kept()
        // An answer that was taken back.
        send(TrashIntent.AskPurge(items[0]))
        send(TrashIntent.Keep)
        send(TrashIntent.Purge)
        kept()
        // The question before a deletion is another one.
        send(TrashIntent.AskPurge(items[0]))
        send(TrashIntent.Ask(window.board.openTasks.single().change.expected))
        assertNotNull(store.state.removing)
        send(TrashIntent.Purge)
        kept()
        // Only the note of the last question goes, and one answer is enough for one note.
        send(TrashIntent.AskPurge(items[0]))
        send(TrashIntent.AskPurge(items[1]))
        send(TrashIntent.Purge)
        send(TrashIntent.Purge)
        assertEquals(listOf(items[0].version), window.state.trash!!.items!!.map { it.version })
    }

    @Test fun busyWindowTakesNoSecondCommand() {
        open()
        send(TrashIntent.Ask(home))
        store.accept(TrashIntent.Delete)
        store.accept(TrashIntent.Ask(home))
        window.desk.settle()
        assertEquals(listOf(true), removed)
        assertNull(store.state.removing)
    }

    @Test fun refusalLeavesTheNoteAndItsPlace() {
        open()
        window.go(Route.Project("Дом"))
        send(TrashIntent.Ask(home))
        window.disk.full = true
        send(TrashIntent.Delete)
        assertEquals(listOf(false), removed)
        assertEquals(Place(Route.Project("Дом")), window.place)
        assertNull(store.state.removing)
        assertEquals(emptyList<Attempt>(), window.desk.failures)
    }

    @Test fun windowWithoutAVaultHasNoTrash() {
        window = TestWindow(true)
        store = TrashStore(window.store)
        send(TrashIntent.Ask(window.project("Дом")))
        assertEquals(TrashState(), store.state)
    }

    private fun tasks(project: String) = BoardController(window.vault.store).show(project, null).board!!.openTasks.map {
        it.change.expected.noteId
    }
}
