package com.ifyou.axonory.ui

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.ifyou.axonory.TestAppStrings
import com.ifyou.axonory.android.storage.PrivateFiles
import com.ifyou.axonory.contract.LargeVault
import com.ifyou.axonory.drafts.DraftIntent
import com.ifyou.axonory.files.Demo
import com.ifyou.axonory.files.VaultPreferences
import com.ifyou.axonory.files.Vaults
import com.ifyou.axonory.files.WorkingBrowser
import com.ifyou.axonory.forms.Form
import com.ifyou.axonory.forms.FormKind
import com.ifyou.axonory.inbox.Review
import com.ifyou.axonory.knowledge.DatePrecision
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.knowledge.projects
import com.ifyou.axonory.presentation.markdown
import com.ifyou.axonory.sample.Sample
import com.ifyou.axonory.storage.WorkingVault
import com.ifyou.axonory.trash.TrashIntent
import com.ifyou.axonory.ui.common.Tone
import com.ifyou.axonory.ui.notes.NoteStatus
import com.ifyou.axonory.ui.notes.Phase
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.window.Area
import com.ifyou.axonory.window.Hindrance
import com.ifyou.axonory.window.Place
import com.ifyou.axonory.window.Route
import com.ifyou.axonory.window.WindowIntent
import com.ifyou.axonory.workflow.Classification
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

internal class InMemoryVaultPreferences : VaultPreferences {
    private val data = mutableMapOf<String, Any?>()
    override fun all(): Map<String, Any?> = data.toMap()
    override fun getString(key: String): String? = data[key] as? String
    override fun getBoolean(key: String): Boolean = data[key] as? Boolean ?: false
    override fun update(block: MutableMap<String, Any?>.() -> Unit) {
        data.block()
    }
}

/** The whole window without its screens: private vaults on a real disk, the worker run by hand. */
class EditorTest {
    @get:Rule val folder = TemporaryFolder()
    private val threads = Threads()
    private val prefs = InMemoryVaultPreferences()
    private lateinit var home: File
    private lateinit var vaults: Vaults
    private lateinit var editor: Editor

    @After fun releaseVault() {
        editor.close()
        threads.settle()
    }

    @Before fun init() {
        home = folder.newFolder("home").canonicalFile
        val demo = folder.newFolder("demo").also { it.resolve("Демо.md").writeText("Проба") }
        assertTrue(home.resolve("Working").mkdir())
        vaults = Vaults(prefs, home, { error("no provider") }, Sample, TestAppStrings) { Demo(demo, it) }
        editor = start()
        assertNull(editor.session.storage)
        did { vaults.openExample() }
        assertEquals("", editor.message)
    }

    private fun start(place: WindowSnapshot? = null) =
        Editor(threads.scope, threads.workerDispatcher, vaults, place, threads.workerScope, TestAppStrings).also { threads.settle() }

    /** The process ends. Only the files and the saved place are left. */
    private fun restart() {
        val saved = editor.vaults.place
        editor.close()
        editor = start(saved)
    }

    @Test fun secondWindowCannotOpenOrRemoveAnOwnedVault() {
        val first = id
        val other = start()
        assertNull(other.session.storage)
        assertEquals(TestAppStrings.vaultBusy, other.message)
        other.vaults.askRemoval(first)
        threads.settle()
        assertNull(other.vaults.loss)
        assertEquals(first, id)
        editor.close()
        other.vaults.open(first)
        threads.settle()
        assertEquals(first, other.session.storage?.key)
        editor = other
        threads.settle()
    }

    private fun did(action: Editor.() -> Unit) {
        editor.action()
        threads.settle()
        assertFalse(editor.busy)
    }

    private fun type(text: String, at: Int = text.length) = did { notes.edit(notes.opened, TextFieldValue(text, TextRange(at))) }
    private val id get() = (editor.session.storage as WorkingBrowser).identity
    private fun file(noteId: String) = home.resolve("Working/$id/$noteId.md")
    private fun names() = editor.session.files.map { it.name }

    private fun path(text: String) = editor.forms.type(editor.forms.form!!, TextFieldValue(text))
    private fun fill(change: (Form) -> Form) = editor.forms.edit(editor.forms.form!!, change)
    private fun review(id: String, change: (Review) -> Review) = editor.inbox.edit(id, change)

    private fun openPlan() {
        did { navigator.turn(Area.FILES) }
        did { navigator.browse("Лес") }
        did { navigator.open("Лес/План.md") }
    }

    /** A draft that cannot be written: its name is taken by a folder. */
    private fun blockDraft() {
        val note = requireNotNull(editor.notes.document?.version).noteId
        val draft = home.resolve("Working/$id").listFiles()!!.find { it.name.startsWith(note) && it.name.endsWith(".draft") }
        val place = draft ?: home.resolve("Working/$id/$note.draft")
        place.delete()
        assertTrue(place.mkdir())
    }

    private fun unblock() = home.resolve("Working/$id").listFiles()!!.filter { it.isDirectory }.forEach { it.delete() }

    @Test fun exampleOpensInInboxAndIsRememberedAsTheLastVault() {
        assertEquals(Area.INBOX, editor.session.area)
        assertEquals("Лес", editor.session.board?.project)
        assertEquals(listOf(id), editor.vaults.ids)
        val first = id
        restart()
        assertEquals(first, id)
        did { vaults.open(null) }
        assertTrue(editor.session.storage is Demo)
        assertEquals(Area.FILES, editor.session.area)
        assertEquals(listOf("Демо.md"), names())
        restart()
        assertTrue(editor.session.storage is Demo)
        did { vaults.open(first) }
        assertEquals(first, id)
        assertEquals(Area.INBOX, editor.session.area)
    }

    @Test fun nothingBegunInOneVaultGoesOnInTheNext() {
        val first = id
        did { vaults.openExample() }
        openPlan()
        did { forms.move() }
        did { projects.askProject(notes.document!!.version!!) }
        did { trash.send(TrashIntent.Ask(notes.document!!.version!!)) }
        assertNotNull(editor.forms.form)
        assertNotNull(editor.trash.state.removing)
        did { forms.propose(FormKind.Project, title = "Сад") }
        val card = editor.forms.form!!
        did { vaults.open(first) }
        assertEquals(first, id)
        assertNull(editor.forms.form)
        assertNull(editor.projects.asking)
        assertNull(editor.trash.state.removing)
        // The field of the closed form reports its text once more.
        editor.forms.edit(card) { it.copy(title = "Сад!") }
        assertNull(editor.forms.form)
    }

    /** Nothing is remembered about this vault yet, so all of its notes have to be read. */
    private fun largeVault() = java.util.UUID.randomUUID().toString().also {
        val folder = home.resolve("Working/$it")
        assertTrue(folder.mkdir())
        assertEquals(Status.OK, WorkingVault(PrivateFiles(folder)).initialize(LargeVault(600)).status)
    }

