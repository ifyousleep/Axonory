package com.ifyou.axonory

import android.content.SharedPreferences
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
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
        assertNull(editor.storage)
        did { openExample() }
        assertEquals("", editor.message)
    }

    private fun start(place: Place? = null) = Editor(threads.scope, threads, vaults, place).also { threads.settle() }
    /** The process ends. Only the files and the saved place are left. */
    private fun restart() { editor = start(editor.place) }
    private fun did(action: Editor.() -> Unit) {
        editor.action()
        threads.settle()
        assertFalse(editor.busy)
    }

    private fun type(text: String, at: Int = text.length) = did { edit(opened, TextFieldValue(text, TextRange(at))) }
    private val id get() = (editor.storage as WorkingBrowser).identity
    private fun file(noteId: String) = home.resolve("Working/$id/$noteId.md")
    private fun names() = editor.files.map { it.name }

    private fun openPlan() {
        did { navigate(Section.NOTES) }
        did { browse("Лес") }
        did { open("Лес/План.md") }
    }

    /** A draft that cannot be written: its name is taken by a folder. */
    private fun blockDraft() {
        val note = requireNotNull(editor.selected?.version).noteId
        val draft = home.resolve("Working/$id").listFiles()!!.find { it.name.startsWith(note) && it.name.endsWith(".draft") }
        val place = draft ?: home.resolve("Working/$id/$note.draft")
        place.delete()
        assertTrue(place.mkdir())
    }

    private fun unblock() = home.resolve("Working/$id").listFiles()!!.filter { it.isDirectory }.forEach { it.delete() }

    @Test fun exampleOpensInInboxAndIsRememberedAsTheLastVault() {
        assertEquals(Section.INBOX, editor.section)
        assertEquals("Лес", editor.board?.project)
        assertEquals(listOf(id), editor.ids)
        val first = id
        restart()
        assertEquals(first, id)
        did { openVault(null) }
        assertTrue(editor.storage is Demo)
        assertEquals(Section.NOTES, editor.section)
        assertEquals(listOf("Демо.md"), names())
        restart()
        assertTrue(editor.storage is Demo)
        did { openVault(first) }
        assertEquals(first, id)
        assertEquals(Section.INBOX, editor.section)
    }

    @Test fun vaultThatDoesNotOpenLeavesTheCurrentOne() {
        openPlan()
        type("Мой текст")
        val gone = "00000000-0000-0000-0000-000000000000"
        did { openVault(gone) }
        assertEquals("Не удалось открыть хранилище.", editor.message)
        assertEquals("Лес/План.md", editor.selected?.id?.path)
        assertEquals("Мой текст", editor.draft.text)
        val first = id
        did { openExample() }
        assertNotEquals(first, id)
        assertNull(editor.selected)
        assertEquals(2, editor.ids.size)
        did { openVault(first) }
        did { open("Лес/План.md") }
        assertEquals("Мой текст", editor.draft.text)
    }

    @Test fun placeSurvivesTheEndOfTheProcess() {
        openPlan()
        type("Мой длинный текст", 4)
        editor.anchor = 3
        restart()
        assertEquals(Section.NOTES, editor.section)
        assertEquals("Лес", editor.folder)
        assertEquals("Мой длинный текст", editor.draft.text)
        assertEquals(TextRange(4), editor.draft.selection)
        assertEquals(3, editor.anchor)
        assertEquals(Phase.RESTORED, editor.status.phase)

        // The process ends again before the vault is open.
        val place = editor.place
        editor = Editor(threads.scope, threads, vaults, place)
        assertEquals(place, editor.place)
        threads.settle()
        assertEquals(place, editor.place)
    }

    @Test fun placeInsideACardSurvivesTheEndOfTheProcess() {
        did { navigate(Section.PROJECTS) }
        did { project("Сад") }
        did { project("Сад", board!!.openTasks.single().change.expected.noteId) }
        did { openTaskFile() }
        assertEquals("Сад/План.md", editor.selected?.id?.path)
        restart()
        assertEquals("Сад/План.md", editor.selected?.id?.path)
        assertEquals("Собрать яблоки", editor.task?.note?.title)
        did { closeNote() }
        assertNull(editor.selected)
        assertEquals("Собрать яблоки", editor.task?.note?.title)
        assertEquals("Сад", editor.projectName)
        did { projectBack() }
        assertNull(editor.task)
        assertEquals("Сад", editor.projectName)
        did { projectBack() }
        assertNull(editor.projectName)
        assertEquals(Section.PROJECTS, editor.section)
    }

    @Test fun noteReturnsToTheRowItWasOpenedFrom() {
        openPlan()
        did { closeNote() }
        assertNull(editor.selected)
        assertEquals("План.md", editor.origin)
        assertEquals("Лес", editor.folder)
        did { browse("") }
        assertEquals("Лес", editor.origin)
        editor.returned()
        assertNull(editor.origin)
    }

    @Test fun unwrittenDraftHoldsTheNoteUntilTheUserGivesItUp() {
        openPlan()
        val text = editor.draft.text
        blockDraft()
        type("Мой текст")
        assertTrue(editor.status.unwritten)
        for (leave in listOf<Editor.() -> Unit>({ closeNote() }, { navigate(Section.INBOX) }, { openVault(null) },
            { openCard() }, { toggleSource() })) {
            did(leave)
            assertEquals("Лес/План.md", editor.selected?.id?.path)
            assertEquals("Мой текст", editor.draft.text)
            assertTrue(editor.status.leaving)
        }
        did { discard() }
        assertNull(editor.selected)
        unblock()
        did { open("Лес/План.md") }
        assertEquals(text, editor.draft.text)
    }

    @Test fun savedTextKeepsTheSessionOfTheField() {
        openPlan()
        val session = editor.opened
        type("Мой текст")
        did { save() }
        assertEquals(session, editor.opened)
        assertEquals(NoteStatus(), editor.status)
        assertTrue(editor.hasCard)
        assertTrue(file(editor.selected!!.version!!.noteId).readText().endsWith("Мой текст"))
        did { edit(session - 1, TextFieldValue("Чужое поле")) }
        assertEquals("Мой текст", editor.draft.text)
    }

    @Test fun newNoteAndItsMoveExplainATakenName() {
        did { navigate(Section.NOTES) }
        did { createNote() }
        editor.pathForm = editor.pathForm!!.copy(input = TextFieldValue("Лес/План.md"))
        did { submitPath() }
        assertTrue(editor.pathForm!!.error!!.endsWith("Измените путь."))
        editor.pathForm = editor.pathForm!!.copy(input = TextFieldValue("Новая.md"), error = null)
        did { submitPath() }
        assertNull(editor.pathForm)
        assertEquals("Новая.md", editor.selected?.id?.path)

        type("Первая строка", 6)
        did { moveNote() } // an unsaved note stays where it is
        assertNull(editor.pathForm)
        did { save() }
        editor.anchor = 2
        did { moveNote() }
        editor.pathForm = editor.pathForm!!.copy(input = TextFieldValue("Лес/Новая.md"))
        did { submitPath() }
        assertEquals("Лес/Новая.md", editor.selected?.id?.path)
        assertEquals("Лес", editor.folder)
        assertTrue("Новая.md" in names())
        assertEquals(TextRange(6), editor.draft.selection)
        assertEquals(2, editor.anchor)
    }

    @Test fun headerIsShownWithoutLosingTheCaret() {
        openPlan()
        val body = editor.draft.text
        type(body, 3)
        did { toggleSource() }
        assertTrue(editor.selected!!.source)
        assertTrue(editor.draft.text.endsWith(body))
        assertEquals(editor.draft.text.length - body.length + 3, editor.draft.selection.start)
        restart()
        assertTrue(editor.selected!!.source)
        did { toggleSource() }
        assertEquals(body, editor.draft.text)
        assertEquals(TextRange(3), editor.draft.selection)
    }

    @Test fun foreignEditLeavesTheChoiceToTheUser() {
        openPlan()
        type("Мой текст")
        val disk = file(editor.selected!!.version!!.noteId)
        disk.writeText(disk.readText().substringBefore("# Посадить") + "Чужая правка")
        did { save() }
        assertTrue(editor.status.conflict)
        assertEquals("Мой текст", editor.draft.text)
        did { saveCopy() }
        assertEquals("Мой текст", editor.draft.text)
        assertNotEquals("Лес/План.md", editor.selected?.id?.path)
        assertTrue(editor.message.isNotEmpty())
        did { open("Лес/План.md") }
        assertEquals("Чужая правка", editor.draft.text)
        assertFalse(editor.status.conflict)

        type("Снова мой")
        disk.writeText(disk.readText().replace("Чужая", "Другая"))
        did { save() }
        assertTrue(editor.status.conflict)
        did { acceptDisk() }
        assertEquals("Другая правка", editor.draft.text)
        assertEquals(NoteStatus(), editor.status)
    }

    @Test fun removedFileClosesItsEditorAfterTheChoice() {
        openPlan()
        assertTrue(file(editor.selected!!.version!!.noteId).delete())
        did { open("Лес/Полив.md") }
        did { open("Лес/План.md") }
        assertTrue(editor.status.missing)
        did { acceptDisk() }
        assertNull(editor.selected)
        assertEquals("Лес", editor.folder)
        assertFalse("План.md" in names())
        assertTrue(editor.message.isNotEmpty())
    }

    private fun capture(text: String): String {
        did { startThought() }
        editor.thought = editor.thought!!.copy(input = TextFieldValue(text))
        did { capture() }
        assertNull(editor.thought)
        return requireNotNull(editor.capturedId)
    }

    @Test fun thoughtBecomesATaskOfAProject() {
        did { project("Река", command = NewCard(title = "Река").command(id)) }
        assertEquals("Река", editor.projectName)
        did { projectBack() }
        did { navigate(Section.INBOX) }
        val note = capture("Купить лодку")
        editor.finishNotice(note, open = true)
        assertNull(editor.capturedId)
        assertEquals(note, editor.review?.row?.expected?.noteId)

        did { openEntry() }
        assertEquals("Купить лодку", editor.draft.text)
        type("Купить лодку и вёсла")
        did { save() }
        restart()
        assertEquals("Купить лодку и вёсла", editor.draft.text)
        did { closeNote() }
        assertNull(editor.selected)
        assertEquals("Купить лодку и вёсла", editor.review?.row?.text)

        editor.review = editor.review!!.copy(title = "Лодка", projectName = "Река", priority = Priority.HIGH)
        did { backlog("Река") }
        did { backlog("Река", editor.review!!.command(editor.board)) }
        assertNull(editor.review)
        assertTrue(editor.board!!.inbox.isEmpty())
        assertEquals("Лодка", editor.board!!.note(note)?.title)
    }

    @Test fun failedCaptureKeepsTheTextAndRepeatsTheSameNote() {
        did { startThought() }
        editor.thought = editor.thought!!.copy(input = TextFieldValue("Мысль"))
        val root = home.resolve("Working/$id")
        assertTrue(root.setWritable(false))
        did { capture() }
        assertTrue(root.setWritable(true))
        val form = requireNotNull(editor.thought)
        assertEquals("Мысль", form.input.text)
        assertEquals(1, form.attempts)
        assertNotNull(form.failure)
        did { capture() }
        assertNull(editor.thought)
        assertEquals(form.pending!!.noteId, editor.capturedId)
        assertEquals(1, editor.board!!.inbox.size)
    }

    @Test fun cardOpenedFromItsFileReturnsToTheSamePlace() {
        openPlan()
        val body = editor.draft.text
        type(body, 5)
        editor.anchor = 4
        did { openCard() }
        assertNull(editor.selected)
        assertEquals("Посадить кедр", editor.task?.note?.title)
        did { project("Лес", editor.task!!.note.version.noteId, ChangePriority(editor.task!!.note.version, Priority.LOW)) }
        assertEquals(Priority.LOW, editor.task?.note?.priority)
        did { projectBack() }
        assertNull(editor.task)
        assertNull(editor.projectName)
        assertEquals("Лес/План.md", editor.selected?.id?.path)
        assertEquals(TextRange(5), editor.draft.selection)
        assertEquals(4, editor.anchor)
        assertEquals(Section.NOTES, editor.section)
    }

    @Test fun creationFormStaysUntilTheCardIsConfirmed() {
        did { navigate(Section.PROJECTS) }
        editor.beginCreation(NewCard(title = "Река"))
        did { project("Река", command = editor.creation!!.command(id)) }
        assertNull(editor.creation)
        val river = editor.board!!.choices().single()
        editor.beginCreation(NewCard(river, "Мост", Priority.LOW, customPath = "Лес/План.md"))
        did { project("Река", command = editor.creation!!.command(id)) }
        assertNotNull(editor.creation)
        assertTrue(editor.message.isNotEmpty())
        editor.creation = editor.creation!!.copy(customPath = null)
        did { project("Река", command = editor.creation!!.command(id)) }
        assertNull(editor.creation)
        assertEquals("", editor.message)
        assertEquals(1, editor.board!!.openTasks.size)
    }

    private fun remove(version: Version?) {
        did { askDelete(version) }
        assertNotNull(editor.removing)
        did { delete() }
        assertNull(editor.removing)
    }

    @Test fun deletedNoteReturnsFromTheTrash() {
        openPlan()
        type("Мой текст")
        did { save() }
        remove(editor.selected!!.version)
        assertNull(editor.selected)
        assertEquals(Section.NOTES, editor.section)
        assertEquals("Лес", editor.folder)
        assertFalse("План.md" in names())
        did { openTrash() }
        did { restore(bin!!.items!!.single()) }
        assertTrue(editor.bin!!.items!!.isEmpty())
        editor.closeTrash()
        assertTrue("План.md" in names())
        did { open("Лес/План.md") }
        assertEquals("Мой текст", editor.draft.text)
        remove(editor.selected!!.version)
        did { openTrash() }
        did { purge(bin!!.items!!.single()) }
        assertTrue(editor.bin!!.items!!.isEmpty())
    }

    @Test fun deletedCardReturnsToWhereItWasOpened() {
        did { navigate(Section.PROJECTS) }
        did { project("Лес") }
        did { project("Лес", board!!.openTasks.first().change.expected.noteId) }
        remove(editor.task!!.note.version)
        assertNull(editor.task)
        assertEquals("Лес", editor.projectName)
        assertEquals(1, editor.board!!.openTasks.size)

        val row = capture("Мысль").let { note -> editor.board!!.inbox.single { it.expected.noteId == note } }
        editor.reviewEntry(row)
        remove(row.expected)
        assertNull(editor.review)
        assertTrue(editor.board!!.inbox.isEmpty())
    }

    @Test fun changedNoteIsNotDeletedByAnOldQuestion() {
        openPlan()
        val old = editor.selected!!.version
        type("Мой текст")
        did { save() }
        did { askDelete(old) }
        assertNull(editor.removing)
        assertEquals("Файл изменился. Откройте его заново.", editor.message)
    }

    @Test fun removedVaultLeavesNothingBehind() {
        val first = id
        openPlan()
        type("Мой текст")
        did { askVaultRemoval(first) }
        val loss = editor.loss!!
        assertTrue(loss.open)
        assertEquals(1, loss.contents!!.drafts)
        did { removeVault() }
        assertNull(editor.storage)
        assertNull(editor.selected)
        assertNull(editor.loss)
        assertTrue(editor.ids.isEmpty())
        assertEquals("Хранилище удалено", editor.message)
        assertTrue(home.resolve("Working").list()!!.isEmpty())
        restart()
        assertNull(editor.storage)
    }
}
