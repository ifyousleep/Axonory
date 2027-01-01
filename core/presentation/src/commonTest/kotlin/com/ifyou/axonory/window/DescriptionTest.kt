package com.ifyou.axonory.window

import com.ifyou.axonory.cards.CardIntent
import com.ifyou.axonory.cards.CardLabel
import com.ifyou.axonory.cards.CardStore
import com.ifyou.axonory.contract.TestWindow
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.presentation.markdown
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.workflow.ChangePriority
import com.ifyou.axonory.workflow.ChangeStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The text of a card is read and edited in the card itself. The file stays the only copy of it. */
class DescriptionTest {
    private val garden = Route.Project("Сад")
    private lateinit var window: TestWindow
    private lateinit var cards: CardStore
    private lateinit var task: Version
    private val labels = mutableListOf<CardLabel>()

    private fun open(columns: Boolean, text: String) {
        window = TestWindow(columns).apply {
            project("Сад")
            project("Дом")
            enter()
        }
        labels.clear()
        cards = CardStore(window.store)
        cards.watch({}, { labels += it })
        task = window.note("Полив.md", text)
        window.go(garden, card)
    }
    private fun both(text: String = HEADER + "# Полив\n\nЛить [[План]].\n", test: () -> Unit) = listOf(false, true).forEach {
        open(it, text)
        test()
    }
    private val card get() = Pick.Card(task.noteId)
    private val file get() = window.disk.files.getValue(task.noteId + ".md")
    private val draft get() = window.disk.files[task.noteId + ".draft"]
    private val unsaved get() = window.vault.read("Полив.md").document!!.initial.substringAfter("\n\n")
    private var text
        get() = window.desk.draft
        set(value) {
            window.desk.draft = value
        }

    private fun edit() = window.go(garden, card, source = true)
    private fun read() = window.go(garden, card)
    private fun send(intent: CardIntent) {
        cards.accept(intent)
        window.desk.settle()
    }

    /** What the menu of the card does. */
    private fun turn(whole: Boolean) {
        val fitting = window.store.fitting()
        val result = if (whole) window.vault.readSource("Полив.md") else window.vault.read("Полив.md")
        window.desk.show(Page(fitting.of(result.document!!), null), true)
    }

    @Test fun titleIsNotRepeatedAndStaysInTheFile() = both {
        assertEquals("Лить [[План]].\n", window.state.details?.text)
        edit()
        assertEquals("Лить [[План]].\n", text)
        assertFalse(window.desk.locked)
        val before = window.disk.files.toMap()
        read()
        assertEquals<Map<String, String>>(before, window.disk.files)
        edit()
        text = "Лить больше.\n"
        read()
        assertEquals(HEADER + "# Полив\n\nЛить больше.\n", file)
        assertEquals("Лить больше.\n", window.state.details?.text)
        assertNull(draft)
    }

    /** Up to three spaces stand before a heading, and one space or tab at least behind its sign. All of it stays in the file. */
    @Test fun titleIsAHeadingOfTheFirstLevel() {
        val titles = listOf("# Полив", " # Полив", "  # Полив", "   # Полив", "#\tПолив", "#  Полив  ", "# Полив #", "   #\t Полив \t##  ")
        for (title in titles) for (eol in listOf("\n", "\r\n")) edited(title, eol, hidden = true)
    }

    /** Four spaces or a tab make code of the line, and the card must not lose it. */
    @Test fun lineThatOnlyLooksLikeTheTitleIsShown() {
        val lines = listOf(
            "    # Полив", "     # Полив", "\t# Полив", " \t# Полив", "#Полив", "#\u00A0Полив", "\\# Полив", "## Полив", "> # Полив",
            "- # Полив", "# Полив#", "# полив", "# Полив сада", "#",
        )
        for (line in lines) for (eol in listOf("\n", "\r\n")) edited(line, eol, hidden = false)
    }

