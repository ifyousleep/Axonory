package com.ifyou.axonory.window

import com.ifyou.axonory.presentation.markdown
import com.ifyou.axonory.presentation.section
import com.ifyou.axonory.views.LinkState
import com.ifyou.axonory.views.LinkWay
import com.ifyou.axonory.views.MarkdownLink

/** Follows the links of the open card. Where they lead was found out together with its text, so nothing is read or written for that,
 * and a link that is not clear opens nothing. */
internal class Links(private val window: WindowSteps) {
    fun follow(link: MarkdownLink) {
        val now = window.now
        val here = now.place ?: return
        val card = now.details?.takeIf { it.id == here.card && !here.source } ?: return
        if (window.desk.busy) return
        window.desk.message = ""
        val way = card.way(link)
        val note = way.note?.let { now.board?.note(it) }
        when {
            way.state == LinkState.SECTION || way.note == card.id -> land(card, link.heading)

            // The note may have gone since the card was read.
            note == null -> {
                val gone = if (way.state == LinkState.NOTE) LinkWay(LinkState.MISSING) else way
                window.tell(WindowLabel.Unfollowed(gone, link.note?.target.orEmpty()))
            }

            else -> window.go(now.target(note).copy(from = here.shortened()), Column.DETAIL.takeIf { now.columns }) {
                arrived(note.version.noteId, note.path, link.heading)
            }
        }
    }

    /** The window may have refused to open the note, and has said why. */
    private fun arrived(id: String, path: String, heading: String?) {
        val place = window.now.place
        val opened = place?.card == id || place?.pick == Pick.Note(path)
        if (heading == null || !opened) return
        val card = window.now.details?.takeIf { it.id == id }
        if (card != null) land(card, heading) else window.tell(WindowLabel.Unlanded(heading))
    }

    private fun land(card: Details, heading: String?) {
        val title = window.now.board?.note(card.id)?.title
        val block = if (heading == null) 0 else section(markdown(card.text), title, heading)
        if (block != null) window.see(Seen.Landed(Landing(card.id, block))) else window.tell(WindowLabel.Unlanded(heading.orEmpty()))
    }
}
