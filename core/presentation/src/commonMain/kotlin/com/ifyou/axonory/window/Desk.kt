package com.ifyou.axonory.window

import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.notes.Document
import com.ifyou.axonory.notes.Notes
import com.ifyou.axonory.notes.VaultResult
import com.ifyou.axonory.presentation.Attempt
import com.ifyou.axonory.presentation.Queue
import com.ifyou.axonory.presentation.Then
import com.ifyou.axonory.presentation.store
import com.ifyou.axonory.vault.Status
import com.ifyou.axonory.views.BoardResult
import com.ifyou.axonory.workflow.NoteStore

/** An open vault as the platform knows it. */
interface Browser {
    /** Tells the vaults apart, the demo included. */
    val key: String
    val label: String
    val notes: Notes

    /** The notes lie in a folder of the user, which does not take every name. */
    val portable: Boolean
}

/** A note that was just read, with its properties. */
class Page(val document: Document, val note: KnowledgeNote?)

/** Tells whether reading may go on. */
interface Go {
    fun on(): Boolean
}

/** Reading that nobody waits for. */
interface Idle {
    /** On the main thread, right before the reading. */
    fun prepare()

    /** Away from it. Null when it had to make way and starts again later. */
    fun read(go: Go): Then?
}

/** The writer of the window and the text of the open note. Both live on the platform. */
interface Desk : Queue {
    val document: Document?

    /** The open text differs from its file, or a conflict waits for a choice. */
    val locked: Boolean

    /** The text on the screen, unfinished input included. */
    fun text(): String

    /** What the window tells the user. Its words belong to the platform. */
    var message: String

    /** Null closes the note. Kept returns to the place in the text where the user has left it. */
    fun show(page: Page?, kept: Boolean)

    /** The open note was read again. The text on the screen may be newer. */
    fun refresh(page: Page)

    /** A step beside the open note. Typing stays possible. */
    fun beside(attempt: Attempt, work: () -> Then, failed: () -> Unit)

    /** Reads something that no step waits for. */
    fun aside(work: () -> Then)

    /** Runs the latest durable background write on the single writer queue without blocking typing. */
    fun keep(work: () -> Then)

    /** Runs the step now, or drops it, or keeps the newest one until the writer is free. */
    fun next(step: () -> Unit)

    /** The work runs whenever the writer is free. A newer work replaces it, null only stops it. */
    fun whenIdle(work: Idle?)

    /** Back to the main thread. */
    fun post(change: () -> Unit)
}

/** A vault that is about to be shown. */
class Arrival(
    val vault: Browser,
    /** The notes for the scenarios. Null for the demo, which has none. */
    val store: NoteStore?,
    val place: Place,
    /** The last places in the other parts of the window. */
    val others: List<Place>,
    /** Projects that were left at their notes. */
    val atNotes: Set<String>,
    /** The header of the open file is shown, too. */
    val whole: Boolean,
    /** Said again once a vault that is new on this device has been read. */
    val greeting: String?,
)

/** Empty when there is nothing to open, as before the first choice of a vault. */
class Found(val arrival: Arrival?)

/** The way into a vault. What was begun in the last one ends here. */
interface Door {
    /** Away from the main thread. */
    @Throws(Exception::class)
    fun open(): Found

    /** The window is about to leave the last vault. */
    fun leaving()

    /** The window shows the vault, or stays as it was without an arrival. */
    fun entered(arrival: Arrival?, lists: BoardResult?)
    fun failed()
}

/** A file could not be read or written, and the vault knows why. */
class Unread(val result: VaultResult) : Exception(result.problem.toString())

internal fun VaultResult.checked() = apply { if (status != Status.OK) throw Unread(this) }
