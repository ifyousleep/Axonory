package com.ifyou.axonory.window

import com.ifyou.axonory.notes.Document
import com.ifyou.axonory.presentation.safely

/** Shows the open note as a page to read. The text and its draft stay with the platform, and reading writes neither of them. */
internal class NotePage(private val window: WindowSteps) {
    /** Only the newest page is shown. */
    private var turn = 0

    /** Right before another note is opened. One that is open already stays as the user has it, read or edited. */
    fun show(document: Document?, page: Details?) {
        turn++
        val open = window.desk.document
        val edited = document != null && open?.key == document.key && window.now.page == null
        window.see(Seen.Paged(page.takeUnless { document == null || edited }))
    }

    /** The text as it is on the screen, and where its links lead now. */
    fun read() {
        val document = window.desk.document ?: return close()
        if (!window.now.pages || window.now.place?.showsNote != true) return close()
        val reader = window.reader() ?: return
        val services = window.services
        val text = window.desk.text()
        val turn = ++turn
        window.desk.aside(
            safely({ reader.text(document, text) }) { page ->
                val open = window.desk.document
                val sameDocument = open?.key == document.key && open.source == document.source
                if (turn != this.turn || window.services !== services || !sameDocument) {
                    return@safely
                }
                // Somebody has gone on typing.
                if (window.desk.text() != text) read() else window.see(Seen.Paged(page))
            },
        )
    }

    /** The text or the files behind its links have changed. */
    fun again() {
        if (window.now.page != null) read()
    }

    /** The text goes on in the editor. */
    fun close() {
        turn++
        if (window.now.page != null) window.see(Seen.Paged(null))
    }
}
