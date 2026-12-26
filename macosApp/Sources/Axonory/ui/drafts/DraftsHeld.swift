import SwiftUI
import VaultCore

typealias DraftsHeld = StoreHolder<any DraftIntent, DraftState, any DraftLabel>

extension DraftsHeld {
    convenience init(_ session: Session) {
        let writer = session.writer
        self.init(DraftStore(window: session.window)) {
            guard let settled = $0 as? DraftLabelSettled, !settled.outcome.document.conflict else { return }  // the editor tells about it
            // A card without its warning says enough.
            if !settled.outcome.success || settled.outcome.draftLeft { writer.message = settled.outcome.message }
            writer.announce(settled.outcome.message)
        }
    }

    func save(_ note: KnowledgeNote) { send(DraftIntentSave(note: note)) }
    func ask(_ note: KnowledgeNote) { send(DraftIntentAsk(note: note)) }
}

extension Editor {
    /// The note whose unsaved text is about to be given up, from a card or from the editor.
    var discarding: String? {
        if let note = drafts.state.discarding { return note.displayTitle }
        guard notes.discarding, let doc = writer.doc else { return nil }
        return writer.header?.displayTitle ?? TextsKt.fileTitle(name: doc.id.name)
    }

    func keepDraft() {
        notes.discarding = false
        if drafts.state.discarding != nil { drafts.send(DraftIntentKeep.shared) }
    }

    func discardDraft() {
        if drafts.state.discarding != nil {
            drafts.send(DraftIntentDiscard.shared)
        } else if notes.discarding {
            notes.discarding = false
            notes.discard()
        }
    }
}
