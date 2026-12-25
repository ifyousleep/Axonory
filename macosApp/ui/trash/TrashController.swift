import SwiftUI
import VaultCore

/// Deletion and the trash. The core decides, the questions are asked before.
@Observable final class TrashController {
    private let session: Session
    private let notes: NoteController
    private let navigator: Navigator
    private let projects: ProjectController
    private let inbox: InboxController
    private let writer: Writer
    var busy: Bool { writer.busy }

    /// The questions that wait for an answer.
    var removing: Removing?
    var purging: Trashed?

    init(_ session: Session, _ notes: NoteController, _ navigator: Navigator, _ projects: ProjectController, _ inbox: InboxController) {
        (self.session, self.notes, self.navigator, self.projects, self.inbox, writer) = (session, notes, navigator, projects, inbox, session.writer)
    }

    /// What the delete command takes: the open note or the selected card, once nothing in it is unsaved.
    var deletable: Version? {
        guard session.working, !writer.busy else { return nil }
        switch session.place?.route {
        case .folder, .notes, .loose: return session.settledNote ? writer.doc?.version : nil
        case .inbox, .project:
            guard !writer.locked, case .card(let id) = session.place?.pick, let note = session.board?.note(id: id),
                  !projects.locks(note) else { return nil }
            return note.version
        default: return nil
        }
    }

    /// The question names what a deletion touches, so the lists are read first.
    func ask(_ version: Version?) {
        guard let version, let controller = session.controller, let place = session.place, !writer.busy else { return }
        writer.transition({ controller.glance(project: place.project) }) { [self] result in
            guard let board = result.board else { return writer.message = result.pending ? TextsKt.STILL_READING : result.message }
            session.accept(result)
            guard let note = board.note(id: version.noteId), note.version == version else {
                writer.message = "Файл изменился. Выберите его заново."
                return
            }
            removing = Removing(version: version, title: note.displayTitle, impact: board.impact(noteId: version.noteId))
        }
    }

    func delete(moving target: KnowledgeNote? = nil) {
        guard let removing, let board = session.board, var next = session.place, !writer.busy else { return }
        let id = removing.version.noteId
        self.removing = nil
        if let project = removing.impact?.project, next.project.map(Exact.init) == Exact(project) {
            next = Place(route: .project(Exact(target?.project ?? project)))
        } else if next.pick == .card(id) {
            next = after(id, Session.rows(next, board, tag: session.tag), next)
        } else if case .note(let path) = next.pick, path == Exact(removing.version.address.path) {
            next.pick = nil
        }
        remove(Delete(expected: removing.version, target: target?.version), to: next) { self.inbox.reviews[id] = nil }
    }

    func restore(_ item: Trashed) { leave(item, Restore(expected: item.version)) }
    func purge(_ item: Trashed) {
        purging = nil
        leave(item, Purge(expected: item.version))
    }

    private func leave(_ item: Trashed, _ command: Removal) {
        guard let place = session.place else { return }
        let id = item.version.noteId
        // A row may be restored from its menu while another one is selected.
        remove(command, to: place.pick == .card(id) ? after(id, (session.trash ?? []).map(\.version.noteId), place) : place)
    }

    /// The neighbour of a row that is about to leave the list.
    private func after(_ id: String, _ rows: [String], _ place: Place) -> Place {
        let index = rows.firstIndex(of: id) ?? rows.count
        return Place(route: place.route, pick: (index + 1 < rows.count ? rows[index + 1] : index > 0 ? rows[index - 1] : nil).map(Pick.card))
    }

    private func remove(_ command: Removal, to next: Place, done: @escaping () -> Void = {}) {
        guard let store = session.store, let controller = session.controller, let place = session.place else { return }
        session.clearTrouble()
        session.clearMoved()
        writer.transition({ () -> (Removed, Screen?) in
            let removed = controller.remove(project: next.project, command: command)
            // The command is over by now. Trouble with the lists must not look like its failure.
            var screen = try? Navigator.read(store, controller, removed.done ? next : place, board: removed.result.board,
                                             look: .none, lenient: true)
            screen?.result = removed.result
            return (removed, screen)
        }) { [self] removed, screen in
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
                done()
                session.focus(.list)
            }
            writer.message = removed.message
            writer.announce(writer.message)
        }
    }
}
