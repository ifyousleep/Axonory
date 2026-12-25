package com.ifyou.axonory.cards

import com.ifyou.axonory.knowledge.*
import com.ifyou.axonory.window.*
import kotlin.test.*

class CardStoreTest {
    private lateinit var window: TestWindow
    private lateinit var cards: CardStore
    private val labels = mutableListOf<CardLabel>()
    private val home = Route.Project("Дом")

    private fun open(columns: Boolean = true, fill: TestWindow.() -> Unit = {}) {
        window = TestWindow(columns).apply { project("Дом"); project("Сад"); fill(); enter() }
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
        open { task("А", "Дом"); task("Б", "Дом") }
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
        open(columns = false) { task("Окна", "Дом"); note("мысль.md", "просто текст") }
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
}
