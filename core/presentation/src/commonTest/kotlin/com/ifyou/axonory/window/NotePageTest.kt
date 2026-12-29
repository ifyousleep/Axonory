package com.ifyou.axonory.window

import com.ifyou.axonory.cards.CardStore
import com.ifyou.axonory.contract.Disk
import com.ifyou.axonory.contract.ObsidianProject
import com.ifyou.axonory.contract.Shelf
import com.ifyou.axonory.contract.TestWindow
import com.ifyou.axonory.forms.FormIntent
import com.ifyou.axonory.forms.FormKind
import com.ifyou.axonory.forms.FormStore
import com.ifyou.axonory.presentation.markdown
import com.ifyou.axonory.trash.TrashIntent
import com.ifyou.axonory.trash.TrashStore
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.views.LinkState
import com.ifyou.axonory.views.MarkdownLink
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** A note opens to be read. The editor is one step away, and reading leaves every file as it is. */
class NotePageTest {
    private val project = Route.Project(ObsidianProject.NAME)

    private fun open(pages: Boolean = true, columns: Boolean = true): TestWindow {
        val shelf = Shelf(Disk())
        assertEquals(Status.OK, shelf.vault.initialize(ObsidianProject).status)
        return TestWindow(columns, shelf, pages).also { it.enter() }
    }

    private fun TestWindow.id(path: String) = checkNotNull(vault.read(path).document?.version).noteId
    private fun TestWindow.file(path: String) = Place(Route.Folder(path.substringBeforeLast('/', "")), Pick.Note(path))
    private fun TestWindow.show(path: String) = file(path).let { go(it.route, it.pick) }
    private fun TestWindow.link(name: String): MarkdownLink =
        markdown((state.page ?: state.details)!!.text).flatMap { it.runs }.first { it.link != null && it.text == name }.link!!
    private fun TestWindow.follow(name: String) = send(WindowIntent.Follow(link(name)))

    @Test fun aNoteOpensAsAPageAndACardKeepsItsSource() {
        val window = open()
        window.go(Route.Loose, Pick.Card(window.id(ObsidianProject.BARE)))
        assertEquals("Просто текст, [[task-plan]].\n", window.state.page?.text)
        assertEquals(LinkState.NOTE, window.state.page!!.way(window.link("task-plan")).state)
        window.show("README.md")
        assertEquals("# Первый\n", window.state.page?.text)
        window.go(project, Pick.Card(window.id(ObsidianProject.SOIL)))
        assertNull(window.state.page)
        window.send(WindowIntent.Flip)
        assertNotNull(window.desk.document)
        assertNull(window.state.page)
        // The source of a card stays what it is, whoever asks.
        window.send(WindowIntent.Read(true))
        assertNull(window.state.page)
    }

    @Test fun withoutPagesNothingChanges() {
        val window = open(pages = false)
        window.go(Route.Loose, Pick.Card(window.id(ObsidianProject.BARE)))
        window.send(WindowIntent.Read(true))
        assertNull(window.state.page)
        assertNotNull(window.desk.document)
    }

    @Test fun readingShowsTheUnsavedTextAndWritesNothing() {
        val window = open()
        window.show(ObsidianProject.BARE)
        val before = window.disk.files.toMap()
        window.send(WindowIntent.Read(false))
        assertNull(window.state.page)
        window.desk.draft = "Теперь [[Кедр]] и [[task-soil]]\n"
        window.send(WindowIntent.Read(true))
        assertEquals("Теперь [[Кедр]] и [[task-soil]]\n", window.state.page?.text)
        assertEquals(LinkState.MISSING, window.state.page!!.way(window.link("Кедр")).state)
        assertEquals(LinkState.NOTE, window.state.page!!.way(window.link("task-soil")).state)
        assertEquals(before, window.disk.files.toMap())
        // There is nothing to read yet.
        window.desk.draft = " \n"
        window.send(WindowIntent.Read(true))
        assertNull(window.state.page)
    }

    @Test fun aVeryLongTextStaysInTheEditor() {
        val window = open()
        window.note("Том.md", "а".repeat(PAGE_LIMIT))
        window.note("Два тома.md", "а".repeat(PAGE_LIMIT + 1))
        window.show("Два тома.md")
        window.send(WindowIntent.Read(true))
        assertNotNull(window.desk.document)
        assertNull(window.state.page)
        window.show("Том.md")
        assertNotNull(window.state.page)
        // It grows while it is edited.
        window.send(WindowIntent.Read(false))
        window.desk.draft = "а".repeat(PAGE_LIMIT + 1)
        window.send(WindowIntent.Read(true))
        assertNull(window.state.page)
    }

