package com.ifyou.axonory.ui.forms

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.ifyou.axonory.AppStringResolver
import com.ifyou.axonory.forms.Filling
import com.ifyou.axonory.forms.Form
import com.ifyou.axonory.forms.FormIntent
import com.ifyou.axonory.forms.FormKind
import com.ifyou.axonory.forms.FormLabel
import com.ifyou.axonory.forms.FormStore
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.texts.UNTITLED
import com.ifyou.axonory.texts.folderCreatedText
import com.ifyou.axonory.texts.message
import com.ifyou.axonory.texts.text
import com.ifyou.axonory.ui.Session
import com.ifyou.axonory.ui.StoreHolder
import com.ifyou.axonory.ui.TextFieldHolder
import com.ifyou.axonory.ui.inbox.InboxController
import com.ifyou.axonory.ui.projects.ProjectController
import com.ifyou.axonory.vault.Item
import com.ifyou.axonory.vault.Paths

/** The path of a new note that no file of the folder has yet. */
internal fun freePath(folder: String, files: List<Item>, strings: AppStringResolver): String {
    val taken = files.map { it.name.lowercase() }.toSet()
    return Paths.child(
        folder,
        generateSequence(1) { it + 1 }.map { strings.newNoteFileName(it) }
            .first { it.lowercase() !in taken },
    )
}

/** A path whose name is selected, so that typing replaces it and keeps the folder and the extension. */
internal fun named(path: String) = TextFieldValue(path, TextRange(path.length - path.substringAfterLast('/').length, path.length - 3))

/** One form for a new task, project or note and for moving the open one. The core checks the folder and collisions. */
@Stable
internal class FormController(private val session: Session, projects: ProjectController, inbox: InboxController) {
    private val writer = session.writer
    private val held = StoreHolder(FormStore(session.window, projects.store, { inbox.store.state.receiver }, { UNTITLED })) { tell(it) }
    private val field = TextFieldHolder()
    val form get() = held.state.form

    /** The path of the form in its field. */
    val path get() = field.of(form?.name.orEmpty())

    /** What the form was refused with. Another path is another attempt. */
    private var refusedPath by mutableStateOf<String?>(null)
    val refused: String? get() {
        val refusal = held.state.refused ?: return null
        val form = form ?: return null
        if ((form.plain || form.kind == FormKind.Folder) && form.target != refusedPath) return null
        refusal.made?.let { return session.strings.formAlreadyCreated(it.path) }
        refusal.file?.problem?.let { return session.strings.formChangePath(it.text) }
        val lists = refusal.lists ?: return refusal.words.ifEmpty { session.strings.formNotCreated }
        return if ((lists.board == null && !lists.pending) || lists.refusal != null) lists.message else session.strings.formNotCreated
    }

    fun propose(kind: FormKind, title: String = "", assign: String? = null) =
        held.send(FormIntent.Propose(kind, title, assign, custom = null))

    /** A project for an entry of the Inbox, which stays open behind the form. */
    fun proposeProject(entry: String) =
        held.send(FormIntent.Propose(FormKind.Project, title = "", assign = null, custom = null, entry = entry))

    /** A file in the open folder. It gets its properties, if any, in the editor. */
    fun createNote() {
        held.send(FormIntent.Propose(FormKind.Note, "", null, custom = freePath(session.folder, session.files, session.strings)))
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

    /** Where a new folder may go: the root, every known folder, and the proposed one that is not made yet. */
    val parents get() = (held.state.folders.paths + listOfNotNull("", form?.folder)).distinct().sortedBy { it.lowercase() }
    fun filling(form: Form) = Filling(session.state, form)
    fun submit() {
        form?.let { held.send(FormIntent.Submit(it)) }
    }

    /** Opens what an unconfirmed attempt has made after all. */
    fun open(note: KnowledgeNote) = held.send(FormIntent.Open(note))
    fun close() = held.send(FormIntent.Close)

    /** The window is gone. */
    fun end() = held.close()

    private fun tell(label: FormLabel) {
        when (label) {
            // A draft that cannot be written is resolved in the editor.
            FormLabel.Refused -> if (writer.status.leaving) close() else refusedPath = form?.target

            // The open list may not show it, so the words tell where it is.
            is FormLabel.Founded -> writer.report(folderCreatedText(label.path))

            FormLabel.Unread -> writer.message = session.strings.doneUnread

            // The new text was never on the screen, so nothing may be renamed or typed over it unseen.
            FormLabel.Changed -> writer.message = session.strings.formNameUnchangedExternal

            FormLabel.Unsettled, FormLabel.Created, FormLabel.Written, is FormLabel.Moving -> Unit
        }
    }
}
