import SwiftUI
import VaultCore

/// Everything one navigation step reads on the vault queue. The window changes only after all of it succeeded.
struct Screen {
    var place: Place
    var files = [Item]()
    var branches = [Exact: [Exact]]()
    var doc: VaultCore.Document?
    var result: BoardResult?
    var details: Details?
    var trash: [Trashed]?
}

private func cardDetails(_ store: Browser, _ note: KnowledgeNote) -> Details? {
    guard let doc = try? store.open(note.path) else { return nil }
    var text = doc.source ? "" : doc.body
    let heading = "# " + (note.title ?? "")
    if let first = text.split(separator: "\n", maxSplits: 1, omittingEmptySubsequences: false).first,
       first.trimmingCharacters(in: .whitespacesAndNewlines) == heading { text.removeFirst(first.count) }
    text = text.trimmingCharacters(in: .whitespacesAndNewlines)
    if text.count > 4000 { text = text.prefix(4000) + "…" }
    let draft = doc.source || doc.hasDraft || !doc.initial.utf8.elementsEqual(doc.body.utf8)
    return Details(id: note.version.noteId, text: text, obstacle: doc.conflict ? .conflict : draft ? .draft : nil)
}

/// Child folders of the given folder and of each child, so that disclosure triangles are known in advance.
private func level(_ store: Browser, _ folder: String) throws -> [Exact: [Exact]] {
    func children(_ path: String) throws -> [Exact] {
        try store.folders(path).map { Exact(Paths.shared.child(folder: path, name: $0)) }
    }
    let first = try children(folder)
    var result = [Exact(folder): first]
    for child in first { result[child] = (try? children(child.text)) ?? [] } // it reports the trouble when opened
    return result
}

/// Every level that must be open to show the folder in the sidebar.
private func openBranches(_ store: Browser, to folder: String) throws -> [Exact: [Exact]] {
    var result = try level(store, "")
    for part in folder.isEmpty ? [] : ancestors(folder) + [folder] {
        result.merge(try level(store, part)) { $1 }
    }
    return result
}

/// How the lists are read for a place: not at all, as they were confirmed last, or with every file.
enum Look { case none, glance, files }

/// The ways between the sidebar, the lists and the open row. A command moves the window along the same way.
final class Navigator: ObservableObject {
    private let session: Session
    private let notes: NoteController
    private let writer: Writer

    init(_ session: Session, _ notes: NoteController) { (self.session, self.notes, writer) = (session, notes, session.writer) }

    /// Reads a place. A lenient read, used after a restart, settles for the folder or the Inbox.
    static func read(_ store: Browser, _ controller: BoardController?, _ place: Place, board: Backlog? = nil,
                     look: Look, lenient: Bool = false, whole: Bool = false) throws -> Screen {
        func open(_ path: String) throws -> VaultCore.Document {
            guard whole, let own = store as? WorkingBrowser else { return try store.open(path) }
            return try own.notes.readSource(path: path).checked().document!
        }
        let place = place.whole
        var screen = Screen(place: place)
        switch look {
        case .none: break
        case .glance: screen.result = controller?.glance(project: place.project)
        case .files: screen.result = controller?.show(project: place.project, change: nil)
        }
        switch place.route {
        case .folder(let folder):
            do { screen.files = try store.list(folder.text) } catch {
                guard lenient, !folder.text.isEmpty else { throw error }
                return try read(store, controller, Place(route: .folder(Exact(""))), look: look)
            }
            if case .note(let path) = place.pick {
                screen.doc = lenient ? try? store.open(path.text) : try store.open(path.text)
                if screen.doc == nil { screen.place.pick = nil }
            }
            screen.branches = try openBranches(store, to: folder.text)
        case .project, .notes, .loose, .inbox, .problems, .trash:
            if place.route == .trash { screen.trash = controller?.trash().items }
            screen.branches = try openBranches(store, to: "")
            if case .card(let id) = place.pick, let note = (screen.result?.board ?? board)?.note(id: id) {
                if place.source { screen.doc = lenient ? try? open(note.path) : try open(note.path) }
                if screen.doc == nil, place.project != nil { screen.details = cardDetails(store, note) }
            }
            screen.place.source = screen.doc != nil
            if place.opensText, screen.doc == nil { screen.place.pick = nil }
        }
        return screen
    }

