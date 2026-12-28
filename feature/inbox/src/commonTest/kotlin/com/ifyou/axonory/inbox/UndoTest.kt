package com.ifyou.axonory.inbox

import com.ifyou.axonory.cards.CardStore
import com.ifyou.axonory.contract.TestWindow
import com.ifyou.axonory.forms.FormIntent
import com.ifyou.axonory.forms.FormKind
import com.ifyou.axonory.forms.FormStore
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.vault.Reason
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.window.Column
import com.ifyou.axonory.window.Pick
import com.ifyou.axonory.window.Place
import com.ifyou.axonory.window.Route
import com.ifyou.axonory.window.WindowIntent
import com.ifyou.axonory.workflow.Classification
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** An entry that was filed by mistake goes back to the Inbox. */
class UndoTest {
    private lateinit var window: TestWindow
    private lateinit var inbox: InboxStore
    private val labels = mutableListOf<InboxLabel>()
    private val state get() = inbox.state
    private val sorting get() = Sorting(window.state, state)

    private fun open(columns: Boolean = true, fill: TestWindow.() -> Unit) {
        window = TestWindow(columns).apply {
            project("Дом")
            project("Сад")
            fill()
            enter()
        }
        inbox = InboxStore(window.store)
        inbox.watch({}, { labels += it })
    }
    private fun send(intent: InboxIntent) {
        inbox.accept(intent)
        window.desk.settle()
    }
    private fun file(id: String, review: Review) {
        window.go(Route.Inbox, Pick.Card(id))
        send(InboxIntent.Edit(id, review))
        send(InboxIntent.File(id))
        assertTrue(state.undoes(window.state.moved))
    }
    private fun text(id: String) = window.disk.files.getValue("$id.md")

    @Test fun filedEntryComesBackWithItsFields() {
        for (columns in listOf(true, false)) {
            for (kind in Classification.entries) {
                open(columns) {
                    thought("полить")
                    thought("купить")
                }
                val (first, second) = window.board.inbox.map { it.expected.noteId }
                val path = window.board.note(first)!!.path
                val before = text(first)
                val review = Review(kind, "Сад", "Полив", Priority.HIGH, name = "Полив сада")
                file(first, review)
                assertEquals("Полив сада.md", window.board.note(first)?.path)
                // What was typed for the next entry meanwhile stays.
                val typed = sorting.review(second).copy(title = "Покупка")
                send(InboxIntent.Edit(second, typed))
                send(InboxIntent.Undo)
                assertNull(assertIs<InboxLabel.Returned>(labels.last()).name)
                assertEquals(before, text(first))
                assertEquals(path, window.board.note(first)?.path)
                assertEquals(Place(Route.Inbox, Pick.Card(first)), window.place)
                assertEquals(Column.DETAIL, window.state.wanted)
                assertEquals(review, sorting.review(first))
                assertEquals(typed, sorting.review(second))
                assertNull(window.state.moved)
                assertNull(state.filed)
                // The corrected choice goes the usual way and can be undone again.
                file(first, review.copy(project = "Дом"))
                assertEquals("Дом", window.board.note(first)?.project)
                send(InboxIntent.Undo)
                assertEquals(before, text(first))
            }
        }
    }

    @Test fun onlyTheLastOfSeveralEntriesComesBack() {
        for (columns in listOf(true, false)) {
            open(columns) { listOf("а", "б", "в").forEach(::thought) }
            val ids = window.board.inbox.map { it.expected.noteId }
            for (id in ids) file(id, sorting.review(id).copy(project = "Сад"))
            assertTrue(window.board.inbox.isEmpty())
            send(InboxIntent.Undo)
            send(InboxIntent.Undo) // a second tap finds nothing more to undo
            assertEquals(listOf(ids[2]), window.board.inbox.map { it.expected.noteId })
            assertEquals(Place(Route.Inbox, Pick.Card(ids[2])), window.place)
            assertEquals(listOf("Сад", "Сад"), ids.take(2).map { window.board.note(it)?.project })
        }
    }

    @Test fun undoEndsWithItsNotice() {
        open { thought("полить") }
        val id = window.board.inbox.single().expected.noteId
        file(id, Review(project = "Сад", title = "Полить"))
        window.send(WindowIntent.Quiet)
        assertFalse(state.undoes(window.state.moved))
        send(InboxIntent.Undo)
        assertEquals("Сад", window.board.note(id)?.project)
        window.enter()
        assertNull(state.filed)
    }

