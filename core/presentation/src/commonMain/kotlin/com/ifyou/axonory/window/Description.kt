package com.ifyou.axonory.window

import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.notes.Document
import com.ifyou.axonory.notes.Outcome
import com.ifyou.axonory.presentation.titleOf

/** How long the beginning is that a card shows as its title: blank lines, the heading with the same words, blank lines. */
internal fun String.lead(title: String?): Int {
    fun after(place: Int) = (place until length).firstOrNull { this[it] != '\n' && this[it] != '\r' } ?: length
    val start = after(0)
    val end = indexOf('\n', start).let { if (it < 0) length else it }
    return if (title != null && titleOf(substring(start, end).removeSuffix("\r")) == title) after(end) else start
}

/** The text of a file as the card above it needs it. Made on the main thread, used away from it.
 * A card has a title of its own, so its text does not begin with the same one. */
class Fitting internal constructor(private val card: Boolean, private val title: String?, private val like: Document? = null) {
    /** The same session without the title, or itself when there is nothing to leave out. */
    fun of(document: Document): Document = if (card) of(document, document.describe()) else document

    internal fun of(document: Document, note: KnowledgeNote?): Document {
        if (!card || document.source) return document
        val name = note?.title ?: title
        val leads = listOfNotNull((like as? Description)?.lead, document.body.let { it.take(it.lead(name)) })
        return leads.firstOrNull { document.fits(it) }?.let { Description(document, it, name) } ?: document
    }

    internal companion object {
        val NONE = Fitting(card = false, title = null)
    }
}

/** Without a line break of its own the lead has to end where the line does. */
private fun String.begins(lead: String) = startsWith(lead) && (lead.endsWith('\n') || length == lead.length || this[lead.length] == '\n')

/** A draft may have another title than the file. Then the whole text is shown. */
private fun Document.fits(lead: String) = lead.isNotEmpty() && body.begins(lead) && initial.begins(lead)

/** The text of a card. Its lead stays in the file and in the draft, byte by byte, and only the editor does not show it.
 * There is no other copy of the text: everything goes to the session of the file. */
private class Description(private val file: Document, val lead: String, private val title: String?) : Document by file {
    /** The title is the last line of the file. */
    private val bare = !lead.endsWith('\n')

    override val body get() = shown(file.body)
    override val initial = shown(file.initial)

    private fun shown(text: String) = text.removePrefix(lead).let { if (bare) it.removePrefix("\n") else it }
    private fun whole(value: String) = lead + (if (bare && value.isNotEmpty()) "\n" else "") + value

    override fun checkpoint(value: String) = file.checkpoint(whole(value))
    override fun finished(value: String) = file.finished(whole(value))
    override fun save(value: String) = file.save(whole(value)).fitted(like = this)
    override fun acceptDisk() = file.acceptDisk().fitted()
    override fun discard() = file.discard().fitted(like = this)
    override fun saveCopy(value: String) = file.saveCopy(whole(value)).fitted()

    /** The text on the screen goes on in the next session, so that one hides the same lines. */
    private fun Outcome.fitted(like: Document? = null): Outcome {
        val next = if (document === file) this@Description else Fitting(card = true, title, like).of(document)
        return Outcome(next, reply, success, status, removed, drafted, draftLeft)
    }
}
