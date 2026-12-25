package com.ifyou.axonory.trash

import com.ifyou.axonory.contract.MemoryStore
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.presentation.*
import com.ifyou.axonory.vault.*
import com.ifyou.axonory.views.BoardController
import com.ifyou.axonory.views.Removed
import com.ifyou.axonory.workflow.*
import kotlin.test.*

class TrashStoreTest {
    private val notes = MemoryStore()
    private val shown = mutableListOf<Removed>()
    private val asked = mutableListOf<Removing?>()
    private val desk = object : Desk(), TrashWindow {
        override var board: BoardController? = BoardController(notes)
        override val project: String? = null
        override fun way(command: Removal, removing: Removing?): Way {
            asked += removing
            return Way(null) { removed -> Then { shown += removed } }
        }
    }
    private val store = TrashStore(desk)
    private val labels = mutableListOf<TrashLabel>()
    private val home = version("Дом").also { version("Сад") }

    init { store.watch({}, { labels += it }) }

    private fun version(project: String) = requireNotNull(notes.create("id-$project", "$project.md", NewNote.Project(project)).note).version
    private fun task(title: String, project: String) =
        requireNotNull(notes.create(title, "$title.md", NewNote.Task(title, project, Priority.LOW)).note).version
    private fun send(intent: TrashIntent) {
        store.accept(intent)
        desk.settle()
    }

    @Test fun questionTellsWhatADeletionTouches() {
        task("Полив", "Дом")
        store.accept(TrashIntent.Ask(home))
        assertNull(store.state.removing)
        desk.settle()
        assertEquals(1, store.state.removing?.impact?.tasks)
        assertEquals(listOf<String?>("Сад"), store.state.removing?.impact?.targets?.map { it.project })
        send(TrashIntent.Keep)
        assertNull(store.state.removing)
        assertEquals(2 + 1, notes.notes.size)
    }

    @Test fun chosenProjectTakesTheCards() {
        task("Полив", "Дом")
        send(TrashIntent.Ask(home))
        val garden = store.state.removing!!.impact!!.targets.single().version
        send(TrashIntent.Aim(garden))
        assertEquals(garden, store.state.removing?.target)
        send(TrashIntent.Delete)
        assertNull(store.state.removing)
        assertEquals(garden, asked.single()?.target)
        assertTrue(shown.single().done)
        assertEquals("Сад", notes.notes["Полив"]?.project)
    }

    @Test fun oldQuestionIsNotAsked() {
        val old = task("Полив", "Дом")
        requireNotNull(desk.board).show(null, ChangeStatus(old, TaskStatus.DONE))
        send(TrashIntent.Ask(old))
        assertNull(store.state.removing)
        assertIs<TrashLabel.Changed>(labels.last())
    }

    @Test fun trashFollowsItsCommands() {
        send(TrashIntent.Ask(home))
        send(TrashIntent.Delete)
        assertNull(store.state.trash) // nobody looks at it
        send(TrashIntent.Open)
        val item = store.state.trash!!.items!!.single()
        send(TrashIntent.Restore(item))
        assertEquals(emptyList(), store.state.trash!!.items)
        assertTrue("id-Дом" in notes.notes)
        send(TrashIntent.Ask(notes.notes.getValue("id-Дом").version))
        send(TrashIntent.Delete)
        val again = store.state.trash!!.items!!.single()
        send(TrashIntent.AskPurge(again))
        assertSame(again, store.state.purging)
        send(TrashIntent.Purge(again))
        assertNull(store.state.purging)
        assertTrue(notes.bin.isEmpty())
        send(TrashIntent.Close)
        assertNull(store.state.trash)
    }

    @Test fun busyWindowTakesNoSecondCommand() {
        send(TrashIntent.Ask(home))
        store.accept(TrashIntent.Delete)
        store.accept(TrashIntent.Open)
        store.accept(TrashIntent.Ask(home))
        desk.settle()
        assertEquals(1, shown.size)
        assertNull(store.state.trash)
    }

    @Test fun refusalIsShownAndFailureOnlyClosesTheQuestion() {
        send(TrashIntent.Ask(home))
        notes.refuse = { Status.ACCESS }
        send(TrashIntent.Delete)
        assertFalse(shown.single().done)
        assertTrue("id-Дом" in notes.notes)
        notes.refuse = { null }
        send(TrashIntent.Ask(home))
        notes.refuse = { error("disk") }
        send(TrashIntent.Delete)
        assertEquals(listOf(Attempt.DELETE), desk.failures)
        assertNull(store.state.removing)
    }

    @Test fun demoHasNoTrash() {
        desk.board = null
        send(TrashIntent.Ask(home))
        send(TrashIntent.Open)
        assertEquals(TrashState(), store.state)
    }
}
