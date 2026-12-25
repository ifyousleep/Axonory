package com.ifyou.axonory.ui.notes

import androidx.compose.runtime.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.ifyou.axonory.files.Browser
import com.ifyou.axonory.files.WorkingBrowser
import com.ifyou.axonory.files.checked
import com.ifyou.axonory.forms.CardRules
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.notes.*
import com.ifyou.axonory.texts.displayTitle
import com.ifyou.axonory.texts.fileTitle
import com.ifyou.axonory.texts.message
import com.ifyou.axonory.texts.text
import com.ifyou.axonory.ui.Section
import com.ifyou.axonory.ui.Session
import com.ifyou.axonory.ui.projects.isCard
import com.ifyou.axonory.vault.*

/** A note that was just read. Null items mean that its folder could not be listed. */
internal class OpenNote(val doc: Document, val items: List<Item>?, val note: KnowledgeNote?)

/** The note editor: the open note, its text field and the form for a path. */
internal class NoteController(private val session: Session) {
    private val writer = session.writer
    val document get() = writer.document
    val draft get() = writer.draft
    val status get() = writer.status
    val saving get() = writer.saving

    /** The first visible character. It survives a new width, unlike an offset in pixels. */
    var anchor = 0
    var typing = false
    /** Identity of the text field. A save keeps it, together with the cursor and focus. */
    var opened by mutableIntStateOf(0)
        private set
    /** Set when the open file is a task that has a card. */
    var hasCard by mutableStateOf(false)
        private set
    /** Set when the project of the open note can be chosen. */
    var assignable by mutableStateOf(false)
        private set
    var card: KnowledgeNote? = null
        private set
    /** The saved note behind the text. Null when it cannot be described. */
    private var known by mutableStateOf<KnowledgeNote?>(null)
    val title get() = known?.displayTitle ?: fileTitle(document?.id?.name.orEmpty())
    var pathForm by mutableStateOf<PathForm?>(null)

    /** Called on the worker. The folder is read again, because the note may be new or moved. */
    fun read(store: Browser, doc: Document) =
        OpenNote(doc, runCatching { store.list(doc.id.folder) }.getOrNull(), doc.describe())

    /** Called on the worker. Keeps the view with or without the header. */
    fun reopened(store: Browser, path: String, source: Boolean) = read(store,
        if (source && store is WorkingBrowser) requireNotNull(store.notes.readSource(path).checked().document)
        else store.open(path))

    fun show(next: OpenNote, notice: String = "", value: TextFieldValue = TextFieldValue(next.doc.initial)) {
        val doc = next.doc
        writer.open(doc, value)
        know(next.note)
        // A managed note reports recovery and conflicts through its status.
        writer.message = notice.ifEmpty { if (doc.version == null) doc.notice?.text.orEmpty() else "" }
        anchor = 0
        typing = false
        pathForm = null
        opened++
        if (!session.inside) {
            session.turn(Section.FILES)
            session.folder.open(doc.id.folder, next.items)
        }
    }

    /** The same note again, at the place where it was left. */
    fun show(next: OpenNote, before: TextFieldValue, top: Int) {
        val value = before.withText(next.doc.initial)
        val line = top.coerceIn(0, value.text.length)
        // A caret that lost its place would pull the page back to the top.
        show(next, value = if (value.selection == TextRange.Zero) value.copy(selection = TextRange(line)) else value)
        anchor = line
    }

    fun showFolder(path: String, items: List<Item>?) {
        session.turn(Section.FILES)
        session.lists.show(null)
        close()
        session.folder.reveal(null)
        session.folder.open(path, items)
    }

    private fun know(note: KnowledgeNote?) {
        known = note
        card = note?.takeIf { it.isCard }
        assignable = note?.assignable == true && writer.document?.version != null
        hasCard = card != null && session.sorting.review == null && session.project.task == null
    }

    fun close() {
        writer.close()
        know(null)
    }