    private fun edited(first: String, eol: String, hidden: Boolean) {
        val header = HEADER.replace("\n", eol)
        for (gap in listOf("", eol + eol)) {
            open(columns = true, "$header$gap$first$eol${eol}Лить.$eol")
            val shown = if (hidden) "Лить.\n" else "$first\n\nЛить.\n"
            assertEquals(shown, window.state.details?.text, first)
            edit()
            assertEquals(shown, text, first)
            text += "Ещё."
            read()
            assertEquals("$header$gap$first$eol${eol}Лить.${eol}Ещё.", file, first)
        }
    }

    @Test fun everyByteAroundTheTextStays() {
        val headers =
            listOf(HEADER, HEADER.replace("\n", "\r\n"), HEADER.replace("---\ntype", "---\n# своё: 1\nalias: [\"а\", б]  # да\ntype"))
        val leads =
            listOf("# Полив\n\n", "\n\n# Полив\n", "#  Полив\n", "# Полив  \n\n\n", "\n", "", "# Другое\n\n", "## Полив\n", "    # Полив\n")
        for (header in headers) {
            for (lead in leads) {
                val eol = if ("\r\n" in header) "\r\n" else "\n"
                val head = header + lead.replace("\n", eol)
                open(columns = true, head + "Раз  $eol${eol}два")
                edit()
                assertTrue(text.endsWith("Раз  \n\nдва"), lead)
                val shown = window.desk.draft
                text = "$shown\nтри"
                read()
                assertEquals(head + "Раз  $eol${eol}два${eol}три", file, lead)
            }
        }
    }

    @Test fun emptyTextBeginsBelowItsTitle() {
        for ((lead, next) in listOf(
            "# Полив" to "# Полив\nЛить",
            "# Полив\n" to "# Полив\nЛить",
            "" to "Лить",
            "# Полив\n\n" to "# Полив\n\nЛить",
        )) {
            open(columns = false, HEADER + lead)
            assertEquals("", window.state.details?.text)
            edit()
            assertEquals("", text)
            assertFalse(window.desk.locked)
            text = "Лить"
            read()
            assertEquals(HEADER + next, file)
            edit()
            text = ""
            read()
            assertEquals(HEADER + next.removeSuffix("Лить"), file)
        }
    }

    @Test fun sessionKeepsTheLinesThatTheUserSees() = both {
        edit()
        text = "\n\n# Полив\nещё"
        val outcome = window.desk.document!!.save(text)
        assertTrue(outcome.success)
        assertEquals(text, outcome.document.body)
        assertEquals(text, outcome.document.initial)
        assertEquals(HEADER + "# Полив\n\n\n\n# Полив\nещё", file)
    }

    @Test fun wholeFileIsOneStepAway() = both {
        edit()
        turn(whole = true)
        assertTrue(window.desk.document!!.source)
        assertEquals(file, text)
        text = text.replace("status: open", "status: blocked")
        assertTrue(window.desk.document!!.save(text).success)
        turn(whole = false)
        assertEquals("Лить [[План]].\n", text)
        assertEquals(HEADER.replace("open", "blocked") + "# Полив\n\nЛить [[План]].\n", file)
    }

    @Test fun draftWithAnotherTitleIsShownWhole() = both {
        edit()
        window.desk.show(Page(window.vault.read("Полив.md").document!!, null), false)
        text = "# Поливать\n\nЛить.\n"
        window.send(WindowIntent.Reload)
        assertEquals("# Поливать\n\nЛить.\n", text)
        assertNotNull(draft)
        assertTrue("# Полив\n" in file)
    }

    @Test fun reloadKeepsTheDraftAndFindsAConflict() = both {
        edit()
        text = "\nмоё"
        window.send(WindowIntent.Reload)
        assertEquals("\nмоё", text)
        assertTrue(window.desk.locked)
        window.outside(task) { it.replace("Лить", "Чужое") }
        window.send(WindowIntent.Reload)
        assertTrue(window.desk.document!!.conflict)
        assertEquals("\nмоё", text)
        val copy = window.desk.document!!.saveCopy(text)
        assertTrue(copy.success)
        assertTrue("Чужое" in file)
        assertTrue(window.disk.files.values.any { it.endsWith("# Полив\n\n\nмоё") })
    }

