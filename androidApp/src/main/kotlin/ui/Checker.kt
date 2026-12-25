package com.ifyou.axonory.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ifyou.axonory.texts.message
import com.ifyou.axonory.texts.summary
import com.ifyou.axonory.ui.projects.ProjectController
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.views.BoardReply
import com.ifyou.axonory.views.BoardResult

/** How many notes are read before the lists can be shown. */
internal data class Reading(val done: Int = 0, val total: Int = 0, val stopped: Boolean = false)

/** Reads a vault that is new on this device and looks for edits from outside, while the user does not wait for the disk.
 * Every step of the user goes first. Then the reading goes on from where it was. */
internal class Checker(private val session: Session, private val projects: ProjectController) {
    private val writer = session.writer

    /** Set while the notes are read for the first time. There are no lists until all of them are. */
    var reading by mutableStateOf<Reading?>(null)
        private set
    /** What was opened, until its notes are counted. */
    private var arrived: String? = null

    /** The last check has found something that the window does not show yet. */
    @Volatile private var owed = false
    private var took = 0L
    private var ended = 0L

    /** After every look at the lists. They come at once and may lack what others have changed.
     * A vault that has just been opened is named again once its notes are counted. */
    fun follow(pending: Boolean, opened: String? = null) {
        if (pending && opened != null) arrived = opened
        if (!pending) reading = null
        else if (reading == null) reading = Reading()
        start()
    }

    /** Another vault has notes of its own. */
    fun forget() {
        writer.whenIdle(null)
        reading = null
        arrived = null
        owed = false
        took = 0
    }

    /** A check of a large vault is not repeated with every step between the lists, unless the user may have been elsewhere. */
    fun start(returned: Boolean = false) {
        if (session.workflow == null || reading?.stopped == true) return
        if (!returned && reading == null && took > LONG && System.nanoTime() - ended < PAUSE) return
        writer.whenIdle(::check)
    }

    fun stop() {
        writer.whenIdle(null)
        reading = reading?.copy(stopped = true)
    }

    fun resume() {
        reading = reading?.copy(stopped = false)
        start()
    }

    /** On the worker. Null when it had to make way. */
    private fun check(go: () -> Boolean): (() -> Unit)? {
        val current = session.workflow ?: return {}
        val project = session.project.name ?: session.lists.project
        val begun = System.nanoTime()
        val result = try {
            current.check(project) { done, total ->
                writer.show { if (reading?.stopped == false) reading = Reading(done, total) }
                go()
            } ?: if (owed) current.glance(project) else null
        } catch (_: Exception) {
            // Otherwise the window would wait for this reading for ever.
            BoardResult(null, BoardReply.UNREAD, Status.FAILED)
        }
        if (result?.pending == true) return null
        owed = result != null
        val end = System.nanoTime()
        return {
            took = end - begun
            ended = end
            owed = false
            reading = null
            if (result != null) show(result)
        }
    }

    private fun show(result: BoardResult) {
        val board = result.board
        session.lists.blame(result.problem?.path)
        session.sorting.refresh(board)
        // The folders have lists of their own.
        if (session.inside || session.section != Section.FILES)
            session.lists.show(board, board?.project ?: session.lists.project)
        val opened = arrived
        arrived = null
        if (board == null) writer.message = result.message
        else if (opened != null) writer.message = "$opened ${board.summary}"
        // A card or a whole project may have changed under the user. An open text and a form are left alone.
        val name = session.project.name
        if (name != null && board != null && writer.document == null && projects.creation == null && writer.message.isEmpty())
            projects.open(name, session.project.task?.note?.version?.noteId)
    }

    private companion object {
        const val LONG = 500_000_000L
        const val PAUSE = 30_000_000_000L
    }
}
