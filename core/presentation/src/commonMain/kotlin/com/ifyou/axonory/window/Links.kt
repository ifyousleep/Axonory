package com.ifyou.axonory.window

import com.ifyou.axonory.presentation.markdown
import com.ifyou.axonory.presentation.section
import com.ifyou.axonory.vault.Paths
import com.ifyou.axonory.views.LinkState
import com.ifyou.axonory.views.LinkWay
import com.ifyou.axonory.views.MarkdownLink

/** Follows the links of the open card or page. Where they lead was found out together with its text, so nothing is read or written for that,
 * and a link that is not clear opens nothing. */
internal class Links(private val window: WindowSteps) {
    fun follow(link: MarkdownLink) {
        val now = window.now
        val here = now.place ?: return
        val card = now.page ?: now.details?.takeIf { it.id == here.card && !here.source } ?: return
        if (window.desk.busy) return
        window.desk.message = ""
        val way = card.way(link)
        val note = way.note?.let { now.board?.note(it) }
        val from = here.copy(page = now.page != null).shortened()
        // The demo has no lists, only files.
        val plain = way.paths.singleOrNull()?.takeIf { window.scenarios == null && way.state == LinkState.NOTE }
        when {
            way.state == LinkState.SECTION || way.note == card.id || (plain != null && plain == card.id) -> land(card, link.heading)

            plain != null -> open(Place(Route.Folder(Paths.parent(plain)), Pick.Note(plain), from = from), plain, plain, link.heading)

            // The note may have gone since the card was read.
            note == null -> {
                val gone = if (way.state == LinkState.NOTE) LinkWay(LinkState.MISSING) else way
                window.tell(WindowLabel.Unfollowed(gone, link.note?.target.orEmpty()))
            }

            else -> open(now.target(note).copy(from = from), note.version.noteId, note.path, link.heading)
        }
    }

    private fun open(place: Place, id: String, path: String, heading: String?) =
        window.go(place, Column.DETAIL.takeIf { window.now.columns }) { arrived(id, path, heading) }

    /** The window may have refused to open the note, and has said why. */
    private fun arrived(id: String, path: String, heading: String?) {
        val place = window.now.place
        val opened = place?.card == id || place?.pick == Pick.Note(path)
        if (heading == null || !opened) return
        val card = (window.now.page ?: window.now.details)?.takeIf { it.id == id }
        if (card != null) land(card, heading) else window.tell(WindowLabel.Unlanded(heading))
    }

    private fun land(card: Details, heading: String?) {
        // The card says itself that only the editor shows such a text.
        if (card.tooLong) return
        // A page has its title in the text.
        val title = if (card === window.now.page) null else window.now.board?.note(card.id)?.title
        val block = if (heading == null) 0 else section(markdown(card.text), title, heading)
        if (block != null) window.see(Seen.Landed(Landing(card.id, block))) else window.tell(WindowLabel.Unlanded(heading.orEmpty()))
    }
}
