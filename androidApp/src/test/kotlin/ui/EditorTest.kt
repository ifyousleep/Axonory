package com.ifyou.axonory.ui

import android.content.SharedPreferences
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.ifyou.axonory.contract.LargeVault
import com.ifyou.axonory.files.Demo
import com.ifyou.axonory.files.PrivateFiles
import com.ifyou.axonory.files.Vaults
import com.ifyou.axonory.files.WorkingBrowser
import com.ifyou.axonory.knowledge.*
import com.ifyou.axonory.sample.Sample
import com.ifyou.axonory.storage.WorkingVault
import com.ifyou.axonory.trash.TrashIntent
import com.ifyou.axonory.ui.notes.NoteStatus
import com.ifyou.axonory.ui.notes.Phase
import com.ifyou.axonory.ui.projects.NewCard
import com.ifyou.axonory.ui.projects.ProjectChoice
import com.ifyou.axonory.ui.projects.choices
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.workflow.ChangePriority
import com.ifyou.axonory.workflow.Classification
import java.io.File
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

internal class Prefs : SharedPreferences, SharedPreferences.Editor {
    val data = mutableMapOf<String, Any?>()
    var broken = false
    override fun getAll() = data
    override fun getString(key: String, defValue: String?) = data[key] as String? ?: defValue
    override fun getBoolean(key: String, defValue: Boolean) = data[key] as Boolean? ?: defValue
    override fun edit() = this
    override fun putString(key: String, value: String?) = apply { if (value == null) data -= key else data[key] = value }
    override fun putBoolean(key: String, value: Boolean) = apply { data[key] = value }
    override fun remove(key: String) = apply { data -= key }
    override fun commit() = !broken
    override fun apply() = Unit
    override fun contains(key: String) = key in data
    override fun getStringSet(key: String, defValues: Set<String>?) = error(key)
    override fun getInt(key: String, defValue: Int) = error(key)
    override fun getLong(key: String, defValue: Long) = error(key)
    override fun getFloat(key: String, defValue: Float) = error(key)
    override fun putStringSet(key: String, values: Set<String>?) = error(key)
    override fun putInt(key: String, value: Int) = error(key)
    override fun putLong(key: String, value: Long) = error(key)
    override fun putFloat(key: String, value: Float) = error(key)
    override fun clear() = error("clear")
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
}

/** The whole window without its screens: private vaults on a real disk, the worker run by hand. */
class EditorTest {
    @get:Rule val folder = TemporaryFolder()
    private val threads = Threads()
    private val prefs = Prefs()
    private lateinit var home: File
    private lateinit var vaults: Vaults
    private lateinit var editor: Editor

    @Before fun init() {
        home = folder.newFolder("home").canonicalFile
        val demo = folder.newFolder("demo").also { it.resolve("Демо.md").writeText("Проба") }
        assertTrue(home.resolve("Working").mkdir())
        vaults = Vaults(prefs, home, { error("no provider") }, Sample) { Demo(demo, it) }
        editor = start()
        assertNull(editor.session.storage)
        did { vaults.openExample() }
        assertEquals("", editor.message)
    }

    private fun start(place: Place? = null) = Editor(threads.scope, threads, vaults, place).also { threads.settle() }
    /** The process ends. Only the files and the saved place are left. */
    private fun restart() { editor = start(editor.vaults.place) }
    private fun did(action: Editor.() -> Unit) {
        editor.action()
        threads.settle()
        assertFalse(editor.busy)
    }

    private fun type(text: String, at: Int = text.length) = did { notes.edit(notes.opened, TextFieldValue(text, TextRange(at))) }
    private val id get() = (editor.session.storage as WorkingBrowser).identity
    private fun file(noteId: String) = home.resolve("Working/$id/$noteId.md")
    private fun names() = editor.session.folder.files.map { it.name }

    private fun openPlan() {
        did { navigator.navigate(Section.FILES) }
        did { navigator.browse("Лес") }
        did { notes.open("Лес/План.md") }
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
        assertEquals(Section.INBOX, editor.session.section)
        assertEquals("Лес", editor.session.lists.board?.project)
        assertEquals(listOf(id), editor.vaults.ids)
        val first = id
        restart()
        assertEquals(first, id)
        did { vaults.open(null) }
        assertTrue(editor.session.storage is Demo)
        assertEquals(Section.FILES, editor.session.section)
        assertEquals(listOf("Демо.md"), names())
        restart()
        assertTrue(editor.session.storage is Demo)
        did { vaults.open(first) }
        assertEquals(first, id)
        assertEquals(Section.INBOX, editor.session.section)
    }

