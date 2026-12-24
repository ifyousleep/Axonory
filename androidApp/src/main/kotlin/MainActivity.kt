package com.ifyou.axonory

import android.app.Application
import java.util.concurrent.Executor
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.notes.*
import com.ifyou.axonory.storage.*
import com.ifyou.axonory.texts.*
import com.ifyou.axonory.vault.*
import kotlinx.coroutines.CoroutineScope
import com.ifyou.axonory.views.*
import com.ifyou.axonory.workflow.*

class MainActivity : ComponentActivity() {
    private val model by viewModels<EditorModel>()

    // The screen handles Escape itself while something in it has the focus.
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode != KeyEvent.KEYCODE_ESCAPE) return super.onKeyDown(keyCode, event)
        event.startTracking()
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode != KeyEvent.KEYCODE_ESCAPE) return super.onKeyUp(keyCode, event)
        val back = event.isTracking && !event.isCanceled && onBackPressedDispatcher.hasEnabledCallbacks()
        if (back) onBackPressedDispatcher.onBackPressed()
        return true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(axonoryColors(isSystemInDarkTheme())) {
                Surface { VaultScreen(model.editor) }
            }
        }
    }
}

private val worker = java.util.concurrent.Executors.newSingleThreadExecutor()

/** Keeps the editor while the activity is recreated and its place while the process is. */
class EditorModel(app: Application, saved: SavedStateHandle) : AndroidViewModel(app) {
    internal val editor = Editor(viewModelScope, worker, Vaults(app), Place.from(saved["place"]))
    init { saved.setSavedStateProvider("place") { editor.place.bundle() } }
}

/** The state of the window. Belongs to the main thread, files are touched by the writer's worker only. */
internal class Editor(scope: CoroutineScope, worker: Executor, private val vaults: Vaults, start: Place?) {
    var files by mutableStateOf(emptyList<Item>())
    /** False when the folder could not be read, so that it is not shown as empty. */
    var listed by mutableStateOf(true)
        private set
    var folder by mutableStateOf("")
    /** The row that gets the focus back after returning to the list. */
    var origin by mutableStateOf<String?>(null)
        private set
    var storage by mutableStateOf<Browser?>(null)
    private val writer = Writer(scope, worker)
    val selected get() = writer.document
    val draft get() = writer.draft
    internal val status get() = writer.status
    val busy get() = writer.busy
    val saving get() = writer.saving
    var message by writer::message
    /** The first visible character. It survives a new width, unlike an offset in pixels. */
    var anchor = 0
    var typing = false
    /** Set when the open file is a task that has a card. */
    var hasCard by mutableStateOf(false)
        private set
    private var card: KnowledgeNote? = null
    internal var pathForm by mutableStateOf<PathForm?>(null)
    /** Identity of the text field. A save keeps it, together with the cursor and focus. */
    var opened by mutableIntStateOf(0)

    var ids by mutableStateOf(emptyList<String>())
    /** Vaults in folders of the user by UUID. Only the way to a folder is kept here, everything else lies in it. */
    var links by mutableStateOf(emptyMap<String, FolderLink>())
        private set

    private fun <T> perform(
        error: String, work: () -> T, failed: () -> Unit = {}, keep: Boolean = true, apply: (T) -> Unit
    ) = writer.perform(error, work, failed, keep, apply)

    private class Opened(val doc: Document, val items: List<Item>?, val card: KnowledgeNote?)

    /** Called on the worker. The folder is read again, because the note may be new or moved. */
    private fun opened(store: Browser, doc: Document) =
        Opened(doc, runCatching { store.list(doc.id.folder) }.getOrNull(), doc.describe()?.takeIf { it.isCard })

