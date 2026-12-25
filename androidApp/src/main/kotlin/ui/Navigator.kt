package com.ifyou.axonory.ui

import com.ifyou.axonory.notes.*
import com.ifyou.axonory.texts.message
import com.ifyou.axonory.ui.inbox.Filed
import com.ifyou.axonory.ui.inbox.InboxController
import com.ifyou.axonory.ui.notes.NoteController
import com.ifyou.axonory.ui.notes.OpenNote
import com.ifyou.axonory.ui.projects.ProjectController
import com.ifyou.axonory.vault.*
import com.ifyou.axonory.workflow.*

/** The ways between the lists, the cards and the editor. */
internal class Navigator(
    private val session: Session, private val notes: NoteController, private val inbox: InboxController,
    private val projects: ProjectController
) {
    private val writer = session.writer

    fun navigate(target: Section) {
        if (writer.busy || session.workflow == null) return
        if (target == Section.FILES) browse(session.folder.path) else backlog(session.lists.project, target = target)
    }

    fun browse(path: String, discard: Boolean = false) {
        session.sorting.quiet()
        val store = session.storage ?: return
        val note = writer.document
        val from = session.folder.path
        writer.perform("Папка недоступна. Повторите выбор.", {
            // An unreadable list must not lock the editor, its draft is written already.
            if (note == null) store.list(path) else runCatching { store.list(path) }.getOrNull()
        }, keep = !discard) {
            session.returnTo(when {
                note != null -> note.id.name
                from.isNotEmpty() && Paths.parent(from) == path -> from.substringAfterLast('/')
                else -> null
            })
            notes.showFolder(path, it)
            if (it == null) writer.message = "Папка не читается. Повторите чтение."
        }
    }

    /** The list has given the focus back. From now on it stays where the user scrolls it. */
    fun returned() = session.returnTo(null)

    fun open(item: Item) {
        val path = Paths.child(session.folder.path, item.name)
        if (item.directory) browse(path) else notes.open(path)
    }

    /** The notice reports an action that already finished. It stays visible after the reload. */
    fun backlog(
        project: String? = null, change: WorkflowCommand? = null, target: Section = session.section, notice: String = ""
    ) {
        val current = session.workflow ?: return
        if (writer.busy) return
        session.sorting.quiet()
        writer.perform("Ошибка чтения задач", {
            if (change == null) current.glance(project) else current.show(project, change)
        }) {
            notes.close()
            session.lists.blame(it.problem?.path)
            if (change is Triage && it.confirmed) {
                session.sorting.filed(it.board?.note(change.expected.noteId)?.let { note ->
                    Filed(note.version.noteId, requireNotNull(note.project), note.type == "task")
                })
                session.sorting.open(null)
            } else session.sorting.refresh(it.board)
            session.turn(target)
            session.lists.show(it.board, it.board?.project ?: project)
            writer.message = joined(notice, it.message)
            session.follow(it.pending)
        }
    }

    /** Notes that belong to no project. */
    fun openLoose(discard: Boolean = false, notice: String = "") {
        val current = session.workflow ?: return
        session.sorting.quiet()
        writer.perform("Список не прочитан. Повторите.", { current.glance(session.lists.project) }, keep = !discard) {
            session.returnTo(writer.document?.version?.noteId)
            notes.close()
            projects.reset()
            session.project.openLoose()
            session.turn(Section.PROJECTS)
            session.lists.show(it.board)
            session.lists.blame(it.problem?.path)
            writer.message = joined(notice, it.message)
            session.follow(it.pending)
        }
    }

    /** From any card or list to the row of its file. */
    fun reveal(path: String) {
        val store = session.storage ?: return
        val folder = Paths.parent(path)
        session.sorting.quiet()
        writer.perform("Папка недоступна. Повторите выбор.", { store.list(folder) }) {
            projects.reset()
            session.sorting.open(null)
            notes.showFolder(folder, it)
            val name = path.substringAfterLast('/')
            session.folder.reveal(name)
            session.returnTo(name)
        }
    }

    /** The notice about a sorted entry leads to what it has become. */
    fun finishFiled(filed: Filed, open: Boolean) {
        if (filed !== session.sorting.filed) return
        session.sorting.filed(null)
        if (!open || writer.busy || writer.document != null) return
        projects.open(filed.project, filed.id.takeIf { filed.task }, noteId = filed.id.takeIf { !filed.task })
    }

    fun projectBack() {
        if (writer.busy) return
        if (projects.creation == null && session.project.task != null && session.project.cardFromNote) return projects.returnToNote()
        writer.message = ""
        if (projects.creation != null) projects.creation = null else session.project.back()
        // The form was opened over a note, which is still there.
        if (writer.document != null) return
        val name = session.project.name
        if (projects.creation == null && (session.lists.board == null || name != null && session.lists.board?.project != name)) {
            when {
                name != null -> projects.open(name)
                session.project.loose -> openLoose()
                else -> navigate(Section.PROJECTS)
            }
        }
    }

    /** Leave the editor for the place it was opened from. */
    fun closeNote() {
        val note = writer.document ?: return
        val details = session.project.task
        when {
            details != null -> projects.open(requireNotNull(session.project.name), details.note.version.noteId)
            session.sorting.review != null -> inbox.returnFromEntry()
            session.project.name != null -> projects.open(requireNotNull(session.project.name))
            session.project.loose -> openLoose()
            else -> browse(note.id.folder)
        }
    }

    fun discard() {
        session.project.task?.let { return projects.open(requireNotNull(session.project.name), it.note.version.noteId, discard = true) }
        if (session.sorting.review != null) return inbox.returnFromEntry(discard = true)
        session.project.name?.let { return projects.open(it, discard = true) }
        if (session.project.loose) return openLoose(discard = true)
        browse(session.folder.path, discard = true)
    }

    fun acceptDisk() = settle { doc, _ -> doc.acceptDisk() }
    fun saveCopy() = settle(copy = true) { doc, value -> doc.saveCopy(value) }

    /** A note that is gone by then leads back to where it was opened. */
    private fun settle(copy: Boolean = false, action: (Document, String) -> Outcome) {
        val store = session.storage ?: return
        writer.settle({ doc, value ->
            val result = action(doc, value)
            result to if (result.removed) OpenNote(doc, runCatching { store.list(doc.id.folder) }.getOrNull(), null)
                else notes.read(store, result.document)
        }, copy) { result, next ->
            when {
                result.removed && session.project.task != null -> {
                    notes.close()
                    session.project.show(null)
                    projects.open(requireNotNull(session.project.name), notice = result.message)
                }
                result.removed && session.sorting.review != null -> {
                    notes.close()
                    session.sorting.open(null)
                    backlog(session.lists.project, notice = result.message)
                }
                result.removed && session.project.name != null -> {
                    notes.close()
                    projects.open(requireNotNull(session.project.name), notice = result.message)
                }
                result.removed && session.project.loose -> {
                    notes.close()
                    openLoose(notice = result.message)
                }
                result.removed -> notes.showFolder(next.doc.id.folder, next.items)
                result.success -> notes.show(next)
            }
            writer.message = result.message
        }
    }
}