    @Test fun nothingBegunInOneVaultGoesOnInTheNext() {
        val first = id
        did { vaults.openExample() }
        openPlan()
        did { notes.moveNote() }
        did { projects.askProject(notes.document!!.version) }
        did { trash.send(TrashIntent.Ask(notes.document!!.version!!)) }
        assertNotNull(editor.notes.pathForm)
        assertNotNull(editor.trash.state.removing)
        val card = NewCard(title = "Сад")
        did { projects.beginCreation(card) }
        did { vaults.open(first) }
        assertEquals(first, id)
        assertNull(editor.notes.pathForm)
        assertNull(editor.projects.asking)
        assertNull(editor.trash.state.removing)
        // The field of the closed form reports its text once more.
        editor.projects.edit(card) { it.copy(title = "Сад!") }
        assertNull(editor.projects.creation)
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
        assertNotNull(editor.checker.reading)
        assertNull(editor.session.lists.board)
        editor.checker.stop()
        threads.settle()
        assertTrue(editor.checker.reading!!.stopped)
        did { navigator.navigate(Section.PROJECTS) }
        assertTrue(editor.checker.reading!!.stopped)
        assertNull(editor.session.lists.board)
        assertEquals("", editor.message)

        // The files are at hand, and a thought is written down at once.
        did { navigator.navigate(Section.FILES) }
        assertTrue(names().isNotEmpty())
        did { inbox.startThought() }
        editor.inbox.thought = editor.inbox.thought!!.copy(input = TextFieldValue("не ждёт"))
        did { inbox.capture() }
        assertNull(editor.inbox.thought)
        did { navigator.navigate(Section.INBOX) }
        assertNull(editor.session.lists.board)

        // A step in the middle of the reading is carried out first.
        editor.checker.resume()
        editor.navigator.navigate(Section.FILES)
        threads.settle()
        assertEquals(Section.FILES, editor.session.section)
        assertNull(editor.checker.reading)
        did { navigator.navigate(Section.INBOX) }
        assertEquals(1, editor.session.lists.board!!.inbox.count { it.text == "не ждёт" })
        assertEquals(601, editor.session.lists.board!!.let { it.taskCount + it.noteCount + it.projectNotes.size })

        // The next start shows the lists before it looks at the files.
        editor = Editor(threads.scope, threads, vaults, null)
        threads.work()
        threads.show()
        assertNotNull(editor.session.lists.board)
        threads.settle()
        assertNull(editor.checker.reading)
    }

    /** The worker belongs to the process, and the next window has to wait for whatever is on it. */
    @Test fun closedWindowEndsItsReading() {
        val large = largeVault()
        fun known() = WorkingVault(PrivateFiles(home.resolve("Working/$large"))).store.recall {}
        editor.vaults.open(large)
        threads.work()
        threads.show()
        assertNotNull(editor.checker.reading)
        editor.checker.forget()
        threads.settle()
        assertFalse(known())
        editor = Editor(threads.scope, threads, vaults, null)
        threads.settle()
        assertTrue(known())
    }

    /** The lists come at once and are corrected when the files say something else. */
    @Test fun editFromOutsideReachesTheOpenList() {
        val large = largeVault()
        did { vaults.open(large) }
        did { navigator.navigate(Section.PROJECTS) }
        val name = editor.session.lists.board!!.projects.first()
        did { projects.open(name) }
        val task = editor.session.lists.board!!.openTasks.first().change.expected
        assertTrue(file(task.noteId).delete())
        did { checker.start(returned = true) }
        assertNull(editor.session.lists.board)
        assertTrue(editor.message.isNotEmpty())
    }

    @Test fun vaultThatDoesNotOpenLeavesTheCurrentOne() {
        openPlan()
        type("Мой текст")
        val gone = "00000000-0000-0000-0000-000000000000"
        did { vaults.open(gone) }
        assertEquals("Не удалось открыть хранилище.", editor.message)
        assertEquals("Лес/План.md", editor.notes.document?.id?.path)
        assertEquals("Мой текст", editor.notes.draft.text)
        val first = id
        did { vaults.openExample() }
        assertNotEquals(first, id)
        assertNull(editor.notes.document)
        assertEquals(2, editor.vaults.ids.size)
        did { vaults.open(first) }
        did { notes.open("Лес/План.md") }
        assertEquals("Мой текст", editor.notes.draft.text)
    }