    fun open(path: String) {
        val store = session.storage ?: return
        if (path == writer.document?.id?.path) return
        session.sorting.quiet()
        writer.perform("Заметка не открылась. Проверьте доступ, UTF-8 и черновик. Имя до 120 байт.",
            { read(store, store.open(path)) }) { show(it) }
    }

    /** A field that is on its way out still reports, so it names its session. */
    fun edit(field: Int, value: TextFieldValue) {
        if (field == opened) writer.type(value)
    }

    fun retryDraft() = writer.retry()

    fun save() {
        val store = session.storage ?: return
        val doc = writer.document ?: return
        writer.save({ outcome ->
            val next = outcome.document
            // A demo conflict continues in a copy, which the list does not show yet.
            val items = if (next.id == doc.id) null else runCatching { store.list(next.id.folder) }.getOrNull()
            OpenNote(next, items, next.describe())
        }) { outcome, result ->
            know(result.note)
            if (result.doc.id != doc.id) {
                writer.message = outcome.message
                if (result.items != null) session.folder.list(result.items)
            }
        }
    }

    fun createNote() {
        if (writer.busy || session.own == null) return
        session.sorting.quiet()
        writer.message = ""
        pathForm = PathForm.create(session.folder.path, session.folder.files)
    }

    fun moveNote() {
        val doc = writer.document ?: return
        if (writer.busy || doc.version == null || writer.status.phase != Phase.SAVED) return
        writer.message = ""
        val note = known
        val name = note?.let { CardRules.filedName(it.displayTitle, it.project.takeIf { _ -> it.type == "task" }, it.version, session.lists.board) }
        pathForm = PathForm.move(doc.id, name ?: doc.id.name)
    }

    fun submitPath() {
        val store = session.own ?: return
        val form = pathForm ?: return
        if (!form.ready(store.identity)) return
        val note = writer.document.takeIf { form.moving }
        val moved = if (form.moving) note?.version ?: return else null
        val source = note?.source == true
        val value = writer.draft
        val top = anchor
        writer.perform((if (form.moving) "Новое имя не подтверждено." else "Создание не подтверждено.") +
            " Проверьте список файлов перед повтором.", {
            val result = if (moved == null) store.notes.create(form.path, "") else store.notes.rename(moved, form.path)
            // A known reason belongs to the field. Everything else leaves the outcome open.
            val problem = result.problem
            when {
                result.status == Status.OK && note == null -> read(store, requireNotNull(result.checked().document)) to null
                result.status == Status.OK -> reopened(store, form.path, source) to null
                problem == null -> error(result.status)
                else -> {
                    // No other path helps when the note itself was changed outside. Its editor shows the choices.
                    val current = note?.let { reopened(store, it.id.path, source) }
                    when {
                        current?.doc?.conflict == true -> current to null
                        current != null && current.doc.version != moved -> current to problem
                        else -> null to problem
                    }
                }
            }
        }, failed = {
            // A draft that cannot be written is resolved in the editor.
            pathForm = if (writer.status.leaving) null else form.copy(error = writer.message)
            writer.message = ""
        }) { (next, problem) ->
            when {
                next == null -> pathForm = form.copy(error = "${problem?.text}. Измените путь.")
                note == null -> show(next)
                // The new text was never on the screen, so nothing may be renamed or typed over it unseen.
                problem != null -> show(next, "Имя прежнее: файл изменён вне приложения. Проверьте текст и повторите переименование.")
                else -> show(next, value, top)
            }
        }
    }

    /** Switch between the text alone and the whole file with its header. */
    fun toggleSource() {
        val store = session.own ?: return
        val doc = writer.document ?: return
        val value = writer.draft
        val top = anchor
        writer.perform("Не удалось открыть заметку заново.", {
            val result = if (doc.source) store.notes.read(doc.id.path) else store.notes.readSource(doc.id.path)
            read(store, requireNotNull(result.checked().document))
        }) {
            show(it, value = value.withText(it.doc.initial))
            // From the very top the header itself should come into view.
            anchor = if (top == 0) 0 else TextFieldValue(value.text, TextRange(top)).withText(it.doc.initial).selection.start
        }
    }
}
