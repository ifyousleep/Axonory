package com.ifyou.axonory.ui.projects

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.TextFieldValue
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.texts.NOT_ASSIGNED
import com.ifyou.axonory.texts.STILL_READING
import com.ifyou.axonory.texts.assignedText
import com.ifyou.axonory.texts.message
import com.ifyou.axonory.ui.Section
import com.ifyou.axonory.ui.Session
import com.ifyou.axonory.ui.joined
import com.ifyou.axonory.ui.notes.NoteController
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.views.Backlog
import com.ifyou.axonory.views.BoardController
import com.ifyou.axonory.workflow.*

/** Projects and the cards of their tasks. */
internal class ProjectController(private val session: Session, private val notes: NoteController) {
    private val writer = session.writer
    val busy get() = writer.busy

    var creation by mutableStateOf<NewCard?>(null)

    /** A field that is going away may still report its text and must not bring the form back. */
    fun edit(form: NewCard, change: (NewCard) -> NewCard) {
        val now = creation ?: return
        if (!writer.busy && now.id == form.id) creation = change(now)
    }

    /** The note that a card was opened from. */
    private class Left(val text: TextFieldValue, val anchor: Int, val source: Boolean)
    private var left: Left? = null

    fun beginCreation(form: NewCard) {
        if (writer.busy) return
        session.sorting.quiet()
        writer.message = ""
        creation = form
    }

    fun open(
        name: String, taskId: String? = null, command: WorkflowCommand? = null, discard: Boolean = false,
        notice: String = "", noteId: String? = null, assign: Version? = null
    ) {
        val current = session.workflow ?: return
        val store = session.own ?: return
        val previous = session.project.name
        val waiting = assign ?: creation?.assign?.takeIf { command is CreateProject }
        session.sorting.quiet()
        writer.perform("Не удалось обновить проект. Проверьте файлы и повторите чтение.", {
            val loaded = current.loadProject(store, name, taskId, command)
            // A new project was asked for by a note that wants to be in it.
            val result = if (waiting == null || !loaded.confirmed) loaded else {
                val (done, board) = loaded.board?.destination?.let { current.give(name, waiting, name, it) } ?: (false to loaded.board)
                ProjectResult(board, null, if (done) assignedText(name) else "Проект создан. $NOT_ASSIGNED", true)
            }
            val id = noteId ?: (command as? CreateNote)?.noteId
            result to id?.takeIf { result.confirmed }?.let { wanted ->
                runCatching { notes.read(store, store.open(requireNotNull(result.board?.note(wanted)).path)) }
            }
        }, keep = !discard) { (result, read) ->
            // A refused form stays above the note it was opened from.
            if (creation == null || result.confirmed) {
                session.returnTo(writer.document?.version?.noteId)
                notes.close()
            }
            session.lists.show(result.board)
            session.project.show(result.task)
            writer.message = joined(notice, result.error)
            session.follow(result.pending)
            if (creation != null && !result.confirmed) return@perform
            creation = null
            session.project.open(when {
                result.task != null -> result.task.note.project
                result.board == null -> previous ?: name
                result.board.project == name -> name
                else -> {
                    if (writer.message.isEmpty()) writer.message = "Проект больше не доступен."
                    null
                }
            })
            session.lists.show(result.board, session.project.name ?: result.board?.project)
            if (read != null || waiting != null) session.project.prefer(name, notes = true)
            read?.onFailure { writer.message = "Заметка не открылась. Проверьте её в списке." }
                ?.onSuccess { if (session.project.name != null) notes.show(it) }
            if (session.project.name != null && !session.project.cardFromNote) session.turn(Section.PROJECTS)
            if (session.project.task == null && session.project.cardFromNote) {
                session.project.forgetNote()
                session.turn(Section.PROJECTS)
            }
        }
    }

