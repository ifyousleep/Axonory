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
        if (target == Section.FILES) browse(session.folder) else backlog(session.lastProject, target = target)
    }

    fun browse(path: String, discard: Boolean = false) {
        session.quiet()
        val store = session.storage ?: return
        val note = writer.document
        val from = session.folder
        writer.perform("Папка недоступна. Повторите выбор.", {
            // An unreadable list must not lock the editor, its draft is written already.
            if (note == null) store.list(path) else runCatching { store.list(path) }.getOrNull()
        }, keep = !discard) {
            session.origin = when {
                note != null -> note.id.name
                from.isNotEmpty() && Paths.parent(from) == path -> from.substringAfterLast('/')
                else -> null
            }
            notes.showFolder(path, it)
            if (it == null) writer.message = "Папка не читается. Повторите чтение."
        }
    }

    /** The list has given the focus back. From now on it stays where the user scrolls it. */
    fun returned() {
        session.origin = null
    }

    fun open(item: Item) {
        val path = Paths.child(session.folder, item.name)
        if (item.directory) browse(path) else notes.open(path)
    }

    /** The notice reports an action that already finished. It stays visible after the reload. */
    fun backlog(
        project: String? = null, change: WorkflowCommand? = null, target: Section = session.section, notice: String = ""
    ) {
        val current = session.workflow ?: return
        if (writer.busy) return
        session.quiet()
        writer.perform("Ошибка чтения задач", {
            if (change == null) current.glance(project) else current.show(project, change)
        }) {
            notes.close()
            session.problem = it.problem?.path
            if (change is Triage && it.confirmed) session.filed = it.board?.note(change.expected.noteId)?.let { note ->
                Filed(note.version.noteId, requireNotNull(note.project), note.type == "task")
            }
            session.review = if (change is Triage && it.confirmed) null
                else session.review?.refreshed(it.board)
            session.section = target
            session.board = it.board
            session.lastProject = it.board?.project ?: project
            writer.message = joined(notice, it.message)
            session.follow(it.pending)
        }
    }

    /** Notes that belong to no project. */
    fun openLoose(discard: Boolean = false, notice: String = "") {
        val current = session.workflow ?: return
        session.quiet()
        writer.perform("Список не прочитан. Повторите.", { current.glance(session.lastProject) }, keep = !discard) {
            session.origin = writer.document?.version?.noteId
            notes.close()
            projects.reset()
            session.loose = true
            session.section = Section.PROJECTS
            session.board = it.board
            session.problem = it.problem?.path
            writer.message = joined(notice, it.message)
            session.follow(it.pending)
        }
    }

    /** From any card or list to the row of its file. */
    fun reveal(path: String) {
        val store = session.storage ?: return
        val folder = Paths.parent(path)
        session.quiet()
        writer.perform("Папка недоступна. Повторите выбор.", { store.list(folder) }) {
            projects.reset()
            session.review = null
            notes.showFolder(folder, it)
            session.revealed = path.substringAfterLast('/')
            session.origin = session.revealed
        }
    }

    /** The notice about a sorted entry leads to what it has become. */
    fun finishFiled(filed: Filed, open: Boolean) {
        if (filed !== session.filed) return
        session.filed = null
        if (!open || writer.busy || writer.document != null) return
        projects.open(filed.project, filed.id.takeIf { filed.task }, noteId = filed.id.takeIf { !filed.task })
    }

    fun projectBack() {
        if (writer.busy) return
        if (projects.creation == null && session.task != null && session.cardFromNote) return projects.returnToNote()
        writer.message = ""
        when {
            projects.creation != null -> projects.creation = null
            session.task != null -> session.task = null
            session.projectName != null -> session.projectName = null
            else -> session.loose = false
        }
        // The form was opened over a note, which is still there.
        if (writer.document != null) return
        val name = session.projectName
        if (projects.creation == null && (session.board == null || name != null && session.board?.project != name)) {
            when {
                name != null -> projects.open(name)
                session.loose -> openLoose()
                else -> navigate(Section.PROJECTS)
            }
        }
    }

    /** Leave the editor for the place it was opened from. */
    fun closeNote() {
        val note = writer.document ?: return
        val details = session.task
        when {
            details != null -> projects.open(requireNotNull(session.projectName), details.note.version.noteId)
            session.review != null -> inbox.returnFromEntry()
            session.projectName != null -> projects.open(requireNotNull(session.projectName))
            session.loose -> openLoose()
            else -> browse(note.id.folder)
        }
    }

    fun discard() {
        session.task?.let { return projects.open(requireNotNull(session.projectName), it.note.version.noteId, discard = true) }
        if (session.review != null) return inbox.returnFromEntry(discard = true)
        session.projectName?.let { return projects.open(it, discard = true) }
        if (session.loose) return openLoose(discard = true)
        browse(session.folder, discard = true)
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
                result.removed && session.task != null -> {
                    notes.close()
                    session.task = null
                    projects.open(requireNotNull(session.projectName), notice = result.message)
                }
                result.removed && session.review != null -> {
                    notes.close()
                    session.review = null
                    backlog(session.lastProject, notice = result.message)
                }
                result.removed && session.projectName != null -> {
                    notes.close()
                    projects.open(requireNotNull(session.projectName), notice = result.message)
                }
                result.removed && session.loose -> {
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