    func show(_ screen: Screen) {
        if screen.place.route != session.place?.route { (session.moved, session.tag) = (nil, nil) }
        if screen.place != session.place { session.trouble = nil }
        session.details = screen.details
        session.trash = screen.trash
        if let result = screen.result { session.accept(result) }
        session.branches.merge(screen.branches) { $1 }
        session.files = screen.files
        // Unsaved text stays in sight even when its file has left the list.
        let loose = screen.doc.map { $0.conflict || !same($0.initial, $0.body) } ?? false
        session.place = screen.place.source && loose ? screen.place : session.settled(screen.place)
        // A new note may lack the tag, and its row has to be in sight.
        if let tag = session.tag, case .card(let id) = session.place?.pick, let note = session.board?.note(id: id), !note.tags.contains(tag) {
            session.tag = nil
        }
        let doc = session.place?.pick == nil ? nil : screen.doc
        notes.show(doc, doc?.notice?.text ?? "")
        if let result = screen.result, screen.doc == nil, result.board != nil { writer.message = result.message }
        // Lists that cannot be read have just been tried with every file. Another look would fail and lead here again.
        if let result = screen.result, result.board != nil || result.pending { session.look() }
        switch session.place?.route {
        case .notes(let name): session.atNotes.insert(name)
        case .project(let name): session.atNotes.remove(name)
        case .folder: session.browsing = true
        default: break
        }
        if case .folder(let folder) = screen.place.route { session.expanded.formUnion(ancestors(folder.text).map(Exact.init)) }
        session.remember()
    }

    func go(_ route: Route, _ pick: Pick? = nil, focus: Column? = nil) {
        // The same row again leaves the source open.
        let place = session.place
        go(Place(route: route, pick: pick, source: place?.source == true && place?.route == route && place?.pick == pick), focus: focus)
    }

    func go(_ next: Place, focus: Column?, then: @escaping () -> Void = {}) {
        let next = next.whole, route = next.route
        writer.navigate { [self] in
            guard let store = session.store else { return }
            guard next != session.place else {
                if let focus { session.wanted = focus }
                return then()
            }
            let controller = session.controller, board = session.board
            // Entering a list shows it at once and then looks for edits from outside. Moving inside it does not.
            let look = session.place?.route != route && Session.section(route) != 3 ? Look.glance : .none
            writer.transition({ try Self.read(store, controller, next, board: board, look: look) }) {
                self.show($0)
                if let focus { self.session.wanted = focus }
                then()
            }
        }
    }

    /// A card and the text of its file are two views of the same row.
    func flip() {
        guard flips, var next = session.place else { return }
        next.source.toggle()
        go(next, focus: .detail)
    }

    var flips: Bool {
        guard session.working, !writer.busy, let place = session.place, place.route != .trash, !place.opensText, case .card = place.pick else { return false }
        return !place.source || session.settled(place).pick != nil
    }

    /// Menu commands return to the last place of a section.
    func open(section: Int) {
        guard session.working || section == 3 else { return }
        let first = session.board?.projects.first.map { Route.project(Exact($0)) }
        let start: Route? = section == 1 ? .inbox : section == 2 ? first : .folder(Exact(""))
        guard let next = session.last[section] ?? start.map({ Place(route: $0) }) else { return }
        go(next, focus: .list)
    }

    /// The folders leave the sidebar. The window goes back to the projects if it shows one of them.
    func closeFiles() {
        guard session.showsFiles else { return session.browsing = false }
        let next = session.last[2] ?? Place(route: .inbox)
        go(next, focus: .list) { self.session.browsing = false }
    }

    /// Opens the file behind a card.
    func reveal(_ id: String) {
        guard let path = session.board?.note(id: id)?.path else { return }
        go(.folder(Exact(Paths.shared.parent(path: path))), .note(Exact(path)), focus: .detail)
    }

