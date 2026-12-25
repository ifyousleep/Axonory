import SwiftUI
import VaultCore

/// Lists around the open note after its file changed. Failure to read them does not undo the change.
typealias Around = (files: [Item]?, result: BoardResult?)

/// The open note in its text view.
@Observable final class NoteController {
    private let session: Session
    private let writer: Writer
    /// Identity of the text view. A save keeps it, together with the cursor, focus and undo history.
    private(set) var opened = 0
    /// Where the reader was in every note opened since the vault was chosen.
    @ObservationIgnored var marks = [Exact: Mark]()
    /// The place in the text while the whole file is shown.
    @ObservationIgnored private var aside: Mark?

    init(_ session: Session) { (self.session, writer) = (session, session.writer) }

    func show(_ next: VaultCore.Document?, _ text: String = "") {
        let typing = next != nil && PlainText.typing
        if next?.source != true { aside = nil }
        writer.show(next, text)
        opened += 1
        if typing, session.wanted == nil { session.wanted = .detail } // the new text view takes over the keyboard
    }

    /// A text view that is on its way out still reports, so it names its session.
    func edit(_ text: String, session: Int) {
        if session == opened { writer.type(text) }
    }

    func retryDraft() { writer.retry() }

    func copyText() {
        PlainText.finish()
        NSPasteboard.general.clearContents()
        writer.message = NSPasteboard.general.setString(writer.draft, forType: .string) ? "Текст скопирован" : "Текст не скопирован"
        writer.announce(writer.message)
    }

    /// Switch between the text alone and the whole file with its header.
    func toggleSource() {
        guard let own = session.own, let doc = writer.doc else { return }
        let key = Exact(doc.id.path)
        writer.transition({
            let path = doc.id.path
            return try (doc.source ? own.notes.read(path: path) : own.notes.readSource(path: path))
                .checked().document
        }) { target in
            // YAML opens at its beginning. Without it the text returns to its place.
            if doc.source { self.marks[key] = self.aside ?? self.marks[key] }
            self.aside = doc.source ? nil : self.marks[key]
            if !doc.source { self.marks[key] = nil }
            if let target { self.show(target, target.notice?.text ?? "") }
            self.session.wanted = .detail
        }
    }

    private func surroundings(_ doc: VaultCore.Document) -> () -> Around {
        let store = session.store, controller = session.controller
        let project = session.place?.project, id = doc.version?.noteId
        return {
            var result = controller?.glance(project: project)
            // The text may have taken the last note of a project away. Then the lists of its new project are needed.
            if let project, let board = result?.board, !board.projects.contains(where: { Exact($0) == Exact(project) }),
               let next = id.flatMap({ board.note(id: $0) })?.project { result = controller?.glance(project: next) }
            return (try? store?.list(doc.id.folder), result)
        }
    }

    private func refresh(_ around: Around) {
        if let items = around.files { session.files = items }
        if let result = around.result { session.accept(result) }
    }

    /// Keeps the row of a file that has just been written, possibly as a new one.
    private func follow(_ doc: VaultCore.Document?) {
        guard var next = session.place else { return }
        if case .folder = next.route {
            next.pick = doc.map { .note(Exact($0.id.path)) }
        } else if let id = doc?.version?.noteId {
            next.pick = .card(id)
            // The text may have named another project, and the old one may be gone with it.
            if let board = session.board, let note = board.note(id: id) {
                let project = note.project.map(Exact.init), here = next.project.map(Exact.init)
                if let here, !board.projects.contains(where: { Exact($0) == here }) {
                    if let route = home(note) { next.route = route }
                } else if let project, project != here, here != nil || next.route == .loose, note.type != "project", note.inboxPreview == nil {
                    session.moved = (id, project, note.type == "task", false)
                }
            }
        } else {
            (next.pick, next.source) = (nil, false)
        }
        if next.route != session.place?.route { session.tag = nil }
        if case .notes(let name) = next.route { session.atNotes.insert(name) }
        session.place = next
        session.remember()
    }

    /// The list a note belongs to by its text. None when the text cannot be understood.
    private func home(_ note: KnowledgeNote) -> Route? {
        if note.inboxPreview != nil { return .inbox }
        guard let project = note.project.map(Exact.init) else { return note.plain ? .loose : nil }
        return note.type == "task" ? .project(project) : .notes(project)
    }

    func settle(keepMine: Bool, session field: Int) {
        guard field == opened, let doc = writer.doc else { return }
        writer.settle(keepMine: keepMine, around: surroundings(doc)) { result, around in
            self.refresh(around)
            guard result.success else { return }
            self.marks[Exact(result.document.id.path)] = self.marks[Exact(doc.id.path)]
            self.show(result.removed ? nil : result.document, result.message)
            self.follow(self.writer.doc)
        }
    }

    func save() {
        guard let doc = writer.doc else { return }
        writer.save(around: surroundings(doc)) { result, around in
            self.refresh(around)
            if result.success { self.follow(result.document) } // a conflict may have opened a copy
        }
    }
}
