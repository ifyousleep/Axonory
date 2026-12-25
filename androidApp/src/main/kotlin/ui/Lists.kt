package com.ifyou.axonory.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ifyou.axonory.views.Backlog

/** The Inbox and the projects as they were read last. */
internal class Lists {
    /** Null until they are read, and when they cannot be. */
    var board by mutableStateOf<Backlog?>(null)
        private set
    /** The project that they were read for. */
    @Volatile var project: String? = null
        private set
    /** The note that keeps them from loading. */
    var problem by mutableStateOf<String?>(null)
        private set

    /** Every command answers with new lists. */
    fun show(board: Backlog?, project: String? = this.project) {
        this.board = board
        this.project = project
    }

    fun blame(note: String?) {
        problem = note
    }
}