    @Test fun aReloadKeepsReadingAndEditingAsTheyWere() {
        val window = open()
        window.show("README.md")
        val version = window.desk.document!!.version!!
        window.outside(version) { "# Другой\n" }
        window.send(WindowIntent.Reload)
        // The version from the disk waits to be accepted, and there is no other text that it could hide.
        assertTrue(window.desk.document!!.conflict)
        assertEquals("# Другой\n", window.state.page?.text)
        window.send(WindowIntent.Read(false))
        window.send(WindowIntent.Reload)
        assertNull(window.state.page)
        // The same row again changes nothing, another one opens as a page.
        window.show("README.md")
        assertNull(window.state.page)
        window.show(ObsidianProject.BARE)
        window.show("README.md")
        assertNotNull(window.state.page)
        // A conflict with a text of the user needs the editor.
        window.desk.draft = "моё"
        assertTrue(window.desk.document!!.checkpoint("моё"))
        window.outside(window.desk.document!!.version!!) { "чужое" }
        window.send(WindowIntent.Reload)
        assertTrue(window.desk.document!!.conflict)
        assertNull(window.state.page)
    }

    @Test fun aNewNoteOpensForWriting() {
        val window = open()
        val forms = FormStore(window.store, CardStore(window.store), { null }, { "Без названия" })
        window.show("README.md")
        for (project in listOf(null, ObsidianProject.NAME)) {
            forms.accept(FormIntent.Propose(FormKind.Note, "Новая", null, null))
            window.desk.settle()
            val form = checkNotNull(forms.state.form).copy(title = "Новая $project", project = project, folder = "")
            forms.accept(FormIntent.Submit(form))
            window.desk.settle()
            assertNull(forms.state.form)
            assertEquals("# Новая $project\n", window.desk.document?.initial)
            assertNull(window.state.page)
        }
        window.show("README.md")
        assertNotNull(window.state.page)
    }

    @Test fun linksLeadFromPageToPageAndBack() {
        val window = open()
        val before = window.disk.files.toMap()
        window.go(Route.Loose, Pick.Card(window.id(ObsidianProject.BARE)))
        val note = window.place!!
        window.follow("task-plan")
        val plan = window.place!!
        assertEquals(project to note, plan.route to plan.linked)
        assertNull(window.state.page)
        window.follow("Решения")
        assertEquals("ADR 1", window.state.landing?.let { markdown(window.state.page!!.text)[it.block] }?.text)
        assertEquals(listOf(plan, note), window.place!!.trail.toList())
        window.back()
        assertEquals(plan, window.place)
        window.back()
        assertEquals(note, window.place)
        assertEquals("Просто текст, [[task-plan]].\n", window.state.page?.text)
        assertNull(window.place!!.linked)
        // From the folder of a file, too, and an edited note is read again after the way back.
        window.show("Projects/Кедр/spec.md")
        val spec = window.place!!
        window.follow("План декабря")
        assertEquals("Projects/Кедр/2026/12/backlog.md", window.desk.document?.id?.path)
        assertEquals(spec, window.place!!.linked)
        window.send(WindowIntent.Read(false))
        window.back()
        assertEquals(spec, window.place)
        assertNotNull(window.state.page)
        assertEquals(before, window.disk.files.toMap())
    }

    /** Without columns every note takes the whole window, and the way back shows what it has covered. */
    @Test fun aPhoneReturnsThroughPagesAndCards() {
        val window = open(columns = false)
        val before = window.disk.files.toMap()
        window.go(Route.Projects)
        window.show(ObsidianProject.BARE)
        val folder = window.place!!.list
        val note = window.place!!
        val text = window.state.page!!
        window.follow("task-plan")
        val plan = window.place!!
        assertEquals(note, plan.linked)
        assertSame(text, window.state.below(note))
        val card = window.state.details!!
        window.follow("Решения")
        assertSame(text, window.state.below(note))
        assertSame(card, window.state.below(plan))
        assertNotNull(window.state.page)
        window.back()
        assertEquals(plan, window.place)
        assertNull(window.state.page)
        window.back()
        assertEquals(note, window.place)
        assertEquals(text.text, window.state.page?.text)
        assertEquals(emptyMap(), window.state.behind)
        window.back()
        assertEquals(folder, window.place)
        assertNull(window.state.page)
        assertEquals(before, window.disk.files.toMap())
    }

