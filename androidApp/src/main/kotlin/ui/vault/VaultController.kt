package com.ifyou.axonory.ui.vault

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.ifyou.axonory.files.Browser
import com.ifyou.axonory.files.FolderLink
import com.ifyou.axonory.files.Source
import com.ifyou.axonory.files.VaultLoss
import com.ifyou.axonory.files.Vaults
import com.ifyou.axonory.files.WorkingBrowser
import com.ifyou.axonory.texts.*
import com.ifyou.axonory.ui.Checker
import com.ifyou.axonory.ui.Place
import com.ifyou.axonory.ui.Request
import com.ifyou.axonory.ui.Section
import com.ifyou.axonory.ui.Session
import com.ifyou.axonory.ui.inbox.InboxController
import com.ifyou.axonory.ui.inbox.ReviewEntry
import com.ifyou.axonory.ui.joined
import com.ifyou.axonory.ui.notes.NoteController
import com.ifyou.axonory.ui.notes.OpenNote
import com.ifyou.axonory.ui.projects.ProjectController
import com.ifyou.axonory.ui.projects.ProjectResult
import com.ifyou.axonory.ui.projects.loadProject
import com.ifyou.axonory.ui.trash.TrashController
import com.ifyou.axonory.vault.Item
import com.ifyou.axonory.views.*

