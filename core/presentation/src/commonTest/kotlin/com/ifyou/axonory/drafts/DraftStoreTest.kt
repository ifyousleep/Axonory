package com.ifyou.axonory.drafts

import com.ifyou.axonory.contract.TestWindow
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.notes.SaveReply
import com.ifyou.axonory.presentation.Attempt
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.window.Hindrance
import com.ifyou.axonory.window.Pick
import com.ifyou.axonory.window.Place
import com.ifyou.axonory.window.Route
import com.ifyou.axonory.window.WindowIntent
import com.ifyou.axonory.window.run
import com.ifyou.axonory.workflow.ChangeStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DraftStoreTest {
    private val garden = Route.Project("Сад")
    private lateinit var window: TestWindow
    private lateinit var store: DraftStore
    private lateinit var task: Version
    private val replies = mutableListOf<SaveReply>()

    private fun open(columns: Boolean) {
        window = TestWindow(columns).apply {
            project("Сад")
            project("Дом")
            enter()
        }
        task = window.task("Полив", "Сад")
        attach()
    }
    private fun attach() {
        replies.clear()
        store = DraftStore(window.store)
        store.watch({}, { replies += (it as DraftLabel.Settled).outcome.reply })
    }
    private fun both(test: () -> Unit) = listOf(false, true).forEach {
        open(it)
        test()
    }
    private fun send(intent: DraftIntent) {
        store.accept(intent)
        window.desk.settle()
    }

    /** The process has ended in the editor, so only the draft is left. The window shows its card. */
    private fun leave(text: String) {
        window.go(Route.Inbox)
        val document = window.vault.read("Полив.md").document!!
        assertTrue(document.checkpoint(document.body + text))
        window.go(garden, Pick.Card(task.noteId))
        assertNull(window.desk.document)
        assertEquals(Hindrance.DRAFT, window.state.details?.obstacle)
        assertEquals(listOf("Полив.md"), window.state.unsaved.map { it.path })
    }
    private fun discard() {
        send(DraftIntent.Ask(window.state.task!!))
        assertNotNull(store.state.discarding)
        send(DraftIntent.Discard)
        assertNull(store.state.discarding)
    }
    private val file get() = window.disk.files.getValue(task.noteId + ".md")
    private val draft get() = window.disk.files[task.noteId + ".draft"]

    @Test fun unsavedTextIsSeenAfterARestart() = both {
        val note = window.thought("мысль")
        window.go(Route.Inbox)
        assertEquals(emptySet(), window.state.drafts)
        leave(" и ещё")
        val next = window.restart()
        assertEquals(setOf(task.noteId), next.state.drafts)
        assertEquals(listOf("Полив.md"), next.state.unsaved.map { it.path })
        assertTrue(next.vault.read("мысль.md").document!!.checkpoint("мысль длиннее"))
        next.go(Route.Projects)
        assertEquals(setOf(task.noteId, note.noteId), next.state.drafts)
        next.send(WindowIntent.Leave)
        assertEquals(emptySet(), next.state.drafts)
    }

    @Test fun savedFromItsCard() = both {
        leave(" и ещё")
        send(DraftIntent.Save(window.state.task!!))
        assertEquals(listOf(SaveReply.SAVED), replies)
        assertTrue(file.endsWith(" и ещё"))
        assertNull(draft)
        assertEquals(emptySet(), window.state.drafts)
        assertEquals(Place(garden, Pick.Card(task.noteId)), window.place)
        assertNull(window.state.details!!.obstacle)
        window.run(ChangeStatus(window.state.task!!.version, TaskStatus.DONE))
        assertEquals(TaskStatus.DONE, window.state.task?.status)
    }

    @Test fun discardedFromItsCardOnlyAfterTheQuestion() = both {
        leave(" и ещё")
        val before = file
        send(DraftIntent.Discard)
        assertNotNull(draft)
        send(DraftIntent.Ask(window.state.task!!))
        send(DraftIntent.Keep)
        assertNull(store.state.discarding)
        assertNotNull(draft)
        discard()
        assertEquals(listOf(SaveReply.DISCARDED), replies)
        assertEquals(before, file)
        assertNull(draft)
        assertEquals(emptySet(), window.state.drafts)
        assertNull(window.state.details!!.obstacle)
        window.run(ChangeStatus(window.state.task!!.version, TaskStatus.DONE))
        assertEquals(TaskStatus.DONE, window.state.task?.status)
    }

    /** The edit comes after the card was shown, so only the step itself can find it. */
    @Test fun editFromOutsideOpensTheChoice() {
        for (act in listOf({ send(DraftIntent.Save(window.state.task!!)) }, ::discard)) {
            both {
                leave(" моё")
                window.outside(task) { it + " чужое" }
                act()
                assertEquals(listOf(SaveReply.CONFLICT), replies)
                assertTrue(file.endsWith(" чужое"))
                assertTrue(window.desk.document!!.conflict)
                assertTrue(window.desk.draft.endsWith(" моё"))
                assertEquals(Place(garden, Pick.Card(task.noteId), source = true), window.place)
            }
        }
    }

    @Test fun refusedWriteKeepsTheText() = both {
        leave(" и ещё")
        val text = draft
        window.disk.full = true
        send(DraftIntent.Save(window.state.task!!))
        discard()
        assertEquals(2, replies.size)
        assertTrue(SaveReply.SAVED !in replies && SaveReply.DISCARDED !in replies, "$replies")
        assertEquals(text, draft)
        assertEquals(Hindrance.DRAFT, window.state.details?.obstacle)
        assertEquals(setOf(task.noteId), window.state.drafts)
        window.disk.full = false
        send(DraftIntent.Save(window.state.task!!))
        assertEquals(SaveReply.SAVED, replies.last())
    }

    @Test fun windowFollowsACardThatWasSavedIntoAnotherProject() = both {
        window.go(Route.Inbox)
        val document = window.vault.readSource("Полив.md").document!!
        assertTrue(document.checkpoint(document.body.replace("project: Сад", "project: Дом")))
        window.go(garden, Pick.Card(task.noteId))
        send(DraftIntent.Save(window.state.task!!))
        assertEquals(listOf(SaveReply.SAVED), replies)
        assertEquals(Place(Route.Project("Дом"), Pick.Card(task.noteId)), window.place)
        assertEquals("Дом", window.state.task?.project)
    }

    @Test fun openTextBelongsToTheEditor() = both {
        leave(" и ещё")
        val note = window.state.task!!
        window.send(WindowIntent.Flip)
        window.desk.draft += " новее"
        val steps = window.desk.steps.count { it == Attempt.CHANGE }
        send(DraftIntent.Save(note))
        send(DraftIntent.Ask(note))
        send(DraftIntent.Discard)
        assertEquals(steps, window.desk.steps.count { it == Attempt.CHANGE })
        assertTrue(window.desk.draft.endsWith(" новее"))
    }

    @Test fun questionDoesNotOutliveItsVault() = both {
        leave(" и ещё")
        send(DraftIntent.Ask(window.state.task!!))
        window.send(WindowIntent.Leave)
        assertNull(store.state.discarding)
    }
}
