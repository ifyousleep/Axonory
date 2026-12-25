package com.ifyou.axonory.ui

import com.ifyou.axonory.presentation.Attempt
import com.ifyou.axonory.presentation.Then
import com.ifyou.axonory.ui.notes.Phase
import com.ifyou.axonory.window.*

/** The writer and the text of the open note as the shared stores see them. */
internal class WindowDesk(private val writer: Writer) : Desk {
    private var pagePresenter: ((Page?, Boolean) -> Unit)? = null
    /** What to say when a vault does not open. It depends on the way into it. */
    var entering = ""

    fun attachPagePresenter(present: (Page?, Boolean) -> Unit) {
        pagePresenter = present
    }

    override val busy get() = writer.busy
    override val document get() = writer.document
    override val locked get() = writer.document != null && writer.status.run { phase != Phase.SAVED || trouble != null }
    override var message by writer::message
    override fun text() = writer.draft.text

    override fun show(page: Page?, kept: Boolean) {
        pagePresenter?.invoke(page, kept)
    }
    /** Nothing is typed while the lists are read, so the draft that was written before has the text of the screen. */
    override fun refresh(page: Page) {
        pagePresenter?.invoke(page, true)
    }

    override fun step(attempt: Attempt, work: () -> Then, failed: () -> Unit) = writer.perform(words(attempt), {
        val then = work()
        then.cause?.let { throw it }
        then
    }, failed) { it.show() }
    /** A thought has a screen of its own here, so nothing is typed beside it. */
    override fun beside(attempt: Attempt, work: () -> Then, failed: () -> Unit) = step(attempt, work, failed)
    /** A failure is not worth a word, nobody has asked for this reading. */
    override fun aside(work: () -> Then) {
        writer.aside { work().let { if (it.cause == null) it.show else ({}) } }
    }

    override fun next(step: () -> Unit) {
        if (!writer.busy) step()
    }
    override fun whenIdle(work: Idle?) = writer.whenIdle(work?.let {
        {
            it.prepare();
            { go -> it.read(object : Go { override fun on() = go() })?.show }
        }
    })
    override fun post(change: () -> Unit) = writer.show(change)

    private fun words(attempt: Attempt) = when (attempt) {
        Attempt.ASK_DELETE -> "Could not check what deletion would affect."
        Attempt.DELETE -> "Deletion not confirmed. Check the list and Trash."
        Attempt.READ_TRASH -> "Could not read Trash."
        Attempt.CHANGE_TRASH -> "Action not confirmed. Reopen Trash."
        Attempt.OPEN_FOLDER -> "Folder unavailable. Choose it again."
        Attempt.OPEN_NOTE -> "Could not open note. Check access, UTF-8 encoding, and draft. Name limit is 120 bytes."
        Attempt.OPEN_FILE -> "Could not open file. Check it in the list."
        Attempt.OPEN_CARD -> "Could not open card."
        Attempt.OPEN_PROJECT -> "Could not refresh project. Check files and retry."
        Attempt.OPEN_LOOSE -> "Could not read list. Retry."
        Attempt.READ_LISTS -> "Could not read lists. Retry."
        Attempt.CHANGE -> UNCONFIRMED
        Attempt.ASSIGN -> "Project change not confirmed. Check the file before retrying."
        Attempt.CREATE -> "Creation not confirmed. Check the file list before retrying."
        Attempt.RENAME -> "Rename not confirmed. Check the file list before retrying."
        Attempt.CAPTURE -> "Entry not confirmed"
        Attempt.ENTER -> entering
    }
}
