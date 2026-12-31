package com.ifyou.axonory.forms

import com.ifyou.axonory.cards.CardStore
import com.ifyou.axonory.contract.TestWindow
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.knowledge.TitleFlaw
import com.ifyou.axonory.window.Pick
import com.ifyou.axonory.window.Place
import com.ifyou.axonory.window.Route
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FormStoreTest {
    private lateinit var window: TestWindow
    private lateinit var forms: FormStore
    private val labels = mutableListOf<FormLabel>()
    private var recent: String? = null
    private val form get() = forms.state.form!!
    private val ready get() = Filling(window.state, form).ready

    private fun open(columns: Boolean = true, fill: TestWindow.() -> Unit = {}) {
        window = TestWindow(columns).apply {
            project("Дом")
            project("Сад")
            fill()
            enter()
        }
        forms = FormStore(window.store, CardStore(window.store), { recent }, { "Без названия" })
        forms.watch({}, { labels += it })
    }
    private fun send(intent: FormIntent) {
        forms.accept(intent)
        window.desk.settle()
    }
    private fun propose(kind: FormKind, title: String = "", assign: String? = null) = send(FormIntent.Propose(kind, title, assign, null))
    private fun edit(change: Form.() -> Form) = send(FormIntent.Edit(form.change()))
    private fun submit() = send(FormIntent.Submit(form))

    @Test fun taskIsMadeInItsProject() {
        for (columns in listOf(true, false)) {
            open(columns)
            window.go(Route.Project("Сад"))
            propose(FormKind.Task, " Полить / грядку ")
            assertEquals("Сад", form.project)
            assertEquals("Сад — Полить - грядку.md", form.target)
            assertTrue(ready)
            edit { copy(priority = Priority.MEDIUM) }
            if (!columns) edit { copy(priority = null) }
            assertTrue(ready)
            val id = form.id
            submit()
            assertNull(forms.state.form)
            assertEquals("Полить / грядку", window.board.note(id)?.title)
            assertEquals(Priority.MEDIUM.takeIf { columns }, window.board.note(id)?.priority)
            assertEquals(Place(Route.Project("Сад"), Pick.Card(id).takeIf { columns }), window.place)
        }
    }

    @Test fun taskGoesWhereTheLastRecordWent() {
        open()
        propose(FormKind.Task)
        assertNull(form.project)
        recent = "Дом"
        propose(FormKind.Task)
        assertEquals("Дом", form.project)
        recent = "Нет такого"
        propose(FormKind.Task)
        assertNull(form.project)
        recent = "Дом"
        propose(FormKind.Note)
        assertNull(form.project)
    }

    @Test fun refusalKeepsTheFormAndItsKey() {
        open()
        propose(FormKind.Task, "Полить")
        edit { copy(project = "Сад", priority = Priority.LOW) }
        val sent = form
        window.disk.full = true
        submit()
        assertEquals(sent, form)
        assertNotNull(forms.state.refused)
        assertNull(forms.state.refused?.made)
        window.disk.full = false
        submit()
        assertNull(forms.state.form)
        assertEquals(1, window.board.taskCount)
    }

    @Test fun projectCannotReplaceAnExistingFileOrBypassADuplicateTitle() {
        for (columns in listOf(true, false)) {
            open(columns) { note("Пруд.md", "Старый текст") }
            propose(FormKind.Project, "Пруд")
            assertEquals(PathFlaw.TAKEN, Filling(window.state, form).flaws.file)
            submit()
            assertEquals("Старый текст", window.vault.read("Пруд.md").document?.body)
            edit { copy(custom = "Ещё.md", title = " дом ") }
            assertEquals(TitleFlaw.PROJECT_EXISTS, Filling(window.state, form).flaws.title)
            submit()
            assertFalse(ready)
            edit { copy(title = "Река") }
            assertTrue(ready)
            assertEquals("Ещё.md", form.target)
            send(FormIntent.Close)
            assertNull(forms.state.form)
            assertNull(window.vault.read("Ещё.md").document)
            propose(FormKind.Project, "Река")
            assertEquals("Река.md", form.target)
        }
    }

    @Test fun pathTakenBehindTheFormKeepsTheWindow() {
        for (columns in listOf(true, false)) {
            open(columns)
            window.go(Route.Project("Сад"))
            propose(FormKind.Project, "Озеро")
            assertEquals("OK", window.vault.create("Озеро.md", "занято").status.name)
            assertTrue(ready) // the window does not know it yet
            submit()
            assertEquals("Озеро", form.title)
            assertNotNull(forms.state.refused?.lists)
            assertEquals(Place(Route.Project("Сад")), window.place)
            assertEquals("занято", window.vault.read("Озеро.md").document?.body)
        }
    }

    @Test fun whatIsAlreadyMadeIsOnlyOpened() {
        open()
        propose(FormKind.Task, "Полить")
        edit { copy(project = "Сад", priority = Priority.LOW) }
        val lost = form
        submit()
        window.go(Route.Inbox)
        propose(FormKind.Task, "Полить")
        val same = Filling(window.state, lost)
        assertNotNull(same.made)
        assertFalse(same.ready)
        send(FormIntent.Open(same.made!!))
        assertNull(forms.state.form)
        assertEquals(Place(Route.Project("Сад"), Pick.Card(lost.id)), window.place)
    }

    @Test fun newProjectTakesTheNoteThatAskedForIt() {
        for (columns in listOf(true, false)) {
            open(columns) { note("мысль.md", "текст") }
            val id = window.board.loose.single().version.noteId
            window.go(Route.Loose, Pick.Card(id).takeIf { columns })
            propose(FormKind.Project, "Чердак", assign = id)
            submit()
            assertEquals("Чердак", window.board.note(id)?.project)
            assertEquals(if (columns) Route.Notes("Чердак") else Route.Notes("Чердак"), window.place?.route)
        }
    }

    @Test fun flawsStandNextToTheirFields() {
        open { note("Занято.md", "текст") }
        propose(FormKind.Project, "дом")
        assertEquals(TitleFlaw.PROJECT_EXISTS, Filling(window.state, form).flaws.title)
        propose(FormKind.Note)
        edit { copy(custom = "а/б") }
        assertEquals(PathFlaw.SEPARATOR, Filling(window.state, form).flaws.file)
        edit { copy(custom = "занято") }
        assertEquals(PathFlaw.TAKEN, Filling(window.state, form).flaws.file)
        edit { copy(custom = null, project = "Нет такого") }
        assertEquals(ProjectFlaw.CLOSED, Filling(window.state, form).flaws.project)
    }

    @Test fun plainNoteOpensInItsFolder() {
        for (columns in listOf(true, false)) {
            open(columns)
            window.go(Route.Folder("Лес"))
            propose(FormKind.Note)
            edit { if (path) copy(custom = "Лес/Тропа.md") else copy(custom = "Тропа") }
            submit()
            val from = Place(Route.Inbox).takeUnless { columns }
            assertEquals(Place(Route.Folder("Лес"), Pick.Note("Лес/Тропа.md"), from = from), window.place)
            assertEquals("Лес/Тропа.md", window.desk.document?.id?.path)
            assertIs<FormLabel.Written>(labels.last())
        }
    }

    @Test fun moveKeepsTheNoteOpen() {
        open { note("старое.md", "текст") }
        window.go(Route.Folder(""), Pick.Note("старое.md"))
        val id = window.desk.document!!.version!!.noteId
        send(FormIntent.Move)
        assertFalse(ready)
        edit { copy(custom = "новое", folder = "Лес") }
        submit()
        assertEquals("Лес/новое.md", window.desk.document?.id?.path)
        assertEquals(id, window.desk.document?.version?.noteId)
        assertEquals("старое.md" to "Лес/новое.md", labels.filterIsInstance<FormLabel.Moving>().single().let { it.from to it.to })
        assertEquals(Place(Route.Folder("Лес"), Pick.Note("Лес/новое.md")), window.place)
    }

    @Test fun noteOfAProjectKeepsItsListAfterAMove() {
        open(columns = false) { note("старое.md", "---\nproject: Сад\n---\nтекст") }
        val id = window.vault.read("старое.md").document!!.version!!.noteId
        window.go(Route.Notes("Сад"), Pick.Card(id))
        send(FormIntent.Move)
        edit { copy(custom = "Лес/новое.md") }
        submit()
        assertEquals(Place(Route.Notes("Сад"), Pick.Card(id), source = true), window.place)
        assertEquals("Лес/новое.md", window.desk.document?.id?.path)
    }

    @Test fun droppedFileAsksOnlyForItsFolder() {
        open { note("Inbox-1.md", "текст") }
        send(FormIntent.Carry("Inbox-1.md", "Лес"))
        assertEquals("Лес/Inbox-1.md", form.target)
        send(FormIntent.Close)
        window.desk.draft = "не сохранено"
        send(FormIntent.Carry("Inbox-1.md", "Лес"))
        assertNull(forms.state.form)
        assertIs<FormLabel.Unsettled>(labels.last())
    }

    @Test fun noteChangedOutsideKeepsItsName() {
        open { note("старое.md", "текст") }
        window.go(Route.Folder(""), Pick.Note("старое.md"))
        send(FormIntent.Move)
        edit { copy(custom = "новое") }
        window.outside(window.desk.document!!.version!!) { "чужой" }
        submit()
        assertNull(forms.state.form)
        assertEquals("старое.md", window.desk.document?.id?.path)
        assertTrue(window.desk.document!!.conflict)
    }

    @Test fun closedFormDoesNotComeBack() {
        open()
        propose(FormKind.Note)
        val old = form
        send(FormIntent.Close)
        send(FormIntent.Edit(old.copy(title = "поздно")))
        assertNull(forms.state.form)
    }
}