    @Test fun firstReadingMakesWayAndCanBeStopped() {
        val large = largeVault()
        editor.vaults.open(large)
        threads.work()
        threads.show()
        assertEquals(large, id)
        assertNotNull(editor.session.reading)
        assertNull(editor.session.board)
        editor.navigator.stop()
        threads.settle()
        assertTrue(editor.session.reading!!.stopped)
        did { navigator.turn(Area.PROJECTS) }
        assertTrue(editor.session.reading!!.stopped)
        assertNull(editor.session.board)
        assertEquals("", editor.message)

        // The files are at hand, and a thought is written down at once.
        did { navigator.browse("") }
        assertTrue(names().isNotEmpty())
        did { inbox.startThought() }
        editor.inbox.type("не ждёт")
        did { inbox.capture() }
        assertNull(editor.inbox.thought)
        did { navigator.turn(Area.INBOX) }
        assertNull(editor.session.board)

        // A step in the middle of the reading is carried out first.
        editor.navigator.resume()
        editor.navigator.turn(Area.FILES)
        threads.settle()
        assertEquals(Area.FILES, editor.session.area)
        assertNull(editor.session.reading)
        did { navigator.turn(Area.INBOX) }
        assertEquals(1, editor.session.board!!.inbox.count { it.text == "не ждёт" })
        assertEquals(601, editor.session.board!!.let { it.taskCount + it.noteCount + it.projectNotes.size })

        // The next start shows the lists before it looks at the files.
        editor.close()
        editor = Editor(threads.scope, threads.workerDispatcher, vaults, null, threads.workerScope, TestAppStrings)
        threads.work()
        threads.show()
        assertNotNull(editor.session.board)
        threads.settle()
        assertNull(editor.session.reading)
    }

    /** The worker belongs to the process, and the next window has to wait for whatever is on it. */
    @Test fun closedWindowEndsItsReading() {
        val large = largeVault()
        fun known() = WorkingVault(PrivateFiles(home.resolve("Working/$large"))).store.recall {}
        editor.vaults.open(large)
        threads.work()
        threads.show()
        assertNotNull(editor.session.reading)
        editor.close()
        threads.settle()
        assertFalse(known())
        editor = Editor(threads.scope, threads.workerDispatcher, vaults, null, threads.workerScope, TestAppStrings)
        threads.settle()
        assertTrue(known())
    }

    /** The lists come at once and are corrected when the files say something else. */
    @Test fun editFromOutsideReachesTheOpenList() {
        val large = largeVault()
        did { vaults.open(large) }
        did { navigator.turn(Area.PROJECTS) }
        val name = editor.session.board!!.projects.first()
        did { navigator.openProject(name) }
        val task = editor.session.board!!.openTasks.first().change.expected
        assertTrue(file(task.noteId).delete())
        did { navigator.look() }
        val board = checkNotNull(editor.session.board)
        assertEquals(task.address.path, board.unread.single().path)
        assertNull(board.note(task.noteId))
    }

    @Test fun vaultThatDoesNotOpenLeavesTheCurrentOne() {
        openPlan()
        type("Мой текст")
        val gone = "00000000-0000-0000-0000-000000000000"
        did { vaults.open(gone) }
        assertEquals("Could not open vault.", editor.message)
        assertEquals("Лес/План.md", editor.notes.document?.id?.path)
        assertEquals("Мой текст", editor.notes.draft.text)
        val first = id
        did { vaults.openExample() }
        assertNotEquals(first, id)
        assertNull(editor.notes.document)
        assertEquals(2, editor.vaults.ids.size)
        did { vaults.open(first) }
        did { navigator.open("Лес/План.md") }
        assertEquals("Мой текст", editor.notes.draft.text)
    }

    @Test fun placeSurvivesTheEndOfTheProcess() {
        openPlan()
        type("Мой длинный текст", 4)
        editor.notes.anchor = 3
        restart()
        assertEquals(Area.FILES, editor.session.area)
        assertEquals("Лес", editor.session.folder)
        assertEquals("Мой длинный текст", editor.notes.draft.text)
        assertEquals(TextRange(4), editor.notes.draft.selection)
        assertEquals(3, editor.notes.anchor)
        assertEquals(Phase.RESTORED, editor.notes.status.phase)

        // The process ends again before the vault is open.
        val place = editor.vaults.place
        editor.close()
        editor = Editor(threads.scope, threads.workerDispatcher, vaults, place, threads.workerScope, TestAppStrings)
        assertEquals(place, editor.vaults.place)
        threads.settle()
        assertEquals(place, editor.vaults.place)
    }

    @Test fun aNoteIsReadOrEditedAsBeforeTheEndOfTheProcess() {
        openPlan()
        val text = editor.notes.draft.text
        assertEquals(text, editor.notes.page?.text)
        restart()
        assertEquals(text, editor.notes.page?.text)
        did { notes.read(false) }
        assertNull(editor.notes.page)
        restart()
        assertEquals("Лес/План.md", editor.notes.document?.id?.path)
        assertNull(editor.notes.page)
        // Another note opens as a page again.
        did { navigator.back() }
        did { navigator.open("Лес/План.md") }
        assertNotNull(editor.notes.page)
    }

    @Test fun thePageHasTheUnsavedTextAndTheHeaderHasNoPage() {
        openPlan()
        did { notes.read(false) }
        type(editor.notes.draft.text + "\nЕщё строка")
        did { notes.read(true) }
        assertTrue(editor.notes.page!!.text.endsWith("\nЕщё строка"))
        assertEquals(Phase.DRAFT, editor.notes.status.phase)
        assertTrue(editor.notes.readable)
        did { notes.save() }
        assertTrue(editor.notes.page!!.text.contains("Ещё строка"))
        did { notes.toggleSource() }
        assertNull(editor.notes.page)
        assertFalse(editor.notes.readable)
        did { notes.toggleSource() }
        assertNotNull(editor.notes.page)
        type(" \n")
        assertFalse(editor.notes.readable)
        did { notes.read(false) }
        did { notes.read(true) }
        assertNull(editor.notes.page)
    }

    @Test fun aSaveDatesTheSourceAndKeepsTheCursorAtItsWords() {
        openPlan()
        did { notes.toggleSource() }
        val text = editor.notes.draft.text + "\nЕщё строка"
        type(text, text.length - 3)
        did { notes.save() }
        val saved = editor.notes.draft
        assertTrue("updated: '" in saved.text && "updated: '" !in text)
        assertEquals("ока", saved.text.substring(saved.selection.start))
        assertEquals(Phase.SAVED, editor.notes.status.phase)
        // The next one only replaces the time.
        type(saved.text + "!", saved.selection.start)
        did { notes.save() }
        assertEquals(saved.selection, editor.notes.draft.selection)
        assertEquals(DatePrecision.MOMENT, editor.notes.note?.updated?.precision)
        assertNull(editor.notes.note?.created)
    }

