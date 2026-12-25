package com.ifyou.axonory.ui.trash

import com.ifyou.axonory.presentation.Queue
import com.ifyou.axonory.presentation.Then
import com.ifyou.axonory.texts.STILL_READING
import com.ifyou.axonory.texts.message
import com.ifyou.axonory.trash.*
import com.ifyou.axonory.ui.Held
import com.ifyou.axonory.ui.Section
import com.ifyou.axonory.ui.Session
import com.ifyou.axonory.ui.WriterQueue
import com.ifyou.axonory.ui.notes.NoteController
import com.ifyou.axonory.ui.projects.ProjectController
import com.ifyou.axonory.vault.Item
import com.ifyou.axonory.views.Removed
import com.ifyou.axonory.workflow.Delete
import com.ifyou.axonory.workflow.Removal

internal typealias TrashHeld = Held<TrashIntent, TrashState, TrashLabel>

internal fun trashOf(session: Session, notes: NoteController, projects: ProjectController): TrashHeld {
    val writer = session.writer
    return Held(TrashStore(TrashWay(session, notes, projects))) {
        writer.message = when (it) {
            is TrashLabel.Read -> if (it.result.board != null) "" else if (it.result.pending) STILL_READING else it.result.message
            TrashLabel.Changed -> "Файл изменился. Откройте его заново."
            TrashLabel.Unread -> "Корзина не прочитана. Проверьте доступ к хранилищу."
            TrashLabel.Closed -> ""
        }
    }
}

/** Where the window goes when a note leaves the lists or comes back. */
private class TrashWay(
    private val session: Session, private val notes: NoteController, private val projects: ProjectController
) : TrashWindow, Queue by WriterQueue(session.writer) {
    private val writer = session.writer
    override val board get() = session.workflow
    override val project get() = session.project.name ?: session.lists.project

    override fun way(command: Removal, removing: Removing?): Way {
        val store = session.storage
        val path = session.folder.path
        if (command is Delete) session.sorting.quiet()
        return Way(project) { removed ->
            val items = runCatching { store?.list(path) }.getOrNull()
            Then {
                var told = false
                if (command is Delete) told = deleted(removed, removing, path, items) else {
                    session.folder.list(items)
                    if (session.section != Section.FILES) session.lists.show(removed.result.board)
                }
                if (!told) writer.message = removed.message
            }
        }
    }

    /** True when another step has taken the message along. */
    private fun deleted(removed: Removed, form: Removing?, path: String, items: List<Item>?): Boolean {
        val fresh = removed.result.board
        val name = session.project.name
        val details = session.project.task
        when {
            !removed.done && details != null && writer.document == null -> {
                projects.open(requireNotNull(name), details.note.version.noteId, notice = removed.message)
                return true
            }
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
                val left = form?.impact == null && fresh?.project == name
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
        return false
    }
}