    private fun show(next: Opened, notice: String = "", value: TextFieldValue = TextFieldValue(next.doc.initial)) {
        val doc = next.doc
        writer.open(doc, value)
        know(next.card)
        // A managed note reports recovery and conflicts through its status.
        message = notice.ifEmpty { if (doc.version == null) doc.notice?.text.orEmpty() else "" }
        anchor = 0
        typing = false
        pathForm = null
        opened++
        if (review == null && task == null) {
            section = Section.NOTES
            folder = doc.id.folder
            list(next.items)
        }
    }

    /** The same note again, at the place where it was left. */
    private fun show(next: Opened, before: TextFieldValue, top: Int) {
        val value = before.withText(next.doc.initial)
        val line = top.coerceIn(0, value.text.length)
        // A caret that lost its place would pull the page back to the top.
        show(next, value = if (value.selection == TextRange.Zero) value.copy(selection = TextRange(line)) else value)
        anchor = line
    }

    private fun know(note: KnowledgeNote?) {
        card = note
        hasCard = note != null && review == null && task == null
    }

    private fun list(items: List<Item>?) {
        files = items.orEmpty()
        listed = items != null
    }

    private fun close() {
        writer.close()
        know(null)
    }

    /** An example of notes in a new private vault. */
    fun openExample() = enter(OPENING) { vaults.fill(Source.Example) }

    /** Null opens the demo. */
    fun openVault(id: String?) = enter(OPENING) { Vaults.Entered(vaults.open(id)) }

    fun importFrom(tree: Uri) {
        if (busy) return writer.later(Request.IMPORT) { importFrom(tree) }
        enter("Импорт отменён. Нужна папка основного тома с Markdown в UTF-8.") { vaults.fill(Source.Folder(tree)) }
    }

    fun createIn(tree: Uri, name: String, copy: Boolean) {
        if (busy) return writer.later(Request.FOLDER) { createIn(tree, name, copy) }
        enter(ENTERING) { vaults.createIn(tree, name, if (copy) storage as WorkingBrowser else null) }
    }

    fun openIn(tree: Uri) {
        if (busy) return writer.later(Request.FOLDER) { openIn(tree) }
        enter(ENTERING, found = true) { vaults.openIn(tree) }
    }

    private var controller: BoardController? = null
    internal var projectName by mutableStateOf<String?>(null)
        private set
    internal var task by mutableStateOf<TaskDetails?>(null)
        private set
    internal var creation by mutableStateOf<NewCard?>(null)
    var board by mutableStateOf<Backlog?>(null)

    /** The note that keeps the lists from loading. */
    var problem by mutableStateOf<String?>(null)
        private set
    /** The card was opened from its file in the notes and returns there. */
    private var cardFromNote = false
    private class Left(val text: TextFieldValue, val anchor: Int, val source: Boolean)
    private var left: Left? = null

    var section by mutableStateOf(Section.INBOX)
        private set
    private var lastProject: String? = null

    fun navigate(target: Section) {
        if (busy || controller == null) return
        if (target == Section.NOTES) browse(folder) else backlog(lastProject, target = target)
    }

    internal var thought by mutableStateOf<Thought?>(null)
    internal var review by mutableStateOf<ReviewEntry?>(null)
    internal var capturedId by mutableStateOf<String?>(null)
        private set

    fun startThought() {
        if (busy || selected != null || controller == null) return
        capturedId = null
        thought = Thought()
    }

    fun finishNotice(id: String, open: Boolean) {
        if (id != capturedId) return
        capturedId = null
        if (!open || busy || selected != null || thought != null) return
        val row = board?.inbox?.find { it.expected.noteId == id } ?: return
        section = Section.INBOX
        review = ReviewEntry(row, board?.project)
    }

    internal fun reviewEntry(row: InboxRow) {
        capturedId = null
        review = ReviewEntry(row, board?.project)
        message = ""
    }

