package com.ifyou.axonory.window

import com.arkivanov.mvikotlin.core.store.Reducer
import com.ifyou.axonory.notes.Document
import com.ifyou.axonory.notes.Outcome
import com.ifyou.axonory.presentation.Feature
import com.ifyou.axonory.presentation.store
import com.ifyou.axonory.views.Backlog
import com.ifyou.axonory.views.BoardResult
import com.ifyou.axonory.views.LinkWay
import com.ifyou.axonory.views.MarkdownLink
import com.ifyou.axonory.views.Removed
import com.ifyou.axonory.workflow.Removal
import com.ifyou.axonory.workflow.WorkflowCommand

sealed interface WindowIntent {
    /** The same place again only moves the keyboard. */
    class Go(val place: Place, val focus: Column?) : WindowIntent

    /** One step back, for a window that shows one thing at a time. */
    data object Back : WindowIntent
    class Turn(val area: Area) : WindowIntent

    /** A file by its path: in the open list of notes when that has it, otherwise in its folder. */
    class Open(val path: String) : WindowIntent

    /** A card and the text of its file are two views of the same row. */
    data object Flip : WindowIntent

    /** Where a link in the text of the open card or page leads. */
    class Follow(val link: MarkdownLink) : WindowIntent

    /** The open note as a page to read, or its text in the editor. Neither changes the text. */
    class Read(val on: Boolean) : WindowIntent

    /** The card or page shows the part that a link has asked for. From now on it stays where the user scrolls it. */
    data object Landed : WindowIntent

    /** From any card or list to its file among the others of the folder. */
    class Reveal(val path: String) : WindowIntent
    data object CloseFiles : WindowIntent

    /** Reads the lists and the open note again. */
    data object Reload : WindowIntent

    /** Gives up the text after the last written draft. */
    data object Discard : WindowIntent

    class Expand(val folder: String, val open: Boolean) : WindowIntent
    class Filter(val tag: String?) : WindowIntent

    /** Null once the window has given the keyboard to the column. */
    class Focus(val column: Column?) : WindowIntent

    /** The notices about finished actions go away. */
    data object Quiet : WindowIntent

    /** The list has given the focus back. From now on it stays where the user scrolls it. */
    data object Returned : WindowIntent

    /** Looks for edits from outside. Returned: the user may have been in another app. */
    class Look(val returned: Boolean) : WindowIntent
    class DecideFiles(val offer: FileOffer, val add: Boolean) : WindowIntent
    data object Stop : WindowIntent
    data object Resume : WindowIntent

    class Enter(val door: Door) : WindowIntent
    data object Leave : WindowIntent

    /** The open note was saved, or its conflict settled. */
    class Written(val outcome: Outcome, val around: Around?) : WindowIntent
}

sealed interface WindowLabel {
    /** The lists were read. Text: a note is open, and the window has no place for more words. */
    class Read(val result: BoardResult, val text: Boolean) : WindowLabel
    class Missed(val miss: Miss, val path: String?) : WindowLabel

    /** Nothing was opened, and the way tells why. The name is what the link says. */
    class Unfollowed(val way: LinkWay, val name: String) : WindowLabel

    /** The note is there, but not the part of it that the link names, so it stands at its beginning. */
    class Unlanded(val heading: String) : WindowLabel

    /** The command was not confirmed. The lists may have come after it. */
    class Refused(val change: WorkflowCommand, val result: BoardResult) : WindowLabel

    /** The command is confirmed, but the window could not be read again. */
    data object Unread : WindowLabel
    class Gone(val removed: Removed, val command: Removal) : WindowLabel

    /** The project that a record of the Inbox was waiting for is there. The record itself has not changed. */
    class Founded(val project: String, val entry: String) : WindowLabel

    /** A vault that was new on this device has been read. */
    class Greeted(val greeting: String, val board: Backlog) : WindowLabel
}

/** The place of the window and what was read for it. Every step to another place goes through here.
 * Columns: the lists stay in sight next to the open row. Pages: a note opens to be read, and is edited on request. */
class WindowStore private constructor(internal val steps: WindowSteps, columns: Boolean, pages: Boolean) :
    Feature<WindowIntent, WindowState, WindowLabel>(
        store("Window", WindowState(columns = columns, pages = pages), { steps }, Reducer { reduce(it) }),
    ) {
    constructor(desk: Desk, columns: Boolean, pages: Boolean = false) : this(WindowSteps(desk), columns, pages)

    /** The open vault, as the platform has handed it over. */
    val vault: Browser? get() = steps.services?.vault
    fun around(document: Document): Around? = steps.note.around(document)

    /** For a text that the platform itself has read again, with its header or without it. */
    fun fitting(): Fitting = steps.fitting()

    /** Persists or clears the unsent capture draft on the writer queue during synchronous shutdown or vault switch. */
    fun keepThought(text: String?): Boolean = runCatching { steps.services?.scenarios?.keepThoughtDraft(text) ?: true }.getOrDefault(false)
}
