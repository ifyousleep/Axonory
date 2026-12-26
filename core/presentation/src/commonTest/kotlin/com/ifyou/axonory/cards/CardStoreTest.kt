package com.ifyou.axonory.cards

import com.ifyou.axonory.contract.TestWindow
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.knowledge.cards
import com.ifyou.axonory.views.BoardController
import com.ifyou.axonory.window.Pick
import com.ifyou.axonory.window.Place
import com.ifyou.axonory.window.Route
import com.ifyou.axonory.window.WindowIntent
import com.ifyou.axonory.workflow.Delete
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CardStoreTest {
    private lateinit var window: TestWindow
    private lateinit var cards: CardStore
    private val labels = mutableListOf<CardLabel>()
    private val home = Route.Project("Дом")

    private fun open(columns: Boolean = true, fill: TestWindow.() -> Unit = {}) {
        window = TestWindow(columns).apply {
            project("Дом")
            project("Сад")
            fill()
            enter()
        }
        cards = CardStore(window.store)
        cards.watch({}, { labels += it })
    }
    private fun send(intent: CardIntent) {
        cards.accept(intent)
        window.desk.settle()
    }

    @Test fun statusAndPriorityChangeInPlace() {
        open { task("Окна", "Дом") }
        window.go(home, Pick.Card(window.board.openTasks.single().change.expected.noteId))
        send(CardIntent.Status(window.state.task!!, TaskStatus.DONE))
        send(CardIntent.Urgency(window.state.task!!, Priority.LOW))
        assertEquals(TaskStatus.DONE to Priority.LOW, window.state.task!!.let { it.status to it.priority })
        val files = window.disk.files.toMap()
        send(CardIntent.Status(window.state.task!!, TaskStatus.DONE)) // nothing to change, nothing is written
        assertEquals<Map<String, String>>(files, window.disk.files)
        assertEquals(listOf<CardLabel>(CardLabel.Saved, CardLabel.Saved), labels)
    }

    @Test fun oldVersionIsBlamedOnItsCard() {
        open { task("Окна", "Дом") }
        val id = window.board.openTasks.single().change.expected.noteId
        window.go(home, Pick.Card(id))
        val old = window.state.task!!
        send(CardIntent.Urgency(old, Priority.LOW))
        send(CardIntent.Status(old, TaskStatus.DONE))
        assertEquals(id, window.state.trouble?.id)
        assertTrue(assertIs<CardLabel.Unsaved>(labels.last()).blamed)
        window.go(Route.Inbox)
        assertNull(window.state.trouble)
    }

    @Test fun movedTaskLeavesItsNeighbour() {
        open {
            task("А", "Дом")
            task("Б", "Дом")
        }
        val (first, second) = window.board.openTasks.map { it.change.expected.noteId }
        window.go(home, Pick.Card(first))
        send(CardIntent.Assign(first, "Сад"))
        assertEquals(Place(home, Pick.Card(second)), window.place)
        assertEquals("Сад", window.state.moved?.project)
        send(CardIntent.Assign(first, "Нет такого"))
        assertIs<CardLabel.Unassigned>(labels.last())
        window.go(Route.Project("Сад"))
        assertNull(window.state.moved)
    }

    @Test fun lastTaskOfANamelessProjectTakesTheWindowAlong() {
        open { task("Одна", "Чердак") }
        window.go(Route.Project("Чердак"))
        val id = window.board.openTasks.single().change.expected.noteId
        send(CardIntent.Assign(id, "Сад"))
        assertEquals(Place(Route.Project("Сад"), Pick.Card(id)), window.place)
        assertNull(window.state.moved)
    }

    @Test fun narrowWindowFollowsTheCardAndKeepsTheText() {
        open(columns = false) {
            task("Окна", "Дом")
            note("мысль.md", "просто текст")
        }
        val id = window.board.openTasks.single().change.expected.noteId
        window.go(home, Pick.Card(id))
        send(CardIntent.Assign(id, "Сад"))
        assertEquals(Place(Route.Project("Сад"), Pick.Card(id)), window.place)
        window.go(Route.Loose, Pick.Card(window.board.loose.single().version.noteId))
        val note = window.desk.document!!
        send(CardIntent.Ask(note.version!!))
        assertEquals("мысль.md", cards.state.asking?.note?.path)
        send(CardIntent.Assign(note.version!!.noteId, "Сад"))
        assertNull(cards.state.asking)
        assertEquals("мысль.md", window.desk.document?.id?.path)
        assertEquals(CardLabel.Assigned::class, labels.last()::class)
        assertEquals("Сад", window.board.note(note.version!!.noteId)?.project)
    }

    @Test fun changedNoteIsNotAskedAbout() {
        open(columns = false) { note("мысль.md", "просто текст") }
        val old = window.board.loose.single()
        send(CardIntent.Assign(old.version.noteId, "Сад"))
        send(CardIntent.Ask(old.version))
        assertNull(cards.state.asking)
        assertIs<CardLabel.Changed>(labels.last())
    }

    @Test fun pendingStateIsVisibleBeforeWorkerSettles() {
        open { task("Окна", "Дом") }
        val id = window.board.openTasks.single().change.expected.noteId
        window.go(home, Pick.Card(id))
        cards.accept(CardIntent.Status(window.state.task!!, TaskStatus.DONE))
        assertEquals(PendingCard(id, status = TaskStatus.DONE), cards.state.pending)
        window.desk.settle()
        assertNull(cards.state.pending)
        assertEquals(TaskStatus.DONE, window.state.task!!.status)
    }

    @Test fun rapidConsecutiveActionsBothCommitInOrder() {
        open { task("Окна", "Дом") }
        val id = window.board.openTasks.single().change.expected.noteId
        window.go(home, Pick.Card(id))
        val initial = window.state.task!!
        cards.accept(CardIntent.Urgency(initial, Priority.HIGH))
        cards.accept(CardIntent.Status(initial, TaskStatus.DONE))
        assertEquals(PendingCard(id, status = TaskStatus.DONE, priority = Priority.HIGH), cards.state.pending)
        window.desk.settle()
        assertNull(cards.state.pending)
        assertEquals(TaskStatus.DONE to Priority.HIGH, window.state.task!!.let { it.status to it.priority })
    }

    @Test fun rapidSameFieldChangesCoalesceToFinalValue() {
        open { task("Окна", "Дом") }
        val id = window.board.openTasks.single().change.expected.noteId
        window.go(home, Pick.Card(id))
        val initial = window.state.task!!
        cards.accept(CardIntent.Urgency(initial, Priority.LOW))
        cards.accept(CardIntent.Urgency(initial, Priority.MEDIUM))
        cards.accept(CardIntent.Urgency(initial, Priority.HIGH))
        assertEquals(PendingCard(id, priority = Priority.HIGH), cards.state.pending)
        window.desk.settle()
        assertNull(cards.state.pending)
        assertEquals(Priority.HIGH, window.state.task!!.priority)
    }

    @Test fun moveWaitsForTheRunningChange() = listOf(true, false).forEach { columns ->
        open(columns) { task("Окна", "Дом") }
        val id = window.board.openTasks.single().change.expected.noteId
        window.go(home, Pick.Card(id))
        cards.accept(CardIntent.Status(window.state.task!!, TaskStatus.BLOCKED))
        cards.accept(CardIntent.Assign(id, "Сад"))
        assertEquals("Сад", cards.state.pending?.project)
        window.desk.settle()
        val moved = window.board.note(id)!!
        assertEquals("Сад" to TaskStatus.BLOCKED, moved.project to moved.status)
        // A narrow window goes along with the card and has nothing to tell.
        assertEquals("Сад".takeIf { columns }, window.state.moved?.project)
        assertEquals("Сад".takeUnless { columns } ?: "Дом", window.place?.project)
        assertNull(cards.state.pending)
    }

    @Test fun waitingMoveIsRefusedWithoutItsProject() {
        open { task("Окна", "Дом") }
        val id = window.board.openTasks.single().change.expected.noteId
        window.go(home, Pick.Card(id))
        cards.accept(CardIntent.Status(window.state.task!!, TaskStatus.DONE))
        cards.accept(CardIntent.Assign(id, "Сад"))
        val garden = window.board.description("Сад")!!.version
        assertTrue(BoardController(window.vault.store).remove(null, Delete(garden)).done) // another window
        window.desk.settle()
        // The change before it is saved, and only the move is refused.
        val task = window.board.note(id)!!
        assertEquals("Дом" to TaskStatus.DONE, task.project to task.status)
        assertIs<CardLabel.Unsaved>(labels.last())
        assertNull(cards.state.pending)
    }

    @Test fun refusalRollsBackPendingAndDropsQueuedEdits() {
        open { task("Окна", "Дом") }
        val id = window.board.openTasks.single().change.expected.noteId
        window.go(home, Pick.Card(id))
        val initial = window.state.task!!
        window.disk.full = true
        cards.accept(CardIntent.Urgency(initial, Priority.HIGH))
        cards.accept(CardIntent.Status(initial, TaskStatus.DONE))
        assertEquals(PendingCard(id, status = TaskStatus.DONE, priority = Priority.HIGH), cards.state.pending)
        window.desk.settle()
        assertNull(cards.state.pending)
        assertEquals(TaskStatus.OPEN to null, window.state.task!!.let { it.status to it.priority })
        assertIs<CardLabel.Unsaved>(labels.last())
    }

    @Test fun vaultSwitchClearsPendingAndQueuedActions() {
        open { task("Окна", "Дом") }
        val id = window.board.openTasks.single().change.expected.noteId
        window.go(home, Pick.Card(id))
        val initial = window.state.task!!
        cards.accept(CardIntent.Status(initial, TaskStatus.DONE))
        cards.accept(CardIntent.Urgency(initial, Priority.HIGH))
        assertNotNull(cards.state.pending)
        window.store.accept(WindowIntent.Leave)
        assertNull(cards.state.pending)
    }
}
