package com.ifyou.axonory.window

import com.ifyou.axonory.cards.CardIntent
import com.ifyou.axonory.cards.CardStore
import com.ifyou.axonory.forms.FormIntent
import com.ifyou.axonory.forms.FormKind
import com.ifyou.axonory.forms.FormStore
import com.ifyou.axonory.inbox.InboxIntent
import com.ifyou.axonory.inbox.InboxState
import com.ifyou.axonory.inbox.Review
import com.ifyou.axonory.inbox.store.InboxStore
import com.ifyou.axonory.trash.TrashIntent
import com.ifyou.axonory.trash.TrashState
import com.ifyou.axonory.trash.TrashStore
import com.ifyou.axonory.workflow.Capture
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.fail

/** What was begun in one vault never waits in the next. The platform has no part in it. */
class PartingTest {
    private lateinit var window: TestWindow
    private lateinit var trash: TrashStore
    private lateinit var cards: CardStore
    private lateinit var inbox: InboxStore
    private lateinit var forms: FormStore

    private fun open(columns: Boolean) {
        window = TestWindow(columns).apply {
            project("Дом")
            run(Capture(vault.identity, "мысль"))
            enter()
        }
        trash = TrashStore(window.store)
        cards = CardStore(window.store)
        inbox = InboxStore(window.store)
        forms = FormStore(window.store, cards, inbox, "Без названия")
    }

    private fun begin() {
        val home = window.board.description("Дом")!!.version
        inbox.accept(InboxIntent.Compose(true))
        inbox.accept(InboxIntent.Type("ещё мысль"))
        inbox.accept(InboxIntent.Edit("a", Review(title = "Полив")))
        forms.accept(FormIntent.Propose(FormKind.Task, "Полив", null, null))
        trash.accept(TrashIntent.Ask(home))
        window.desk.settle()
        assertNotNull(trash.state.removing)
        assertNotNull(forms.state.form)
    }

    private fun assertNothingLeft() {
        assertEquals(TrashState(), trash.state)
        assertNull(cards.state.asking)
        assertEquals(InboxState(), inbox.state)
        assertNull(forms.state.form)
        assertNull(forms.state.refused)
        assertEquals(emptyList<String>(), forms.state.folders.paths)
    }

    @Test fun anotherVaultStartsClean() = listOf(true, false).forEach { columns ->
        open(columns)
        begin()
        val home = window.board.description("Дом")!!
        val other = Shelf(Disk()).also { it.vault.initialize(Forest) }
        window.enter(shelf = other)
        assertNothingLeft()
        // A late answer finds no question.
        trash.accept(TrashIntent.Delete)
        trash.accept(TrashIntent.Purge)
        window.desk.settle()
        window.enter()
        assertEquals(home.version, window.board.description("Дом")?.version)
    }

    @Test fun questionsOfTheTrashAndOfACardGoToo() {
        open(false)
        val home = window.board.description("Дом")!!.version
        trash.accept(TrashIntent.Ask(home))
        window.desk.settle()
        trash.accept(TrashIntent.Delete)
        window.desk.settle()
        window.go(Route.Trash)
        val item = window.state.trash!!.items!!.single()
        trash.accept(TrashIntent.AskPurge(item))
        window.enter(shelf = Shelf(Disk()).also { it.vault.initialize(Forest) })
        assertNull(trash.state.purging)
        trash.accept(TrashIntent.Purge)
        window.desk.settle()
        window.enter(Place(Route.Trash))
        assertEquals(listOf(item.version), window.state.trash!!.items!!.map { it.version })
        cards.accept(CardIntent.Ask(window.note("Хлеб.md", "мука")))
        window.desk.settle()
        assertNotNull(cards.state.asking)
        window.enter(shelf = Shelf(Disk()).also { it.vault.initialize(Forest) })
        assertNothingLeft()
    }

    @Test fun closedVaultTakesEverythingAlong() = listOf(true, false).forEach { columns ->
        open(columns)
        begin()
        window.send(WindowIntent.Leave)
        assertNothingLeft()
    }

    /** The user stays where they were, together with what they have begun. */
    @Test fun vaultThatDoesNotOpenChangesNothing() {
        open(true)
        begin()
        window.send(
            WindowIntent.Enter(object : Door {
                override fun open(): Found = throw IllegalStateException("gone")
                override fun leaving() = fail("The vault has not changed")
                override fun entered(arrival: Arrival?, lists: com.ifyou.axonory.views.BoardResult?) = Unit
                override fun failed() = Unit
            }),
        )
        assertNotNull(trash.state.removing)
        assertNotNull(forms.state.form)
        assertEquals("ещё мысль", inbox.state.thought.text)
    }
}