    fun capture() {
        val form = thought ?: return
        val current = controller ?: return
        if (busy || !form.ready || form.checking) return
        val store = storage as? WorkingBrowser ?: return
        val command = form.command(store.identity)
        val attempt = form.copy(pending = command, attempts = form.attempts + 1)
        val project = lastProject
        val path = folder
        val refreshFiles = section == Section.NOTES
        perform("Запись не подтверждена", {
            val result = current.show(project, command)
            val listing = if (refreshFiles) runCatching { store.list(path) }.getOrNull() else null
            result to listing
        }, failed = {
            board = null
            thought = attempt.copy(failure = message)
        }) { (result, listing) ->
            if (refreshFiles) {
                list(listing)
                if (listing == null) message = "Не удалось обновить папку. Откройте «Заметки» ещё раз."
            }
            board = result.board
            if (form.confirmed(command, result.captured)) {
                thought = null
                capturedId = command.noteId
            } else {
                thought = attempt.copy(failure = result.message.ifBlank { "Запись не подтверждена" })
            }
        }
    }

    fun checkInbox() {
        val current = controller ?: return
        val form = thought ?: return
        val project = lastProject
        perform("Не удалось проверить Inbox", { current.show(project, null) }, failed = {
            thought = form.copy(failure = message)
        }) { result ->
            board = result.board
            thought = if (result.board != null) form.copy(checking = true)
                else form.copy(failure = result.message)
        }
    }

    fun openEntry() {
        val row = review?.row ?: return
        val store = storage ?: return
        perform("Не удалось открыть запись", { opened(store, store.open(row.expected.address.path)) }) { show(it) }
    }

    fun returnFromEntry(discard: Boolean = false) {
        if (selected == null) return
        val current = controller ?: return
        val project = review?.projectName
        perform("Не удалось обновить Inbox", { current.show(project, null) }, keep = !discard) { result ->
            close()
            board = result.board
            message = result.message
            review = review?.refreshed(result.board)
            val id = review?.row?.expected?.noteId
            if (result.board?.inbox?.none { it.expected.noteId == id } == true)
                message = "Запись больше не в Inbox. Проверьте файл."
        }
    }

    /** The notice reports an action that already finished. It stays visible after the reload. */
    fun backlog(
        project: String? = null, change: WorkflowCommand? = null, target: Section = section, notice: String = ""
    ) {
        val current = controller ?: return
        if (busy) return
        capturedId = null
        perform("Ошибка чтения задач", {
            // Notes always reloads the folder on entry, including after failed commands.
            current.show(project, change)
        }) {
            close()
            problem = it.problem?.path
            review = if (change is Triage && it.confirmed) null
                else review?.refreshed(it.board)
            section = target
            board = it.board
            lastProject = it.board?.project ?: project
            message = joined(notice, it.message)
        }
    }

    private fun joined(vararg parts: String) = parts.filter { it.isNotBlank() }.joinToString("\n")

    internal fun beginCreation(form: NewCard) {
        if (busy) return
        capturedId = null
        message = ""
        creation = form
    }

    internal fun projectBack() {
        if (busy) return
        if (creation == null && task != null && cardFromNote) return returnToNote()
        message = ""
        when {
            creation != null -> creation = null
            task != null -> task = null
            else -> projectName = null
        }
        if (creation == null && (board == null || projectName != null && board?.project != projectName)) {
            val name = projectName
            if (name != null) project(name) else navigate(Section.PROJECTS)
        }
    }

    internal fun project(
        name: String, taskId: String? = null, command: WorkflowCommand? = null, discard: Boolean = false,
        notice: String = ""
    ) {
        val current = controller ?: return
        val store = storage as? WorkingBrowser ?: return
        val previous = projectName
        capturedId = null
        perform("Не удалось обновить проект. Проверьте файлы и повторите чтение.", {
            current.loadProject(store, name, taskId, command)
        }, keep = !discard) { result ->
            close()
            board = result.board
            task = result.task
            message = joined(notice, result.error)
            if (creation != null && !result.confirmed) return@perform
            creation = null
            projectName = when {
                result.task != null -> result.task.note.project
                result.board == null -> previous ?: name
                result.board.project == name -> name
                else -> {
                    if (message.isEmpty()) message = "Проект больше не доступен."
                    null
                }
            }
            lastProject = projectName ?: board?.project
            if (task == null && cardFromNote) {
                cardFromNote = false
                section = Section.PROJECTS
            }
        }
    }