    @Test fun placeSurvivesTheEndOfTheProcess() {
        openPlan()
        type("Мой длинный текст", 4)
        editor.notes.anchor = 3
        restart()
        assertEquals(Section.FILES, editor.session.section)
        assertEquals("Лес", editor.session.folder.path)
        assertEquals("Мой длинный текст", editor.notes.draft.text)
        assertEquals(TextRange(4), editor.notes.draft.selection)
        assertEquals(3, editor.notes.anchor)
        assertEquals(Phase.RESTORED, editor.notes.status.phase)

        // The process ends again before the vault is open.
        val place = editor.vaults.place
        editor = Editor(threads.scope, threads, vaults, place)
        assertEquals(place, editor.vaults.place)
        threads.settle()
        assertEquals(place, editor.vaults.place)
    }

    @Test fun placeInsideACardSurvivesTheEndOfTheProcess() {
        did { navigator.navigate(Section.PROJECTS) }
        did { projects.open("Сад") }
        did { projects.open("Сад", session.lists.board!!.openTasks.single().change.expected.noteId) }
        did { projects.openTaskFile() }
        assertEquals("Сад/План.md", editor.notes.document?.id?.path)
        restart()
        assertEquals("Сад/План.md", editor.notes.document?.id?.path)
        assertEquals("Собрать яблоки", editor.session.project.task?.note?.title)
        did { navigator.closeNote() }
        assertNull(editor.notes.document)
        assertEquals("Собрать яблоки", editor.session.project.task?.note?.title)
        assertEquals("Сад", editor.session.project.name)
        did { navigator.projectBack() }
        assertNull(editor.session.project.task)
        assertEquals("Сад", editor.session.project.name)
        did { navigator.projectBack() }
        assertNull(editor.session.project.name)
        assertEquals(Section.PROJECTS, editor.session.section)
    }

    @Test fun noteReturnsToTheRowItWasOpenedFrom() {
        openPlan()
        did { navigator.closeNote() }
        assertNull(editor.notes.document)
        assertEquals("План.md", editor.session.origin)
        assertEquals("Лес", editor.session.folder.path)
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
        for (leave in listOf<Editor.() -> Unit>({ navigator.closeNote() }, { navigator.navigate(Section.INBOX) }, { vaults.open(null) },
            { projects.openCard() }, { notes.toggleSource() })) {
            did(leave)
            assertEquals("Лес/План.md", editor.notes.document?.id?.path)
            assertEquals("Мой текст", editor.notes.draft.text)
            assertTrue(editor.notes.status.leaving)
        }
        did { navigator.discard() }
        assertNull(editor.notes.document)
        unblock()
        did { notes.open("Лес/План.md") }
        assertEquals(text, editor.notes.draft.text)
    }

    @Test fun savedTextKeepsTheSessionOfTheField() {
        openPlan()
        val session = editor.notes.opened
        type("Мой текст")
        did { notes.save() }
        assertEquals(session, editor.notes.opened)
        assertEquals(NoteStatus(), editor.notes.status)
        assertTrue(editor.notes.hasCard)
        assertTrue(file(editor.notes.document!!.version!!.noteId).readText().endsWith("Мой текст"))
        did { notes.edit(session - 1, TextFieldValue("Чужое поле")) }
        assertEquals("Мой текст", editor.notes.draft.text)
    }