    /** From a task file in the notes to its card. The way back leads to the same file. */
    fun openCard() {
        val note = notes.card ?: return
        val current = session.workflow ?: return
        val store = session.own ?: return
        if (session.sorting.review != null || session.project.task != null) return
        val place = Left(writer.draft, notes.anchor, writer.document?.source == true)
        writer.perform("Карточка не открылась.", {
            current.loadProject(store, requireNotNull(note.project), note.version.noteId)
        }) { result ->
            val details = result.task
            if (details == null) {
                writer.message = result.error.ifEmpty { "Карточка недоступна." }
                return@perform
            }
            notes.close()
            left = place
            session.lists.show(result.board, details.note.project)
            session.project.openCard(details, fromNote = true)
        }
    }

    fun returnToNote() {
        val path = session.project.task?.note?.path ?: return
        val store = session.storage ?: return
        fun leaveCard() {
            reset()
            session.lists.show(null)
        }
        val place = left
        writer.perform("Файл задачи не открылся. Проверьте его в списке.", { notes.reopened(store, path, place?.source == true) },
            failed = ::leaveCard) {
            leaveCard()
            if (place == null) notes.show(it) else notes.show(it, place.text, place.anchor)
        }
    }

    fun openTaskFile() {
        if (session.project.cardFromNote) return returnToNote()
        val note = session.project.task?.note ?: return
        val store = session.storage ?: return
        writer.perform("Карточка изменилась. Откройте её заново.", {
            notes.read(store, store.open(note.path).also { check(it.version == note.version) })
        }) { notes.show(it) }
    }

    /** The question which project a note belongs to. */
    class Asking(val note: KnowledgeNote, val choices: List<ProjectChoice>, val board: Backlog)
    var asking by mutableStateOf<Asking?>(null)

    /** From the open note or from the list without projects. The choices are read first. */
    fun askProject(version: Version?) {
        val current = session.workflow ?: return
        if (version == null) return
        val scope = session.project.name ?: session.lists.project
        session.sorting.quiet()
        writer.perform("Не удалось прочитать проекты.", { current.glance(scope) }) { result ->
            val board = result.board
            val note = board?.note(version.noteId)
            when {
                board == null -> writer.message = if (result.pending) STILL_READING else result.message
                note?.version != version || !note.assignable -> writer.message = "Файл изменился. Откройте его заново."
                else -> asking = Asking(note, board.choices(), board)
            }
        }
    }

    /** A refusal only means that nothing was confirmed. The next reading may show that the file was written after all. */
    private fun BoardController.give(scope: String?, note: Version, name: String, target: Version): Pair<Boolean, Backlog?> {
        val result = show(scope, AssignProject(note, target))
        val board = result.board ?: show(scope, null).board
        return (result.confirmed || board?.note(note.noteId)?.project == name) to board
    }

    /** Only the property changes. The note stays open and its list stays the one it was opened from. */
    fun assign(target: ProjectChoice) {
        val note = asking?.note ?: return
        val current = session.workflow ?: return
        val store = session.own ?: return
        val scope = session.project.name ?: session.lists.project
        val doc = writer.document
        val text = writer.draft
        val top = notes.anchor
        val folder = session.folder.path
        asking = null
        writer.perform("Проект не подтверждён. Проверьте файл перед повтором.", {
            val (given, board) = current.give(scope, note.version, target.name, target.description)
            Triple(given, board, doc?.let { open -> runCatching { notes.reopened(store, open.id.path, open.source) }.getOrNull() }) to
                runCatching { store.list(folder) }.getOrNull()
        }) { (outcome, items) ->
            val (done, board, next) = outcome
            if (session.section == Section.FILES) session.folder.list(items) else session.lists.show(board)
            if (next != null) notes.show(next, text, top)
            writer.message = if (done) assignedText(target.name) else NOT_ASSIGNED
        }
    }

    fun assignToNew() {
        val form = asking ?: return
        asking = null
        session.lists.show(form.board)
        beginCreation(NewCard(assign = form.note.version))
    }

    /** Which of its two lists a project opens at. */
    fun prefer(name: String, notes: Boolean) = session.project.prefer(name, notes)

    fun reset() {
        session.project.close()
        creation = null
        asking = null
    }
}