    /** From a task file in the notes to its card. The way back leads to the same file. */
    internal fun openCard() {
        val note = card ?: return
        val current = controller ?: return
        val store = storage as? WorkingBrowser ?: return
        if (review != null || task != null) return
        val place = Left(draft, anchor, selected?.source == true)
        perform("Карточка не открылась.", {
            current.loadProject(store, requireNotNull(note.project), note.version.noteId)
        }) { result ->
            val details = result.task
            if (details == null) {
                message = result.error.ifEmpty { "Карточка недоступна." }
                return@perform
            }
            close()
            left = place
            board = result.board
            task = details
            projectName = details.note.project
            lastProject = projectName
            cardFromNote = true
        }
    }

    private fun returnToNote() {
        val path = task?.note?.path ?: return
        val store = storage ?: return
        fun leaveCard() {
            resetProject()
            board = null
        }
        val place = left
        perform("Файл задачи не открылся. Проверьте его в списке.", { reopened(store, path, place?.source == true) },
            failed = ::leaveCard) {
            leaveCard()
            if (place == null) show(it) else show(it, place.text, place.anchor)
        }
    }

    internal fun openTaskFile() {
        if (cardFromNote) return returnToNote()
        val note = task?.note ?: return
        val store = storage ?: return
        perform("Карточка изменилась. Откройте её заново.", {
            opened(store, store.open(note.path).also { check(it.version == note.version) })
        }) { show(it) }
    }

    private fun resetProject() {
        task = null
        projectName = null
        creation = null
        cardFromNote = false
    }

    private fun enter(error: String, found: Boolean = false, before: Place? = null, find: () -> Vaults.Entered?) {
        // The list of vaults is worth showing even when the chosen one does not open.
        var known: Vaults.Known? = null
        fun list() = known?.let {
            ids = it.ids
            links = it.links
        }
        perform(error, {
            known = vaults.known()
            val entered = find() ?: return@perform null
            val next = entered.browser
            val items = next.list("")
            known = vaults.known()
            val nextController = (next as? WorkingBrowser)?.let { BoardController(it.vault.store) }
            val initial = nextController?.show(null, null)
            vaults.remember(next)
            val place = before?.takeIf { it.vault == (next as? WorkingBrowser)?.identity }
            OpenedVault(next, items, entered.report, nextController, initial, place?.let { visit(it, next, nextController) })
        }, failed = { list() }) { opened ->
            start = null
            list()
            if (opened != null) {
                resetProject()
                thought = null
                review = null
                bin = null
                capturedId = null
                controller = opened.controller
                storage = opened.browser
                show("", opened.files)
                val initial = opened.initial
                if (initial != null) section = Section.INBOX
                board = initial?.board
                lastProject = board?.project
                problem = initial?.problem?.path
                val path = (opened.browser as? WorkingBrowser)?.location?.path
                message = joined(opened.report, initial?.message.orEmpty(),
                    initial?.board?.takeIf { found }?.let { "Хранилище открыто: $path. ${it.summary}" }.orEmpty())
                opened.visit?.let(::restore)
            }
        }
    }

    private data class OpenedVault(
        val browser: Browser, val files: List<Item>, val report: String,
        val controller: BoardController?, val initial: BoardResult?, val visit: Visit?
    )

    private class Visit(val place: Place, val files: List<Item>?, val project: ProjectResult?, val note: Opened?)

    /** Called on the worker. A screen that is gone by now is left out. */
    private fun visit(place: Place, store: Browser, controller: BoardController?): Visit {
        val working = store as? WorkingBrowser
        return Visit(place, runCatching { store.list(place.folder) }.getOrNull(),
            if (place.project == null || working == null) null
            else controller?.loadProject(working, place.project, place.task),
            place.note?.let { path ->
                runCatching {
                    reopened(store, path, place.source)
                }.getOrNull()
            })
    }

