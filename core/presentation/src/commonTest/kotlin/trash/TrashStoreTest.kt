package com.ifyou.axonory.trash

import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.presentation.Attempt
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.views.BoardController
import com.ifyou.axonory.window.*
import com.ifyou.axonory.workflow.*
import kotlin.test.*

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
        open(columns = false) { task("Полив", "Дом"); task("Окна", "Дом") }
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
        send(TrashIntent.Purge(item))
        assertNull(store.state.purging)
        assertEquals(emptyList(), window.state.trash!!.items)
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

    private fun tasks(project: String) = BoardController(window.vault.store).show(project, null).board!!.openTasks.map { it.change.expected.noteId }
}
