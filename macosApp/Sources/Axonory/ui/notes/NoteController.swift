import SwiftUI
import VaultCore

/// The open note in its text view.
@MainActor
@Observable final class NoteController {
    private let session: Session
    private let writer: Writer
    /// Identity of the text view. A save keeps it, together with the cursor, focus and undo history.
    private(set) var opened = 0
    /// Where the reader was in every note opened since the vault was chosen.
    @ObservationIgnored var marks = [Exact: Mark]()
    /// The place in the text while the whole file is shown.
    @ObservationIgnored private var aside: Mark?
    /// The question before the unsaved text of the open note is given up.
    var discarding = false

    init(_ session: Session) {
        (self.session, writer) = (session, session.writer)
        session.desk.notes = self
    }

    func show(_ next: VaultCore.Document?, _ text: String = "") {
        let typing = next != nil && PlainText.typing
        if next?.source != true { aside = nil }
        writer.show(next, text)
        opened += 1
        discarding = false
        if typing, session.wanted == nil { session.focus(.detail) }  // the new text view takes over the keyboard
    }

    /// A text view that is on its way out still reports, so it names its session.
    func edit(_ text: String, session: Int) {
        if session == opened { writer.type(text) }
    }

    func retryDraft() { writer.retry() }

    func copyText() {
        PlainText.finish()
        NSPasteboard.general.clearContents()
        writer.message =
            NSPasteboard.general.setString(writer.draft, forType: .string) ? localized("Text copied") : localized("Could not copy text")
        writer.announce(writer.message)
    }

    /// Switch between the text alone and the whole file with its header.
    func toggleSource() {
        guard let own = session.own, let doc = writer.doc else { return }
        let key = Exact(doc.id.path)
        writer.transition(
            {
                let path = doc.id.path
                return try (doc.source ? own.notes.read(path: path) : own.notes.readSource(path: path))
                    .checked().document
            },
            apply: { target in
                // YAML opens at its beginning. Without it the text returns to its place.
                if doc.source { self.marks[key] = self.aside ?? self.marks[key] }
                self.aside = doc.source ? nil : self.marks[key]
                if !doc.source { self.marks[key] = nil }
                if let target { self.show(target, target.notice?.text ?? "") }
                self.session.focus(.detail)
            }
        )
    }

    /// The lists are read on the queue right after the file has changed.
    private func around(_ doc: VaultCore.Document) -> () -> Around? {
        let around = session.window.around(document: doc)
        return {
            around?.read()
            return around
        }
    }

    func settle(keepMine: Bool, session field: Int) {
        guard field == opened, let doc = writer.doc else { return }
        writer.settle(keepMine: keepMine, around: around(doc)) { [self] result, around in
            if result.success {
                marks[Exact(result.document.id.path)] = marks[Exact(doc.id.path)]
                show(result.removed ? nil : result.document, result.message)
            }
            session.send(WindowIntentWritten(outcome: result, around: around))
        }
    }

    /// The saved text again, at the same place.
    func discard() {
        guard let doc = writer.doc else { return }
        writer.discard(around: around(doc)) { [self] result, around in
            if result.success { show(result.document, result.message) }
            session.send(WindowIntentWritten(outcome: result, around: around))
        }
    }

    func save() {
        guard let doc = writer.doc else { return }
        writer.save(around: around(doc)) { [self] in session.send(WindowIntentWritten(outcome: $0, around: $1)) }
    }
}
