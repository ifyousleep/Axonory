package com.ifyou.axonory.window

import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.NoteKind
import com.ifyou.axonory.notes.Document
import com.ifyou.axonory.notes.Notes
import com.ifyou.axonory.notes.Outcome
import com.ifyou.axonory.views.BoardResult

/** Lists around the open note after its file has changed. Failure to read them does not undo the change.
 * Made on the main thread, read away from it. */
class Around internal constructor(private val reader: Reader, private val document: Document, private val project: String?) {
    internal var files: Listing? = null
        private set
    internal var result: BoardResult? = null
        private set

    internal var drafts: Set<String>? = null
        private set

    fun read() {
        drafts = reader.drafts()
        result = reader.glance(project)
        // The text may have taken the last note of a project away. Then the lists of its new project are needed.
        val board = result?.board
        if (project != null && board != null && project !in board.projects) {
            document.version?.let { board.note(it.noteId) }?.project?.let { result = reader.glance(it) }
        }
        files = runCatching { reader.files(document.id.folder) }.getOrNull()
    }
}

/** Keeps the lists and the row in step with the open note. Its text belongs to the platform. */
internal class OpenNote(private val window: WindowSteps) {
    fun around(document: Document) = Around(checkNotNull(window.reader()), document, window.now.place?.project)

    fun written(outcome: Outcome, around: Around) {
        around.result?.let { window.see(Seen.Accepted(it)) }
        window.see(Seen.Drafted(around.drafts))
        if (window.now.place?.route is Route.Folder) around.files?.let { window.see(Seen.Listed(it)) }
        if (outcome.success) follow(outcome.document.takeUnless { outcome.removed }) // a conflict may have opened a copy
    }

    private fun KnowledgeNote.relocatedFrom(here: String?, nextRoute: Route): Boolean {
        val target = project ?: return false
        val movedProject = target != here && (here != null || nextRoute == Route.Loose)
        return movedProject && kind != NoteKind.PROJECT && inboxPreview == null
    }

    /** Keeps the row of a file that has just been written, possibly as a new one. */
    private fun follow(document: Document?) {
        val place = window.now.place ?: return
        val id = document?.version?.noteId
        var next = when {
            place.route is Route.Folder -> place.copy(pick = document?.let { Pick.Note(it.id.path) })
            id != null -> place.copy(pick = Pick.Card(id))
            else -> place.list
        }
        val board = window.now.board
        val note = id?.let { board?.note(it) }
        // The text may have named another project, and the old one may be gone with it.
        if (place.route !is Route.Folder && board != null && note != null) {
            val here = next.project
            if (here != null && here !in board.projects) {
                home(note)?.let { next = next.copy(route = it) }
            } else if (window.now.columns && note.relocatedFrom(here, next.route)) {
                window.see(Seen.Told(Relocated(id, note.project!!, note.kind == NoteKind.TASK, bare = false)))
            }
        }
        if (next.route != place.route) window.see(Seen.Tagged(null))
        (next.route as? Route.Notes)?.let { window.see(Seen.Preferred(it.name, notes = true)) }
        window.see(Seen.Placed(next))
    }
}

/** The list a note belongs to by its text. Null when the text cannot be understood. */
internal fun home(note: KnowledgeNote): Route? {
    if (note.inboxPreview != null) return Route.Inbox
    val project = note.project ?: return if (note.plain) Route.Loose else null
    return if (note.kind == NoteKind.TASK) Route.Project(project) else Route.Notes(project)
}
