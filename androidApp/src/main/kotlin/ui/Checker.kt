package com.ifyou.axonory.ui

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

    /** The last check has found something that the window does not show yet. */
    @Volatile private var owed = false
    private var took = 0L
    private var ended = 0L

    /** After every look at the lists. They come at once and may lack what others have changed. */
    fun follow(pending: Boolean) {
        if (!pending) session.reading = null
        else if (session.reading == null) session.reading = Reading()
        start()
    }

    /** Another vault has notes of its own. */
    fun forget() {
        writer.whenIdle(null)
        session.reading = null
        session.arrived = null
        owed = false
        took = 0
    }

    /** A check of a large vault is not repeated with every step between the lists, unless the user may have been elsewhere. */
    fun start(returned: Boolean = false) {
        if (session.workflow == null || session.reading?.stopped == true) return
        if (!returned && session.reading == null && took > LONG && System.nanoTime() - ended < PAUSE) return
        writer.whenIdle(::check)
    }

    fun stop() {
        writer.whenIdle(null)
        session.reading = session.reading?.copy(stopped = true)
    }

    fun resume() {
        session.reading = session.reading?.copy(stopped = false)
        start()
    }

    /** On the worker. Null when it had to make way. */
    private fun check(go: () -> Boolean): (() -> Unit)? {
        val current = session.workflow ?: return {}
        val project = session.projectName ?: session.lastProject
        val begun = System.nanoTime()
        val result = try {
            current.check(project) { done, total ->
                writer.show { if (session.reading?.stopped == false) session.reading = Reading(done, total) }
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
            session.reading = null
            if (result != null) show(result)
        }
    }

    private fun show(result: BoardResult) {
        val board = result.board
        session.problem = result.problem?.path
        session.review = session.review?.refreshed(board)
        // The folders have lists of their own.
        if (session.inside || session.section != Section.FILES) {
            session.board = board
            session.lastProject = board?.project ?: session.lastProject
        }
        val arrived = session.arrived
        session.arrived = null
        if (board == null) writer.message = result.message
        else if (arrived != null) writer.message = "$arrived ${board.summary}"
        // A card or a whole project may have changed under the user. An open text and a form are left alone.
        val name = session.projectName
        if (name != null && board != null && writer.document == null && projects.creation == null && writer.message.isEmpty())
            projects.open(name, session.task?.note?.version?.noteId)
    }

    private companion object {
        const val LONG = 500_000_000L
        const val PAUSE = 30_000_000_000L
    }
}
