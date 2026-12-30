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
        writer.left = { [weak self] in self?.keep($0) }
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

    /// What the text view shows already. During a short step it is taken over right after it.
    func follow(_ text: String, session: Int) {
        if session == opened { writer.follow(text) }
    }

    /// Letters that were typed while a step has left their note. They stay with it as its unsaved text.
    private func keep(_ typed: Writer.Typed) {
        let doc = typed.doc
        func lose() {
            let letters = typed.letters
            guard !letters.isEmpty else { return writer.refuse() }
            writer.message = localized("Not added, because the note has changed: “%@”", letters)
            writer.announce(writer.message)
        }
        guard let own = session.own, writer.vault == typed.vault, let id = doc.version?.noteId, writer.doc?.id.path != doc.id.path else {
            return lose()
        }
        let around = session.window.around(document: doc)
        let (path, source) = (doc.id.path, doc.source)
        writer.read(
            { () -> [VaultCore.Document] in
                let read = source ? own.notes.readSource(path: path) : own.notes.read(path: path)
                guard let fresh = read.document, fresh.version?.noteId == id, !fresh.conflict, let text = typed.onto(fresh.initial),
                    fresh.checkpoint(value: text)
                else { return [] }
                around?.read()
                return [fresh]
            },
            apply: { [self] found in
                guard let fresh = found.first else { return lose() }
                // Only the lists learn about it. The window stays where it is.
                let outcome = Outcome(
                    document: fresh, reply: .unchanged, success: false, status: .ok, removed: false, drafted: true, draftLeft: true)
                session.send(WindowIntentWritten(outcome: outcome, around: around))
                // The card of the same note shows its text and has to know that there is more of it.
                if case .card(id) = session.place?.pick {
                    writer.command("reload") { [session] in session.send(WindowIntentReload.shared) }
                }
                let title = fresh.describe()?.displayTitle ?? TextsKt.fileTitle(name: fresh.id.name)
                writer.message = localized("What you typed last stays with “%@” as unsaved text.", title)
                writer.announce(writer.message)
            })
    }

    /// The command was meant for the note that is open now, and with a text also for exactly this text.
    private func command(
        _ name: String, text: String? = nil, stuck: Bool = false, again: Bool = false, _ step: @escaping (NoteController) -> Void
    ) {
        let session = opened
        writer.command(
            name, String(session), stuck: stuck, again: again,
            fits: { [weak self] in
                guard let self, opened == session else { return false }
                return text.map { same($0, self.writer.draft) } ?? true
            }, { [weak self] in if let self { step(self) } })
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
        let session = opened
        writer.afterwards { [self] in
            guard opened == session else { return writer.refuse() }
            guard on != (page != nil), !on || readable else { return }
            self.session.send(WindowIntentRead(on: on))
            self.session.focus(.detail)
        }
    }

    func retryDraft() { command("retry", stuck: true) { $0.writer.retry() } }

    func copyText() {
        PlainText.finish()
        NSPasteboard.general.clearContents()
        if NSPasteboard.general.setString(writer.shown, forType: .string) {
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
    func toggleSource() { command("source", text: writer.shown) { $0.turn() } }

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
        guard field == opened else { return }
        // My text goes into the copy as it is by then. The other answer destroys it, so it must be the text that was asked about.
        command("settle", text: keepMine ? nil : writer.shown, stuck: true) { $0.resolve(keepMine: keepMine) }
    }

    private func resolve(keepMine: Bool) {
        guard let doc = writer.doc else { return }
        writer.settle(keepMine: keepMine, around: around(doc)) { [self] result, around in
            if result.success {
                marks[Exact(result.document.id.path)] = marks[Exact(doc.id.path)]
                show(result.removed ? nil : result.document, result.message)
            }
            session.send(WindowIntentWritten(outcome: result, around: around))
        }
    }

    /// The saved text again, at the same place. Only the text that was asked about is given up.
    func discard() { command("discard", text: writer.shown, stuck: true) { $0.giveUp() } }

    private func giveUp() {
        guard let doc = writer.doc else { return }
        writer.discard(around: around(doc)) { [self] result, around in
            if result.success { show(result.document, result.message) }
            session.send(WindowIntentWritten(outcome: result, around: around))
        }
    }

    func save() { command("save", stuck: true, again: true) { $0.write() } }

    private func write() {
        guard let doc = writer.doc else { return }
        writer.save(around: around(doc)) { [self] in session.send(WindowIntentWritten(outcome: $0, around: $1)) }
    }
}