    @Test fun newNoteAndItsMoveExplainATakenName() {
        did { navigator.navigate(Section.FILES) }
        did { notes.createNote() }
        editor.notes.pathForm = editor.notes.pathForm!!.copy(input = TextFieldValue("Лес/План.md"))
        did { notes.submitPath() }
        assertTrue(editor.notes.pathForm!!.error!!.endsWith("Измените путь."))
        editor.notes.pathForm = editor.notes.pathForm!!.copy(input = TextFieldValue("Новая.md"), error = null)
        did { notes.submitPath() }
        assertNull(editor.notes.pathForm)
        assertEquals("Новая.md", editor.notes.document?.id?.path)

        type("Первая строка", 6)
        did { notes.moveNote() } // an unsaved note stays where it is
        assertNull(editor.notes.pathForm)
        did { notes.save() }
        editor.notes.anchor = 2
        did { notes.moveNote() }
        editor.notes.pathForm = editor.notes.pathForm!!.copy(input = TextFieldValue("Лес/Новая.md"))
        did { notes.submitPath() }
        assertEquals("Лес/Новая.md", editor.notes.document?.id?.path)
        assertEquals("Лес", editor.session.folder.path)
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
        did { navigator.saveCopy() }
        assertEquals("Мой текст", editor.notes.draft.text)
        assertNotEquals("Лес/План.md", editor.notes.document?.id?.path)
        assertTrue(editor.message.isNotEmpty())
        did { notes.open("Лес/План.md") }
        assertEquals("Чужая правка", editor.notes.draft.text)
        assertFalse(editor.notes.status.conflict)

        type("Снова мой")
        disk.writeText(disk.readText().replace("Чужая", "Другая"))
        did { notes.save() }
        assertTrue(editor.notes.status.conflict)
        did { navigator.acceptDisk() }
        assertEquals("Другая правка", editor.notes.draft.text)
        assertEquals(NoteStatus(), editor.notes.status)
    }

    @Test fun removedFileClosesItsEditorAfterTheChoice() {
        openPlan()
        assertTrue(file(editor.notes.document!!.version!!.noteId).delete())
        did { notes.open("Лес/Полив.md") }
        did { notes.open("Лес/План.md") }
        assertTrue(editor.notes.status.missing)
        did { navigator.acceptDisk() }
        assertNull(editor.notes.document)
        assertEquals("Лес", editor.session.folder.path)
        assertFalse("План.md" in names())
        assertTrue(editor.message.isNotEmpty())
    }

    @Test fun removedFileLeadsBackToWhereItWasOpened() {
        did { navigator.navigate(Section.PROJECTS) }
        did { projects.open("Лес") }
        did { projects.open("Лес", session.lists.board!!.openTasks.first().change.expected.noteId) }
        did { projects.openTaskFile() }
        assertTrue(file(editor.notes.document!!.version!!.noteId).delete())
        type("Мой текст")
        did { notes.save() }
        assertTrue(editor.notes.status.missing)
        did { navigator.acceptDisk() }
        assertNull(editor.notes.document)
        assertNull(editor.session.project.task)
        assertEquals("Лес", editor.session.project.name)
        assertEquals(1, editor.session.lists.board!!.openTasks.size)
        assertTrue(editor.message.isNotEmpty())

        did { navigator.projectBack() }
        val note = capture("Мысль")
        editor.inbox.finishNotice(note, open = true)
        did { inbox.openEntry() }
        assertTrue(file(note).delete())
        type("Другая мысль")
        did { notes.save() }
        did { navigator.acceptDisk() }
        assertNull(editor.notes.document)
        assertNull(editor.inbox.review)
        assertEquals(Section.INBOX, editor.session.section)
        assertTrue(editor.session.lists.board!!.inbox.isEmpty())
    }

    private fun capture(text: String): String {
        did { inbox.startThought() }
        editor.inbox.thought = editor.inbox.thought!!.copy(input = TextFieldValue(text))
        did { inbox.capture() }
        assertNull(editor.inbox.thought)
        return requireNotNull(editor.session.sorting.capturedId)
    }

    @Test fun thoughtBecomesATaskOfAProject() {
        did { projects.open("Река", command = NewCard(title = "Река").command(id)) }
        assertEquals("Река", editor.session.project.name)
        did { navigator.projectBack() }
        did { navigator.navigate(Section.INBOX) }
        val note = capture("Купить лодку")
        editor.inbox.finishNotice(note, open = true)
        assertNull(editor.session.sorting.capturedId)
        assertEquals(note, editor.inbox.review?.row?.expected?.noteId)

        did { inbox.openEntry() }
        assertEquals("Купить лодку", editor.notes.draft.text)
        type("Купить лодку и вёсла")
        did { notes.save() }
        restart()
        assertEquals("Купить лодку и вёсла", editor.notes.draft.text)
        did { navigator.closeNote() }
        assertNull(editor.notes.document)
        assertEquals("Купить лодку и вёсла", editor.inbox.review?.row?.text)

        editor.inbox.review = editor.inbox.review!!.copy(title = "Лодка", projectName = "Река", priority = Priority.HIGH)
        did { navigator.backlog("Река") }
        did { navigator.backlog("Река", editor.inbox.review!!.command(editor.session.lists.board)) }
        assertNull(editor.inbox.review)
        assertTrue(editor.session.lists.board!!.inbox.isEmpty())
        assertEquals("Лодка", editor.session.lists.board!!.note(note)?.title)
        assertEquals("Река — Лодка.md", editor.session.lists.board!!.note(note)?.path)
    }