    private fun restore(visit: Visit) {
        val place = visit.place
        if (controller != null) section = place.section
        if (visit.files != null) {
            folder = place.folder
            list(visit.files)
        }
        val project = visit.project
        if (project?.board != null && project.board.project == place.project) {
            board = project.board
            projectName = place.project
            lastProject = projectName
            task = project.task
            cardFromNote = place.taskFromNote && task != null
            message = project.error
        }
        val row = place.review?.let { id -> board?.inbox?.find { it.expected.noteId == id } }
        if (row != null) review = ReviewEntry(row, board?.project)
        // Without its card or entry the file would lead back to the wrong place.
        val note = visit.note?.takeIf { (place.task == null || task != null) && (place.review == null || row != null) }
        if (note != null) {
            val text = note.doc.initial
            show(note, value = TextFieldValue(text,
                TextRange(place.start.coerceIn(0, text.length), place.end.coerceIn(0, text.length))))
            anchor = place.anchor.coerceIn(0, text.length)
        }
    }

    // Stays the answer until a vault is open. The process may end again before that.
    private var start: Place? = start

    val place get() = start ?: Place((storage as? WorkingBrowser)?.identity, section, folder, projectName,
        task?.note?.version?.noteId, cardFromNote, review?.row?.expected?.noteId, selected?.id?.path,
        selected?.source == true, draft.selection.start, draft.selection.end, anchor)

    fun export(tree: Uri) {
        if (busy) return writer.later(Request.EXPORT) { export(tree) }
        val store = storage as? WorkingBrowser
        if (store == null) {
            message = "Экспорт не начат. Откройте рабочее хранилище и повторите."
            return
        }
        perform("Ошибка экспорта. Проверьте доступ и выберите пустую локальную папку.", { vaults.export(store, tree) }) {
            message = if (it.isEmpty()) "Экспорт завершён" else "Экспорт завершён не полностью или с заменами. $it"
        }
    }

    fun createNote() {
        if (busy || storage !is WorkingBrowser) return
        capturedId = null
        message = ""
        pathForm = PathForm.create(folder, files)
    }

    fun moveNote() {
        val doc = selected ?: return
        if (busy || doc.version == null || status.phase != Phase.SAVED) return
        message = ""
        pathForm = PathForm.move(doc.id)
    }

    /** Called on the worker. Keeps the view with or without the header. */
    private fun reopened(store: Browser, path: String, source: Boolean) = opened(store,
        if (source && store is WorkingBrowser) requireNotNull(store.notes.readSource(path).checked().document)
        else store.open(path))

    fun submitPath() {
        val store = storage as? WorkingBrowser ?: return
        val form = pathForm ?: return
        if (!form.ready(store.identity)) return
        val note = selected.takeIf { form.moving }
        val moved = if (form.moving) note?.version ?: return else null
        val source = note?.source == true
        val value = draft
        val top = anchor
        perform((if (form.moving) "Перенос не подтверждён." else "Создание не подтверждено.") +
            " Проверьте список файлов перед повтором.", {
            val result = if (moved == null) store.notes.create(form.path, "") else store.notes.rename(moved, form.path)
            // A known reason belongs to the field. Everything else leaves the outcome open.
            val problem = result.problem
            when {
                result.status == Status.OK && note == null -> opened(store, requireNotNull(result.checked().document)) to null
                result.status == Status.OK -> reopened(store, form.path, source) to null
                problem == null -> error(result.status)
                else -> {
                    // No other path helps when the note itself was changed outside. Its editor shows the choices.
                    val current = note?.let { reopened(store, it.id.path, source) }
                    if (current?.doc?.conflict == true) current to null else null to problem
                }
            }
        }, failed = {
            // A draft that cannot be written is resolved in the editor.
            pathForm = if (status.leaving) null else form.copy(error = message)
            message = ""
        }) { (next, problem) ->
            when {
                next == null -> pathForm = form.copy(error = "${problem?.text}. Измените путь.")
                note == null -> show(next)
                else -> show(next, value, top)
            }
        }
    }