    @Test fun aSourceTypedOnDuringASaveShowsItsDateAndThenTheUserDecides() {
        openPlan()
        did { notes.toggleSource() }
        val former = "updated: '2020-01-01T00:00:00Z'"
        type("---\n$former\n---\nтекст")
        did { notes.save() }
        assertTrue(former in editor.notes.draft.text)
        fun disk() = file(editor.notes.document!!.version!!.noteId).readText().removePrefix("\uFEFF")

        val submitted = editor.notes.draft.text + " раз"
        type(submitted)
        editor.notes.save()
        assertTrue(editor.notes.saving)
        editor.notes.edit(editor.notes.opened, TextFieldValue("$submitted два", TextRange(submitted.length)))
        threads.settle()
        val shown = editor.notes.draft
        assertFalse(former in shown.text || former in disk())
        assertEquals(disk() + " два", shown.text)
        assertEquals(" два", shown.text.substring(shown.selection.start))

        val mine = shown.text.replace(Regex("updated: .*"), former)
        type(mine)
        did { notes.save() }
        assertEquals(mine to mine, disk() to editor.notes.draft.text)
    }

    @Test fun linksReturnToThePlaceInEveryNote() {
        val vault = (editor.session.storage as WorkingBrowser).vault
        vault.create("А.md", "Первый [[Б]]")
        vault.create("Б.md", "Второй [[В]]")
        vault.create("В.md", "Третий")
        did { session.send(WindowIntent.Reload) }
        did { navigator.browse("") }
        did { navigator.open("А.md") }
        fun link() = markdown(editor.notes.page!!.text).flatMap { it.runs }.firstNotNullOf { it.link }
        editor.notes.anchor = 3
        did { navigator.follow(link()) }
        editor.notes.anchor = 2
        did { navigator.follow(link()) }
        assertEquals("В.md", editor.notes.document?.id?.path)
        assertEquals(0, editor.notes.anchor)
        restart()
        assertEquals("В.md", editor.notes.document?.id?.path)
        did { navigator.back() }
        assertEquals("Б.md", editor.notes.document?.id?.path)
        did { navigator.follow(link()) }
        did { navigator.back() }
        did { navigator.back() }
        assertEquals("А.md", editor.notes.document?.id?.path)
        did { navigator.follow(link()) }
        editor.notes.anchor = 5
        did { navigator.follow(link()) }
        did { navigator.back() }
        assertEquals("Б.md" to 5, editor.notes.document?.id?.path to editor.notes.anchor)
        did { navigator.back() }
        assertEquals("А.md" to 0, editor.notes.document?.id?.path to editor.notes.anchor)
        did { navigator.back() }
        assertNull(editor.notes.document)
        // A note that is opened anew begins at its beginning.
        did { navigator.open("Б.md") }
        assertEquals(0, editor.notes.anchor)
    }

    @Test fun placeInsideACardSurvivesTheEndOfTheProcess() {
        did { navigator.turn(Area.PROJECTS) }
        did { navigator.openProject("Сад") }
        did { navigator.openTask("Сад", session.board!!.openTasks.single().change.expected.noteId) }
        did { navigator.openFile() }
        assertEquals("Сад/План.md", editor.notes.document?.id?.path)
        restart()
        assertEquals("Сад/План.md", editor.notes.document?.id?.path)
        assertEquals("Собрать яблоки", editor.session.task?.title)
        did { navigator.back() }
        assertNull(editor.notes.document)
        assertEquals("Собрать яблоки", editor.session.task?.title)
        assertEquals("Сад", editor.session.project)
        did { navigator.back() }
        assertNull(editor.session.task)
        assertEquals("Сад", editor.session.project)
        did { navigator.back() }
        assertNull(editor.session.project)
        assertEquals(Area.PROJECTS, editor.session.area)
    }

    @Test fun noteReturnsToTheRowItWasOpenedFrom() {
        openPlan()
        did { navigator.back() }
        assertNull(editor.notes.document)
        assertEquals("План.md", editor.session.origin)
        assertEquals("Лес", editor.session.folder)
        did { navigator.browse("") }
        assertEquals("Лес", editor.session.origin)
        editor.navigator.returned()
        assertNull(editor.session.origin)
    }

    @Test fun unwrittenDraftHoldsTheNoteUntilTheUserGivesItUp() {
        openPlan()
        val text = editor.notes.draft.text
        blockDraft()
        type("Мой текст")
        assertTrue(editor.notes.status.unwritten)
        for (leave in listOf<Editor.() -> Unit>(
            { navigator.back() },
            { navigator.turn(Area.INBOX) },
            { vaults.open(null) },
            { navigator.openCard() },
            { notes.toggleSource() },
        )) {
            did(leave)
            assertEquals("Лес/План.md", editor.notes.document?.id?.path)
            assertEquals("Мой текст", editor.notes.draft.text)
            assertTrue(editor.notes.status.leaving)
        }
        did { navigator.discard() }
        assertNull(editor.notes.document)
        unblock()
        did { navigator.open("Лес/План.md") }
        assertEquals(text, editor.notes.draft.text)
    }

    @Test fun savedTextKeepsTheSessionOfTheField() {
        openPlan()
        val session = editor.notes.opened
        type("Мой текст")
        did { notes.save() }
        assertEquals(session, editor.notes.opened)
        assertEquals(NoteStatus.empty(), editor.notes.status)
        assertTrue(editor.notes.card != null)
        assertTrue(file(editor.notes.document!!.version!!.noteId).readText().endsWith("Мой текст"))
        did { notes.edit(session - 1, TextFieldValue("Чужое поле")) }
        assertEquals("Мой текст", editor.notes.draft.text)
    }

    @Test fun newNoteAndItsMoveExplainATakenName() {
        did { navigator.browse("") }
        did { forms.createNote() }
        path("Лес/План.md")
        did { forms.submit() }
        assertTrue(editor.forms.refused!!.endsWith("Change the path."))
        path("Новая.md")
        did { forms.submit() }
        assertNull(editor.forms.form)
        assertEquals("Новая.md", editor.notes.document?.id?.path)

        type("Первая строка", 6)
        did { forms.move() } // an unsaved note stays where it is
        assertNull(editor.forms.form)
        did { notes.save() }
        editor.notes.anchor = 2
        did { forms.move() }
        path("Лес/Новая.md")
        did { forms.submit() }
        assertEquals("Лес/Новая.md", editor.notes.document?.id?.path)
        assertEquals("Лес", editor.session.folder)
        assertTrue("Новая.md" in names())
        assertEquals(TextRange(6), editor.notes.draft.selection)
        assertEquals(2, editor.notes.anchor)
    }

