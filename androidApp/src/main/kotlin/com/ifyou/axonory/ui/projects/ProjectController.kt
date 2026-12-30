package com.ifyou.axonory.ui.projects

import androidx.compose.runtime.Stable
import com.ifyou.axonory.cards.CardIntent
import com.ifyou.axonory.cards.CardLabel
import com.ifyou.axonory.cards.CardStore
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.knowledge.Priority
import com.ifyou.axonory.knowledge.TaskStatus
import com.ifyou.axonory.texts.NOT_ASSIGNED
import com.ifyou.axonory.texts.STILL_READING
import com.ifyou.axonory.texts.assignedText
import com.ifyou.axonory.texts.message
import com.ifyou.axonory.ui.Session
import com.ifyou.axonory.ui.StoreHolder
import com.ifyou.axonory.vault.Version
import com.ifyou.axonory.views.Backlog

/** Projects that take tasks and notes: those with a single valid description. */
internal val Backlog.receivers get() = destinations.mapNotNull { it.project }.sorted()

/** Tasks and the projects that take them. The commands belong to the shared store. */
@Stable
internal class ProjectController(private val session: Session) {
    val store = CardStore(session.window)
    private val held = StoreHolder(store) { tell(it) }
    val busy get() = session.writer.busy

    /** The question which project a note belongs to. */
    val asking get() = held.state.asking

    /** Unconfirmed edits by the ids of their notes, shown immediately while the single writer commits them. */
    val pending get() = held.state.pending

    /** The text of the open card, or of one on the way back to it. */
    fun details(id: String) = session.state.details(id)

    /** From the open note or from the list without projects. */
    fun askProject(version: Version) = held.send(CardIntent.Ask(version))
    fun keep() = held.send(CardIntent.Keep)

    /** The window is gone. */
    fun end() = held.close()

    fun set(note: KnowledgeNote, status: TaskStatus) = held.send(CardIntent.Status(note, status))
    fun set(note: KnowledgeNote, priority: Priority?) = held.send(CardIntent.Urgency(note, priority))

    /** The last change that was made in a list. */
    fun undo() = held.send(CardIntent.Undo)

    /** Only the property changes, the file stays where it is. */
    fun assign(id: String, project: String) = held.send(CardIntent.Assign(id, project))

    private fun tell(label: CardLabel) {
        val writer = session.writer
        when (label) {
            is CardLabel.Assigned -> writer.message = assignedText(label.project)

            CardLabel.Unassigned -> writer.message = NOT_ASSIGNED

            is CardLabel.Read -> writer.message = if (label.result.pending) STILL_READING else label.result.message

            CardLabel.Changed -> writer.message = session.strings.fileChangedReopen

            // The window has told it in words.
            is CardLabel.Saved -> if (label.closed) session.feel()

            is CardLabel.Unsaved -> Unit
        }
    }
}