    @Test fun textOfTheDiskIsTakenWithoutItsTitle() = both {
        edit()
        text = "моё"
        window.outside(task) { it.replace("Лить", "Чужое") }
        window.send(WindowIntent.Reload)
        val outcome = window.desk.document!!.acceptDisk()
        assertTrue(outcome.success)
        assertEquals("Чужое [[План]].\n", outcome.document.initial)
        assertNull(draft)
    }

    @Test fun propertyFollowsTheUnsavedText() = both {
        edit()
        text = "Лить больше."
        send(CardIntent.Status(window.state.task!!, TaskStatus.ACTIVE))
        send(CardIntent.Urgency(window.state.task!!, Priority.HIGH))
        assertIs<CardLabel.Saved>(labels.last())
        assertTrue(file.endsWith("# Полив\n\nЛить больше."))
        assertTrue("status: in-progress" in file && "priority: P1" in file)
        assertNull(draft)
        // The editor stays, and it goes on with the newest revision.
        assertEquals(Place(garden, card, source = true), window.place)
        assertEquals("Лить больше.", text)
        assertFalse(window.desk.locked)
        text += " И чаще."
        read()
        assertTrue(file.endsWith("Лить больше. И чаще."))
        assertEquals(TaskStatus.ACTIVE, window.state.task?.status)
    }

    /** The file has one empty line below the title. Those of the user are a part of the text. */
    @Test fun emptyLinesAtTheTopStayInTheEditor() = both {
        edit()
        text = "\n\nЛить."
        send(CardIntent.Status(window.state.task!!, TaskStatus.ACTIVE))
        assertEquals("\n\nЛить.", text)
        assertFalse(window.desk.locked)
        assertTrue(file.endsWith("# Полив\n\n\n\nЛить."))
    }

    @Test fun wholeFileGoesWithItsTaskToAnotherProject() {
        open(columns = false, HEADER + "# Полив\n\nЛить.")
        edit()
        turn(whole = true)
        send(CardIntent.Assign(task.noteId, "Дом"))
        assertEquals(Place(Route.Project("Дом"), card, source = true), window.place)
        assertTrue(window.desk.document!!.source)
        assertTrue("project: 'Дом'" in text)
    }

    @Test fun quickChangesOfAnOpenTextAreMadeInTheirOrder() = both {
        edit()
        text = "Лить больше."
        val seen = window.state.task!!
        cards.accept(CardIntent.Status(seen, TaskStatus.DONE))
        cards.accept(CardIntent.Urgency(seen, Priority.LOW))
        window.desk.settle()
        assertEquals(TaskStatus.DONE to Priority.LOW, window.state.task!!.let { it.status to it.priority })
        assertTrue(file.endsWith("Лить больше."))
        assertNull(draft)
    }

    @Test fun propertyWaitsForAConflict() = both {
        edit()
        text = "моё"
        window.outside(task) { it.replace("Лить", "Чужое") }
        val before = file
        val seen = window.state.task!!
        send(CardIntent.Status(seen, TaskStatus.DONE))
        assertIs<CardLabel.Unsaved>(labels.last())
        assertEquals(before, file)
        assertEquals("моё", unsaved)
        assertEquals("моё", text)
        window.send(WindowIntent.Reload)
        assertTrue(window.desk.document!!.conflict)
        assertEquals(Place(garden, card, source = true), window.place)
        send(CardIntent.Status(seen, TaskStatus.DONE))
        assertEquals(before, file)
        assertEquals("моё", unsaved)
    }

    @Test fun propertyWaitsForATextThatCannotBeWritten() = both {
        edit()
        text = "моё"
        val before = file
        window.disk.refuses = { it.endsWith(".0") || it.endsWith(".1") }
        send(CardIntent.Status(window.state.task!!, TaskStatus.DONE))
        assertIs<CardLabel.Unsaved>(labels.last())
        assertEquals(before, file)
        assertEquals("моё", unsaved)
        window.disk.refuses = { false }
        send(CardIntent.Status(window.state.task!!, TaskStatus.DONE))
        assertEquals(TaskStatus.DONE, window.state.task?.status)
        assertTrue(file.endsWith("моё"))
    }

