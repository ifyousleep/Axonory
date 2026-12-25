package com.ifyou.axonory.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ifyou.axonory.files.Browser
import com.ifyou.axonory.files.WorkingBrowser
import com.ifyou.axonory.texts.FileRow
import com.ifyou.axonory.texts.fileRows
import com.ifyou.axonory.ui.inbox.Filed
import com.ifyou.axonory.ui.inbox.ReviewEntry
import com.ifyou.axonory.ui.projects.TaskDetails
import com.ifyou.axonory.vault.Item
import com.ifyou.axonory.views.Backlog
import com.ifyou.axonory.views.BoardController

internal fun joined(vararg parts: String) = parts.filter { it.isNotBlank() }.joinToString("\n")

/** What the parts of the window share: the open vault, the place in it and the lists read from it.
 * The screens only read it, the controllers change it. */
internal class Session(val writer: Writer) {
    var storage by mutableStateOf<Browser?>(null)
        private set

    /** Null for the demo, which has neither projects nor an Inbox. */
    val own get() = storage as? WorkingBrowser
    @Volatile var workflow: BoardController? = null
        private set

    // Where the user is.

    var section by mutableStateOf(Section.INBOX)
    var folder by mutableStateOf("")
    /** The row that gets the focus back after returning to the list. */
    var origin by mutableStateOf<String?>(null)

    var projectName by mutableStateOf<String?>(null)
    var task by mutableStateOf<TaskDetails?>(null)
    /** The card was opened from its file in the notes and returns there. */
    var cardFromNote = false

    /** The list of notes without a project is open. */
    var loose by mutableStateOf(false)
    /** Projects that were left at their notes and open there again. The others open at the backlog. */
    var atNotes by mutableStateOf(emptySet<String>())
    /** An open file belongs to the list it came from, everything else shows its folder. */
    val inside get() = review != null || task != null || projectName != null || loose
    /** The file that the user asked to see in its folder. */
    var revealed by mutableStateOf<String?>(null)

    /** The entry of the Inbox that is being sorted out. */
    var review by mutableStateOf<ReviewEntry?>(null)
    /** The thought that has just been written down, until the notice about it is gone. */
    var capturedId by mutableStateOf<String?>(null)
    /** What an entry of the Inbox has just become, until the notice about it is gone. */
    var filed by mutableStateOf<Filed?>(null)
    fun quiet() {
        capturedId = null
        filed = null
    }
    /** The project that the lists were read for. */
    @Volatile var lastProject: String? = null

    // What was read last.

    var files by mutableStateOf(emptyList<Item>())
        private set
    var rows by mutableStateOf(emptyList<FileRow>())
        private set
    /** False when the folder could not be read, so that it is not shown as empty. */
    var listed by mutableStateOf(true)

    var board by mutableStateOf<Backlog?>(null)
    /** The note that keeps the lists from loading. */
    var problem by mutableStateOf<String?>(null)

    /** Set while the notes are read for the first time. There are no lists until all of them are. */
    var reading by mutableStateOf<Reading?>(null)
    /** What was opened, until its notes are counted. */
    var arrived: String? = null

    fun list(items: List<Item>?) {
        files = items.orEmpty()
        rows = fileRows(files)
        listed = items != null
    }

    /** Called after every look at the lists, see Checker. */
    var follow: (pending: Boolean) -> Unit = {}

    /** Another vault, or none. Its place starts empty. */
    fun enter(next: Browser?, scenarios: BoardController?) {
        storage = next
        workflow = scenarios
        review = null
        loose = false
        atNotes = emptySet()
        revealed = null
        quiet()
    }
}
