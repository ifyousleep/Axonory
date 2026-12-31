package com.ifyou.axonory.window

import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.NoteKind
import com.ifyou.axonory.notes.Document
import com.ifyou.axonory.notes.Outcome
import com.ifyou.axonory.views.BoardResult
import kotlin.concurrent.Volatile

/** Lists around the open note after its file has changed. Failure to read them does not undo the change.
 * Made on the main thread, read away from it. */
class Around internal constructor(
    private val reader: Reader,
    private val document: Document,
    private val place: Place?,
    private val known: Map<String, Listing> = emptyMap(),
) {
    @Volatile
    internal var listed: Seen.Listed? = null
        private set

    @Volatile
    internal var result: BoardResult? = null
        private set

    @Volatile
    internal var drafts: Set<String>? = null
        private set

    fun read() {
        val project = place?.project
        drafts = runCatching { reader.drafts() }.getOrNull()
        val first = runCatching { reader.glance(project) }.getOrNull()
        result = first
        // The text may have taken the last note of a project away. Then the lists of its new project are needed.
        val board = first?.board
        if (project != null && board != null && project !in board.projects) {
            document.version?.let { board.note(it.noteId) }?.project?.let { moved ->
                result = runCatching { reader.glance(moved) }.getOrNull() ?: first
            }
        }
        // The file may have moved to another folder.
        val now = place?.let { if (it.route is Route.Folder) it.copy(route = Route.Folder(document.id.folder)) else it }
        listed = now?.let { runCatching { reader.listed(it, reader.retained(known, result?.board, drafts)) }.getOrNull() }
    }
}

/** Keeps the lists and the row in step with the open note. Its text belongs to the platform. */
internal class OpenNote(private val window: WindowSteps) {
    fun around(document: Document): Around? = window.reader()?.let {
        val place = window.now.place
        val oldFolder = (place?.route as? Route.Folder)?.path
        val known = window.now.folders - document.id.folder - listOfNotNull(oldFolder).toSet()
        Around(it, document, place, known)
    }

    fun written(outcome: Outcome, around: Around?) {
        around?.result?.let { window.see(Seen.Accepted(it)) }
        around?.let { window.see(Seen.Drafted(it.drafts)) }
        around?.listed?.let(window::see)
        if (outcome.success) follow(outcome.document.takeUnless { outcome.removed }) // a conflict may have opened a copy
        window.page.again()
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
                window.see(Seen.Told(Relocated(id, checkNotNull(note.project), note.kind == NoteKind.TASK, bare = false)))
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
