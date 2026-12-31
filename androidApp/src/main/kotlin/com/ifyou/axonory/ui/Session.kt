package com.ifyou.axonory.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import com.ifyou.axonory.AppStringResolver
import com.ifyou.axonory.files.WorkingBrowser
import com.ifyou.axonory.texts.NOT_ASSIGNED
import com.ifyou.axonory.texts.fileRows
import com.ifyou.axonory.texts.message
import com.ifyou.axonory.texts.noSectionText
import com.ifyou.axonory.texts.obstacle
import com.ifyou.axonory.texts.summary
import com.ifyou.axonory.window.Area
import com.ifyou.axonory.window.Miss
import com.ifyou.axonory.window.Route
import com.ifyou.axonory.window.WindowIntent
import com.ifyou.axonory.window.WindowLabel
import com.ifyou.axonory.window.WindowState
import com.ifyou.axonory.window.WindowStore
import com.ifyou.axonory.window.area
import com.ifyou.axonory.workflow.AssignProject
import com.ifyou.axonory.workflow.Triage
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

internal fun joined(vararg parts: String) = parts.filter { it.isNotBlank() }.joinToString("\n")

/** What the parts of the window share, as the shared store keeps it. A screen is drawn again only by the parts that it reads. */
@Stable
internal class Session(val writer: Writer) {
    val strings: AppStringResolver get() = writer.strings
    val desk = WindowDesk(writer)

    /** One event for every confirmed step that the hand should feel. Events and not a state, so that two steps
     * within one frame stay two, and nobody else's change passes for one's own. */
    private val feeling = MutableSharedFlow<Unit>(extraBufferCapacity = 64)
    val felt = feeling.asSharedFlow()
    fun feel() {
        feeling.tryEmit(Unit)
    }

    val window = WindowStore(desk, columns = false, pages = true)
    private val held = StoreHolder(window) { tell(it) }

    /** The whole state, for what the core works out from it. */
    val state get() = held.state
    fun send(intent: WindowIntent) = held.send(intent)
    fun close() = held.close()

    private fun <T> part(read: (WindowState) -> T) = derivedStateOf { read(held.state) }

    /** The files behind the open vault. */
    val storage by part { state -> state.vault?.let { window.vault } }

    /** Null for the demo, which has neither projects nor an Inbox. */
    val own get() = storage as? WorkingBrowser
    val place by part { it.place }

    /** The part of the window that lies under every open page: what was opened from it returns to it. */
    val area by part { state ->
        generateSequence(state.place) { place -> place.from.takeIf { place.route !is Route.Folder } }.lastOrNull()?.route?.area
            ?: Area.INBOX
    }

    /** Null until the lists are read, and when they cannot be. */
    val board by part { it.board }

    /** The note that keeps them from loading. */
    val problem by part { it.failure?.problem?.path }

    /** Set while the notes are read for the first time. There are no lists until all of them are. */
    val reading by part { it.reading }
    val offer by part { it.offer }

    val project by part { it.place?.project }

    /** The open card. */
    val task by part { it.task }
    val details by part { it.details }

    /** The open note as a page to read. Null while it is edited. */
    val page by part { it.page }

    /** The part of a card or page that a link has asked for, until it is shown. */
    val landing by part { it.landing }

    /** Projects that were left at their notes and open there again. */
    val atNotes by part { it.atNotes }

    val folder by part { it.folder }
    private val listing by part { it.files }
    val files by derivedStateOf { listing.items.orEmpty() }
    val rows by derivedStateOf {
        com.ifyou.axonory.AppLocale.version
        fileRows(files)
    }

    /** The open folder and those that the way back leads through. */
    val folders by part { it.folders }

    /** False when the folder could not be read, so that it is not shown as empty. */
    val listed get() = listing.items != null

    /** The file that the user asked to see here. */
    val revealed by part { it.revealed }

    /** The row that gets the focus back after returning to the list. */
    val origin by part { it.origin }

    val trash by part { it.trash }

    /** Notes with unsaved text by their ids, and those of them that the lists know. */
    val drafts by part { it.drafts }
    val unsaved by part { it.unsaved }

    /** The thought that has just been written down, until the notice about it is gone. */
    val captured by part { it.captured }

    /** What an entry of the Inbox has just become, until the notice about it is gone. */
    val moved by part { it.moved }

    /** What has just been changed in a list, until the notice about it is gone. */
    val altered by part { it.altered }

    private fun tell(label: WindowLabel) {
        when (label) {
            is WindowLabel.Read -> if (label.result.board == null && !label.text) writer.message = label.result.message

            is WindowLabel.Missed -> writer.message = strings.let { s ->
                when (label.miss) {
                    Miss.PROJECT -> s.missProject
                    Miss.TASK -> s.missTask
                    Miss.ENTRY -> s.missEntry
                    Miss.CHANGED -> s.missChanged
                    Miss.FILE -> s.missFile(label.path.orEmpty())
                    Miss.NOTE -> s.missNote
                }
            }

            is WindowLabel.Unfollowed -> writer.message = label.way.obstacle(label.name)

            is WindowLabel.Unlanded -> writer.message = noSectionText(label.heading)

            is WindowLabel.Refused -> writer.message = when {
                label.change is AssignProject -> NOT_ASSIGNED

                label.change is Triage || label.result.refusal != null || label.result.board == null -> label.result.message.ifEmpty {
                    strings.unconfirmed
                }

                else -> strings.unconfirmed
            }

            WindowLabel.Unread -> writer.message = strings.doneUnread

            is WindowLabel.Gone -> with(label.removed) { if (done) writer.report(message) else writer.message = message }

            // The entry shows its new project.
            is WindowLabel.Founded -> Unit

            is WindowLabel.Greeted -> writer.report("${label.greeting} ${label.board.summary}")
        }
    }
}