    /** Switch between the text alone and the whole file with its header. */
    fun toggleSource() {
        val store = storage as? WorkingBrowser ?: return
        val doc = selected ?: return
        val value = draft
        val top = anchor
        perform("Не удалось открыть заметку заново.", {
            val result = if (doc.source) store.notes.read(doc.id.path) else store.notes.readSource(doc.id.path)
            opened(store, requireNotNull(result.checked().document))
        }) {
            show(it, value = value.withText(it.doc.initial))
            // From the very top the header itself should come into view.
            anchor = if (top == 0) 0 else TextFieldValue(value.text, TextRange(top)).withText(it.doc.initial).selection.start
        }
    }

    private fun settle(copy: Boolean = false, action: (Document, String) -> Outcome) {
        val store = storage ?: return
        writer.settle({ doc, value ->
            val result = action(doc, value)
            result to if (result.removed) Opened(doc, runCatching { store.list(doc.id.folder) }.getOrNull(), null)
                else opened(store, result.document)
        }, copy) { result, next ->
            when {
                result.removed && task != null -> {
                    close()
                    task = null
                    project(requireNotNull(projectName), notice = result.message)
                }
                result.removed && review != null -> {
                    close()
                    review = null
                    backlog(lastProject, notice = result.message)
                }
                result.removed -> show(next.doc.id.folder, next.items)
                result.success -> show(next)
            }
            message = result.message
        }
    }

    fun acceptDisk() = settle { doc, _ -> doc.acceptDisk() }
    fun saveCopy() = settle(copy = true) { doc, value -> doc.saveCopy(value) }

    fun discard() {
        task?.let { return project(requireNotNull(projectName), it.note.version.noteId, discard = true) }
        if (review != null) return returnFromEntry(discard = true)
        browse(folder, discard = true)
    }

    // Deletion. The core decides, the questions are asked before.

    internal var removing by mutableStateOf<Removing?>(null)
    internal var bin by mutableStateOf<Bin?>(null)
        private set
    internal var loss by mutableStateOf<VaultLoss?>(null)

    /** The question names what a deletion touches, so the lists are read first. */
    internal fun askDelete(version: Version?) {
        val current = controller ?: return
        if (version == null) return
        val project = projectName ?: lastProject
        perform("Не удалось проверить, что затронет удаление.", { current.show(project, null) }) { result ->
            val board = result.board
            val note = board?.note(version.noteId)
            when {
                board == null -> message = result.message
                note?.version != version -> message = "Файл изменился. Откройте его заново."
                else -> removing = Removing(version, note.heading, board.impact(version.noteId))
            }
        }
    }

    internal fun delete() {
        val form = removing ?: return
        val current = controller ?: return
        val store = storage as? WorkingBrowser ?: return
        val project = projectName ?: lastProject
        val path = folder
        capturedId = null
        perform("Удаление не подтверждено. Проверьте список и корзину.", {
            current.remove(project, Delete(form.version, form.target)) to runCatching { store.list(path) }.getOrNull()
        }, failed = { removing = null }) { (removed, items) ->
            removing = null
            val fresh = removed.result.board
            val name = projectName
            val details = task
            when {
                !removed.done && details != null && selected == null ->
                    return@perform project(requireNotNull(name), details.note.version.noteId, notice = removed.message)
                !removed.done -> {
                    review = review?.refreshed(fresh)
                    if (section != Section.NOTES || name != null) board = fresh
                }
                review != null -> {
                    close()
                    review = null
                    board = fresh
                }
                name != null && !cardFromNote -> {
                    close()
                    val left = details != null && fresh?.project == name
                    resetProject()
                    if (left) projectName = name
                    board = fresh
                    lastProject = fresh?.project
                }
                else -> {
                    resetProject()
                    show(path, items)
                }
            }
            message = removed.message
        }
    }

