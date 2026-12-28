package com.ifyou.axonory.window

import com.ifyou.axonory.cards.CardIntent
import com.ifyou.axonory.cards.CardStore
import com.ifyou.axonory.contract.Disk
import com.ifyou.axonory.contract.ObsidianProject
import com.ifyou.axonory.contract.Shelf
import com.ifyou.axonory.contract.TestWindow
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.presentation.MarkdownKind
import com.ifyou.axonory.presentation.markdown
import com.ifyou.axonory.storage.ExportTarget
import com.ifyou.axonory.trash.TrashIntent
import com.ifyou.axonory.trash.TrashStore
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.views.BacklogFilter
import com.ifyou.axonory.views.BacklogRows
import com.ifyou.axonory.views.LinkState
import com.ifyou.axonory.views.MarkdownLink
import com.ifyou.axonory.views.PriorityFilter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A project that has been kept in Obsidian is worked with here, and its files stay as they were. */
class ObsidianProjectTest {
    private val project = Route.Project(ObsidianProject.NAME)

    private fun open(columns: Boolean): TestWindow {
        val shelf = Shelf(Disk())
        val imported = shelf.vault.initialize(ObsidianProject)
        assertEquals(Status.OK to emptyList(), imported.status to imported.skipped)
        return TestWindow(columns, shelf).also { it.enter() }
    }

    private fun TestWindow.files(): Map<String, String> = buildMap {
        vault.exportTo(object : ExportTarget {
            override fun add(path: String, binary: Boolean, data: String?): Status {
                if (data != null) put(path, data)
                return Status.OK
            }
        })
    }
    private fun TestWindow.id(path: String) = checkNotNull(vault.read(path).document?.version).noteId
    private fun TestWindow.links() = markdown(state.details!!.text).flatMap { it.runs }.filter { it.link != null }.map {
        it.text to
            it.link!!
    }
    private fun TestWindow.link(name: String): MarkdownLink = links().first { it.first == name }.second
    private fun TestWindow.follow(name: String) = send(WindowIntent.Follow(link(name)))

    @Test fun prioritiesAreRealAndNothingIsRated() {
        val window = open(columns = true)
        window.go(project)
        val board = window.board
        assertEquals(emptyList(), board.invalid)
        assertEquals(emptyList(), board.unread)
        assertEquals(
            listOf(Priority.URGENT, Priority.HIGH, Priority.MEDIUM, Priority.LOW, null),
            board.openTasks.map { it.note.priority },
        )
        assertEquals(listOf<Priority?>(Priority.URGENT), board.doneTasks.map { it.note.priority })
        val counts = PriorityFilter.entries.associateWith { BacklogRows(board, BacklogFilter(priority = it)).count }
        assertEquals(listOf(6, 2, 1, 1, 1, 1), PriorityFilter.entries.map { counts[it] })
        // What names no project is still in sight.
        assertEquals(
            setOf(ObsidianProject.KNOWLEDGE, ObsidianProject.BARE, "README.md", "Knowledge/README.md"),
            board.loose.map {
                it.path
            }.toSet(),
        )
    }

    @Test fun everyLinkSaysWhereItLeads() {
        val window = open(columns = true)
        window.go(project, Pick.Card(window.id(ObsidianProject.PLAN)))
        val details = window.state.details!!
        val states = window.links().associate { (name, link) -> name to details.way(link).state }
        val expected = mapOf(
            "Корни" to LinkState.NOTE, "состав" to LinkState.NOTE, "Решения" to LinkState.NOTE, "../../architecture" to LinkState.NOTE,
            "Projects/Кедр/architecture.md" to LinkState.NOTE, "Полив" to LinkState.NOTE, "без свойств" to LinkState.NOTE,
            "мысль" to LinkState.NOTE, "Удалённая" to LinkState.MISSING, "README" to LinkState.AMBIGUOUS,
            "схема.png" to LinkState.ATTACHMENT, "сайт" to LinkState.EXTERNAL, "#Приёмка" to LinkState.SECTION,
            "task-soil#Нет такого" to LinkState.NOTE, "task-soil#^абзац" to LinkState.NOTE, "конца" to LinkState.NOTE,
        )
        assertEquals(expected, states)
        assertEquals(listOf("Knowledge/README.md", "README.md"), details.way(window.link("README")).paths)
        // The page and the index of the vault know the same links.
        val note = window.board.note(details.id)!!
        assertEquals(note.links, window.links().mapNotNull { it.second.note })
    }

    @Test fun linksLeadToTheListThatHasTheNoteAndBack() {
        for (columns in listOf(false, true)) {
            val window = open(columns)
            val before = window.files()
            window.go(project)
            window.go(project, Pick.Card(window.id(ObsidianProject.PLAN)))
            val plan = window.place!!
            val notes = Route.Notes(ObsidianProject.NAME)
            for ((name, path, route) in listOf(
                Triple("Корни", ObsidianProject.ROOTS, project),
                Triple("Решения", ObsidianProject.NOTES, notes),
                Triple("../../architecture", ObsidianProject.NOTES, notes),
                Triple("Полив", ObsidianProject.KNOWLEDGE, Route.Loose),
                Triple("без свойств", ObsidianProject.BARE, Route.Loose),
                Triple("мысль", ObsidianProject.ENTRY, Route.Inbox),
                Triple("конца", ObsidianProject.WATER, project),
            )) {
                window.follow(name)
                assertEquals(route to Pick.Card(window.id(path)), window.place!!.let { it.route to it.pick }, name)
                assertEquals(plan, window.place!!.linked, name)
                assertEquals(path.takeIf { route is Route.Notes || route == Route.Loose }, window.desk.document?.id?.path, name)
                // The text of the card is there before the window has read it again.
                assertNotNull(window.state.details(plan.card!!), name)
                window.back()
                assertEquals(plan, window.place, name)
                assertEquals(emptyMap(), window.state.behind)
                assertNull(window.desk.document)
            }
            assertTrue(window.labels.none { it is WindowLabel.Missed || it is WindowLabel.Unfollowed })
            assertEquals(before, window.files())
            assertEquals(ObsidianProject.files, window.files())
        }
    }

