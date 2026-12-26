package com.ifyou.axonory.ui.inbox

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.TextFieldValue
import com.ifyou.axonory.inbox.InboxIntent
import com.ifyou.axonory.inbox.InboxLabel
import com.ifyou.axonory.inbox.Review
import com.ifyou.axonory.inbox.Sorting
import com.ifyou.axonory.inbox.store.InboxStore
import com.ifyou.axonory.texts.STILL_READING
import com.ifyou.axonory.texts.message
import com.ifyou.axonory.ui.Session
import com.ifyou.axonory.ui.StoreHolder
import com.ifyou.axonory.ui.TextFieldHolder
import com.ifyou.axonory.window.Route
import com.ifyou.axonory.window.WindowIntent

/** Thoughts: writing them down and filing them from the Inbox. The commands belong to the shared store. */
@Stable
internal class InboxController(private val session: Session) {
    private val writer = session.writer
    val store = InboxStore(session.window)
    private val held = StoreHolder(store) { tell(it) }

    /** Null while nothing is being written down. */
    val thought get() = held.state.thought.takeIf { it.open }
    private val field = TextFieldHolder()
    val input get() = field.of(held.state.thought.text)

    /** What stopped the last attempt before there was a result. */
    private var lost by mutableStateOf("")

    /** Why the thought is not in the Inbox for sure. */
    val failure get() = held.state.thought.unsent?.let { unsent ->
        unsent.result?.let {
            if (it.pending) STILL_READING else it.message
        }.orEmpty().ifBlank { lost }.ifBlank { session.strings.entryNotConfirmed }
    }

    /** The window is gone. */
    fun end() = held.close()

    fun startThought() {
        if (writer.busy || writer.document != null || !session.state.working) return
        session.send(WindowIntent.Quiet)
        held.send(InboxIntent.Compose(open = true))
    }

    /** A field that is going away may still report its text. */
    fun type(value: TextFieldValue) {
        if (writer.busy || thought == null) return
        field.put(value)
        held.send(InboxIntent.Type(value.text))
    }

    fun capture() {
        lost = ""
        held.send(InboxIntent.Capture)
    }
    fun check() = held.send(InboxIntent.Check)
    fun checked() = held.send(InboxIntent.Checked)
    fun drop() = held.send(InboxIntent.Drop)

    /** The entry that is being sorted out. */
    val entry get() = session.place?.takeIf { it.route == Route.Inbox }?.card
    val sorting get() = Sorting(session.state, held.state)

    /** Something was typed for the entry. */
    fun filled(id: String) = held.state.reviews[id]?.let { it.title.isNotEmpty() || it.name != null } == true
    fun edit(id: String, change: (Review) -> Review) {
        if (!writer.busy && entry == id) held.send(InboxIntent.Edit(id, change(sorting.review(id))))
    }
    fun file(id: String) = held.send(InboxIntent.File(id))

    /** The entry stays in the Inbox, what was typed for it does not. */
    fun leave(id: String) {
        held.send(InboxIntent.Edit(id, null))
        session.send(WindowIntent.Back)
    }

    private fun tell(label: InboxLabel) {
        when (label) {
            is InboxLabel.Uncaptured -> {
                lost = writer.message
                writer.message = ""
            }

            is InboxLabel.Unfiled -> if (label.gone) writer.message = session.strings.missEntry

            InboxLabel.Captured, is InboxLabel.Filed -> Unit // a notice tells it
        }
    }
}
