package com.ifyou.axonory

import android.content.SharedPreferences
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.ifyou.axonory.files.Demo
import com.ifyou.axonory.files.Vaults
import com.ifyou.axonory.files.WorkingBrowser
import com.ifyou.axonory.knowledge.*
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.workflow.ChangePriority
import java.io.File
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private class Prefs : SharedPreferences, SharedPreferences.Editor {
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
        vaults = Vaults(prefs, home, { error("no provider") }, { Demo(demo, it) })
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
    private fun names() = editor.session.files.map { it.name }

    private fun openPlan() {
        did { navigator.navigate(Section.NOTES) }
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
        assertEquals("Лес", editor.session.board?.project)
        assertEquals(listOf(id), editor.vaults.ids)
        val first = id
        restart()
        assertEquals(first, id)
        did { vaults.open(null) }
        assertTrue(editor.session.storage is Demo)
        assertEquals(Section.NOTES, editor.session.section)
        assertEquals(listOf("Демо.md"), names())
        restart()
        assertTrue(editor.session.storage is Demo)
        did { vaults.open(first) }
        assertEquals(first, id)
        assertEquals(Section.INBOX, editor.session.section)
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
        assertEquals(Section.NOTES, editor.session.section)
        assertEquals("Лес", editor.session.folder)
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
        did { projects.open("Сад", session.board!!.openTasks.single().change.expected.noteId) }
        did { projects.openTaskFile() }
        assertEquals("Сад/План.md", editor.notes.document?.id?.path)
        restart()
        assertEquals("Сад/План.md", editor.notes.document?.id?.path)
        assertEquals("Собрать яблоки", editor.session.task?.note?.title)
        did { navigator.closeNote() }
        assertNull(editor.notes.document)
        assertEquals("Собрать яблоки", editor.session.task?.note?.title)
        assertEquals("Сад", editor.session.projectName)
        did { navigator.projectBack() }
        assertNull(editor.session.task)
        assertEquals("Сад", editor.session.projectName)
        did { navigator.projectBack() }
        assertNull(editor.session.projectName)
        assertEquals(Section.PROJECTS, editor.session.section)
    }

    @Test fun noteReturnsToTheRowItWasOpenedFrom() {
        openPlan()
        did { navigator.closeNote() }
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
        did { navigator.navigate(Section.NOTES) }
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
        assertEquals("Лес", editor.session.folder)
        assertFalse("План.md" in names())
        assertTrue(editor.message.isNotEmpty())
    }

    @Test fun removedFileLeadsBackToWhereItWasOpened() {
        did { navigator.navigate(Section.PROJECTS) }
        did { projects.open("Лес") }
        did { projects.open("Лес", session.board!!.openTasks.first().change.expected.noteId) }
        did { projects.openTaskFile() }
        assertTrue(file(editor.notes.document!!.version!!.noteId).delete())
        type("Мой текст")
        did { notes.save() }
        assertTrue(editor.notes.status.missing)
        did { navigator.acceptDisk() }
        assertNull(editor.notes.document)
        assertNull(editor.session.task)
        assertEquals("Лес", editor.session.projectName)
        assertEquals(1, editor.session.board!!.openTasks.size)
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
        assertTrue(editor.session.board!!.inbox.isEmpty())
    }

    private fun capture(text: String): String {
        did { inbox.startThought() }
        editor.inbox.thought = editor.inbox.thought!!.copy(input = TextFieldValue(text))
        did { inbox.capture() }
        assertNull(editor.inbox.thought)
        return requireNotNull(editor.session.capturedId)
    }

    @Test fun thoughtBecomesATaskOfAProject() {
        did { projects.open("Река", command = NewCard(title = "Река").command(id)) }
        assertEquals("Река", editor.session.projectName)
        did { navigator.projectBack() }
        did { navigator.navigate(Section.INBOX) }
        val note = capture("Купить лодку")
        editor.inbox.finishNotice(note, open = true)
        assertNull(editor.session.capturedId)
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
        did { navigator.backlog("Река", editor.inbox.review!!.command(editor.session.board)) }
        assertNull(editor.inbox.review)
        assertTrue(editor.session.board!!.inbox.isEmpty())
        assertEquals("Лодка", editor.session.board!!.note(note)?.title)
        assertEquals("Река — Лодка.md", editor.session.board!!.note(note)?.path)
    }

    @Test fun oldTechnicalNameIsReplacedOnlyWhenTheUserAgrees() {
        val note = capture("# Купить лодку\nи вёсла")
        val name = "Inbox-$note.md"
        did { navigator.navigate(Section.NOTES) }
        assertEquals("Купить лодку", editor.session.files.single { it.name == name }.heading)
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
        assertEquals(form.pending!!.noteId, editor.session.capturedId)
        assertEquals(1, editor.session.board!!.inbox.size)
    }

    @Test fun cardOpenedFromItsFileReturnsToTheSamePlace() {
        openPlan()
        val body = editor.notes.draft.text
        type(body, 5)
        editor.notes.anchor = 4
        did { projects.openCard() }
        assertNull(editor.notes.document)
        assertEquals("Посадить кедр", editor.session.task?.note?.title)
        did { projects.open("Лес", editor.session.task!!.note.version.noteId, ChangePriority(editor.session.task!!.note.version, Priority.LOW)) }
        assertEquals(Priority.LOW, editor.session.task?.note?.priority)
        did { navigator.projectBack() }
        assertNull(editor.session.task)
        assertNull(editor.session.projectName)
        assertEquals("Лес/План.md", editor.notes.document?.id?.path)
        assertEquals(TextRange(5), editor.notes.draft.selection)
        assertEquals(4, editor.notes.anchor)
        assertEquals(Section.NOTES, editor.session.section)
    }

    @Test fun creationFormStaysUntilTheCardIsConfirmed() {
        did { navigator.navigate(Section.PROJECTS) }
        editor.projects.beginCreation(NewCard(title = "Река"))
        did { projects.open("Река", command = editor.projects.creation!!.command(id)) }
        assertNull(editor.projects.creation)
        val river = editor.session.board!!.choices().single()
        editor.projects.beginCreation(NewCard(river, "Мост", Priority.LOW, customPath = "Лес/План.md"))
        did { projects.open("Река", command = editor.projects.creation!!.command(id)) }
        assertNotNull(editor.projects.creation)
        assertTrue(editor.message.isNotEmpty())
        editor.projects.creation = editor.projects.creation!!.copy(customPath = null)
        did { projects.open("Река", command = editor.projects.creation!!.command(id)) }
        assertNull(editor.projects.creation)
        assertEquals("", editor.message)
        assertEquals(1, editor.session.board!!.openTasks.size)
    }

    private fun remove(version: Version?) {
        did { trash.ask(version) }
        assertNotNull(editor.trash.removing)
        did { trash.delete() }
        assertNull(editor.trash.removing)
    }

    @Test fun deletedNoteReturnsFromTheTrash() {
        openPlan()
        type("Мой текст")
        did { notes.save() }
        remove(editor.notes.document!!.version)
        assertNull(editor.notes.document)
        assertEquals(Section.NOTES, editor.session.section)
        assertEquals("Лес", editor.session.folder)
        assertFalse("План.md" in names())
        did { trash.open() }
        did { trash.restore(trash.bin!!.items!!.single()) }
        assertTrue(editor.trash.bin!!.items!!.isEmpty())
        editor.trash.close()
        assertTrue("План.md" in names())
        did { notes.open("Лес/План.md") }
        assertEquals("Мой текст", editor.notes.draft.text)
        remove(editor.notes.document!!.version)
        did { trash.open() }
        did { trash.purge(trash.bin!!.items!!.single()) }
        assertTrue(editor.trash.bin!!.items!!.isEmpty())
    }

    @Test fun deletedCardReturnsToWhereItWasOpened() {
        did { navigator.navigate(Section.PROJECTS) }
        did { projects.open("Лес") }
        did { projects.open("Лес", session.board!!.openTasks.first().change.expected.noteId) }
        remove(editor.session.task!!.note.version)
        assertNull(editor.session.task)
        assertEquals("Лес", editor.session.projectName)
        assertEquals(1, editor.session.board!!.openTasks.size)

        val row = capture("Мысль").let { note -> editor.session.board!!.inbox.single { it.expected.noteId == note } }
        editor.inbox.reviewEntry(row)
        remove(row.expected)
        assertNull(editor.inbox.review)
        assertTrue(editor.session.board!!.inbox.isEmpty())
    }

    @Test fun changedNoteIsNotDeletedByAnOldQuestion() {
        openPlan()
        val old = editor.notes.document!!.version
        type("Мой текст")
        did { notes.save() }
        did { trash.ask(old) }
        assertNull(editor.trash.removing)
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
