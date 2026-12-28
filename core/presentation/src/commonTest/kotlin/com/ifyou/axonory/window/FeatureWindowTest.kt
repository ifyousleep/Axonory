package com.ifyou.axonory.window

import com.ifyou.axonory.contract.TestWindow
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.presentation.Feature
import com.ifyou.axonory.views.BoardResult
import com.ifyou.axonory.workflow.ChangeStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun interface Order {
    fun Probe.act()
}

/** A feature made only of what the window offers to another module. */
private class Probe(val window: FeatureWindow) : FeatureSteps<Order, List<String>, String, String>() {
    val known get() = state
    fun note(line: String) = dispatch(line)
    fun tell(line: String) = publish(line)
    override fun execute(intent: Order) = with(intent) { act() }
    override fun forget() = note("forgot")
    override fun stayed() = note("stayed")
}

private class ProbeStore(window: WindowStore) :
    Feature<Order, List<String>, String>(window.engine("Probe", emptyList(), ::Probe) { this + it })

class FeatureWindowTest {
    private lateinit var window: TestWindow
    private lateinit var probe: ProbeStore
    private val labels = mutableListOf<String>()

    private fun open(fill: TestWindow.() -> Unit = {}) {
        window = TestWindow(columns = true).apply {
            project("Дом")
            fill()
            enter()
        }
        probe = ProbeStore(window.store).also { it.watch({}, { label -> labels += label }) }
    }
    private fun send(order: Order) {
        probe.accept(order)
        window.desk.settle()
    }

    @Test fun messagesChangeTheStateAndLabelsDoNot() {
        open()
        send {
            note("a")
            note(known.single() + "b")
            tell("once")
        }
        assertEquals(listOf("a", "ab"), probe.state)
        assertEquals(listOf("once"), labels)
    }

    @Test fun anotherVaultEndsWhatWasBegun() {
        open()
        window.enter()
        assertEquals("forgot", probe.state.last())
        val before = probe.state
        window.send(WindowIntent.Leave)
        assertEquals(before + "forgot", probe.state)
    }

    @Test fun commandMovesTheWindowOnlyWhenItIsConfirmed() {
        open { task("Окна", "Дом") }
        val old = window.board.openTasks.single().change.expected
        val home = Route.Project("Дом")
        window.go(home, Pick.Card(old.noteId))
        val answers = mutableListOf<BoardResult?>()
        val order = Order { window.run(ChangeStatus(old, TaskStatus.DONE), window.after(window.now.place!!)) { answers += it } }
        window.disk.full = true
        send(order)
        assertEquals(old.noteId, window.place?.card)
        assertNotNull(answers.single())
        window.disk.full = false
        send(order)
        assertNull(answers.last())
        assertEquals(Place(home), window.place)
    }

    @Test fun nothingRunsBesideAnotherStep() {
        open()
        var looked = 0
        probe.accept {
            window.look { looked++ }
            assertTrue(window.busy)
            window.look { looked++ }
        }
        window.desk.settle()
        assertEquals(1, looked)
        send { assertFalse(window.busy) }
    }

    @Test fun lookingShowsWhatHasComeSinceThen() {
        open()
        window.vault.create("новая.md", "---\ntype: note\nstatus: inbox\n---\nмысль")
        var seen = 0
        send { window.look { seen = it.board!!.inbox.size } }
        assertEquals(1, seen)
        assertEquals(1, window.board.inbox.size)
    }

    @Test fun thoughtIsWrittenBesideTheOpenNote() {
        open { note("а.md", "текст") }
        window.go(Route.Folder(""), Pick.Note("а.md"))
        window.desk.draft = "правка"
        val results = mutableListOf<Boolean>()
        var keys = emptyList<String>()
        val order = Order {
            assertTrue(window.locked)
            val command = window.thought("полить")!!
            keys = keys + command.noteId
            window.capture(command, failed = { results += false }) { captured, _ ->
                results += captured
                if (captured) window.captured(command.noteId)
            }
        }
        window.disk.full = true // not even the draft can be kept, so nothing is written
        send(order)
        window.disk.full = false
        send(order)
        assertEquals(listOf(false, true), results)
        assertEquals(1, keys.toSet().size, "A retry must not make a twin")
        assertEquals(keys.first(), window.state.captured)
        assertEquals("правка", window.desk.draft)
        assertEquals("а.md", window.desk.document?.id?.path)
        // The same words later are another thought.
        send { assertNotEquals(keys.first(), window.thought("полить")?.noteId) }
    }

