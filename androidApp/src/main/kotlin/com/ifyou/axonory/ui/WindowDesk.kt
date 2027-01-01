package com.ifyou.axonory.ui

import com.ifyou.axonory.presentation.Attempt
import com.ifyou.axonory.presentation.Then
import com.ifyou.axonory.ui.notes.Phase
import com.ifyou.axonory.window.Desk
import com.ifyou.axonory.window.Go
import com.ifyou.axonory.window.Idle
import com.ifyou.axonory.window.Page

/** The writer and the text of the open note as the shared stores see them. */
internal class WindowDesk(private val writer: Writer) : Desk {
    private var pagePresenter: ((Page?, Boolean) -> Unit)? = null
    private var pageRefresher: ((Page) -> Unit)? = null

    /** What to say when a vault does not open. It depends on the way into it. */
    var entering = ""

    fun attachPagePresenter(present: (Page?, Boolean) -> Unit, refresh: (Page) -> Unit) {
        pagePresenter = present
        pageRefresher = refresh
    }

    override val busy get() = writer.busy
    override val document get() = writer.document
    override val locked get() = writer.document != null && writer.status.run { phase != Phase.SAVED || trouble != null }
    override var message by writer::message
    override fun text() = writer.draft.text

    override fun show(page: Page?, kept: Boolean) {
        pagePresenter?.invoke(page, kept)
    }

    override fun refresh(page: Page) {
        pageRefresher?.invoke(page)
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

    override fun keep(work: () -> Then) = writer.keepAside { work().let { if (it.cause == null) it.show else null } }

    override fun next(step: () -> Unit) {
        if (!writer.busy) step()
    }
    override fun whenIdle(work: Idle?) = writer.whenIdle(
        work?.let {
            {
                it.prepare();
                { go ->
                    it.read(object : Go {
                        override fun on() = go()
                    })?.show
                }
            }
        },
    )
    override fun post(change: () -> Unit) = writer.show(change)

    private fun words(attempt: Attempt): String = writer.strings.let { s ->
        when (attempt) {
            Attempt.ASK_DELETE -> s.attemptAskDelete
            Attempt.DELETE -> s.attemptDelete
            Attempt.READ_TRASH -> s.attemptReadTrash
            Attempt.CHANGE_TRASH -> s.attemptChangeTrash
            Attempt.OPEN_FOLDER -> s.attemptOpenFolder
            Attempt.OPEN_NOTE -> s.attemptOpenNote
            Attempt.OPEN_FILE -> s.attemptOpenFile
            Attempt.OPEN_CARD -> s.attemptOpenCard
            Attempt.OPEN_PROJECT -> s.attemptOpenProject
            Attempt.OPEN_LOOSE -> s.attemptOpenLoose
            Attempt.READ_LISTS -> s.attemptReadLists
            Attempt.CHANGE -> s.unconfirmed
            Attempt.ASSIGN -> s.attemptAssign
            Attempt.CREATE -> s.attemptCreate
            Attempt.CREATE_FOLDER -> s.attemptCreateFolder
            Attempt.RENAME -> s.attemptRename
            Attempt.CAPTURE -> s.entryNotConfirmed
            Attempt.ENTER -> entering
        }
    }
}
