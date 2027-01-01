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

    private fun one(card: PendingCard) = mapOf(card.id to card)

    @Test fun statusAndPriorityChangeInPlace() {
        open { task("Окна", "Дом") }
        window.go(home, Pick.Card(window.board.openTasks.single().change.expected.noteId))
        send(CardIntent.Status(window.state.task!!, TaskStatus.DONE))
        send(CardIntent.Urgency(window.state.task!!, Priority.LOW))
        assertEquals(TaskStatus.DONE to Priority.LOW, window.state.task!!.let { it.status to it.priority })
        val files = window.disk.files.toMap()
        send(CardIntent.Status(window.state.task!!, TaskStatus.DONE)) // nothing to change, nothing is written
        assertEquals<Map<String, String>>(files, window.disk.files)
        assertEquals(listOf<CardLabel>(CardLabel.Saved(closed = true), CardLabel.Saved(closed = false)), labels)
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
        assertEquals(one(PendingCard(id, status = TaskStatus.DONE)), cards.state.pending)
        window.desk.settle()
        assertTrue(cards.state.pending.isEmpty())
        assertEquals(TaskStatus.DONE, window.state.task!!.status)
    }

    @Test fun rapidConsecutiveActionsBothCommitInOrder() {
        open { task("Окна", "Дом") }
        val id = window.board.openTasks.single().change.expected.noteId
        window.go(home, Pick.Card(id))
        val initial = window.state.task!!
        cards.accept(CardIntent.Urgency(initial, Priority.HIGH))
        cards.accept(CardIntent.Status(initial, TaskStatus.DONE))
        assertEquals(one(PendingCard(id, status = TaskStatus.DONE, priority = Level(Priority.HIGH))), cards.state.pending)
        window.desk.settle()
        assertTrue(cards.state.pending.isEmpty())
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
        assertEquals(one(PendingCard(id, priority = Level(Priority.HIGH))), cards.state.pending)
        window.desk.settle()
        assertTrue(cards.state.pending.isEmpty())
        assertEquals(Priority.HIGH, window.state.task!!.priority)
    }

    @Test fun moveWaitsForTheRunningChange() = listOf(true, false).forEach { columns ->
        open(columns) { task("Окна", "Дом") }
        val id = window.board.openTasks.single().change.expected.noteId
        window.go(home, Pick.Card(id))
        cards.accept(CardIntent.Status(window.state.task!!, TaskStatus.BLOCKED))
        cards.accept(CardIntent.Assign(id, "Сад"))
        assertEquals("Сад", cards.state.pending.getValue(id).project)
        window.desk.settle()
        val moved = window.board.note(id)!!
        assertEquals("Сад" to TaskStatus.BLOCKED, moved.project to moved.status)
        // A narrow window goes along with the card and has nothing to tell.
        assertEquals("Сад".takeIf { columns }, window.state.moved?.project)
        assertEquals("Сад".takeUnless { columns } ?: "Дом", window.place?.project)
        assertTrue(cards.state.pending.isEmpty())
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
        assertTrue(cards.state.pending.isEmpty())
    }

    @Test fun refusalRollsBackPendingAndDropsQueuedEdits() {
        open { task("Окна", "Дом") }
        val id = window.board.openTasks.single().change.expected.noteId
        window.go(home, Pick.Card(id))
        val initial = window.state.task!!
        window.disk.full = true
        cards.accept(CardIntent.Urgency(initial, Priority.HIGH))
        cards.accept(CardIntent.Status(initial, TaskStatus.DONE))
        assertEquals(one(PendingCard(id, status = TaskStatus.DONE, priority = Level(Priority.HIGH))), cards.state.pending)
        window.desk.settle()
        assertTrue(cards.state.pending.isEmpty())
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
        assertTrue(cards.state.pending.isNotEmpty())
        window.store.accept(WindowIntent.Leave)
        window.desk.settle()
        assertTrue(cards.state.pending.isEmpty())
        assertEquals(null, window.state.vault)
        assertEquals(null, window.state.board)
    }

    /** The list of a phone: no card is open. */
    private fun list(vararg titles: String): List<String> {
        open(columns = false) { titles.forEach { task(it, "Дом") } }
        window.go(home)
        return titles.map { title -> window.board.openTasks.single { it.note.title == title }.note.version.noteId }
    }
    private fun note(id: String) = window.board.note(id)!!

    @Test fun rowsClosedInARowAreAllWritten() {
        val ids = list("А", "Б", "В")
        ids.forEach { cards.accept(CardIntent.Status(note(it), TaskStatus.DONE)) }
        assertEquals(ids.associateWith { PendingCard(it, status = TaskStatus.DONE) }, cards.state.pending)
        window.desk.settle()
        assertTrue(cards.state.pending.isEmpty())
        assertEquals(List(3) { TaskStatus.DONE }, ids.map { note(it).status })
        assertEquals(ids.last(), window.state.altered?.note?.version?.noteId)
    }

    @Test fun refusedRowTakesTheWaitingOnesAlong() {
        val (first, second) = list("А", "Б")
        window.disk.full = true
        cards.accept(CardIntent.Status(note(first), TaskStatus.DONE))
        cards.accept(CardIntent.Status(note(second), TaskStatus.DONE))
        window.desk.settle()
        assertTrue(cards.state.pending.isEmpty())
        assertEquals(List(2) { TaskStatus.OPEN }, listOf(first, second).map { note(it).status })
        assertIs<CardLabel.Unsaved>(labels.single())
        assertNull(window.state.altered)
    }

    @Test fun waitingRowKeepsTheRevisionThatTheUserHasSeen() {
        val (first, second) = list("А", "Б")
        val seen = note(second)
        window.outside(seen.version) { it.replace("текст", "чужая правка") }
        cards.accept(CardIntent.Status(note(first), TaskStatus.DONE))
        cards.accept(CardIntent.Status(seen, TaskStatus.DONE))
        window.desk.settle()
        assertIs<CardLabel.Unsaved>(labels.last())
        assertTrue("status: done" in window.disk.files.getValue("$first.md"))
        val text = window.disk.files.getValue("$second.md")
        assertTrue("чужая правка" in text && "status: open" in text)
    }

    /** Each edit has a time of its own, which does not come back. */
    private fun undated(id: String) = window.disk.files.getValue("$id.md").replace(Regex("updated: .*\n"), "")

    @Test fun closedRowGetsItsFormerStatusBack() {
        val (id) = list("Окна")
        send(CardIntent.Status(note(id), TaskStatus.BLOCKED))
        val before = undated(id)
        send(CardIntent.Status(note(id), TaskStatus.DONE))
        assertEquals(TaskStatus.BLOCKED, window.state.altered?.before?.status)
        cards.accept(CardIntent.Undo)
        assertEquals(one(PendingCard(id, status = TaskStatus.BLOCKED)), cards.state.pending)
        window.desk.settle()
        assertEquals(before, undated(id))
        assertNull(window.state.altered) // an undo is not undone
    }

    @Test fun priorityIsTakenAwayAndComesBack() {
        val (id) = list("Окна")
        val bare = undated(id)
        send(CardIntent.Urgency(note(id), null)) // there is none
        assertNull(window.state.altered)
        send(CardIntent.Urgency(note(id), Priority.HIGH))
        cards.accept(CardIntent.Urgency(note(id), null))
        assertEquals(one(PendingCard(id, priority = Level(null))), cards.state.pending)
        window.desk.settle()
        assertEquals(bare, undated(id))
        send(CardIntent.Undo)
        assertEquals(Priority.HIGH, note(id).priority)
        send(CardIntent.Undo)
        assertEquals(Priority.HIGH, note(id).priority)
    }

    @Test fun takingAwayWinsOverAnEarlierChoice() {
        val (id) = list("Окна")
        val seen = note(id)
        cards.accept(CardIntent.Urgency(seen, Priority.HIGH))
        cards.accept(CardIntent.Urgency(seen, Priority.LOW))
        cards.accept(CardIntent.Urgency(seen, null))
        assertEquals(one(PendingCard(id, priority = Level(null))), cards.state.pending)
        window.desk.settle()
        assertNull(note(id).priority)
    }

    @Test fun undoLeavesANewerRevisionAlone() {
        val (id) = list("Окна")
        send(CardIntent.Status(note(id), TaskStatus.DONE))
        window.outside(note(id).version) { it.replace("текст", "чужая правка") }
        val theirs = window.disk.files.getValue("$id.md")
        send(CardIntent.Undo)
        assertEquals(theirs, window.disk.files.getValue("$id.md"))
        assertIs<CardLabel.Unsaved>(labels.last())
        assertNull(window.state.altered)
    }

    @Test fun noticeEndsWithItsRevision() {
        val (id) = list("Окна")
        send(CardIntent.Status(note(id), TaskStatus.DONE))
        val document = window.vault.read(note(id).path).document!!
        assertTrue(document.save(document.body + "\nдругое окно").success)
        window.send(WindowIntent.Look(returned = true))
        assertEquals(document.version?.noteId, note(id).version.noteId)
        assertNull(window.state.altered)
    }

    @Test fun refusedUndoCanBeRepeated() {
        val (id) = list("Окна")
        send(CardIntent.Status(note(id), TaskStatus.DONE))
        val first = window.state.altered
        window.disk.full = true
        send(CardIntent.Undo)
        assertEquals(TaskStatus.DONE, note(id).status)
        val second = assertNotNull(window.state.altered)
        assertTrue(second !== first) // the notice comes anew
        window.disk.full = false
        send(CardIntent.Undo)
        assertEquals(TaskStatus.OPEN, note(id).status)
    }

    @Test fun noticeBelongsToTheList() {
        val (id) = list("Окна")
        send(CardIntent.Status(note(id), TaskStatus.DONE))
        assertNotNull(window.state.altered)
        window.go(home, Pick.Card(id))
        assertNull(window.state.altered)
        send(CardIntent.Status(note(id), TaskStatus.OPEN))
        assertNull(window.state.altered)
        send(CardIntent.Undo)
        assertEquals(TaskStatus.OPEN, note(id).status)
    }
}
