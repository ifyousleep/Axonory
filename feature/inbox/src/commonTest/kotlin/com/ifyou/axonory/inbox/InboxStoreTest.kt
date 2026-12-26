package com.ifyou.axonory.inbox

import com.ifyou.axonory.contract.TestWindow
import com.ifyou.axonory.forms.PathFlaw
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.trash.TrashIntent
import com.ifyou.axonory.trash.TrashStore
import com.ifyou.axonory.views.BoardController
import com.ifyou.axonory.views.BoardResult
import com.ifyou.axonory.window.Arrival
import com.ifyou.axonory.window.Door
import com.ifyou.axonory.window.Found
import com.ifyou.axonory.window.Pick
import com.ifyou.axonory.window.Place
import com.ifyou.axonory.window.Route
import com.ifyou.axonory.window.WindowIntent
import com.ifyou.axonory.workflow.Classification
import com.ifyou.axonory.workflow.RunsCommands
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

class InboxStoreTest {
    private lateinit var window: TestWindow
    private lateinit var inbox: InboxStore
    private val labels = mutableListOf<InboxLabel>()
    private val state get() = inbox.state

    private fun open(columns: Boolean = true, fill: TestWindow.() -> Unit = {}) {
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
    private fun write(text: String) {
        send(InboxIntent.Compose(true))
        send(InboxIntent.Type(text))
        send(InboxIntent.Capture)
    }
    private val sorting get() = Sorting(window.state, state)

    @Test fun thoughtGoesToTheInboxBesideTheOpenNote() {
        open { note("а.md", "текст") }
        window.go(Route.Folder(""), Pick.Note("а.md"))
        window.desk.draft = "правка"
        write("полить")
        assertEquals(Thought(), state.thought)
        assertIs<InboxLabel.Captured>(labels.single())
        assertEquals("правка", window.desk.draft)
        assertEquals("а.md", window.desk.document?.id?.path)
        val id = window.board.inbox.single().expected.noteId
        assertEquals(id, window.state.captured)
        window.go(Route.Inbox)
        assertEquals(id, window.board.inbox.single().expected.noteId)
    }

    @Test fun refusedThoughtStaysAndIsSentOnce() {
        open()
        window.disk.full = true
        write("полить")
        assertEquals("полить", state.thought.text)
        assertTrue(state.thought.open && state.thought.repeating)
        assertEquals(1, state.thought.attempts)
        send(InboxIntent.Compose(false))
        send(InboxIntent.Capture)
        assertTrue(assertIs<InboxLabel.Uncaptured>(labels.last()).hidden)
        assertTrue(state.thought.open)
        window.disk.full = false
        send(InboxIntent.Capture)
        assertEquals(1, window.board.inbox.size)
        assertEquals(Thought(), state.thought)
    }

    @Test fun textTypedWhileTheThoughtIsSentStays() {
        open()
        send(InboxIntent.Type("первая"))
        inbox.accept(InboxIntent.Capture)
        inbox.accept(InboxIntent.Type("вторая"))
        window.desk.settle()
        assertEquals("вторая", state.thought.text)
        assertNull(state.thought.unsent)
    }

    @Test fun inboxIsLookedThroughBehindTheForm() {
        open()
        window.disk.full = true
        write("полить")
        send(InboxIntent.Check)
        assertTrue(state.thought.checking)
        window.disk.full = false
        send(InboxIntent.Capture) // not before the user is back
        assertEquals(0, window.board.inbox.size)
        send(InboxIntent.Checked)
        send(InboxIntent.Capture)
        assertEquals(1, window.board.inbox.size)
    }

    @Test fun filedThoughtGivesWayToTheNext() {
        for (columns in listOf(true, false)) {
            open(columns) {
                thought("полить")
                thought("купить")
            }
            val (first, second) = window.board.inbox.map { it.expected.noteId }
            window.go(Route.Inbox, Pick.Card(first))
            assertNull(sorting.command(first))
            send(InboxIntent.Edit(first, Review(project = "Сад", title = "Полить", priority = Priority.HIGH)))
            send(InboxIntent.File(first))
            assertEquals("Сад", window.board.note(first)?.project)
            assertEquals(Priority.HIGH, window.board.note(first)?.priority)
            assertEquals(Place(Route.Inbox, Pick.Card(second).takeIf { columns }), window.place)
            assertEquals(first, window.state.moved?.id)
            assertEquals("Сад", sorting.review(second).project)
            assertTrue(first !in state.reviews)
            assertTrue((labels.last() as InboxLabel.Filed).task)
        }
    }

    @Test fun fieldsStayWhenFilingIsRefused() {
        open { thought("полить") }
        val id = window.board.inbox.single().expected.noteId
        window.go(Route.Inbox, Pick.Card(id))
        val review = Review(Classification.NOTE, "Сад", "Полить")
        send(InboxIntent.Edit(id, review))
        window.disk.full = true
        send(InboxIntent.File(id))
        assertEquals(review, state.reviews[id])
        assertEquals(id, window.state.trouble?.id)
        val unfiled = assertIs<InboxLabel.Unfiled>(labels.last())
        assertFalse(unfiled.gone || unfiled.unread)
    }

    @OptIn(RunsCommands::class) // another window
    @Test
    fun thoughtFiledElsewhereLeavesItsForm() {
        open { thought("полить") }
        val id = window.board.inbox.single().expected.noteId
        window.go(Route.Inbox, Pick.Card(id))
        send(InboxIntent.Edit(id, Review(project = "Сад", title = "Полить")))
        assertTrue(BoardController(window.vault.store).show(null, sorting.command(id)!!.copy(kind = Classification.NOTE)).confirmed)
        send(InboxIntent.File(id))
        assertEquals("note", window.board.note(id)?.type)
        assertTrue(assertIs<InboxLabel.Unfiled>(labels.last()).gone)
        assertTrue(id !in state.reviews)
        assertEquals(Place(Route.Inbox), window.place)
    }

    @Test fun projectAndNameAreCheckedWithTheLists() {
        open {
            thought("полить")
            note("Занято.md", "текст")
        }
        val row = window.board.inbox.single()
        val id = row.expected.noteId
        send(InboxIntent.Edit(id, Review(project = "Нет такого", title = "Полить")))
        assertNull(sorting.review(id).project)
        send(InboxIntent.Edit(id, Review(Classification.NOTE, "Сад", "Полить", name = "занято")))
        assertEquals(PathFlaw.TAKEN, sorting.flaw(row))
        assertNull(sorting.command(id))
        send(InboxIntent.Edit(id, sorting.review(id).copy(name = "свободно")))
        assertEquals("свободно.md", sorting.command(id)?.path)
    }

    @Test fun anotherVaultKeepsOnlyWhatWasTypedLater() {
        open()
        send(InboxIntent.Compose(true))
        send(InboxIntent.Type("мысл"))
        send(InboxIntent.Edit("a", Review()))
        send(InboxIntent.GiveUp)
        send(InboxIntent.Type("мысль"))
        window.enter()
        assertEquals(InboxState(Thought(true, "мысль")), state)
        send(InboxIntent.GiveUp)
        window.enter()
        assertEquals(InboxState(), state)
        // Nobody was asked, so nothing may reach the next vault.
        send(InboxIntent.Compose(true))
        send(InboxIntent.Type("мысль"))
        window.enter()
        assertEquals(InboxState(), state)
    }

    @Test fun closedVaultTakesTheThoughtAlong() {
        open()
        send(InboxIntent.Compose(true))
        send(InboxIntent.Type("мысль"))
        send(InboxIntent.Edit("a", Review(title = "Полив")))
        window.send(WindowIntent.Leave)
        assertEquals(InboxState(), state)
    }

    @Test fun vaultThatDoesNotOpenLeavesTheThought() {
        open()
        send(InboxIntent.Type("мысль"))
        window.send(
            WindowIntent.Enter(object : Door {
                override fun open(): Found = error("gone")
                override fun leaving() = fail("The vault has not changed")
                override fun entered(arrival: Arrival?, lists: BoardResult?) = Unit
                override fun failed() = Unit
            }),
        )
        assertEquals("мысль", state.thought.text)
    }

    /** The window goes on without a function that was closed before it. */
    @Test fun closedInboxIsForgottenByItsWindow() {
        open()
        send(InboxIntent.Type("мысль"))
        inbox.close()
        window.send(WindowIntent.Leave)
        assertEquals("мысль", state.thought.text)
    }

    @Test fun deletedThoughtNeedsItsFieldsNoMore() {
        open { thought("полить") }
        val row = window.board.inbox.single().expected
        send(InboxIntent.Edit(row.noteId, Review(title = "Полив")))
        val trash = TrashStore(window.store)
        trash.accept(TrashIntent.Ask(row))
        window.desk.settle()
        trash.accept(TrashIntent.Delete)
        window.desk.settle()
        assertEquals(emptyMap(), state.reviews)
    }
}
