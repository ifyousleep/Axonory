package com.ifyou.axonory.ui.inbox

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.ifyou.axonory.inbox.InboxIntent
import com.ifyou.axonory.inbox.InboxLabel
import com.ifyou.axonory.inbox.InboxStore
import com.ifyou.axonory.inbox.Review
import com.ifyou.axonory.inbox.Sorting
import com.ifyou.axonory.texts.STILL_READING
import com.ifyou.axonory.texts.message
import com.ifyou.axonory.texts.returnedText
import com.ifyou.axonory.texts.unreturnedText
import com.ifyou.axonory.ui.Session
import com.ifyou.axonory.ui.StoreHolder
import com.ifyou.axonory.window.Place
import com.ifyou.axonory.window.Relocated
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

    /** The field owns its text and selection, so typing never waits for the store. */
    val input = TextFieldState()
    private var reporting = false
    private val watch = store.watch({ if (it.thought.open) follow(it.thought.text) }, {})

    /** The next thought starts anew. A page that is going away keeps its text. */
    private fun follow(text: String) {
        if (!reporting && !input.text.contentEquals(text)) input.setTextAndPlaceCursorAtEnd(text)
    }

    /** Reports what is typed for as long as the field is on the screen. */
    suspend fun observe() = snapshotFlow { input.text.toString() }.collect(::type)

    /** Flushes any text typed since the last observation before the process saves state or leaves. */
    fun syncInput() {
        val current = thought ?: return
        val text = input.text.toString()
        if (text != current.text) type(text)
    }

    /** What stopped the last attempt before there was a result. */
    private var lost by mutableStateOf("")

    /** Why the thought is not in the Inbox for sure. */
    val failure get() = held.state.thought.unsent?.let { unsent ->
        unsent.result?.let {
            if (it.pending) STILL_READING else it.message
        }.orEmpty().ifBlank { lost }.ifBlank { session.strings.entryNotConfirmed }
    }

    /** The window is gone. */
    fun end() {
        watch.stop()
        stay.stop()
        held.close()
    }

    fun startThought() {
        if (writer.busy || writer.document != null || !session.state.working) return
        session.send(WindowIntent.Quiet)
        held.send(InboxIntent.Compose(open = true))
    }

    /** A field that is going away may still report its text. */
    fun type(text: String) {
        if (writer.busy || thought == null) return
        if (!input.text.contentEquals(text)) input.setTextAndPlaceCursorAtEnd(text)
        reporting = true // the field may be ahead of this text already
        held.send(InboxIntent.Type(text))
        reporting = false
    }

    fun capture() {
        lost = ""
        type(input.text.toString())
        held.send(InboxIntent.Capture)
    }
    fun check() = held.send(InboxIntent.Check)
    fun checked() = held.send(InboxIntent.Checked)
    fun drop() = held.send(InboxIntent.Drop)

    /** The entry that is being sorted out. */
    val entry get() = session.place?.takeIf { it.route == Route.Inbox }?.card
    val sorting get() = Sorting(session.state, held.state)

    /** Something was typed for the entry. */
    fun filled(id: String) = sorting.typed(id)
    fun edit(id: String, change: (Review) -> Review) {
        if (!writer.busy && entry == id) held.send(InboxIntent.Edit(id, change(sorting.review(id))))
    }
    fun file(id: String) = held.send(InboxIntent.File(id))

    /** The notice about a filed entry can also take the filing back. */
    fun undoes(moved: Relocated) = held.state.undoes(moved)
    fun undo() = held.send(InboxIntent.Undo)

    /** Where an entry has just come back. */
    private var back by mutableStateOf<Place?>(null)

    /** The notice about it ends by itself, or as soon as the window goes elsewhere. */
    val returned get() = back != null
    private val stay = session.window.watch({ if (it.place != back) back = null }, {})

    /** How many thoughts have been written down or filed so far. */
    var settled by mutableIntStateOf(0)
        private set

    fun finishReturned() {
        back = null
    }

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

            is InboxLabel.Returned -> {
                val name = label.name
                if (name == null) back = session.window.state.place else writer.message = returnedText(name)
            }

            is InboxLabel.Unreturned -> writer.message = unreturnedText(label.refused, label.again)

            // A notice of its own tells it.
            InboxLabel.Captured, is InboxLabel.Filed -> {
                back = null
                settled++
            }
        }
    }
}
