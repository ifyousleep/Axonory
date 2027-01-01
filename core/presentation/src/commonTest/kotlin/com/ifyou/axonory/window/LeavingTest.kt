package com.ifyou.axonory.window

import com.ifyou.axonory.contract.TestWindow
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.presentation.Attempt
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.views.BoardResult
import com.ifyou.axonory.workflow.ChangeStatus
import com.ifyou.axonory.workflow.CreateTask
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/** The editor saves its text when the user goes elsewhere. */
class LeavingTest {
    private val garden = Route.Project("Сад")
    private lateinit var window: TestWindow
    private lateinit var task: Version
    private lateinit var other: Version

    private fun both(test: () -> Unit) = listOf(false, true).forEach { columns ->
        window = TestWindow(columns).apply {
            project("Сад")
            project("Дом")
            enter()
        }
        task = window.task("Полив", "Сад")
        other = window.task("Обрезка", "Сад")
        test()
    }
    private val card get() = Pick.Card(task.noteId)
    private val file get() = window.disk.files.getValue(task.noteId + ".md")
    private val draft get() = window.disk.files[task.noteId + ".draft"]
    private fun type(change: (String) -> String) {
        window.desk.draft = change(window.desk.draft)
    }
    private fun open() = window.go(garden, card, source = true)

    /** The text together with its properties. */
    private fun openWhole() {
        open()
        window.desk.show(Page(window.vault.readSource("Полив.md").document!!, null), false)
    }

    @Test fun cardIsFreeAfterItsText() = both {
        open()
        type { "$it и ещё" }
        window.go(garden, card)
        assertTrue(file.endsWith(" и ещё"))
        assertNull(draft)
        assertEquals(emptySet(), window.state.drafts)
        assertNull(window.state.details!!.obstacle)
        assertTrue(window.state.details!!.text.endsWith(" и ещё"))
        window.run(ChangeStatus(window.state.task!!.version, TaskStatus.DONE))
        assertEquals(TaskStatus.DONE, window.state.task?.status)
        assertTrue(file.endsWith(" и ещё"))
    }

    @Test fun listsShowWhatWasSaved() = both {
        for (next in listOf(
            Place(garden, Pick.Card(other.noteId), source = true),
            Place(garden),
            Place(Route.Folder("")),
            Place(Route.Inbox),
        )) {
            open()
            type { "$it [[${next.route}]]" }
            window.send(WindowIntent.Go(next, null))
            // Only a folder remembers the list that it returns to.
            assertEquals(next, window.place?.copy(from = null))
            assertNull(draft)
            if (next.project != null) {
                assertTrue(window.board.note(task.noteId)!!.links.any { it.target == "${next.route}" }, "$next")
            }
        }
    }

    @Test fun textWithoutAnEditIsNotWritten() = both {
        open()
        val before = window.disk.files.toMap()
        window.go(garden, card)
        assertEquals(before, window.disk.files)
    }

    @Test fun conflictIsLeftToTheUser() = both {
        open()
        type { "$it моё" }
        window.outside(task) { "$it чужое" }
        window.go(garden, card)
        assertTrue(file.endsWith(" чужое"))
        assertTrue(window.vault.read("Полив.md").document!!.initial.endsWith(" моё"))
        assertTrue(window.vault.read("Полив.md").document!!.conflict)
        assertEquals(setOf(task.noteId), window.state.drafts)
    }

    @Test fun refusedWriteLeavesTheDraft() = both {
        open()
        type { "$it и ещё" }
        val before = file
        window.disk.refuses = { it.endsWith(".0") || it.endsWith(".1") }
        window.go(garden, card)
        assertEquals(before, file)
        assertTrue(window.vault.read("Полив.md").document!!.initial.endsWith(" и ещё"))
        assertEquals(Hindrance.DRAFT, window.state.details?.obstacle)
        window.disk.refuses = { false }
        open()
        window.go(garden, card)
        assertTrue(file.endsWith(" и ещё"))
        assertNull(draft)
    }

    @Test fun unfinishedPropertiesWait() = both {
        for (broken in listOf("status: do", "status: [", "")) {
            openWhole()
            type { it.replace("status: open", broken) }
            window.go(garden, card)
            assertTrue("status: open" in file, broken)
            assertNotNull(draft, broken)
            assertEquals(Hindrance.DRAFT, window.state.details?.obstacle)
            assertTrue(window.vault.read("Полив.md").document!!.discard().success)
        }
        openWhole()
        type { it.replace("status: open", "status: blocked") }
        window.go(garden, card)
        assertEquals(TaskStatus.BLOCKED, window.state.task?.status)
    }

    @Test fun windowFollowsTheCardIntoItsNewList() = both {
        openWhole()
        type { it.replace("project: Сад", "project: Дом") }
        window.go(garden, card)
        assertEquals(Place(Route.Project("Дом"), card), window.place)
        assertEquals("Дом", window.state.task?.project)
        window.go(Route.Project("Дом"), card, source = true)
        window.desk.show(Page(window.vault.readSource("Полив.md").document!!, null), false)
        type { it.replace("type: task", "type: note") }
        window.go(Route.Project("Дом"), card)
        assertEquals(Place(Route.Notes("Дом")), window.place)
        assertNull(window.desk.document)
    }

    @Test fun editorThatStaysGoesOnWithTheSavedText() = both {
        open()
        type { "$it и ещё" }
        val failures = window.desk.failures.size
        window.go(Route.Folder(""), Pick.Note("нет такой.md"))
        assertEquals(failures + 1, window.desk.failures.size)
        assertTrue(file.endsWith(" и ещё"))
        assertNull(draft)
        assertTrue(window.desk.draft.endsWith(" и ещё"))
        assertEquals(emptySet(), window.state.drafts)
        type { "$it раз" }
        window.go(garden, card)
        assertTrue(file.endsWith(" и ещё раз"))
        assertNull(draft)
    }

    @Test fun newRecordTakesThePlaceOfTheText() = both {
        open()
        type { "$it и ещё" }
        val target = Paths.document(window.vault.identity, "Новая.md")!!
        val id = "0f8fad5b-d9cb-469f-a165-70867728950e"
        val command = CreateTask(target, window.state.receiving("Сад")!!, "Новая", Priority.LOW, id)
        window.store.steps.commands.run(command, Place(garden, Pick.Card(id)), Attempt.CREATE)
        window.desk.settle()
        assertEquals("Новая", window.state.task?.title)
        assertTrue(file.endsWith(" и ещё"))
        assertNull(draft)
        assertEquals(emptySet(), window.state.drafts)
    }

    @Test fun anotherVaultFindsTheTextSaved() = both {
        open()
        type { "$it и ещё" }
        val stayed = Place(garden, card, source = true)
        window.send(
            WindowIntent.Enter(object : Door {
                override fun open(): Found {
                    assertTrue(file.endsWith(" и ещё"))
                    error("no such vault")
                }
                override fun leaving() = fail("The vault has not changed")
                override fun entered(arrival: Arrival?, lists: BoardResult?) = fail("The vault has not changed")
                override fun failed() = Unit
            }),
        )
        assertEquals(Attempt.ENTER, window.desk.failures.last())
        assertEquals(stayed, window.place)
        assertTrue(window.desk.draft.endsWith(" и ещё"))
        type { "$it раз" }
        window.go(garden, card)
        assertTrue(file.endsWith(" и ещё раз"))
    }
}
