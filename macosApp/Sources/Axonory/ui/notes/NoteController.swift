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
    /// The editor behind the page of the open note.
    @ObservationIgnored private(set) var kept = PlainText.Kept()
    /// The note was read before its header was shown.
    @ObservationIgnored private var paged = false
    /// The question before the unsaved text of the open note is given up.
    var discarding = false

    init(_ session: Session) {
        (self.session, writer) = (session, session.writer)
        session.desk.notes = self
    }

    func show(_ next: VaultCore.Document?, _ text: String = "") {
        let typing = next != nil && PlainText.typing
        if next?.source != true { aside = nil }
        if next?.id.path != writer.doc?.id.path { paged = false }
        writer.show(next, text)
        opened += 1
        kept = PlainText.Kept()
        discarding = false
        if typing, session.wanted == nil { session.focus(.detail) }  // the new text view takes over the keyboard
    }

    /// A text view that is on its way out still reports, so it names its session.
    /// A busy window refuses the text.
    func edit(_ text: String, session: Int) {
        if session == opened { writer.type(text) }
    }

    /// What the text view shows already. It asks before every key, but not before an undo,
    /// so the text of an undo during a short step is taken over right after it.
    func follow(_ text: String, session: Int) {
        guard session == opened, !writer.idle else { return edit(text, session: session) }
        whenFree { $0.edit(text, session: session) }
    }

    /// The command was meant for the note that is open now. A step that brings another one takes the command away.
    private func whenFree(_ step: @escaping (NoteController) -> Void) {
        let session = opened
        writer.afterwards { [weak self] in
            if let self, self.opened == session { step(self) }
        }
    }

    /// The page of the open note. Its header is only for the editor.
    var page: Details? { writer.doc.flatMap { $0.source ? nil : session.page } }

    /// The row is a note and not the source of a card.
    var pageable: Bool {
        guard writer.doc != nil, let place = session.place else { return false }
        if case .note = place.pick { return true }
        return place.opensText
    }

    /// There is something to read, and no conflict about a text of the user.
    var readable: Bool {
        guard pageable, let doc = writer.doc, !doc.source, !doc.conflict || writer.clean && !writer.stored else { return false }
        return !writer.blank && !writer.long
    }

    /// The page or the editor, at the same place of the text.
    func read(_ on: Bool) {
        guard on != (page != nil), !on || readable else { return }
        session.send(WindowIntentRead(on: on))
        session.focus(.detail)
    }

    func retryDraft() { writer.retry() }

    func copyText() {
        PlainText.finish()
        NSPasteboard.general.clearContents()
        if NSPasteboard.general.setString(writer.draft, forType: .string) {
            writer.succeed(localized("Text copied"))
        } else {
            writer.message = localized("Could not copy text")
        }
        writer.announce(writer.message)
    }

    /// The command that shows the whole file or leaves it. In a card it belongs to the description.
    func wholeTitle(_ shown: Bool) -> String {
        guard case .project = session.place?.route else { return shown ? localized("Hide Properties") : localized("Edit Properties") }
        return shown ? localized("Back to Description") : localized("Edit Markdown File")
    }

    /// Switch between the text alone and the whole file with its header.
    func toggleSource() { whenFree { $0.turn() } }

    private func turn() {
        guard let own = session.own, let doc = writer.doc else { return }
        let key = Exact(doc.id.path)
        let fitting = session.window.fitting()
        writer.transition(
            { () -> VaultCore.Document? in
                let path = doc.id.path
                let read = try (doc.source ? own.notes.read(path: path) : own.notes.readSource(path: path)).checked()
                // This runs on the queue of the writer. A closure in here would belong to the main actor and stop the app.
                guard let target = read.document else { return nil }
                return fitting.of(document: target)
            },
            apply: { target in
                // YAML opens at its beginning. Without it the text returns to its place.
                if doc.source { self.marks[key] = self.aside ?? self.marks[key] }
                self.aside = doc.source ? nil : self.marks[key]
                if !doc.source { self.marks[key] = nil }
                let read = self.session.page != nil
                if let target { self.show(target, target.notice?.text ?? "") }
                if doc.source ? self.paged : read { self.session.send(WindowIntentRead(on: doc.source)) }
                self.paged = !doc.source && read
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

    func save() { whenFree { $0.write() } }

    private func write() {
        guard let doc = writer.doc else { return }
        writer.save(around: around(doc)) { [self] in session.send(WindowIntentWritten(outcome: $0, around: $1)) }
    }
}