    internal fun openTrash() {
        val current = controller ?: return
        perform("Корзина не прочитана.", { current.trash() }) {
            bin = Bin(it.items)
            if (it.items == null) message = "Корзина не прочитана. Проверьте доступ к хранилищу."
        }
    }

    internal fun closeTrash() {
        if (busy) return
        bin = null
        message = ""
    }

    internal fun restore(item: Trashed) = change(Restore(item.version))
    internal fun purge(item: Trashed) = change(Purge(item.version))

    private fun change(command: Removal) {
        val current = controller ?: return
        val store = storage ?: return
        val project = lastProject
        val path = folder
        perform("Действие не подтверждено. Откройте корзину заново.", {
            val result = current.remove(project, command)
            Triple(result, current.trash(), runCatching { store.list(path) }.getOrNull())
        }) { (result, trash, items) ->
            bin = Bin(trash.items)
            list(items)
            message = result.message
        }
    }

    internal fun askVaultRemoval(id: String) {
        val link = links[id]
        val open = id == (storage as? WorkingBrowser)?.identity
        // The draft of the open note is written before anything is counted.
        perform("Не удалось проверить хранилище.", { vaults.loss(id, link, open) }) { loss = it }
    }

    internal fun removeVault() {
        val form = loss ?: return
        perform("Не удалось убрать хранилище. Повторите.", { vaults.remove(form.id, form.link) },
            failed = { loss = null }) {
            loss = null
            ids = it.ids
            links = it.links
            if (form.open) leaveVault()
            message = if (form.link == null) "Хранилище удалено"
                else "Хранилище отключено. Файлы остались в папке «${form.link.path}»."
        }
    }

    private fun leaveVault() {
        resetProject()
        thought = null
        review = null
        capturedId = null
        controller = null
        storage = null
        lastProject = null
        problem = null
        show("", emptyList())
        section = Section.INBOX
    }

    private fun show(path: String, items: List<Item>?) {
        section = Section.NOTES
        board = null
        close()
        folder = path
        list(items)
    }

    /** Leave the editor for the place it was opened from. */
    fun closeNote() {
        val note = selected ?: return
        val details = task
        when {
            details != null -> project(requireNotNull(projectName), details.note.version.noteId)
            review != null -> returnFromEntry()
            else -> browse(note.id.folder)
        }
    }

    fun browse(path: String, discard: Boolean = false) {
        capturedId = null
        val store = storage ?: return
        val note = selected
        val from = folder
        perform("Папка недоступна. Повторите выбор.", {
            // An unreadable list must not lock the editor, its draft is written already.
            if (note == null) store.list(path) else runCatching { store.list(path) }.getOrNull()
        }, keep = !discard) {
            origin = when {
                note != null -> note.id.name
                from.isNotEmpty() && Paths.parent(from) == path -> from.substringAfterLast('/')
                else -> null
            }
            show(path, it)
            if (it == null) message = "Папка не читается. Повторите чтение."
        }
    }

    /** The list has given the focus back. From now on it stays where the user scrolls it. */
    fun returned() {
        origin = null
    }

    fun open(item: Item) {
        val path = Paths.child(folder, item.name)
        if (item.directory) browse(path) else open(path)
    }

    fun open(path: String) {
        val store = storage ?: return
        if (path == selected?.id?.path) return
        capturedId = null
        perform("Заметка не открылась. Проверьте доступ, UTF-8 и черновик. Имя до 120 байт.",
            { opened(store, store.open(path)) }) { show(it) }
    }

    fun edit(session: Int, value: TextFieldValue) {
        if (session == opened) writer.type(value)
    }

    fun retryDraft() = writer.retry()