    @Test fun windowTellsWhatTheFeatureHasDone() {
        open { task("Окна", "Дом") }
        val id = window.board.openTasks.single().change.expected.noteId
        send {
            window.blame(Blame(id, null))
            window.relocated(Relocated(id, "Дом", task = true, bare = false))
            window.focus(Column.DETAIL)
        }
        assertEquals(id, window.state.trouble?.id)
        assertEquals("Дом", window.state.moved?.project)
        send { window.quiet() }
        assertNull(window.state.moved)
        send { window.blame(null) }
        assertNull(window.state.trouble)
    }

    @Test fun windowWithoutVaultTakesNothing() {
        window = TestWindow(columns = true)
        probe = ProbeStore(window.store)
        send {
            assertNull(window.thought("полить"))
            assertNull(window.thoughtDraft)
            assertFalse(window.sameVault)
            window.keepThought("черновик")
            window.transferThought(dropPrevious = true, text = "перенос")
            window.look { error("There are no lists") }
        }
        assertTrue(window.store.keepThought("нет хранилища"))
        assertEquals(emptyList(), window.desk.steps)
    }

    @Test fun featureWindowPersistsAndTransfersThoughtDraft() {
        open()
        send {
            assertNull(window.thoughtDraft)
            window.keepThought("мысль")
            assertEquals("мысль", window.thoughtDraft)
        }
        assertEquals("мысль", window.vault.store.thoughtDraft()?.text)
        assertTrue(window.store.keepThought("обновлено"))
        assertEquals("обновлено", window.vault.store.thoughtDraft()?.text)
        val other = com.ifyou.axonory.contract.Shelf(com.ifyou.axonory.contract.Disk()).also {
            it.vault.initialize(com.ifyou.axonory.contract.Forest)
        }
        window.enter(shelf = other)
        send {
            window.transferThought(dropPrevious = true, text = "новая")
            assertEquals("новая", window.thoughtDraft)
        }
        assertEquals("новая", other.vault.store.thoughtDraft()?.text)
        send { window.keepThought("  ") }
        assertNull(other.disk.files["thought.draft"])
    }

    @Test fun transferThoughtDropSurvivesCoalescedKeep() {
        open()
        send { window.keepThought("old draft") }
        val oldVault = window.vault
        assertEquals("old draft", oldVault.store.thoughtDraft()?.text)
        val other = com.ifyou.axonory.contract.Shelf(com.ifyou.axonory.contract.Disk()).also {
            it.vault.initialize(com.ifyou.axonory.contract.Forest)
        }
        var dropProbe: ProbeStore? = null
        dropProbe = ProbeStore(window.store)
        val windowSteps = window.store.steps
        val detach = windowSteps.whenParted {
            dropProbe.accept {
                window.transferThought(dropPrevious = true, text = "first")
                window.keepThought("second")
            }
        }
        try {
            window.enter(shelf = other)
            window.desk.settle()
        } finally {
            detach()
        }
        assertNull(oldVault.store.thoughtDraft(), "previous vault thought draft must still be cleared after coalesced keep")
        assertEquals("second", other.vault.store.thoughtDraft()?.text)
    }

    @Test fun staleKeepThoughtAfterConfirmedCaptureBeforeUiCallbackIsIgnored() {
        open()
        val cmd = Order {
            val command = window.thought("мысль")!!
            window.capture(command, failed = {}) { captured, _ ->
                if (captured) window.captured(command.noteId)
            }
        }
        window.desk.pauseShow = true
        send(cmd)
        assertTrue(window.store.keepThought("мысль"))
        assertNull(window.disk.files["thought.draft"])
        assertNull(window.vault.store.thoughtDraft())
        window.desk.pauseShow = false
        window.desk.flushShows()
        assertTrue(window.store.keepThought("мысль"))
        assertEquals("мысль", window.vault.store.thoughtDraft()?.text)
    }

    @Test fun stayedRunsWhenEnterFailsOrReturnsNoArrival() {
        open()
        window.send(
            WindowIntent.Enter(object : Door {
                override fun open(): Found = error("boom")
                override fun leaving() = Unit
                override fun entered(arrival: Arrival?, lists: BoardResult?) = Unit
                override fun failed() = Unit
            }),
        )
        window.desk.settle()
        assertEquals("stayed", probe.state.last())
        window.send(
            WindowIntent.Enter(object : Door {
                override fun open(): Found = Found(null)
                override fun leaving() = Unit
                override fun entered(arrival: Arrival?, lists: BoardResult?) = Unit
                override fun failed() = Unit
            }),
        )
        window.desk.settle()
        assertEquals(listOf("stayed", "stayed"), probe.state)
    }
}