    @Test fun wayBackGoesThroughEveryCard() {
        val window = open(columns = false)
        window.go(project)
        window.go(project, Pick.Card(window.id(ObsidianProject.PLAN)))
        val seen = mutableListOf(window.place!!)
        for (name in listOf("Корни", "Назад к плану", "Корни", "task-soil", "task-корни-й")) {
            window.follow(name)
            seen += window.place!!
        }
        // The file of a card is a side step, the history stays.
        window.send(WindowIntent.Flip)
        assertEquals(ObsidianProject.ROOTS, window.desk.document?.id?.path)
        window.back()
        // Another start of the app returns to the same card and knows the same way.
        val next = window.restart()
        for (place in seen.reversed()) {
            assertEquals(place, next.place)
            next.back()
        }
        assertEquals(Place(project), next.place)
        next.go(project, Pick.Card(next.id(ObsidianProject.PLAN)))
        repeat(50) { next.follow(if (it % 2 == 0) "Корни" else "Назад к плану") }
        assertEquals(33, generateSequence(next.place) { it.from }.count())
    }

    @Test fun unclearLinksOpenNothingAndSayWhy() {
        val window = open(columns = false)
        window.go(project, Pick.Card(window.id(ObsidianProject.PLAN)))
        val plan = window.place
        fun reason() = window.labels.filterIsInstance<WindowLabel.Unfollowed>().last().way.state
        for ((name, state) in listOf(
            "Удалённая" to LinkState.MISSING,
            "README" to LinkState.AMBIGUOUS,
            "схема.png" to LinkState.ATTACHMENT,
            "сайт" to LinkState.EXTERNAL,
        )) {
            window.follow(name)
            assertEquals(plan, window.place)
            assertEquals(state, reason())
        }
    }

    @Test fun whatWasOpenedFromALinkReturnsThereWhenItGoes() {
        for (columns in listOf(false, true)) {
            val window = open(columns)
            val trash = TrashStore(window.store)
            fun send(intent: TrashIntent) {
                trash.accept(intent)
                window.desk.settle()
            }
            window.go(project, Pick.Card(window.id(ObsidianProject.PLAN)))
            val plan = window.place
            for (name in listOf("Корни", "Решения")) {
                window.follow(name)
                send(TrashIntent.Ask(window.board.note(window.place!!.card!!)!!.version))
                send(TrashIntent.Delete)
                assertEquals(plan, window.place, name)
                assertNull(window.desk.document)
                assertEquals(LinkState.MISSING, window.state.details!!.way(window.link(name)).state)
            }
            window.follow("Полив")
            window.desk.draft = "не нужно"
            window.send(WindowIntent.Discard)
            assertEquals(plan, window.place)
            assertNull(window.desk.document)
            assertNotNull(window.state.details)
        }
    }

    /** The list of the note goes with it, but the window has not been waiting there. */
    @Test fun whatWasOpenedFromALinkReturnsThereWhenItJoinsAProject() {
        val window = open(columns = true)
        val cards = CardStore(window.store)
        window.go(project, Pick.Card(window.id(ObsidianProject.PLAN)))
        val plan = window.place
        window.follow("Полив")
        val id = window.place!!.card!!
        cards.accept(CardIntent.Assign(id, ObsidianProject.NAME))
        window.desk.settle()
        assertEquals(ObsidianProject.NAME, window.board.note(id)!!.project)
        assertEquals(plan, window.place)
        assertEquals(id, window.state.moved?.id)
    }

    @Test fun headingsAreShownOrSaidToBeMissing() {
        val window = open(columns = true)
        window.go(project, Pick.Card(window.id(ObsidianProject.PLAN)))
        fun heading() = window.state.landing?.let { markdown(window.state.details(it.id)!!.text)[it.block] }
        window.follow("#Приёмка")
        assertEquals(MarkdownKind.HEADING to "Приёмка", heading()?.let { it.kind to it.text })
        window.send(WindowIntent.Landed)
        assertNull(window.state.landing)
        window.follow("состав")
        assertEquals("Состав почвы", heading()?.text)
        window.back()
        assertNull(window.state.landing)
        for ((name, heading) in listOf("task-soil#Нет такого" to "Нет такого", "task-soil#^абзац" to "^абзац", "Решения" to "adr-1")) {
            window.follow(name)
            assertEquals(heading, assertIs<WindowLabel.Unlanded>(window.labels.last()).heading)
            assertNull(window.state.landing)
            window.back()
        }
    }
}