    @Test fun oldTechnicalNameIsReplacedOnlyWhenTheUserAgrees() {
        val note = capture("# Купить лодку\nи вёсла")
        val name = "Inbox-$note.md"
        did { navigator.navigate(Section.FILES) }
        assertEquals("Купить лодку", editor.session.folder.files.single { it.name == name }.heading)
        did { notes.open(name) }
        assertEquals("Купить лодку", editor.notes.title)
        did { notes.moveNote() }
        assertEquals("Купить лодку.md", editor.notes.pathForm?.path)
        assertTrue(name in names())
        did { notes.submitPath() }
        assertEquals("Купить лодку.md", editor.notes.document?.id?.path)
        assertEquals(note, editor.notes.document?.version?.noteId)
        assertEquals("# Купить лодку\nи вёсла", editor.notes.draft.text)
        did { notes.moveNote() }
        assertEquals("Купить лодку.md", editor.notes.pathForm?.path)
    }

    @Test fun changedFileKeepsItsNameUntilTheUserSeesItsText() {
        openPlan()
        val disk = file(editor.notes.document!!.version!!.noteId)
        disk.writeText(disk.readText().substringBefore("# Посадить") + "Чужая правка")
        did { notes.moveNote() }
        editor.notes.pathForm = editor.notes.pathForm!!.copy(input = TextFieldValue("Лес/Другой.md"))
        did { notes.submitPath() }
        assertNull(editor.notes.pathForm)
        assertTrue(editor.notes.status.conflict)
        assertEquals("Лес/План.md", editor.notes.document?.id?.path)
        did { navigator.acceptDisk() }
        did { notes.moveNote() }
        editor.notes.pathForm = editor.notes.pathForm!!.copy(input = TextFieldValue("Лес/Другой.md"))
        did { notes.submitPath() }
        assertEquals("Лес/Другой.md", editor.notes.document?.id?.path)
        assertEquals("Чужая правка", editor.notes.draft.text)
    }

    @Test fun failedCaptureKeepsTheTextAndRepeatsTheSameNote() {
        did { inbox.startThought() }
        editor.inbox.thought = editor.inbox.thought!!.copy(input = TextFieldValue("Мысль"))
        val root = home.resolve("Working/$id")
        assertTrue(root.setWritable(false))
        did { inbox.capture() }
        assertTrue(root.setWritable(true))
        val form = requireNotNull(editor.inbox.thought)
        assertEquals("Мысль", form.input.text)
        assertEquals(1, form.attempts)
        assertNotNull(form.failure)
        did { inbox.capture() }
        assertNull(editor.inbox.thought)
        assertEquals(form.pending!!.noteId, editor.session.sorting.capturedId)
        assertEquals(1, editor.session.lists.board!!.inbox.size)
    }

    @Test fun cardOpenedFromItsFileReturnsToTheSamePlace() {
        openPlan()
        val body = editor.notes.draft.text
        type(body, 5)
        editor.notes.anchor = 4
        did { projects.openCard() }
        assertNull(editor.notes.document)
        assertEquals("Посадить кедр", editor.session.project.task?.note?.title)
        did { projects.open("Лес", editor.session.project.task!!.note.version.noteId, ChangePriority(editor.session.project.task!!.note.version, Priority.LOW)) }
        assertEquals(Priority.LOW, editor.session.project.task?.note?.priority)
        did { navigator.projectBack() }
        assertNull(editor.session.project.task)
        assertNull(editor.session.project.name)
        assertEquals("Лес/План.md", editor.notes.document?.id?.path)
        assertEquals(TextRange(5), editor.notes.draft.selection)
        assertEquals(4, editor.notes.anchor)
        assertEquals(Section.FILES, editor.session.section)
    }

