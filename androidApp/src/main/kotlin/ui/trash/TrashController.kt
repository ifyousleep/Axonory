package com.ifyou.axonory.ui.trash

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ifyou.axonory.texts.STILL_READING
import com.ifyou.axonory.texts.displayTitle
import com.ifyou.axonory.texts.message
import com.ifyou.axonory.ui.Section
import com.ifyou.axonory.ui.Session
import com.ifyou.axonory.ui.notes.NoteController
import com.ifyou.axonory.ui.projects.ProjectController
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.workflow.*

/** Deletion and the trash. The core decides, the questions are asked before. */
internal class TrashController(
    private val session: Session, private val notes: NoteController, private val projects: ProjectController
) {
    private val writer = session.writer
    val busy get() = writer.busy
    val message get() = writer.message

    var removing by mutableStateOf<Removing?>(null)
    var bin by mutableStateOf<Bin?>(null)
        private set

    /** The question names what a deletion touches, so the lists are read first. */
    fun ask(version: Version?) {
        val current = session.workflow ?: return
        if (version == null) return
        val project = session.project.name ?: session.lists.project
        writer.perform("Не удалось проверить, что затронет удаление.", { current.glance(project) }) { result ->
            val board = result.board
            val note = board?.note(version.noteId)
            when {
                board == null -> writer.message = if (result.pending) STILL_READING else result.message
                note?.version != version -> writer.message = "Файл изменился. Откройте его заново."
                else -> removing = Removing(version, note.displayTitle, board.impact(version.noteId))
            }
        }
    }

    fun delete() {
        val form = removing ?: return
        val current = session.workflow ?: return
        val store = session.own ?: return
        val project = session.project.name ?: session.lists.project
        val path = session.folder.path
        session.sorting.quiet()
        writer.perform("Удаление не подтверждено. Проверьте список и корзину.", {
            current.remove(project, Delete(form.version, form.target)) to runCatching { store.list(path) }.getOrNull()
        }, failed = { removing = null }) { (removed, items) ->
            removing = null
            val fresh = removed.result.board
            val name = session.project.name
            val details = session.project.task
            when {
                !removed.done && details != null && writer.document == null ->
                    return@perform projects.open(requireNotNull(name), details.note.version.noteId, notice = removed.message)
                !removed.done -> {
                    session.sorting.refresh(fresh)
                    if (session.section != Section.FILES || name != null) session.lists.show(fresh)
                }
                session.sorting.review != null -> {
                    notes.close()
                    session.sorting.open(null)
                    session.lists.show(fresh)
                }
                name != null && !session.project.cardFromNote -> {
                    notes.close()
                    // A deleted task or note leaves its project open, a deleted project does not.
                    val left = form.impact == null && fresh?.project == name
                    projects.reset()
                    if (left) session.project.open(name)
                    session.lists.show(fresh, fresh?.project)
                }
                session.project.loose -> {
                    notes.close()
                    session.lists.show(fresh)
                }
                else -> {
                    projects.reset()
                    notes.showFolder(path, items)
                }
            }
            writer.message = removed.message
        }
    }

    fun open() {
        val current = session.workflow ?: return
        writer.perform("Корзина не прочитана.", { current.trash() }) {
            bin = Bin(it.items)
            if (it.items == null) writer.message = "Корзина не прочитана. Проверьте доступ к хранилищу."
        }
    }

    /** Another vault has a trash of its own. */
    fun forget() {
        bin = null
        removing = null
    }

    fun close() {
        if (writer.busy) return
        bin = null
        writer.message = ""
    }

    fun restore(item: Trashed) = change(Restore(item.version))
    fun purge(item: Trashed) = change(Purge(item.version))

    private fun change(command: Removal) {
        val current = session.workflow ?: return
        val store = session.storage ?: return
        val project = session.lists.project
        val path = session.folder.path
        writer.perform("Действие не подтверждено. Откройте корзину заново.", {
            val result = current.remove(project, command)
            Triple(result, current.trash(), runCatching { store.list(path) }.getOrNull())
        }) { (result, trash, items) ->
            bin = Bin(trash.items)
            session.folder.list(items)
            if (session.section != Section.FILES) session.lists.show(result.result.board)
            writer.message = result.message
        }
    }
}