    @Test fun headerIsShownWithoutLosingTheCaret() {
        openPlan()
        val body = editor.notes.draft.text
        type(body, 3)
        did { notes.toggleSource() }
        assertTrue(editor.notes.document!!.source)
        assertTrue(editor.notes.draft.text.endsWith(body))
        assertEquals(editor.notes.draft.text.length - body.length + 3, editor.notes.draft.selection.start)
        restart()
        assertTrue(editor.notes.document!!.source)
        did { notes.toggleSource() }
        assertEquals(body, editor.notes.draft.text)
        assertEquals(TextRange(3), editor.notes.draft.selection)
    }

    @Test fun foreignEditLeavesTheChoiceToTheUser() {
        openPlan()
        type("Мой текст")
        val disk = file(editor.notes.document!!.version!!.noteId)
        disk.writeText(disk.readText().substringBefore("# Посадить") + "Чужая правка")
        did { notes.save() }
        assertTrue(editor.notes.status.conflict)
        assertEquals("Мой текст", editor.notes.draft.text)
        did { notes.saveCopy() }
        assertEquals("Мой текст", editor.notes.draft.text)
        assertNotEquals("Лес/План.md", editor.notes.document?.id?.path)
        assertTrue(editor.message.isNotEmpty())
        did { navigator.open("Лес/План.md") }
        assertEquals("Чужая правка", editor.notes.draft.text)
        assertFalse(editor.notes.status.conflict)

        type("Снова мой")
        disk.writeText(disk.readText().replace("Чужая", "Другая"))
        did { notes.save() }
        assertTrue(editor.notes.status.conflict)
        did { notes.acceptDisk() }
        assertEquals("Другая правка", editor.notes.draft.text)
        assertEquals(NoteStatus.empty(), editor.notes.status)
    }

    @Test fun removedFileClosesItsEditorAfterTheChoice() {
        openPlan()
        assertTrue(file(editor.notes.document!!.version!!.noteId).delete())
        did { navigator.open("Лес/Полив.md") }
        did { navigator.open("Лес/План.md") }
        assertTrue(editor.notes.status.missing)
        did { notes.acceptDisk() }
        assertNull(editor.notes.document)
        assertEquals("Лес", editor.session.folder)
        assertFalse("План.md" in names())
        assertTrue(editor.message.isNotEmpty())
    }

    @Test fun removedFileLeadsBackToWhereItWasOpened() {
        did { navigator.turn(Area.PROJECTS) }
        did { navigator.openProject("Лес") }
        did { navigator.openTask("Лес", session.board!!.openTasks.first().change.expected.noteId) }
        did { navigator.openFile() }
        assertTrue(file(editor.notes.document!!.version!!.noteId).delete())
        type("Мой текст")
        did { notes.save() }
        assertTrue(editor.notes.status.missing)
        did { notes.acceptDisk() }
        assertNull(editor.notes.document)
        assertNull(editor.session.task)
        assertEquals("Лес", editor.session.project)
        assertEquals(1, editor.session.board!!.openTasks.size)
        assertTrue(editor.message.isNotEmpty())

        did { navigator.back() }
        val note = capture("Мысль")
        did { navigator.finishCaptured(note, open = true) }
        did { navigator.openFile() }
        assertTrue(file(note).delete())
        type("Другая мысль")
        did { notes.save() }
        did { notes.acceptDisk() }
        assertNull(editor.notes.document)
        assertNull(editor.inbox.entry)
        assertEquals(Area.INBOX, editor.session.area)
        assertTrue(editor.session.board!!.inbox.isEmpty())
    }

    private fun capture(text: String): String {
        did { inbox.startThought() }
        editor.inbox.type(text)
        did { inbox.capture() }
        assertNull(editor.inbox.thought)
        return requireNotNull(editor.session.captured)
    }

    @Test fun thoughtBecomesATaskOfAProject() {
        project("Река")
        assertEquals("Река", editor.session.project)
        did { navigator.back() }
        did { navigator.turn(Area.INBOX) }
        val note = capture("Купить лодку")
        did { navigator.finishCaptured(note, open = true) }
        assertNull(editor.session.captured)
        assertEquals(note, editor.inbox.entry)

        did { navigator.openFile() }
        assertEquals("Купить лодку", editor.notes.draft.text)
        type("Купить лодку и вёсла")
        did { notes.save() }
        restart()
        assertEquals("Купить лодку и вёсла", editor.notes.draft.text)
        did { navigator.back() }
        assertNull(editor.notes.document)
        assertEquals("Купить лодку и вёсла", editor.session.board!!.inbox.single().text)

        review(note) { it.copy(title = "Лодка", project = "Река", priority = Priority.HIGH) }
        did { inbox.file(note) }
        assertNull(editor.inbox.entry)
        assertTrue(editor.session.board!!.inbox.isEmpty())
        assertEquals("Лодка", editor.session.board!!.note(note)?.title)
        assertEquals("Река — Лодка.md", editor.session.board!!.note(note)?.path)
    }

    @Test fun oldTechnicalNameIsReplacedOnlyWhenTheUserAgrees() {
        val note = capture("# Купить лодку\nи вёсла")
        val name = "Inbox-$note.md"
        did { navigator.browse("") }
        assertEquals("Купить лодку", editor.session.files.single { it.name == name }.heading)
        did { navigator.open(name) }
        assertEquals("Купить лодку", editor.notes.title)
        did { forms.move() }
        assertEquals("Купить лодку.md", editor.forms.form?.name)
        assertTrue(name in names())
        did { forms.submit() }
        assertEquals("Купить лодку.md", editor.notes.document?.id?.path)
        assertEquals(note, editor.notes.document?.version?.noteId)
        assertEquals("# Купить лодку\nи вёсла", editor.notes.draft.text)
        did { forms.move() }
        assertEquals("Купить лодку.md", editor.forms.form?.name)
    }

    @Test fun changedFileKeepsItsNameUntilTheUserSeesItsText() {
        openPlan()
        val disk = file(editor.notes.document!!.version!!.noteId)
        disk.writeText(disk.readText().substringBefore("# Посадить") + "Чужая правка")
        did { forms.move() }
        path("Лес/Другой.md")
        did { forms.submit() }
        assertNull(editor.forms.form)
        assertTrue(editor.notes.status.conflict)
        assertEquals("Лес/План.md", editor.notes.document?.id?.path)
        did { notes.acceptDisk() }
        did { forms.move() }
        path("Лес/Другой.md")
        did { forms.submit() }
        assertEquals("Лес/Другой.md", editor.notes.document?.id?.path)
        assertEquals("Чужая правка", editor.notes.draft.text)
    }

    @Test fun failedCaptureKeepsTheTextAndRepeatsTheSameNote() {
        did { inbox.startThought() }
        editor.inbox.type("Мысль")
        val root = home.resolve("Working/$id")
        assertTrue(root.setWritable(false))
        did { inbox.capture() }
        assertTrue(root.setWritable(true))
        val form = requireNotNull(editor.inbox.thought)
        assertEquals("Мысль", form.text)
        assertEquals(1, form.attempts)
        assertNotNull(editor.inbox.failure)
        did { inbox.capture() }
        assertNull(editor.inbox.thought)
        assertNull(editor.inbox.failure)
        assertEquals(editor.session.board!!.inbox.single().expected.noteId, editor.session.captured)
    }

