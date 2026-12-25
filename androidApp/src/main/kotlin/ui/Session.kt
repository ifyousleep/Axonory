package com.ifyou.axonory.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ifyou.axonory.files.Browser
import com.ifyou.axonory.files.WorkingBrowser
import com.ifyou.axonory.ui.inbox.Sorting
import com.ifyou.axonory.ui.notes.OpenFolder
import com.ifyou.axonory.ui.projects.OpenProject
import com.ifyou.axonory.views.BoardController

internal fun joined(vararg parts: String) = parts.filter { it.isNotBlank() }.joinToString("\n")

/** What the parts of the window share: the open vault, the place in it and the lists read from it.
 * Every part changes its own state only. The controllers ask it to, the screens only read. */
internal class Session(val writer: Writer) {
    var storage by mutableStateOf<Browser?>(null)
        private set

    /** Null for the demo, which has neither projects nor an Inbox. */
    val own get() = storage as? WorkingBrowser
    @Volatile var workflow: BoardController? = null
        private set

    var section by mutableStateOf(Section.INBOX)
        private set
    /** The row that gets the focus back after returning to the list. */
    var origin by mutableStateOf<String?>(null)
        private set

    val lists = Lists()
    val folder = OpenFolder()
    val project = OpenProject()
    val sorting = Sorting()

    /** An open file belongs to the list it came from, everything else shows its folder. */
    val inside get() = sorting.review != null || project.task != null || project.name != null || project.loose

    /** Called after every look at the lists, see Checker. */
    var follow: (pending: Boolean) -> Unit = {}

    fun turn(to: Section) {
        section = to
    }

    fun returnTo(row: String?) {
        origin = row
    }

    /** Another vault, or none. Its place starts empty. */
    fun enter(next: Browser?, scenarios: BoardController?) {
        storage = next
        workflow = scenarios
        sorting.open(null)
        sorting.quiet()
        project.enter()
        folder.reveal(null)
    }
}
