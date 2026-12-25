package com.ifyou.axonory.ui.inbox

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ifyou.axonory.texts.STILL_READING
import com.ifyou.axonory.texts.message
import com.ifyou.axonory.ui.Section
import com.ifyou.axonory.ui.Session
import com.ifyou.axonory.ui.notes.NoteController
import com.ifyou.axonory.views.InboxRow

/** Thoughts: writing them down, finding them again and opening them for review. */
internal class InboxController(private val session: Session, private val notes: NoteController) {
    private val writer = session.writer

    var thought by mutableStateOf<Thought?>(null)
    var review
        get() = session.sorting.review
        set(value) = session.sorting.open(value)

    fun startThought() {
        if (writer.busy || writer.document != null || session.workflow == null) return
        session.sorting.quiet()
        thought = Thought()
    }

    fun finishNotice(id: String, open: Boolean) {
        if (id != session.sorting.capturedId) return
        session.sorting.quiet()
        if (!open || writer.busy || writer.document != null || thought != null) return
        val row = session.lists.board?.inbox?.find { it.expected.noteId == id } ?: return
        session.turn(Section.INBOX)
        review = ReviewEntry(row, session.lists.board?.project)
    }

    fun reviewEntry(row: InboxRow) {
        session.sorting.quiet()
        review = ReviewEntry(row, session.lists.board?.project)
        writer.message = ""
    }

    /** A field that is going away may still report its text and must not bring the entry back. */
    fun edit(entry: ReviewEntry, change: (ReviewEntry) -> ReviewEntry) {
        val now = review ?: return
        if (!writer.busy && now.row.expected.noteId == entry.row.expected.noteId) review = change(now)
    }

    fun capture() {
        val form = thought ?: return
        val current = session.workflow ?: return
        if (writer.busy || !form.ready || form.checking) return
        val store = session.own ?: return
        val command = form.command(store.identity)
        val attempt = form.copy(pending = command, attempts = form.attempts + 1)
        val project = session.lists.project
        val path = session.folder.path
        val refreshFiles = session.section == Section.FILES
        writer.perform("Запись не подтверждена", {
            val result = current.show(project, command)
            val listing = if (refreshFiles) runCatching { store.list(path) }.getOrNull() else null
            result to listing
        }, failed = {
            session.lists.show(null)
            thought = attempt.copy(failure = writer.message)
        }) { (result, listing) ->
            if (refreshFiles) {
                session.folder.list(listing)
                if (listing == null) writer.message = "Не удалось обновить папку. Откройте «Файлы» ещё раз."
            }
            session.lists.show(result.board)
            if (form.confirmed(command, result.captured)) {
                thought = null
                session.sorting.captured(command.noteId)
            } else {
                thought = attempt.copy(failure = result.message.ifBlank { "Запись не подтверждена" })
            }
        }
    }

    fun checkInbox() {
        val current = session.workflow ?: return
        val form = thought ?: return
        val project = session.lists.project
        writer.perform("Не удалось проверить Inbox", { current.glance(project) }, failed = {
            thought = form.copy(failure = writer.message)
        }) { result ->
            session.lists.show(result.board)
            thought = if (result.board != null) form.copy(checking = true)
                else form.copy(failure = if (result.pending) STILL_READING else result.message)
        }
    }

    fun openEntry() {
        val row = session.sorting.review?.row ?: return
        val store = session.storage ?: return
        writer.perform("Не удалось открыть запись", { notes.read(store, store.open(row.expected.address.path)) }) { notes.show(it) }
    }

    fun returnFromEntry(discard: Boolean = false) {
        if (writer.document == null) return
        val current = session.workflow ?: return
        val project = session.sorting.review?.projectName
        writer.perform("Не удалось обновить Inbox", { current.glance(project) }, keep = !discard) { result ->
            notes.close()
            session.lists.show(result.board)
            writer.message = result.message
            session.sorting.refresh(result.board)
            val id = session.sorting.review?.row?.expected?.noteId
            if (result.board?.inbox?.none { it.expected.noteId == id } == true)
                writer.message = "Запись больше не в Inbox. Проверьте файл."
            session.follow(result.pending)
        }
    }
}
