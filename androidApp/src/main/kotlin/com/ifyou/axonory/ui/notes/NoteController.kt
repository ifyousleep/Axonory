package com.ifyou.axonory.ui.notes

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.ifyou.axonory.files.checked
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.notes.Document
import com.ifyou.axonory.texts.displayTitle
import com.ifyou.axonory.texts.fileTitle
import com.ifyou.axonory.texts.message
import com.ifyou.axonory.texts.text
import com.ifyou.axonory.ui.Session
import com.ifyou.axonory.window.Page
import com.ifyou.axonory.window.Route
import com.ifyou.axonory.window.WindowIntent

private val Document.key get() = version?.noteId ?: id.path

/** Where the user has left a note. After a restart only the positions are known. */
internal class Mark(private val key: String?, private val text: String?, val selection: TextRange, val anchor: Int) {
    fun preview(id: String): String? {
        val body = text?.takeIf { key == id } ?: return null
        val start = anchor.coerceIn(0, body.length)
        return body.substring(start, start + minOf(4096, body.length - start))
    }

    fun of(doc: Document) = key == null || key == doc.key

    fun on(next: String): TextFieldValue {
        val value = if (text == null) TextFieldValue(next, selection) else TextFieldValue(text, selection).withText(next)
        // A caret that lost its place would pull the page back to the top.
        return if (value.selection == TextRange.Zero) value.copy(selection = TextRange(anchor.coerceIn(0, next.length))) else value
    }
}

/** The note editor: the open note and its text field. */
@Stable
internal class NoteController(private val session: Session) {
    private val writer = session.writer
    val document get() = writer.document
    val textState get() = writer.draftState
    val draft get() = writer.draft
    val status get() = writer.status
    val saving get() = writer.saving

    /** The first visible character. It survives a new width, unlike an offset in pixels. */
    var anchor = 0
    var typing = false

    /** Identity of the text field. A save keeps it, together with the cursor and focus. */
    var opened by mutableIntStateOf(0)
        private set

    /** The saved note behind the text. Null when it cannot be described. */
    private var known by mutableStateOf<KnowledgeNote?>(null)
    val title get() = known?.displayTitle ?: fileTitle(document?.id?.name.orEmpty())

    /** The open file is a task that has a card. A row of a project or of the Inbox is one already. */
    val card get() = known?.takeIf { it.isCard && session.place?.route is Route.Folder }

    /** The project of the open note can be chosen. */
    val assignable get() = known?.assignable == true && document?.version != null

    private var left: Mark? = null

    fun preview(id: String) = left?.preview(id)

    /** The place in the open note or in the one that was open last. */
    val mark get() = writer.document?.let { Mark(it.key, writer.draft.text, writer.draft.selection, anchor) } ?: left

    init {
        session.desk.attachPagePresenter(::show)
    }

    /** The window shows the note next, in the vault that it was left in. */
    fun restore(mark: Mark?) {
        writer.close()
        left = mark
    }

    /** Null closes the note. Kept returns to the place where the user has left it. */
    fun show(page: Page?, kept: Boolean) {
        left = mark
        if (page == null) {
            writer.close()
            known = null
            return
        }
        val doc = page.document
        val before = left?.takeIf { kept && it.of(doc) }
        open(page, before?.on(doc.initial) ?: TextFieldValue(doc.initial), before?.anchor ?: 0)
    }

    private fun open(page: Page, value: TextFieldValue, top: Int) {
        val doc = page.document
        writer.open(doc, value)
        known = page.note
        // A managed note reports recovery and conflicts through its status.
        writer.message = if (doc.version == null) doc.notice?.text.orEmpty() else ""
        anchor = top.coerceIn(0, value.text.length)
        typing = false
        opened++
    }

    suspend fun observeEdits(field: TextFieldState) = writer.observeEdits(field)

    fun edit(field: Int, value: TextFieldValue) {
        if (field == opened) writer.type(value)
    }

    fun retryDraft() = writer.retry()

    fun save() {
        val doc = writer.document ?: return
        val around = session.window.around(doc)
        writer.save({ outcome ->
            around?.read()
            outcome.document.describe()
        }) { outcome, note ->
            known = note
            // A demo conflict continues in a copy.
            if (outcome.document.id != doc.id) writer.message = outcome.message
            session.send(WindowIntent.Written(outcome, around))
        }
    }

    fun acceptDisk() = settle(copy = false)
    fun saveCopy() = settle(copy = true)

    /** The saved text again, at the same place. */
    fun discard() {
        val around = session.window.around(writer.document ?: return)
        writer.discard({ outcome ->
            around?.read()
            Page(outcome.document, outcome.document.describe())
        }) { outcome, page ->
            if (outcome.success) show(page, kept = true)
            session.send(WindowIntent.Written(outcome, around))
            writer.message = if (outcome.success || outcome.document.conflict) "" else outcome.message
        }
    }

    /** A note that is gone by then leads back to where it was opened. */
    private fun settle(copy: Boolean) {
        val around = session.window.around(writer.document ?: return)
        writer.settle({ outcome ->
            around?.read()
            outcome.document.takeUnless { outcome.removed }?.let { Page(it, it.describe()) }
        }, copy) { outcome, page ->
            if (outcome.success || outcome.removed) show(page, kept = false)
            session.send(WindowIntent.Written(outcome, around))
            writer.message = outcome.message
        }
    }

    /** Switch between the text alone and the whole file with its header. */
    fun toggleSource() {
        val store = session.own ?: return
        val doc = writer.document ?: return
        val value = writer.draft
        val top = anchor
        writer.perform(session.strings.couldNotReopenNote, {
            val result = if (doc.source) store.notes.read(doc.id.path) else store.notes.readSource(doc.id.path)
            requireNotNull(result.checked().document).let { Page(it, it.describe()) }
        }) {
            val next = it.document.initial
            // From the very top the header itself should come into view.
            open(it, value.withText(next), if (top == 0) 0 else TextFieldValue(value.text, TextRange(top)).withText(next).selection.start)
        }
    }
}