    /** The text is in the file by then, so the editor may not go on from the revision before it. */
    @Test fun refusedPropertyLeavesTheSavedText() = both {
        edit()
        text = "моё"
        val command = ChangeStatus(window.desk.document!!.version!!, TaskStatus.DONE)
        // The first write is that of the text, the second one that of the property.
        val saved = { file.endsWith("моё") }
        window.disk.refuses = { saved() && (it.endsWith(".0") || it.endsWith(".1")) }
        window.run(command)
        assertTrue(saved())
        assertNull(draft)
        assertEquals("моё", text)
        assertTrue("status: open" in file)
        window.disk.refuses = { false }
        assertFalse(window.desk.locked)
        text = "моё 2"
        read()
        assertTrue(file.endsWith("моё 2"))
    }

    @Test fun propertyOfAnotherTaskLeavesTheTextAlone() = both {
        val other = window.task("Обрезка", "Сад")
        read()
        edit()
        text = "моё"
        window.run(ChangePriority(other, Priority.LOW))
        assertTrue("Лить" in file)
        assertEquals("моё", text)
        assertEquals(Priority.LOW, window.board.note(other.noteId)?.priority)
    }

    @Test fun textGoesWithItsTaskToAnotherProject() {
        open(columns = false, HEADER + "# Полив\n\nЛить.")
        edit()
        text = "Лить больше."
        send(CardIntent.Assign(task.noteId, "Дом"))
        assertEquals(Place(Route.Project("Дом"), card, source = true), window.place)
        assertEquals("Лить больше.", text)
        assertTrue("project: 'Дом'" in file && file.endsWith("Лить больше."))
        open(columns = true, HEADER + "# Полив\n\nЛить.")
        edit()
        text = "Лить больше."
        send(CardIntent.Assign(task.noteId, "Дом"))
        assertTrue("project: 'Дом'" in file && file.endsWith("Лить больше."))
        assertNull(draft)
        assertNull(window.desk.document)
    }

    @Test fun longTextIsReadToItsEnd() {
        val long = (1..4_000).joinToString("\n\n") { "Строка $it о поливе." }
        open(columns = true, HEADER + "# Полив\n\n" + long)
        assertTrue(long.length > 20_000)
        assertEquals(long, window.state.details?.text)
        assertEquals(false, window.state.details?.tooLong)
        val longer = "а".repeat(PAGE_LIMIT + 1)
        open(columns = false, HEADER + longer)
        assertEquals("" to true, window.state.details!!.let { it.text to it.tooLong })
        edit()
        assertEquals(longer, text)
    }

    /** The card tells that its text is too long, which is no reason to miss a part of it. */
    @Test fun linkIntoAVeryLongTextOpensItsCard() = both(HEADER + "# Полив\n\n## План\n\n" + "а".repeat(PAGE_LIMIT)) {
        val from = window.note("Обрезка.md", HEADER.replace("Полив", "Обрезка") + "См. [[Полив#План]].")
        window.send(WindowIntent.Reload)
        window.go(garden, Pick.Card(from.noteId))
        val said = mutableListOf<WindowLabel>()
        val watch = window.store.watch({}, { said += it })
        window.send(WindowIntent.Follow(markdown(window.state.details!!.text).flatMap { it.runs }.firstNotNullOf { it.link }))
        watch.stop()
        assertEquals(task.noteId, window.place?.card)
        assertTrue(window.state.details!!.tooLong)
        assertTrue(said.none { it is WindowLabel.Unlanded })
    }

    private companion object {
        // The user keeps this date, so no save adds another one and every byte can be compared.
        const val HEADER = "---\ntype: task\nupdated: вчера\ntitle: Полив\nproject: Сад\nstatus: open\nсвоё: [а, б] # не трогать\n---\n"
    }
}