    /// Reads the current lists and the open note again. Unsaved text comes back from its draft and may turn out to be in conflict.
    func reload() {
        guard let store = session.store, let place = session.place, !writer.busy else { return }
        PlainText.finish()
        var lists = place // the open note is read separately
        if case .note = place.pick { lists.pick = nil }
        if place.opensText { lists.pick = nil }
        lists.source = false
        session.trouble = nil
        let controller = session.controller, doc = writer.doc, own = !writer.clean, text = writer.draft
        // The first reading shows its progress instead.
        let look = session.reading == nil ? Look.files : .glance
        if session.reading?.stopped == true { session.reading?.stopped = false }
        writer.transition({ () -> (Screen, VaultCore.Document?) in
            let screen = try Self.read(store, controller, lists, look: look)
            guard let doc else { return (screen, nil) }
            let source = doc.source ? (store as? WorkingBrowser)?.notes : nil
            func again() -> VaultCore.Document? { source.map { $0.readSource(path: doc.id.path).document } ?? (try? store.open(doc.id.path)) }
            let fresh = again()
            // The file is gone, and only this session still knows its header. A draft that differs keeps both.
            guard let found = fresh, found.missing, !found.hasDraft, !doc.missing,
                  doc.checkpoint(value: text + "\n") else { return (screen, fresh) }
            return (screen, again())
        }) { [self] screen, fresh in
            if let result = screen.result { session.accept(result) }
            session.files = screen.files
            session.details = screen.details
            session.trash = screen.trash
            session.branches.merge(screen.branches) { $1 }
            if place.source, !own, session.settled(place).pick == nil { notes.show(nil) }
            session.place = session.held(place)
            session.remember()
            if session.reading != nil { session.look() }
            guard let fresh, writer.doc != nil else { return }
            if fresh.missing, fresh.hasDraft || !writer.draft.isEmpty {
                writer.adopt(fresh, writing: true)
            } else if fresh.initial.utf8.elementsEqual(writer.draft.utf8) {
                writer.adopt(fresh, writing: false)
            } else {
                notes.show(fresh, fresh.notice?.text ?? "")
            }
        }
    }

    /// The files behind the lists have changed while nobody was waiting. An open text is left alone.
    func adopt(_ result: BoardResult) {
        session.accept(result)
        if let arrived = session.arrived, let board = result.board {
            writer.message = arrived + " " + board.summary
            writer.announce(writer.message)
        }
        session.arrived = nil
        guard let store = session.store, let place = session.place else { return }
        let next = session.held(place)
        guard writer.doc == nil else { return session.place = next }
        let controller = session.controller, message = writer.message
        // The card and the folder of the window may have changed, too.
        writer.transition({ try Self.read(store, controller, next, look: .glance, lenient: true) }) { [self] in
            show($0)
            if !message.isEmpty { writer.message = message }
        }
    }

    /// Gives up the text after the last written draft.
    func discard() {
        guard !writer.busy else { return }
        if session.place?.source == true, session.place?.opensText != true { session.place?.source = false } else {
            session.place?.pick = nil
            session.place?.source = false
        }
        notes.show(nil)
        session.remember()
        reload()
    }

    func expand(_ folder: Exact, _ open: Bool) {
        guard open else { session.expanded.remove(folder); return }
        session.expanded.insert(folder)
        guard let store = session.store else { return }
        writer.read({ try? level(store, folder.text) }) { self.session.branches.merge($0) { $1 } }
    }

    /// Runs one command. The window moves to the next place only when the core has confirmed it.
    func run(_ change: WorkflowCommand, to next: Place? = nil, done: @escaping (_ rejected: Bool) -> Void = { _ in },
             failed: @escaping () -> Void = {}) {
        guard let store = session.store, let controller = session.controller, let place = session.place else { return }
        let next = next ?? place, whole = writer.doc?.source == true && next == place
        writer.transition({ () -> (BoardResult, Bool, Screen?) in
            var result = controller.show(project: next.project, change: change)
            let rejected = !result.confirmed
            if result.board == nil { result = controller.glance(project: place.project) }
            // The command is over by now. Trouble with the lists must not look like its failure.
            var screen = try? Self.read(store, controller, rejected ? place : next, board: result.board,
                                        look: .none, lenient: true, whole: whole)
            screen?.result = result
            return (result, rejected, screen)
        }, failed: failed) { [self] result, rejected, screen in
            if rejected, writer.doc != nil {
                session.accept(result) // the open note stays as it is, together with its cursor
            } else if let screen {
                show(screen)
            } else {
                session.accept(result)
                writer.message = "Не удалось обновить список. Перечитайте хранилище."
            }
            if rejected { writer.message = "Изменение не подтверждено. Проверьте актуальные свойства и черновик." }
            done(rejected)
        }
    }
}