    @Test fun creationFormStaysUntilTheCardIsConfirmed() {
        did { navigator.navigate(Section.PROJECTS) }
        editor.projects.beginCreation(NewCard(title = "Река"))
        did { projects.open("Река", command = editor.projects.creation!!.command(id)) }
        assertNull(editor.projects.creation)
        val river = editor.session.lists.board!!.choices().single()
        editor.projects.beginCreation(NewCard(river, "Мост", Priority.LOW, customPath = "Лес/План.md"))
        did { projects.open("Река", command = editor.projects.creation!!.command(id)) }
        assertNotNull(editor.projects.creation)
        assertTrue(editor.message.isNotEmpty())
        editor.projects.creation = editor.projects.creation!!.copy(customPath = null)
        did { projects.open("Река", command = editor.projects.creation!!.command(id)) }
        assertNull(editor.projects.creation)
        assertEquals("", editor.message)
        assertEquals(1, editor.session.lists.board!!.openTasks.size)
    }

    private fun project(name: String): ProjectChoice {
        did { projects.open(name, command = NewCard(title = name).command(id)) }
        return editor.session.lists.board!!.choices().single { it.name == name }
    }
    /** A file with nothing but text, as another program leaves it. */
    private fun plainNote(path: String, text: String): Version {
        did { navigator.navigate(Section.FILES) }
        did { navigator.browse("") }
        did { notes.createNote() }
        editor.notes.pathForm = editor.notes.pathForm!!.copy(input = TextFieldValue(path))
        did { notes.submitPath() }
        type(text)
        did { notes.save() }
        return requireNotNull(editor.notes.document?.version).also { did { navigator.closeNote() } }
    }
    private fun filed() = editor.session.lists.board!!.filed(null).flatMap { it.notes }.map { it.path }

    @Test fun noteOfAProjectOpensForWritingAndReturnsToItsList() {
        val river = project("Река")
        assertFalse("Река" in editor.session.project.atNotes)
        editor.projects.beginCreation(NewCard(river, "Мост", note = true))
        assertEquals("Мост.md", editor.projects.creation!!.path)
        did { projects.open("Река", command = editor.projects.creation!!.command(id)) }
        assertNull(editor.projects.creation)
        assertEquals("Мост.md", editor.notes.document?.id?.path)
        assertEquals("# Мост\n", editor.notes.draft.text)
        assertEquals(Section.PROJECTS, editor.session.section)
        type("# Мост\nдеревянный")
        restart()
        assertEquals("# Мост\nдеревянный", editor.notes.draft.text)
        did { notes.save() }
        did { navigator.closeNote() }
        assertNull(editor.notes.document)
        assertEquals("Река", editor.session.project.name)
        assertTrue("Река" in editor.session.project.atNotes)
        assertEquals(listOf("Мост.md"), filed())
        assertTrue(editor.session.lists.board!!.openTasks.isEmpty())

        did { notes.open("Мост.md") }
        remove(editor.notes.document!!.version)
        assertNull(editor.notes.document)
        assertEquals("Река", editor.session.project.name)
        assertTrue(filed().isEmpty())
        did { navigator.projectBack() }
        assertNull(editor.session.project.name)
        assertEquals(Section.PROJECTS, editor.session.section)
    }

    @Test fun looseNoteGetsAProjectAndKeepsItsPlace() {
        val river = project("Река")
        val lake = project("Озеро")
        val note = plainNote("Лес/Тропа.md", "Тропа вдоль берега")
        did { navigator.openLoose() }
        assertEquals(listOf(note), editor.session.lists.board!!.loose.map { it.version })
        did { projects.askProject(note) }
        assertTrue(editor.projects.asking!!.note.bare)
        did { projects.assign(river) }
        assertTrue(editor.session.project.loose)
        assertTrue(editor.session.lists.board!!.loose.isEmpty())
        assertEquals("Теперь в проекте «Река»", editor.message)
        assertEquals("---\nproject: 'Река'\n---\nТропа вдоль берега", file(note.noteId).readText())

        // From the open note, with the caret where it was and the way back to the list it came from.
        did { projects.open("Река") }
        did { notes.open("Лес/Тропа.md") }
        type(editor.notes.draft.text, 5)
        assertTrue(editor.notes.assignable)
        did { projects.askProject(editor.notes.document!!.version) }
        did { projects.assign(lake) }
        assertEquals("Лес/Тропа.md", editor.notes.document?.id?.path)
        assertEquals(TextRange(5), editor.notes.draft.selection)
        type("Тропа вдоль озера")
        did { notes.save() }
        assertEquals("---\nproject: 'Озеро'\n---\nТропа вдоль озера", file(note.noteId).readText())
        did { navigator.closeNote() }
        assertEquals("Река", editor.session.project.name)
        assertTrue(filed().isEmpty())
        did { projects.open("Озеро") }
        assertEquals(listOf("Лес/Тропа.md"), filed())
    }