    @Test fun theFileUnderItsCardIsKeptAsItWasRead() {
        val window = open(columns = false)
        window.show(ObsidianProject.SOIL)
        val file = window.place!!
        val text = window.state.page!!
        window.send(WindowIntent.Go(Place(project, Pick.Card(window.id(ObsidianProject.SOIL)), from = file), null))
        window.desk.settle()
        assertNull(window.place!!.linked)
        assertSame(text, window.state.below(file))
        window.back()
        assertEquals(file, window.place)
        // An edited note leaves no page.
        window.send(WindowIntent.Read(false))
        window.send(WindowIntent.Go(Place(project, Pick.Card(window.id(ObsidianProject.SOIL)), from = file), null))
        window.desk.settle()
        assertNull(window.state.below(file))
    }

    @Test fun aHeadingOfThePageIsFoundInItsText() {
        val window = open()
        val text = "# Лес\n\n[[#Почва]], [[#Лес]], [[#Нет]]\n\n## Почва\n\nПесок.\n"
        window.note("Лес.md", text)
        window.show("Лес.md")
        fun heading() = window.state.landing?.let { markdown(window.state.page!!.text)[it.block].text }
        window.follow("#Почва")
        assertEquals("Почва", heading())
        window.follow("#Лес")
        assertEquals("Лес", heading())
        window.send(WindowIntent.Landed)
        window.follow("#Нет")
        assertIs<WindowLabel.Unlanded>(window.labels.last())
        assertNull(window.state.landing)
    }

    @Test fun whatALinkHasOpenedReturnsToThePageWhenItGoes() {
        val window = open()
        val trash = TrashStore(window.store)
        window.show(ObsidianProject.BARE)
        val note = window.place!!
        window.follow("task-plan")
        trash.accept(TrashIntent.Ask(window.board.note(window.place!!.card!!)!!.version))
        window.desk.settle()
        trash.accept(TrashIntent.Delete)
        window.desk.settle()
        assertEquals(note, window.place)
        assertEquals(LinkState.MISSING, window.state.page!!.way(window.link("task-plan")).state)
        // The text is given up, and the page behind it opens again.
        window.show("Projects/Кедр/spec.md")
        val spec = window.place!!
        window.follow("План декабря")
        window.desk.draft = "не нужно"
        window.send(WindowIntent.Discard)
        assertEquals(spec, window.place)
        assertEquals("Projects/Кедр/spec.md", window.desk.document?.id?.path)
        assertNotNull(window.state.page)
        // Discarding a standalone note clears its page right away before reload finishes.
        window.show("README.md")
        assertNotNull(window.state.page)
        window.send(WindowIntent.Discard)
        assertNull(window.state.page)
    }

    @Test fun theWayBackStaysShort() {
        val window = open()
        window.note("А.md", "[[Б]]")
        window.note("Б.md", "[[А]]")
        window.send(WindowIntent.Reload)
        window.show("А.md")
        repeat(50) { window.follow(if (it % 2 == 0) "Б" else "А") }
        assertEquals(32, window.place!!.trail.count())
    }

    @Test fun movingNoteOutOfReadingRouteClearsPage() {
        val window = open()
        val path = "only.md"
        window.note(path, "---\ntype: note\nproject: Alpha\nstatus: filed\n---\nplain note\n")
        window.send(WindowIntent.Reload)
        window.go(Route.Notes("Alpha"), Pick.Card(window.id(path)))
        assertNotNull(window.state.page)
        val moved = "---\ntype: task\ntitle: Moved\nproject: ${ObsidianProject.NAME}\nstatus: open\n---\nbody\n"
        val outcome = checkNotNull(window.vault.readSource(path).document).save(moved)
        val around = window.store.around(outcome.document)?.also { it.read() }
        window.desk.show(Page(outcome.document, null), kept = true)
        window.send(WindowIntent.Written(outcome, around))
        assertEquals(project, window.place?.route)
        assertNull(window.state.page)
    }
}