    @Test fun cardOpenedFromItsFileReturnsToTheSamePlace() {
        openPlan()
        val body = editor.notes.draft.text
        type(body, 5)
        editor.notes.anchor = 4
        did { navigator.openCard() }
        assertNull(editor.notes.document)
        assertEquals("Посадить кедр", editor.session.task?.title)
        did { projects.set(session.task!!, Priority.LOW) }
        assertEquals(Priority.LOW, editor.session.task?.priority)
        did { navigator.back() }
        assertNull(editor.session.task)
        assertNull(editor.session.project)
        assertEquals("Лес/План.md", editor.notes.document?.id?.path)
        assertEquals(TextRange(5), editor.notes.draft.selection)
        assertEquals(4, editor.notes.anchor)
        assertEquals(Area.FILES, editor.session.area)
    }

    /** The draft of a task as its card shows it. The editor saves its text, so only an end of the process leaves one. */
    private fun draftBehindTheCard(text: String): KnowledgeNote {
        openPlan()
        did { navigator.openCard() }
        draft(text)
        assertEquals(Hindrance.DRAFT, editor.session.details?.obstacle)
        return editor.session.board!!.note(editor.session.task!!.version.noteId)!!
    }

    private fun draft(text: String) {
        assertTrue((editor.session.storage as WorkingBrowser).vault.read("Лес/План.md").document!!.checkpoint(text))
        did { session.send(WindowIntent.Reload) }
    }

    @Test fun textIsSavedOnTheWayToItsCard() {
        openPlan()
        type("Мой текст")
        did { navigator.openCard() }
        assertNull(editor.notes.document)
        assertNull(editor.session.details?.obstacle)
        assertEquals("Мой текст", editor.session.details?.text)
        assertTrue(file(editor.session.task!!.version.noteId).readText().endsWith("Мой текст"))
        assertTrue(editor.drafted.isEmpty())
        did { projects.set(session.task!!, Priority.LOW) }
        assertEquals(Priority.LOW, editor.session.task?.priority)
        did { navigator.back() }
        assertEquals("Мой текст", editor.notes.draft.text)
    }

    @Test fun unsavedTextIsKnownAfterTheEndOfTheProcess() {
        val note = draftBehindTheCard("Мой текст")
        restart()
        assertNull(editor.notes.document)
        assertEquals(setOf(note.version.noteId), editor.session.drafts)
        assertEquals(listOf("Лес/План.md"), editor.session.unsaved.map { it.path })
        did { navigator.openText(session.unsaved.single()) }
        assertEquals("Мой текст", editor.notes.draft.text)
        did { notes.save() }
        assertTrue(editor.session.unsaved.isEmpty())
    }

    @Test fun cardSavesOrGivesUpItsUnsavedText() {
        val note = draftBehindTheCard("Мой текст")
        val disk = file(note.version.noteId)
        val before = disk.readText()
        did { drafts.send(DraftIntent.Ask(note)) }
        assertEquals(note.version, editor.drafts.state.discarding?.version)
        did { drafts.send(DraftIntent.Keep) }
        assertEquals(Hindrance.DRAFT, editor.session.details?.obstacle)
        did { drafts.send(DraftIntent.Ask(note)) }
        did { drafts.send(DraftIntent.Discard) }
        assertNull(editor.session.details?.obstacle)
        assertEquals(before, disk.readText())
        did { projects.set(session.task!!, Priority.LOW) }
        assertEquals(Priority.LOW, editor.session.task?.priority)

        draft("Другой текст")
        did { drafts.send(DraftIntent.Save(session.board!!.note(note.version.noteId)!!)) }
        assertNull(editor.session.details?.obstacle)
        assertEquals("Другой текст", editor.session.details?.text)
        assertTrue(disk.readText().endsWith("Другой текст"))
        assertTrue(editor.session.drafts.isEmpty())
    }

    /** The list may stand beside the text, and typing is not a step of the window. */
    @Test fun rowOfTheOpenNoteFollowsItsText() {
        openPlan()
        val id = editor.notes.document!!.version!!.noteId
        val body = editor.notes.draft.text
        type("Мой текст")
        assertEquals(setOf(id), editor.drafted)
        type(body)
        assertTrue(editor.drafted.isEmpty())
        type("Мой текст")
        did { navigator.back() }
        assertTrue(editor.drafted.isEmpty())
        did { navigator.open("Лес/План.md") }
        assertTrue(editor.drafted.isEmpty())
        type(body)
        assertEquals(setOf(id), editor.drafted)
    }

    @Test fun foreignEditOpensTheTextInsteadOfGivingItUp() {
        val note = draftBehindTheCard("Мой текст")
        val disk = file(note.version.noteId)
        disk.writeText(disk.readText().substringBefore("# Посадить") + "Чужая правка")
        did { drafts.send(DraftIntent.Ask(note)) }
        did { drafts.send(DraftIntent.Discard) }
        assertTrue(editor.notes.status.conflict)
        assertEquals("Мой текст", editor.notes.draft.text)
        assertTrue(disk.readText().endsWith("Чужая правка"))
    }

    @Test fun editorGivesUpItsTextTogetherWithTheDraft() {
        openPlan()
        val body = editor.notes.draft.text
        type("Мой текст")
        did { notes.discard() }
        assertEquals(body, editor.notes.draft.text)
        assertEquals(NoteStatus.empty(), editor.notes.status)
        assertTrue(editor.session.drafts.isEmpty())
        assertFalse(home.resolve("Working/$id").listFiles()!!.any { it.name.endsWith(".draft") })

        // The text that a foreign edit made the only copy stays.
        type("Снова мой")
        val disk = file(editor.notes.document!!.version!!.noteId)
        disk.writeText(disk.readText().substringBefore("# Посадить") + "Чужая правка")
        did { notes.discard() }
        assertEquals("Снова мой", editor.notes.draft.text)
        assertTrue(editor.notes.status.conflict)
    }

    @Test fun creationFormStaysUntilTheCardIsConfirmed() {
        did { navigator.turn(Area.PROJECTS) }
        project("Река")
        did { forms.propose(FormKind.Task) }
        fill { it.copy(title = "Мост", priority = Priority.LOW) }
        file("mark").parentFile!!.setWritable(false)
        did { forms.submit() }
        file("mark").parentFile!!.setWritable(true)
        assertEquals("Мост", editor.forms.form?.title)
        assertTrue(editor.forms.refused!!.isNotEmpty())
        did { forms.submit() }
        assertNull(editor.forms.form)
        assertEquals("", editor.message)
        assertEquals(1, editor.session.board!!.openTasks.size)
    }