    @Test fun newProjectTakesTheNoteItWasMadeFor() {
        val note = plainNote("Хлеб.md", "Мука и вода")
        did { notes.open("Хлеб.md") }
        did { projects.askProject(note) }
        editor.projects.assignToNew()
        assertNotNull(editor.projects.creation)
        did { navigator.projectBack() }
        assertEquals("Хлеб.md", editor.notes.document?.id?.path)
        assertNull(editor.projects.creation)

        did { projects.askProject(note) }
        editor.projects.assignToNew()
        editor.projects.creation = editor.projects.creation!!.copy(title = "Личное")
        did { projects.open("Личное", command = editor.projects.creation!!.command(id)) }
        assertNull(editor.projects.creation)
        assertNull(editor.notes.document)
        assertEquals("Личное", editor.session.project.name)
        assertTrue("Личное" in editor.session.project.atNotes)
        assertEquals(listOf("Хлеб.md"), filed())
        assertEquals("Теперь в проекте «Личное»", editor.message)
    }

    @Test fun changedFileIsNotAssigned() {
        val river = project("Река")
        val note = plainNote("Хлеб.md", "Мука")
        did { navigator.openLoose() }
        did { projects.askProject(note) }
        file(note.noteId).writeText("Чужая правка")
        did { projects.assign(river) }
        assertEquals("Чужая правка", file(note.noteId).readText())
        assertTrue(editor.message.startsWith("Смена проекта не подтверждена"))
    }

    @Test fun unconfirmedProjectStillTakesItsNote() {
        // The attempt was refused, yet the file of the project is there. The form offers to finish the job.
        val note = plainNote("Хлеб.md", "Мука и вода")
        project("Личное")
        did { projects.askProject(note) }
        editor.projects.assignToNew()
        did { projects.open("Личное", assign = editor.projects.creation!!.assign) }
        assertNull(editor.projects.creation)
        assertEquals(listOf("Хлеб.md"), filed())
        assertEquals("Теперь в проекте «Личное»", editor.message)
    }

    @Test fun failedAssignmentAfterACreationIsTold() {
        val note = plainNote("Хлеб.md", "Мука и вода")
        did { projects.askProject(note) }
        editor.projects.assignToNew()
        editor.projects.creation = editor.projects.creation!!.copy(title = "Личное")
        file(note.noteId).writeText("Чужая правка")
        did { projects.open("Личное", command = editor.projects.creation!!.command(id)) }
        assertEquals("Чужая правка", file(note.noteId).readText())
        assertFalse(editor.message.startsWith("Теперь"))
        assertTrue(editor.message.isNotEmpty())
    }

    @Test fun wayBackRemembersTheRow() {
        val river = project("Река")
        val note = plainNote("Хлеб.md", "Мука")
        did { navigator.openLoose() }
        did { notes.open("Хлеб.md") }
        did { navigator.closeNote() }
        assertEquals(note.noteId, editor.session.origin)
        did { projects.askProject(note) }
        did { projects.assign(river) }
        did { projects.open("Река") }
        assertNull(editor.session.origin)
        did { notes.open("Хлеб.md") }
        did { navigator.closeNote() }
        assertEquals(note.noteId, editor.session.origin)
    }

    @Test fun cardsLeadToTheirFiles() {
        did { projects.open("Лес") }
        did { projects.open("Лес", session.lists.board!!.openTasks.first().change.expected.noteId) }
        val path = editor.session.project.task!!.note.path
        did { navigator.reveal(path) }
        assertNull(editor.session.project.task)
        assertNull(editor.session.project.name)
        assertEquals(Section.FILES to "Лес", editor.session.section to editor.session.folder.path)
        assertEquals(path, "Лес/" + editor.session.folder.revealed)
        did { navigator.browse("") }
        assertNull(editor.session.folder.revealed)
    }