    @Test fun refusedUndoCanBeRepeated() {
        for (columns in listOf(true, false)) {
            open(columns) {
                thought("полить")
                thought("купить")
            }
            val (first, second) = window.board.inbox.map { it.expected.noteId }
            val before = text(first)
            val path = window.board.note(first)!!.path
            file(first, Review(project = "Сад", title = "Полить", name = "Полив"))
            val filed = text(first)
            val notice = window.state.moved
            window.disk.full = true
            send(InboxIntent.Undo)
            assertTrue(assertIs<InboxLabel.Unreturned>(labels.last()).again)
            assertEquals(filed, text(first))
            assertEquals(Place(Route.Inbox, Pick.Card(second)), window.place)
            assertTrue(window.state.moved !== notice && state.undoes(window.state.moved))
            window.disk.full = false
            // Another note has the former name for a while.
            val other = window.vault.create(path, "чужое").document!!.version!!
            send(InboxIntent.Undo)
            val taken = assertIs<InboxLabel.Unreturned>(labels.last())
            assertEquals(Reason.PATH_TAKEN to true, taken.refused.refusal?.reason to taken.again)
            assertEquals(filed, text(first))
            assertEquals(Status.OK, window.vault.delete(other).status)
            send(InboxIntent.Undo)
            assertIs<InboxLabel.Returned>(labels.last())
            assertEquals(before, text(first))
        }
    }

    @Test fun newerEditIsNotUndone() {
        open { thought("полить") }
        val id = window.board.inbox.single().expected.noteId
        file(id, Review(project = "Сад", title = "Полить"))
        window.outside(window.board.note(id)!!.version) { it + "правка" }
        send(InboxIntent.Undo)
        assertFalse(assertIs<InboxLabel.Unreturned>(labels.last()).again)
        assertTrue(text(id).endsWith("правка") && "type: task" in text(id))
        assertNull(state.filed)
        assertNull(window.state.moved)
    }

    /** Another note keeps the lists from being read. That says nothing about the entry. */
    @Test fun unreadListsDoNotEndTheUndo() {
        open {
            thought("полить")
            thought("купить")
        }
        val (first, second) = window.board.inbox.map { it.expected.noteId }
        val before = text(first)
        val other = window.board.note(second)!!.version
        file(first, Review(project = "Сад", title = "Полить", name = "Полив"))
        window.outside(other) { it + "правка" }
        window.disk.full = true
        send(InboxIntent.Undo)
        val refused = assertIs<InboxLabel.Unreturned>(labels.last())
        assertNull(refused.refused.board)
        assertTrue(refused.again && state.undoes(window.state.moved))
        window.disk.full = false
        window.outside(other) { it.removeSuffix("правка") }
        send(InboxIntent.Undo)
        assertIs<InboxLabel.Returned>(labels.last())
        assertEquals(before, text(first))
    }

    /** The registry was not written to the end, but the entry is in the Inbox. */
    @Test fun unconfirmedUndoIsFoundInTheInbox() {
        open { thought("полить") }
        val id = window.board.inbox.single().expected.noteId
        val before = text(id)
        file(id, Review(project = "Сад", title = "Полить", name = window.board.note(id)!!.path))
        var refused = false
        window.disk.refuses = { name -> (name == "log" && !refused && text(id) == before).also { if (it) refused = true } }
        send(InboxIntent.Undo)
        assertTrue(refused)
        assertIs<InboxLabel.Returned>(labels.last())
        assertEquals(id, window.board.inbox.single().expected.noteId)
    }

    @Test fun projectFoundedForTheEntryStaysAfterUndo() {
        window = TestWindow(false).apply {
            thought("полить")
            enter()
        }
        inbox = InboxStore(window.store)
        val forms = FormStore(window.store, CardStore(window.store), { null }, { "" })
        val id = window.board.inbox.single().expected.noteId
        window.go(Route.Inbox, Pick.Card(id))
        forms.accept(FormIntent.Propose(FormKind.Project, "", null, null, entry = id))
        forms.accept(FormIntent.Edit(forms.state.form!!.copy(title = "Сад")))
        forms.accept(FormIntent.Submit(forms.state.form!!))
        window.desk.settle()
        send(InboxIntent.File(id))
        send(InboxIntent.Undo)
        assertEquals(listOf("Сад"), window.state.receivers)
        assertEquals("Сад", sorting.review(id).project)
        assertEquals(id, window.board.inbox.single().expected.noteId)
    }
}