    private fun project(name: String) {
        did { forms.propose(FormKind.Project, title = name) }
        did { forms.submit() }
        assertNull(editor.forms.form)
    }

    /** A file with nothing but text, as another program leaves it. */
    private fun plainNote(path: String, text: String): Version {
        did { navigator.browse("") }
        did { forms.createNote() }
        path(path)
        did { forms.submit() }
        type(text)
        did { notes.save() }
        return requireNotNull(editor.notes.document?.version).also { did { navigator.back() } }
    }
    private fun filed() = editor.session.board!!.filed(null).map { it.path }

    @Test fun noteOfAProjectOpensForWritingAndReturnsToItsList() {
        project("Река")
        assertFalse("Река" in editor.session.atNotes)
        did { forms.propose(FormKind.Note, title = "Мост") }
        assertEquals("Мост.md", editor.forms.form!!.name)
        did { forms.submit() }
        assertNull(editor.forms.form)
        assertEquals("Мост.md", editor.notes.document?.id?.path)
        assertEquals("# Мост\n", editor.notes.draft.text)
        assertEquals(Area.PROJECTS, editor.session.area)
        type("# Мост\nдеревянный")
        restart()
        assertEquals("# Мост\nдеревянный", editor.notes.draft.text)
        did { notes.save() }
        did { navigator.back() }
        assertNull(editor.notes.document)
        assertEquals("Река", editor.session.project)
        assertTrue("Река" in editor.session.atNotes)
        assertEquals(listOf("Мост.md"), filed())
        assertTrue(editor.session.board!!.openTasks.isEmpty())

        did { navigator.open("Мост.md") }
        remove(editor.notes.document!!.version)
        assertNull(editor.notes.document)
        assertEquals("Река", editor.session.project)
        assertTrue(filed().isEmpty())
        did { navigator.back() }
        assertNull(editor.session.project)
        assertEquals(Area.PROJECTS, editor.session.area)
    }

    @Test fun foldersOfAProjectTakeNewNotesAndSurviveARestart() {
        project("Река")
        did { navigator.prefer("Река", notes = true) }
        fun folders() = editor.session.board!!.folderRows(null).map { it.path to it.notes }
        for (name in listOf("Дизайн", "Архитектура")) {
            did { forms.propose(FormKind.Folder) }
            // The description lies in the root, so the project gets a folder of its own there. The form tells it beforehand.
            assertEquals("Река", editor.forms.form!!.folder)
            fill { it.copy(title = name) }
            assertEquals(if (name == "Дизайн") listOf("Река") else emptyList(), editor.forms.filling(editor.forms.form!!).parents)
            did { forms.submit() }
            assertNull(editor.forms.form)
            assertEquals("Folder created: Река/$name", editor.message)
            assertEquals(Tone.GOOD, editor.tone)
        }
        assertEquals(listOf("Река/Архитектура" to 0, "Река/Дизайн" to 0), folders())

        did { navigator.openFolder("Река", "Река/Дизайн") }
        did { forms.propose(FormKind.Note, title = "Цвета") }
        did { forms.submit() }
        assertEquals("Река/Дизайн/Цвета.md", editor.notes.document?.id?.path)
        restart()
        assertEquals("Река/Дизайн/Цвета.md", editor.notes.document?.id?.path)
        did { navigator.back() }
        assertEquals("Река/Дизайн", editor.session.place?.inside)
        did { navigator.back() }
        assertEquals(Route.Notes("Река"), editor.session.place?.route)
        assertEquals("Река/Дизайн", editor.returning.origin)
        assertEquals(listOf("Река/Архитектура" to 0, "Река/Дизайн" to 1), folders())
        assertEquals(listOf("Река/Дизайн/Цвета.md"), filed())

        // The same folder is an ordinary one among the files.
        did { navigator.browse("Река") }
        assertEquals(listOf("Архитектура", "Дизайн"), names())
        did { forms.propose(FormKind.Folder, title = "дизайн") }
        assertFalse(editor.forms.filling(editor.forms.form!!).ready)
        fill { it.copy(title = "Идеи") }
        did { forms.submit() }
        assertEquals(listOf("Архитектура", "Дизайн", "Идеи"), names())
        assertEquals("Идеи", editor.returning.revealed)
    }

    @Test fun looseNoteGetsAProjectAndKeepsItsPlace() {
        project("Река")
        project("Озеро")
        val note = plainNote("Лес/Тропа.md", "Тропа вдоль берега")
        did { navigator.openLoose() }
        assertEquals(listOf(note), editor.session.board!!.loose.map { it.version })
        did { projects.askProject(note) }
        // The vault has dated the note, so the header is already there.
        assertFalse(editor.projects.asking!!.note.bare)
        did { projects.assign(note.noteId, "Река") }
        assertEquals(Route.Loose, editor.session.place?.route)
        assertTrue(editor.session.board!!.loose.isEmpty())
        assertEquals("Moved to project \"Река\"", editor.message)
        val (header, text) = file(note.noteId).readText().removePrefix("---\n").split("\n---\n")
        assertEquals("Тропа вдоль берега", text)
        assertTrue(header, "project: 'Река'" in header.lines())
        assertEquals(setOf("project", "created", "updated"), header.lines().map { it.substringBefore(':') }.toSet())

        // From the open note, with the caret where it was and the way back to the list it came from.
        did { navigator.openProject("Река") }
        did { navigator.open("Лес/Тропа.md") }
        type(editor.notes.draft.text, 5)
        assertTrue(editor.notes.assignable)
        did { projects.askProject(editor.notes.document!!.version!!) }
        did { projects.assign(note.noteId, "Озеро") }
        assertEquals("Лес/Тропа.md", editor.notes.document?.id?.path)
        assertEquals(TextRange(5), editor.notes.draft.selection)
        type("Тропа вдоль озера")
        did { notes.save() }
        assertEquals(
            "---\nproject: 'Озеро'\n---\nТропа вдоль озера",
            file(note.noteId).readText().replace(Regex("(created|updated): .*\n"), ""),
        )
        did { navigator.back() }
        assertEquals("Река", editor.session.project)
        assertTrue(filed().isEmpty())
        did { navigator.openProject("Озеро") }
        assertEquals(listOf("Лес/Тропа.md"), filed())
    }

    @Test fun newProjectTakesTheNoteItWasMadeFor() {
        val note = plainNote("Хлеб.md", "Мука и вода")
        did { navigator.open("Хлеб.md") }
        did { projects.askProject(note) }
        did { forms.propose(FormKind.Project, assign = projects.asking!!.note.version.noteId) }
        assertNotNull(editor.forms.form)
        editor.forms.close()
        assertEquals("Хлеб.md", editor.notes.document?.id?.path)
        assertNull(editor.forms.form)

        did { projects.askProject(note) }
        did { forms.propose(FormKind.Project, assign = projects.asking!!.note.version.noteId) }
        fill { it.copy(title = "Личное") }
        did { forms.submit() }
        assertNull(editor.forms.form)
        assertNull(editor.notes.document)
        assertEquals("Личное", editor.session.project)
        assertTrue("Личное" in editor.session.atNotes)
        assertEquals(listOf("Хлеб.md"), filed())
        assertEquals("Moved to project \"Личное\"", editor.message)
    }

