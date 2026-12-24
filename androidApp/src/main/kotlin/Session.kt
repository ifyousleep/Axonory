package com.ifyou.axonory

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ifyou.axonory.files.Browser
import com.ifyou.axonory.files.WorkingBrowser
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
    var workflow: BoardController? = null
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

    /** The entry of the Inbox that is being sorted out. */
    var review by mutableStateOf<ReviewEntry?>(null)
    /** The thought that has just been written down, until the notice about it is gone. */
    var capturedId by mutableStateOf<String?>(null)
    /** The project that the lists were read for. */
    var lastProject: String? = null

    // What was read last.

    var files by mutableStateOf(emptyList<Item>())
    /** False when the folder could not be read, so that it is not shown as empty. */
    var listed by mutableStateOf(true)

    var board by mutableStateOf<Backlog?>(null)
    /** The note that keeps the lists from loading. */
    var problem by mutableStateOf<String?>(null)

    fun list(items: List<Item>?) {
        files = items.orEmpty()
        listed = items != null
    }

    /** Another vault, or none. Its place starts empty. */
    fun enter(next: Browser?, scenarios: BoardController?) {
        storage = next
        workflow = scenarios
        review = null
        capturedId = null
    }
}
