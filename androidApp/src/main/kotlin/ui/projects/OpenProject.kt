package com.ifyou.axonory.ui.projects

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Where the user is among the projects: at their list, in a project, at a card or at the notes without a project. */
internal class OpenProject {
    var name by mutableStateOf<String?>(null)
        private set
    var task by mutableStateOf<TaskDetails?>(null)
        private set
    /** The card was opened from its file in the notes and returns there. */
    var cardFromNote = false
        private set
    /** The list of notes without a project is open. */
    var loose by mutableStateOf(false)
        private set
    /** Projects that were left at their notes and open there again. The others open at the backlog. */
    var atNotes by mutableStateOf(emptySet<String>())
        private set

    fun open(name: String?) {
        this.name = name
        loose = false
    }

    /** Null leaves the project at its lists. */
    fun show(task: TaskDetails?) {
        this.task = task
    }

    fun openCard(task: TaskDetails, fromNote: Boolean) {
        open(task.note.project)
        show(task)
        cardFromNote = fromNote
    }

    /** The card is gone, and with it the way back to its file. */
    fun forgetNote() {
        cardFromNote = false
    }

    fun openLoose() {
        close()
        loose = true
    }

    fun prefer(name: String, notes: Boolean) {
        if (notes) atNotes += name else atNotes -= name
    }

    /** One step towards the list of projects. */
    fun back() {
        when {
            task != null -> task = null
            name != null -> name = null
            else -> loose = false
        }
    }

    fun close() {
        name = null
        task = null
        cardFromNote = false
        loose = false
    }

    /** Another vault has projects of its own. */
    fun enter(atNotes: Set<String> = emptySet()) {
        close()
        this.atNotes = atNotes
    }
}
