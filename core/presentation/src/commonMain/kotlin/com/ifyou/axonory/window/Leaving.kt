package com.ifyou.axonory.window

import com.ifyou.axonory.notes.Outcome
import com.ifyou.axonory.presentation.safely
import com.ifyou.axonory.views.BoardResult
import kotlin.concurrent.Volatile

/** The open text on its way into its file, because the user goes elsewhere. The step has written the draft before,
 * so whatever cannot be saved simply stays unsaved: a conflict, a refused write, a header that is not finished.
 * Made on the main thread. */
internal class Leaving(private val window: WindowSteps) {
    private val document = window.desk.document
    private val text = if (document == null) "" else window.desk.text()

    @Volatile private var saved: Outcome? = null

    /** Away from the main thread. True when the file may have a new text, even an unconfirmed one, so the lists are read again. */
    fun save(): Boolean {
        if (document == null || !document.finished(text)) return false
        saved = document.save(text).takeIf { it.success }
        return true
    }

    /** The same after a command that has brought its lists along. */
    fun save(lists: BoardResult, again: () -> BoardResult) = if (save()) again().takeIf { it.board != null } ?: lists else lists

    /** Where the note is after the save. Its card may be in another list by then, and a mere note has no card to return to. */
    fun follow(next: Place): Place {
        val document = saved?.document ?: return next
        val listed = next.route is Route.Project || next.route == Route.Inbox
        if (!listed || next.card != document.version?.noteId) return next
        val route = document.describe()?.let(::home)?.takeIf { it != next.route } ?: return next
        return next.copy(route = route).let { if (it.opensText && !next.source) it.list else it }
    }

    /** The step has failed after the save, and the editor stays. It goes on with the text that is in the file now. */
    fun stay() {
        val outcome = saved ?: return
        val document = outcome.document
        val desk = window.desk
        val around = window.note.around(document)
        val words = desk.message
        desk.refresh(Page(document, document.describe()))
        desk.message = words
        desk.aside(
            safely({ around?.read() }) {
                // A step that has begun meanwhile reads for itself.
                if (!desk.busy && desk.document?.version == document.version) window.note.written(outcome, around)
            },
        )
    }
}
