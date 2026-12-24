package com.ifyou.axonory

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.TextFieldValue
import com.ifyou.axonory.workflow.WorkflowCommand

/** Projects and the cards of their tasks. */
internal class ProjectController(private val session: Session, private val notes: NoteController) {
    private val writer = session.writer

    var creation by mutableStateOf<NewCard?>(null)

    /** The note that a card was opened from. */
    private class Left(val text: TextFieldValue, val anchor: Int, val source: Boolean)
    private var left: Left? = null

    fun beginCreation(form: NewCard) {
        if (writer.busy) return
        session.capturedId = null
        writer.message = ""
        creation = form
    }

    fun open(
        name: String, taskId: String? = null, command: WorkflowCommand? = null, discard: Boolean = false,
        notice: String = ""
    ) {
        val current = session.workflow ?: return
        val store = session.own ?: return
        val previous = session.projectName
        session.capturedId = null
        writer.perform("Не удалось обновить проект. Проверьте файлы и повторите чтение.", {
            current.loadProject(store, name, taskId, command)
        }, keep = !discard) { result ->
            notes.close()
            session.board = result.board
            session.task = result.task
            writer.message = joined(notice, result.error)
            if (creation != null && !result.confirmed) return@perform
            creation = null
            session.projectName = when {
                result.task != null -> result.task.note.project
                result.board == null -> previous ?: name
                result.board.project == name -> name
                else -> {
                    if (writer.message.isEmpty()) writer.message = "Проект больше не доступен."
                    null
                }
            }
            session.lastProject = session.projectName ?: session.board?.project
            if (session.task == null && session.cardFromNote) {
                session.cardFromNote = false
                session.section = Section.PROJECTS
            }
        }
    }

    /** From a task file in the notes to its card. The way back leads to the same file. */
    fun openCard() {
        val note = notes.card ?: return
        val current = session.workflow ?: return
        val store = session.own ?: return
        if (session.review != null || session.task != null) return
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
            session.board = result.board
            session.task = details
            session.projectName = details.note.project
            session.lastProject = session.projectName
            session.cardFromNote = true
        }
    }

    fun returnToNote() {
        val path = session.task?.note?.path ?: return
        val store = session.storage ?: return
        fun leaveCard() {
            reset()
            session.board = null
        }
        val place = left
        writer.perform("Файл задачи не открылся. Проверьте его в списке.", { notes.reopened(store, path, place?.source == true) },
            failed = ::leaveCard) {
            leaveCard()
            if (place == null) notes.show(it) else notes.show(it, place.text, place.anchor)
        }
    }

    fun openTaskFile() {
        if (session.cardFromNote) return returnToNote()
        val note = session.task?.note ?: return
        val store = session.storage ?: return
        writer.perform("Карточка изменилась. Откройте её заново.", {
            notes.read(store, store.open(note.path).also { check(it.version == note.version) })
        }) { notes.show(it) }
    }

    fun reset() {
        session.task = null
        session.projectName = null
        creation = null
        session.cardFromNote = false
    }
}
