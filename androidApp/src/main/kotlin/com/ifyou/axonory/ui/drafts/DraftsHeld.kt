package com.ifyou.axonory.ui.drafts

import com.ifyou.axonory.drafts.DraftIntent
import com.ifyou.axonory.drafts.DraftLabel
import com.ifyou.axonory.drafts.DraftState
import com.ifyou.axonory.drafts.DraftStore
import com.ifyou.axonory.knowledge.KnowledgeNote
import com.ifyou.axonory.texts.message
import com.ifyou.axonory.ui.Editor
import com.ifyou.axonory.ui.Session
import com.ifyou.axonory.ui.StoreHolder

internal typealias DraftsHeld = StoreHolder<DraftIntent, DraftState, DraftLabel>

internal fun draftsOf(session: Session): DraftsHeld = StoreHolder(DraftStore(session.window)) {
    when (it) {
        // A page without its warning says enough, and so does the editor that opens with a conflict.
        is DraftLabel.Settled -> with(it.outcome) {
            if (!document.conflict && (!success || draftLeft)) session.writer.message = message
        }
    }
}

/** The ways out of a page that is locked by unsaved text. */
internal fun Editor.draftActions(note: KnowledgeNote) = DraftActions(
    open = { if (!busy) navigator.openFile() },
    save = { drafts.send(DraftIntent.Save(note)) },
    discard = { drafts.send(DraftIntent.Ask(note)) },
)