    @Test fun changedFileIsNotAssigned() {
        project("Река")
        val note = plainNote("Хлеб.md", "Мука")
        did { navigator.openLoose() }
        did { projects.askProject(note) }
        file(note.noteId).writeText("Чужая правка")
        did { projects.assign(note.noteId, "Река") }
        assertEquals("Чужая правка", file(note.noteId).readText())
        assertTrue(editor.message.startsWith("Project change not confirmed"))
    }

    @Test fun unconfirmedProjectStillTakesItsNote() {
        // The attempt was refused, yet the file of the project is there. The form offers to finish the job.
        val note = plainNote("Хлеб.md", "Мука и вода")
        project("Личное")
        did { projects.askProject(note) }
        did { forms.propose(FormKind.Project, assign = projects.asking!!.note.version.noteId) }
        did { forms.open(session.board!!.description("Личное")!!) }
        assertNull(editor.forms.form)
        assertEquals(listOf("Хлеб.md"), filed())
        assertEquals("Moved to project \"Личное\"", editor.message)
    }

    @Test fun failedAssignmentAfterACreationIsTold() {
        val note = plainNote("Хлеб.md", "Мука и вода")
        did { projects.askProject(note) }
        did { forms.propose(FormKind.Project, assign = projects.asking!!.note.version.noteId) }
        fill { it.copy(title = "Личное") }
        file(note.noteId).writeText("Чужая правка")
        did { forms.submit() }
        assertEquals("Чужая правка", file(note.noteId).readText())
        // Nothing is known for sure until the changed note is sorted out, so the form stays and names it.
        assertNotNull(editor.forms.form)
        assertTrue("Хлеб.md" in editor.forms.refused!!)
    }

    @Test fun wayBackRemembersTheRow() {
        project("Река")
        val note = plainNote("Хлеб.md", "Мука")
        did { navigator.openLoose() }
        did { navigator.open("Хлеб.md") }
        did { navigator.back() }
        assertEquals(note.noteId, editor.session.origin)
        did { projects.askProject(note) }
        did { projects.assign(note.noteId, "Река") }
        did { navigator.openProject("Река") }
        assertNull(editor.session.origin)
        did { navigator.open("Хлеб.md") }
        did { navigator.back() }
        assertEquals(note.noteId, editor.session.origin)
    }

    @Test fun cardsLeadToTheirFiles() {
        did { navigator.openProject("Лес") }
        did { navigator.openTask("Лес", session.board!!.openTasks.first().change.expected.noteId) }
        val path = editor.session.task!!.path
        did { navigator.reveal(path) }
        assertNull(editor.session.task)
        assertNull(editor.session.project)
        assertEquals(Area.FILES to "Лес", editor.session.area to editor.session.folder)
        assertEquals(path, "Лес/" + editor.session.revealed)
        did { navigator.browse("") }
        assertNull(editor.session.revealed)
    }

    @Test fun sortedThoughtTellsWhereItWent() {
        project("Река")
        did { navigator.back() }
        did { navigator.turn(Area.INBOX) }
        for (kind in Classification.entries) {
            val note = capture("Лодка $kind")
            did { navigator.finishCaptured(note, open = true) }
            review(note) { it.copy(title = "Лодка $kind", project = "Река", kind = kind) }
            did { inbox.file(note) }
            val moved = requireNotNull(editor.session.moved)
            assertEquals("Река" to (kind == Classification.TASK), moved.project to moved.task)
            did { navigator.finishMoved(moved, open = true) }
            assertNull(editor.session.moved)
            assertEquals("Река", editor.session.project)
            assertEquals(kind == Classification.TASK, editor.session.task?.title == "Лодка $kind")
            assertEquals(kind == Classification.NOTE, editor.notes.document?.id?.path == "Лодка $kind.md")
            did { navigator.back() }
            did { navigator.back() }
            did { navigator.turn(Area.INBOX) }
        }
    }

    @Test fun sortedThoughtComesBackUnlessItHasChanged() {
        project("Река")
        did { navigator.back() }
        did { navigator.turn(Area.INBOX) }
        val note = capture("Лодка")
        val before = file(note).readText()
        did { navigator.finishCaptured(note, open = true) }
        fun sort() {
            review(note) { it.copy(title = "Лодка", project = "Река") }
            did { inbox.file(note) }
            assertTrue(editor.inbox.undoes(requireNotNull(editor.session.moved)))
        }
        sort()
        did { inbox.undo() }
        assertEquals(before, file(note).readText())
        assertEquals(note, editor.inbox.entry)
        assertTrue(editor.inbox.returned)
        assertEquals("", editor.message)
        // The notice does not wait for the user on another page.
        did { navigator.openText(requireNotNull(session.board!!.note(note))) }
        assertFalse(editor.inbox.returned)
        did { navigator.back() }
        assertEquals(note, editor.inbox.entry)
        assertFalse(editor.inbox.returned)

        sort()
        did { inbox.undo() }
        assertTrue(editor.inbox.returned)
        sort()
        assertFalse(editor.inbox.returned)
        file(note).appendText("Чужая правка")
        did { inbox.undo() }
        assertTrue(file(note).readText().endsWith("Чужая правка"))
        assertTrue(editor.message, editor.message.startsWith("Triage not undone"))
        assertFalse(editor.inbox.returned)
        assertNull(editor.session.moved)
    }

    @Test fun trashOpenedFromProjectsRefreshesThem() {
        did { navigator.openProject("Сад") }
        did { navigator.openTask("Сад", session.board!!.openTasks.single().change.expected.noteId) }
        remove(editor.session.task!!.version)
        // The project had nothing but this task and is gone with it.
        assertEquals(Place(Route.Projects), editor.session.place)
        assertFalse("Сад" in editor.session.board!!.projects)
        did { navigator.openTrash() }
        did { trash.send(TrashIntent.Restore(session.trash!!.items!!.single())) }
        did { navigator.back() }
        assertEquals(Area.PROJECTS, editor.session.area)
        assertTrue("Сад" in editor.session.board!!.projects)
    }

    private fun remove(version: Version?) {
        did { trash.send(TrashIntent.Ask(version!!)) }
        assertNotNull(editor.trash.state.removing)
        did { trash.send(TrashIntent.Delete) }
        assertNull(editor.trash.state.removing)
    }

