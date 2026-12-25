package com.ifyou.axonory.ui.forms

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.ifyou.axonory.forms.*
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.texts.UNTITLED
import com.ifyou.axonory.texts.message
import com.ifyou.axonory.texts.text
import com.ifyou.axonory.ui.Field
import com.ifyou.axonory.ui.Held
import com.ifyou.axonory.ui.Session
import com.ifyou.axonory.ui.inbox.InboxController
import com.ifyou.axonory.ui.projects.ProjectController
import com.ifyou.axonory.vault.Item
import com.ifyou.axonory.vault.Paths

/** The path of a new note that no file of the folder has yet. */
internal fun freePath(folder: String, files: List<Item>): String {
    val taken = files.map { it.name.lowercase() }.toSet()
    return Paths.child(folder, generateSequence(1) { it + 1 }.map { if (it == 1) "Новая заметка.md" else "Новая заметка $it.md" }
        .first { it.lowercase() !in taken })
}

/** A path whose name is selected, so that typing replaces it and keeps the folder and the extension. */
internal fun named(path: String) =
    TextFieldValue(path, TextRange(path.length - path.substringAfterLast('/').length, path.length - 3))

/** One form for a new task, project or note and for moving the open one. The core checks the folder and collisions. */
internal class FormController(private val session: Session, projects: ProjectController, inbox: InboxController) {
    private val writer = session.writer
    private val held = Held(FormStore(session.window, projects.store, inbox.store, UNTITLED)) { tell(it) }
    private val field = Field()
    val form get() = held.state.form
    /** The path of the form in its field. */
    val path get() = field.of(form?.name.orEmpty())

    /** What the form was refused with. Another path is another attempt. */
    private var refusedPath by mutableStateOf<String?>(null)
    val refused: String? get() {
        val refusal = held.state.refused ?: return null
        val form = form ?: return null
        if (form.plain && form.target != refusedPath) return null
        refusal.made?.let { return "Файл уже создан · ${it.path}. Повтор не нужен, откройте его." }
        refusal.file?.problem?.let { return "${it.text}. Измените путь." }
        val lists = refusal.lists ?: return refusal.words.ifEmpty { NOT_CREATED }
        return if (lists.board == null && !lists.pending || lists.refusal != null) lists.message else NOT_CREATED
    }

    fun propose(kind: FormKind, title: String = "", assign: String? = null) =
        held.send(FormIntent.Propose(kind, title, assign, custom = null))
    /** A file in the open folder. It gets its properties, if any, in the editor. */
    fun createNote() {
        held.send(FormIntent.Propose(FormKind.Note, "", null, custom = freePath(session.folder, session.files)))
        select()
    }
    /** The name may be only a proposal. Nothing is renamed until the user agrees. */
    fun move() {
        held.send(FormIntent.Move)
        select()
    }
    private fun select() {
        form?.let { field.put(named(it.name)) }
    }

    /** A field that is going away may still report its text. The store keeps a closed form closed. */
    fun edit(form: Form, change: (Form) -> Form) {
        val now = this.form ?: return
        if (!writer.busy && now.id == form.id) held.send(FormIntent.Edit(change(now)))
    }
    fun type(form: Form, value: TextFieldValue) {
        if (writer.busy || this.form?.id != form.id) return
        field.put(value)
        edit(form) { it.copy(custom = value.text) }
    }

    fun filling(form: Form) = Filling(session.state, form)
    fun submit() {
        form?.let { held.send(FormIntent.Submit(it)) }
    }
    /** Opens what an unconfirmed attempt has made after all. */
    fun open(note: KnowledgeNote) = held.send(FormIntent.Open(note))
    fun close() = held.send(FormIntent.Close)
    /** Another vault has folders of its own. */
    fun forget() = held.send(FormIntent.Forget)

    private fun tell(label: FormLabel) {
        when (label) {
            // A draft that cannot be written is resolved in the editor.
            FormLabel.Refused -> if (writer.status.leaving) close() else refusedPath = form?.target
            FormLabel.Unread -> writer.message = "Готово. Не удалось обновить список, повторите чтение."
            // The new text was never on the screen, so nothing may be renamed or typed over it unseen.
            FormLabel.Changed -> writer.message = "Имя прежнее: файл изменён вне приложения. Проверьте текст и повторите переименование."
            FormLabel.Unsettled, FormLabel.Created, FormLabel.Written, is FormLabel.Moving -> Unit
        }
    }

    private companion object {
        const val NOT_CREATED = "Создание не подтверждено. Проверьте имя, папку и список файлов перед повтором."
    }
}
