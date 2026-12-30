import SwiftUI
import VaultCore

typealias DraftsHeld = StoreHolder<any DraftIntent, DraftState, any DraftLabel>

extension DraftsHeld {
    convenience init(_ session: Session) {
        let writer = session.writer
        self.init(
            DraftStore(window: session.window),
            {
                // The editor tells about a conflict.
                guard let settled = $0 as? DraftLabelSettled, !settled.outcome.document.conflict else { return }
                // A card without its warning says enough.
                if !settled.outcome.success || settled.outcome.draftLeft { writer.message = settled.outcome.message }
                writer.announce(settled.outcome.message)
            },
            route: { held, intent, accept in held.route(intent, session, accept) })
    }

    private func route(_ intent: any DraftIntent, _ session: Session, _ accept: @escaping (any DraftIntent) -> Void) {
        let writer = session.writer
        func command(_ name: String, _ note: KnowledgeNote, _ step: @escaping () -> Void) {
            let version = note.version
            // The editor has choices of its own for a text that is open there.
            let fits = { writer.doc == nil && session.board?.note(id: version.noteId)?.version == version }
            writer.command(name, version.noteId, fits: fits, step)
        }
        switch intent {
        case let save as DraftIntentSave: command("save draft", save.note) { accept(save) }
        case let ask as DraftIntentAsk: command("ask discarding", ask.note) { accept(ask) }
        case is DraftIntentDiscard:
            guard let note = state.discarding else { return accept(intent) }
            command("discard draft", note) { [self] in
                // The alert has gone with its button, and its question with it. The answer was given for this note only.
                if state.discarding == nil { accept(DraftIntentAsk(note: note)) }
                guard state.discarding?.version == note.version else { return writer.refuse() }
                accept(intent)
            }
        default: accept(intent)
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
