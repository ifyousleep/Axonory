import SwiftUI
import VaultCore

typealias TrashHeld = Held<any TrashIntent, TrashState, any TrashLabel>

extension TrashHeld {
    convenience init(_ window: TrashWay) {
        let session = window.session, writer = window.writer
        self.init(TrashStore(window: window)) {
            switch $0 {
            case let read as TrashLabelRead:
                if read.result.board != nil { session.accept(read.result) }
                else { writer.message = read.result.pending ? TextsKt.STILL_READING : read.result.message }
            case is TrashLabelChanged: writer.message = "Файл изменился. Выберите его заново."
            default: break // the window reads the trash along its way
            }
        }
    }

    func ask(_ version: Version?) { if let version { send(TrashIntentAsk(version: version)) } }
}

extension Editor {
    /// What the delete command takes: the open note or the selected card, once nothing in it is unsaved.
    var deletable: Version? {
        guard session.working, !busy else { return nil }
        switch session.place?.route {
        case .folder, .notes, .loose: return session.settledNote ? writer.doc?.version : nil
        case .inbox, .project:
            guard !writer.locked, case .card(let id) = session.place?.pick, let note = session.board?.note(id: id),
                  !projects.locks(note) else { return nil }
            return note.version
        default: return nil
        }
    }
}

/// Where the window goes when a note leaves the lists or comes back.
final class TrashWay: WriterQueue, TrashWindow {
    let session: Session
    private let notes: NoteController
    private let navigator: Navigator
    private let inbox: InboxController

    init(_ session: Session, _ notes: NoteController, _ navigator: Navigator, _ inbox: InboxController) {
        (self.session, self.notes, self.navigator, self.inbox) = (session, notes, navigator, inbox)
        super.init(session.writer)
    }

    var board: BoardController? { session.place == nil ? nil : session.controller }
    var project: String? { session.place?.project }

    func way(command: Removal, removing: Removing?) -> Way {
        let store = session.store!, controller = session.controller!, place = session.place!
        let next = removing.map { after($0, place) } ?? after(command, place)
        session.clearTrouble()
        session.clearMoved()
        return Way(project: next.project) { removed in
            // The command is over by now. Trouble with the lists must not look like its failure.
            var screen = try? Navigator.read(store, controller, removed.done ? next : place, board: removed.result.board,
                                             look: .none, lenient: true)
            screen?.result = removed.result
            return Then { [self] in show(removed, screen, removing) }
        }
    }

    private func show(_ removed: Removed, _ screen: Screen?, _ removing: Removing?) {
        if !removed.done, writer.doc != nil {
            session.accept(removed.result) // the open note stays as it is, together with its cursor
        } else if let screen {
            navigator.show(screen)
        } else {
            notes.show(nil)
            session.unpick()
            session.accept(removed.result)
        }
        if removed.done {
            if let removing { inbox.reviews[removing.version.noteId] = nil }
            session.focus(.list)
        }
        writer.message = removed.message
        writer.announce(writer.message)
    }

    private func after(_ removing: Removing, _ place: Place) -> Place {
        let id = removing.version.noteId
        if let project = removing.impact?.project, place.project.map(Exact.init) == Exact(project) {
            let target = removing.impact?.targets.first { $0.version == removing.target }
            return Place(route: .project(Exact(target?.project ?? project)))
        }
        if place.pick == .card(id), let board = session.board { return after(id, Session.rows(place, board, tag: session.tag), place) }
        var next = place
        if case .note(let path) = next.pick, path == Exact(removing.version.address.path) { next.pick = nil }
        return next
    }

    private func after(_ command: Removal, _ place: Place) -> Place {
        guard let id = (command as? Restore)?.expected.noteId ?? (command as? Purge)?.expected.noteId else { return place }
        // A row may be restored from its menu while another one is selected.
        return place.pick == .card(id) ? after(id, (session.trash ?? []).map(\.version.noteId), place) : place
    }

    /// The neighbour of a row that is about to leave the list.
    private func after(_ id: String, _ rows: [String], _ place: Place) -> Place {
        let index = rows.firstIndex(of: id) ?? rows.count
        return Place(route: place.route, pick: (index + 1 < rows.count ? rows[index + 1] : index > 0 ? rows[index - 1] : nil).map(Pick.card))
    }
}