    fun save() {
        val store = storage ?: return
        val doc = selected ?: return
        writer.save({ outcome ->
            val next = outcome.document
            // A demo conflict continues in a copy, which the list does not show yet.
            val items = if (next.id == doc.id) null else runCatching { store.list(next.id.folder) }.getOrNull()
            Opened(next, items, next.describe()?.takeIf { it.isCard })
        }) { outcome, result ->
            know(result.card)
            if (result.doc.id != doc.id) {
                message = outcome.message
                if (result.items != null) list(result.items)
            }
        }
    }

    init {
        enter("Последнее хранилище не открылось. Выберите другое.", before = start) { vaults.last()?.let { Vaults.Entered(it) } }
    }

    private companion object {
        const val OPENING = "Не удалось открыть хранилище."
        const val ENTERING = "Хранилище не открыто. Проверьте доступ к папке и свободное место."
    }
}

@Composable
private fun VaultScreen(editor: Editor) {
    val doc = editor.selected
    val enabled = !editor.busy
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        if (it != null) editor.importFrom(it) else editor.message = "Выбор отменён"
    }
    val exportPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        if (it != null) editor.export(it)
    }
    var newVault by rememberSaveable { mutableStateOf<String?>(null) }
    var copying by rememberSaveable { mutableStateOf(false) }
    val placePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        val name = newVault
        if (it != null && name != null) {
            newVault = null
            editor.createIn(it, name.trim(), copying)
        } // Without a place the name stays in the form.
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        if (it != null) editor.openIn(it)
    }
    val actions = VaultActions(
        create = { copy ->
            copying = copy
            newVault = DEFAULT_VAULT
        },
        open = { folderPicker.launch(DOCUMENTS) }, import = { picker.launch(null) }, export = { exportPicker.launch(null) }
    )
    editor.removing?.let { RemovalDialog(editor, it) }
    editor.loss?.let { VaultLossDialog(editor, it) { actions.create(true) } }
    val managed = editor.storage is WorkingBrowser
    val target = backTarget(editor.section, managed, editor.folder, doc != null)
    BackHandler(target != BackTarget.Exit || editor.busy) {
        when {
            !enabled -> Unit
            doc != null -> editor.closeNote()
            target is BackTarget.Folder -> editor.browse(target.path)
            target == BackTarget.Inbox -> editor.navigate(Section.INBOX)
        }
    }
    val lists = key((editor.storage as? WorkingBrowser)?.identity) { rememberSaveableStateHolder() }
    val back = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    var pressed by remember { mutableStateOf(false) }
    // Otherwise a text field takes the first Back to drop its selection or focus. Escape never leaves the app.
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().onPreviewKeyEvent {
        if (it.key != Key.Back && (it.key != Key.Escape || back?.hasEnabledCallbacks() != true)) return@onPreviewKeyEvent false
        // A release alone belongs to a menu or dialog that has just closed.
        val released = pressed && it.type == KeyEventType.KeyUp && !it.nativeKeyEvent.isCanceled
        pressed = it.type == KeyEventType.KeyDown
        if (released) back?.onBackPressed()
        true
    }) {
        if (!enabled && !editor.saving) LinearProgressIndicator(Modifier.fillMaxWidth())
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val thought = editor.thought
            val form = editor.pathForm
            val entry = editor.review
            val project = editor.projectName != null || editor.creation != null
            // The keyboard must not switch the layout, so the height is that of the window.
            val tall = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } >= 480.dp
            val panes = tall && maxWidth >= 840.dp && editor.section == Section.NOTES && entry == null && !project
            val name = newVault
            val bin = editor.bin
            when {
                name != null -> NewVaultScreen(name, copying, editor.busy, { newVault = it }, { newVault = null }) {
                    placePicker.launch(DOCUMENTS)
                }
                bin != null -> TrashScreen(editor, bin)
                thought != null -> CaptureScreen(editor, thought)
                form != null -> PathScreen(editor, form)
                doc != null && !panes -> NoteEditor(editor, doc)
                entry != null -> ReviewScreen(editor, entry)
                project -> ProjectScreen(editor, lists)
                else -> VaultHome(editor, lists, panes, actions)
            }
        }
    }
}