/** The choice of a vault and the place that a new process returns to. */
internal class VaultController(
    private val session: Session, private val notes: NoteController, private val inbox: InboxController,
    private val projects: ProjectController, private val trash: TrashController, private val checker: Checker, private val device: Vaults, start: Place?
) {
    private val writer = session.writer

    /** Private vaults by UUID. */
    var ids by mutableStateOf(emptyList<String>())
        private set
    /** Vaults in folders of the user by UUID. Only the way to a folder is kept here, everything else lies in it. */
    var links by mutableStateOf(emptyMap<String, FolderLink>())
        private set
    var loss by mutableStateOf<VaultLoss?>(null)

    // Stays the answer until a vault is open. The process may end again before that.
    private var start: Place? = start

    /** An example of notes in a new private vault. */
    fun openExample() = enter(OPENING) { device.fill(Source.Example) }

    /** Null opens the demo. */
    fun open(id: String?) = enter(OPENING) { Vaults.Entered(device.open(id)) }

    fun importFrom(tree: Uri) {
        if (writer.busy) return writer.later(Request.IMPORT) { importFrom(tree) }
        enter("Импорт отменён. Нужна папка основного тома с Markdown в UTF-8.") { device.fill(Source.Folder(tree)) }
    }

    fun createIn(tree: Uri, name: String, copy: Boolean) {
        if (writer.busy) return writer.later(Request.FOLDER) { createIn(tree, name, copy) }
        // The process may have ended behind the picker, and the vault to copy did not open again.
        val source = session.own
        if (copy && source == null) {
            writer.message = "Копия не создана. Откройте рабочее хранилище и повторите."
            return
        }
        enter(ENTERING) { device.createIn(tree, name, source.takeIf { copy }) }
    }

    fun openIn(tree: Uri) {
        if (writer.busy) return writer.later(Request.FOLDER) { openIn(tree) }
        enter(ENTERING, found = true) { device.openIn(tree) }
    }

    private fun enter(error: String, found: Boolean = false, before: Place? = null, find: () -> Vaults.Entered?) {
        // The list of vaults is worth showing even when the chosen one does not open.
        var known: Vaults.Known? = null
        fun list() = known?.let {
            ids = it.ids
            links = it.links
        }
        writer.perform(error, {
            known = device.known()
            val entered = find() ?: return@perform null
            val next = entered.browser
            val items = next.list("")
            known = device.known()
            val nextController = (next as? WorkingBrowser)?.let { BoardController(it.store) }
            val initial = nextController?.glance(null)
            device.remember(next)
            val place = before?.takeIf { it.vault == (next as? WorkingBrowser)?.identity }
            OpenedVault(next, items, entered.report, nextController, initial, place?.let { visit(it, next, nextController) })
        }, failed = { list() }) { opened ->
            start = null
            list()
            if (opened != null) {
                forget()
                session.enter(opened.browser, opened.controller)
                notes.showFolder("", opened.files)
                val initial = opened.initial
                if (initial != null) session.section = Section.INBOX
                session.board = initial?.board
                session.lastProject = session.board?.project
                session.problem = initial?.problem?.path
                val path = (opened.browser as? WorkingBrowser)?.location?.path
                val arrived = "Хранилище открыто: $path.".takeIf { found && initial != null }
                writer.message = joined(opened.report, initial?.message.orEmpty(),
                    arrived?.let { text -> initial?.board?.let { "$text ${it.summary}" } ?: text }.orEmpty())
                opened.visit?.let(::restore)
                if (initial?.pending == true) session.arrived = arrived
                if (initial != null) checker.follow(initial.pending)
            }
        }
    }

    private data class OpenedVault(
        val browser: Browser, val files: List<Item>, val report: String,
        val controller: BoardController?, val initial: BoardResult?, val visit: Visit?
    )

    private class Visit(val place: Place, val files: List<Item>?, val project: ProjectResult?, val note: OpenNote?)

    /** Called on the worker. A screen that is gone by now is left out. */
    private fun visit(place: Place, store: Browser, controller: BoardController?): Visit {
        val working = store as? WorkingBrowser
        return Visit(place, runCatching { store.list(place.folder) }.getOrNull(),
            if (place.project == null || working == null) null
            else controller?.loadProject(working, place.project, place.task),
            place.note?.let { path ->
                runCatching {
                    notes.reopened(store, path, place.source)
                }.getOrNull()
            })
    }

    private fun restore(visit: Visit) {
        val place = visit.place
        if (session.workflow != null) session.section = place.section
        if (visit.files != null) {
            session.folder = place.folder
            session.list(visit.files)
        }
        session.atNotes = place.atNotes
        session.loose = place.loose && session.workflow != null
        val project = visit.project
        if (project?.board != null && project.board.project == place.project) {
            session.board = project.board
            session.projectName = place.project
            session.lastProject = session.projectName
            session.task = project.task
            session.cardFromNote = place.taskFromNote && session.task != null
            writer.message = project.error
        }
        val row = place.review?.let { id -> session.board?.inbox?.find { it.expected.noteId == id } }
        if (row != null) session.review = ReviewEntry(row, session.board?.project)
        // Without its card or entry the file would lead back to the wrong place.
        val note = visit.note?.takeIf { (place.task == null || session.task != null) && (place.review == null || row != null) }
        if (note != null) {
            val text = note.doc.initial
            notes.show(note, value = TextFieldValue(text,
                TextRange(place.start.coerceIn(0, text.length), place.end.coerceIn(0, text.length))))
            notes.anchor = place.anchor.coerceIn(0, text.length)
        }
    }

    val place get() = start ?: Place(session.own?.identity, session.section, session.folder, session.projectName,
        session.task?.note?.version?.noteId, session.cardFromNote, session.review?.row?.expected?.noteId, writer.document?.id?.path,
        writer.document?.source == true, writer.draft.selection.start, writer.draft.selection.end, notes.anchor,
        session.loose, session.atNotes)

    fun export(tree: Uri) {
        if (writer.busy) return writer.later(Request.EXPORT) { export(tree) }
        val store = session.own
        if (store == null) {
            writer.message = "Экспорт не начат. Откройте рабочее хранилище и повторите."
            return
        }
        writer.perform("Ошибка экспорта. Проверьте доступ и выберите пустую локальную папку.", { device.export(store, tree) }) {
            writer.message = if (it.isEmpty()) "Экспорт завершён" else "Экспорт завершён не полностью или с заменами. $it"
        }
    }

    fun askRemoval(id: String) {
        val link = links[id]
        val open = id == session.own?.identity
        // The draft of the open note is written before anything is counted.
        writer.perform("Не удалось проверить хранилище.", { device.loss(id, link, open) }) { loss = it }
    }

    fun remove() {
        val form = loss ?: return
        writer.perform("Не удалось убрать хранилище. Повторите.", { device.remove(form.id, form.link) },
            failed = { loss = null }) {
            loss = null
            ids = it.ids
            links = it.links
            if (form.open) leave()
            writer.message = if (form.link == null) "Хранилище удалено"
                else "Хранилище отключено. Файлы остались в папке «${form.link.path}»."
        }
    }

    /** Nothing that was begun in one vault may go on in the next. */
    private fun forget() {
        projects.reset()
        inbox.thought = null
        notes.pathForm = null
        trash.forget()
        checker.forget()
    }

    private fun leave() {
        forget()
        session.enter(null, null)
        session.lastProject = null
        session.problem = null
        notes.showFolder("", emptyList())
        session.section = Section.INBOX
    }

    init {
        enter("Последнее хранилище не открылось. Выберите другое.", before = start) { device.last()?.let { Vaults.Entered(it) } }
    }

    private companion object {
        const val OPENING = "Не удалось открыть хранилище."
        const val ENTERING = "Хранилище не открыто. Проверьте доступ к папке и свободное место."
    }
}