    @Test fun sortedThoughtTellsWhereItWent() {
        project("Река")
        did { navigator.projectBack() }
        did { navigator.navigate(Section.INBOX) }
        for (kind in Classification.entries) {
            val note = capture("Лодка $kind")
            editor.inbox.finishNotice(note, open = true)
            editor.inbox.review = editor.inbox.review!!.copy(title = "Лодка $kind", projectName = "Река", kind = kind)
            did { navigator.backlog("Река") }
            did { navigator.backlog("Река", editor.inbox.review!!.command(editor.session.lists.board)) }
            val filed = requireNotNull(editor.session.sorting.filed)
            assertEquals("Река" to (kind == Classification.TASK), filed.project to filed.task)
            did { navigator.finishFiled(filed, open = true) }
            assertNull(editor.session.sorting.filed)
            assertEquals("Река", editor.session.project.name)
            assertEquals(kind == Classification.TASK, editor.session.project.task?.note?.title == "Лодка $kind")
            assertEquals(kind == Classification.NOTE, editor.notes.document?.id?.path == "Лодка $kind.md")
            if (editor.notes.document != null) did { navigator.closeNote() } else did { navigator.projectBack() }
            did { navigator.projectBack() }
            did { navigator.navigate(Section.INBOX) }
        }
    }

    @Test fun trashOpenedFromProjectsRefreshesThem() {
        did { projects.open("Сад") }
        did { projects.open("Сад", session.lists.board!!.openTasks.single().change.expected.noteId) }
        remove(editor.session.project.task!!.note.version)
        did { navigator.projectBack() }
        assertFalse("Сад" in editor.session.lists.board!!.projects)
        did { trash.send(TrashIntent.Open) }
        did { trash.send(TrashIntent.Restore(trash.state.trash!!.items!!.single())) }
        editor.trash.send(TrashIntent.Close)
        assertEquals(Section.PROJECTS, editor.session.section)
        assertTrue("Сад" in editor.session.lists.board!!.projects)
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
        assertEquals(Section.FILES, editor.session.section)
        assertEquals("Лес", editor.session.folder.path)
        assertFalse("План.md" in names())
        did { trash.send(TrashIntent.Open) }
        did { trash.send(TrashIntent.Restore(trash.state.trash!!.items!!.single())) }
        assertTrue(editor.trash.state.trash!!.items!!.isEmpty())
        editor.trash.send(TrashIntent.Close)
        assertTrue("План.md" in names())
        did { notes.open("Лес/План.md") }
        assertEquals("Мой текст", editor.notes.draft.text)
        remove(editor.notes.document!!.version)
        did { trash.send(TrashIntent.Open) }
        did { trash.send(TrashIntent.Purge(trash.state.trash!!.items!!.single())) }
        assertTrue(editor.trash.state.trash!!.items!!.isEmpty())
    }

    @Test fun deletedCardReturnsToWhereItWasOpened() {
        did { navigator.navigate(Section.PROJECTS) }
        did { projects.open("Лес") }
        did { projects.open("Лес", session.lists.board!!.openTasks.first().change.expected.noteId) }
        remove(editor.session.project.task!!.note.version)
        assertNull(editor.session.project.task)
        assertEquals("Лес", editor.session.project.name)
        assertEquals(1, editor.session.lists.board!!.openTasks.size)

        val row = capture("Мысль").let { note -> editor.session.lists.board!!.inbox.single { it.expected.noteId == note } }
        editor.inbox.reviewEntry(row)
        remove(row.expected)
        assertNull(editor.inbox.review)
        assertTrue(editor.session.lists.board!!.inbox.isEmpty())
    }

    @Test fun changedNoteIsNotDeletedByAnOldQuestion() {
        openPlan()
        val old = editor.notes.document!!.version
        type("Мой текст")
        did { notes.save() }
        did { trash.send(TrashIntent.Ask(old!!)) }
        assertNull(editor.trash.state.removing)
        assertEquals("Файл изменился. Откройте его заново.", editor.message)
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
        assertEquals("Хранилище удалено", editor.message)
        assertTrue(home.resolve("Working").list()!!.isEmpty())
        restart()
        assertNull(editor.session.storage)
    }
}