    @Test fun deletedNoteReturnsFromTheTrash() {
        openPlan()
        type("Мой текст")
        did { notes.save() }
        remove(editor.notes.document!!.version)
        assertNull(editor.notes.document)
        assertEquals(Area.FILES, editor.session.area)
        assertEquals("Лес", editor.session.folder)
        assertFalse("План.md" in names())
        did { navigator.openTrash() }
        did { trash.send(TrashIntent.Restore(session.trash!!.items!!.single())) }
        assertTrue(editor.session.trash!!.items!!.isEmpty())
        did { navigator.back() }
        assertTrue("План.md" in names())
        did { navigator.open("Лес/План.md") }
        assertEquals("Мой текст", editor.notes.draft.text)
        remove(editor.notes.document!!.version)
        did { navigator.openTrash() }
        did { trash.send(TrashIntent.AskPurge(session.trash!!.items!!.single())) }
        did { trash.send(TrashIntent.Purge) }
        assertTrue(editor.session.trash!!.items!!.isEmpty())
    }

    @Test fun deletedCardReturnsToWhereItWasOpened() {
        did { navigator.turn(Area.PROJECTS) }
        did { navigator.openProject("Лес") }
        did { navigator.openTask("Лес", session.board!!.openTasks.first().change.expected.noteId) }
        remove(editor.session.task!!.version)
        assertNull(editor.session.task)
        assertEquals("Лес", editor.session.project)
        assertEquals(1, editor.session.board!!.openTasks.size)

        val note = capture("Мысль")
        did { navigator.openEntry(note) }
        remove(editor.session.board!!.inbox.single { it.expected.noteId == note }.expected)
        assertNull(editor.inbox.entry)
        assertTrue(editor.session.board!!.inbox.isEmpty())
    }

    @Test fun changedNoteIsNotDeletedByAnOldQuestion() {
        openPlan()
        val old = editor.notes.document!!.version
        type("Мой текст")
        did { notes.save() }
        did { trash.send(TrashIntent.Ask(old!!)) }
        assertNull(editor.trash.state.removing)
        assertEquals("File changed. Reopen it.", editor.message)
    }

    @Test fun removedVaultLeavesNothingBehind() {
        val first = id
        openPlan()
        type("Мой текст")
        did { vaults.askRemoval(first) }
        val loss = editor.vaults.loss!!
        assertTrue(loss.open)
        assertEquals(1, loss.contents!!.drafts)
        did { vaults.remove() }
        assertNull(editor.session.storage)
        assertNull(editor.notes.document)
        assertNull(editor.vaults.loss)
        assertTrue(editor.vaults.ids.isEmpty())
        assertEquals("Vault deleted", editor.message)
        assertTrue(home.resolve("Working").list()!!.isEmpty())
        restart()
        assertNull(editor.session.storage)
    }

    @Test fun restoredThoughtKeepsTheCardAndItsSourceFile() {
        openPlan()
        did { navigator.openCard() }
        val card = requireNotNull(editor.session.place)
        did { inbox.startThought() }
        editor.inbox.type("Проверить саженцы")
        threads.work()
        restart()
        assertEquals(card, editor.session.place)
        assertEquals("Проверить саженцы", editor.inbox.input.text.toString())
        did { inbox.capture() }
        assertNull(editor.inbox.thought)
        assertEquals(card, editor.session.place)
        assertEquals(1, editor.session.board!!.inbox.size)
        did { navigator.back() }
        assertEquals(card.from, editor.session.place)
        assertEquals("Лес/План.md", editor.notes.document?.id?.path)
    }

    @Test fun unsentThoughtSurvivesProcessDeathAndClearsAfterCaptureOrDrop() {
        val vaultId = id
        val draftFile = home.resolve("Working/$vaultId/thought.draft")
        did { inbox.startThought() }
        editor.inbox.type("незаписанная мысль 🌱")
        // Simulate process death right after typing has been queued on the worker.
        threads.work()
        restart()
        assertEquals("незаписанная мысль 🌱", editor.inbox.thought?.text)
        assertEquals("незаписанная мысль 🌱", editor.inbox.input.text.toString())

        // Capturing removes the draft and keeps a single Inbox entry after another restart.
        did { inbox.capture() }
        assertNull(editor.inbox.thought)
        assertFalse(draftFile.exists())
        restart()
        assertNull(editor.inbox.thought)
        assertEquals(1, editor.session.board!!.inbox.size)

        // Dropping removes the draft without creating an Inbox entry.
        did { inbox.startThought() }
        editor.inbox.input.edit {
            replace(0, length, "быстрый ввод до Home")
        }
        editor.inbox.syncInput()
        threads.work()
        restart()
        assertEquals("быстрый ввод до Home", editor.inbox.thought?.text)
        assertEquals("быстрый ввод до Home", editor.inbox.input.text.toString())
        did { inbox.drop() }
        assertNull(editor.inbox.thought)
        assertFalse(draftFile.exists())
        restart()
        assertNull(editor.inbox.thought)
        assertEquals(1, editor.session.board!!.inbox.size)
    }

    @Test fun thoughtDraftIsIsolatedPerVaultAndSurvivesRefusedCapture() {
        val first = id
        did { inbox.startThought() }
        did { inbox.type("первая мысль") }
        did { vaults.openExample() }
        val second = id
        assertNotEquals(first, second)
        assertNull(editor.inbox.thought)
        did { inbox.startThought() }
        did { inbox.type("вторая мысль") }
        did { vaults.open(first) }
        assertEquals("первая мысль", editor.inbox.thought?.text)
        val root = home.resolve("Working/$first")
        assertTrue(root.setWritable(false))
        did { inbox.capture() }
        assertTrue(root.setWritable(true))
        assertEquals("первая мысль", editor.inbox.thought?.text)
        restart()
        assertEquals("первая мысль", editor.inbox.thought?.text)
        assertEquals("первая мысль", editor.inbox.input.text.toString())
        did { vaults.open(second) }
        assertEquals("вторая мысль", editor.inbox.thought?.text)
    }

    @Test fun crashAfterCaptureBeforeDraftCleanupDoesNotReopenOrDuplicate() {
        val vaultId = id
        val draftFile = home.resolve("Working/$vaultId/thought.draft")
        did { inbox.startThought() }
        did { inbox.type("мысль после записи") }
        did { inbox.capture() }
        val entry = editor.session.board!!.inbox.single()
        val text = "мысль после записи"
        draftFile.writeText("SBT1 ${entry.expected.noteId} ${text.length}\n$text")
        restart()
        assertNull(editor.inbox.thought)
        assertEquals(1, editor.session.board!!.inbox.size)
        assertFalse(draftFile.exists())
    }

    @Test fun outOfBoundsSelectionIsClampedOnEdit() {
        openPlan()
        val length = editor.notes.draft.text.length
        did { notes.edit(notes.opened, notes.draft.copy(selection = TextRange(length + 999))) }
        assertEquals(TextRange(length), editor.notes.draft.selection)
    }
}
