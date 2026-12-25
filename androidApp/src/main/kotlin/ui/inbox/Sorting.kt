package com.ifyou.axonory.ui.inbox

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ifyou.axonory.views.Backlog

/** The entry of the Inbox that is being sorted out, and the notices about the last ones. */
internal class Sorting {
    var review by mutableStateOf<ReviewEntry?>(null)
        private set
    /** The thought that has just been written down, until the notice about it is gone. */
    var capturedId by mutableStateOf<String?>(null)
        private set
    /** What an entry has just become, until the notice about it is gone. */
    var filed by mutableStateOf<Filed?>(null)
        private set

    fun open(entry: ReviewEntry?) {
        review = entry
    }

    /** The lists were read again, and the entry may have changed. */
    fun refresh(board: Backlog?) {
        review = review?.refreshed(board)
    }

    fun captured(id: String) {
        capturedId = id
    }

    fun filed(entry: Filed?) {
        filed = entry
    }

    /** The next step of the user takes the notices away. */
    fun quiet() {
        capturedId = null
        filed = null
    }
}
