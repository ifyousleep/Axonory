import SwiftUI
import VaultCore

/// Tasks and the projects that take them.
final class ProjectController: ObservableObject {
    private let session: Session
    private let navigator: Navigator
    private let writer: Writer

    init(_ session: Session, _ navigator: Navigator) { (self.session, self.navigator, writer) = (session, navigator, session.writer) }

    /// Projects with a single valid description. The core offers them and checks again.
    func receiving(_ project: Exact) -> Version? {
        session.board?.destinations.first { $0.project.map(Exact.init) == project }?.version
    }

    var receivers: [Exact] { (session.board?.destinations ?? []).compactMap { $0.project.map(Exact.init) } }

    /// The note whose project can be chosen: the open file or the row of a list.
    func assignable(_ id: String?) -> KnowledgeNote? {
        id.flatMap { session.board?.note(id: $0) }.flatMap { $0.assignable ? $0 : nil }
    }

    /// The only description of a project. Several must be sorted out as files.
    func description(_ project: Exact) -> Version? { session.board?.description(project: project.text)?.version }

    /// The selected task.
    var task: KnowledgeNote? {
        guard case .project = session.place?.route, case .card(let id) = session.place?.pick else { return nil }
        return session.board?.note(id: id)
    }

    /// Known only for the selected task. The core refuses the others.
    func locks(_ note: KnowledgeNote) -> Bool {
        session.details?.id == note.version.noteId && session.details?.obstacle != nil
            || writer.locked && writer.doc?.version?.noteId == note.version.noteId
    }

    func set(_ note: KnowledgeNote, status: TaskStatus) {
        if note.status != status { change(note, ChangeStatus(expected: note.version, target: status)) }
    }

    func set(_ note: KnowledgeNote, priority: Priority) {
        if note.priority != priority { change(note, ChangePriority(expected: note.version, target: priority)) }
    }

    func toggle(_ note: KnowledgeNote) { set(note, status: note.status == .done ? .open : .done) }

    /// The same command for the card, the menus and a drop on a project.
    @discardableResult
    func assign(_ id: String, to project: Exact) -> Bool {
        guard !writer.busy, let board = session.board, let place = session.place, let note = board.note(id: id),
              note.type == "task" || note.assignable, note.project.map(Exact.init) != project,
              let target = receiving(project) else { return false }
        var next = place
        let rows = Session.rows(place, board, tag: session.tag)
        let task = note.type == "task"
        if place.pick == .card(id) {
            let index = rows.firstIndex(of: id) ?? rows.count
            next.pick = (index + 1 < rows.count ? rows[index + 1] : index > 0 ? rows[index - 1] : nil).map(Pick.card)
            next.source = false
        }
        change(note, AssignProject(expected: note.version, project: target), to: next) { [self] in
            // In a folder the file stays where it is.
            if session.showsFiles { return writer.message = TextsKt.assignedText(project: project.text) }
            // A list is gone together with its last row, unless it is a project with a description.
            guard session.place?.route == place.route else {
                return navigator.go(task ? .project(project) : .notes(project), .card(id), focus: .list)
            }
            session.moved = (id, project, task)
            session.wanted = .list
        }
        return true
    }

    private func change(_ note: KnowledgeNote, _ command: WorkflowCommand, to next: Place? = nil,
                        done: @escaping () -> Void = {}) {
        guard !writer.busy else { return }
        let id = note.version.noteId
        session.trouble = nil
        session.moved = nil
        navigator.run(command, to: next) { [self] rejected in
            guard rejected else {
                writer.announce("Изменение сохранено")
                return done()
            }
            if session.place?.pick == .card(id), session.failure == nil {
                session.trouble = (id, "Показаны значения из файла. Если есть черновик, сначала сохраните его.")
                if writer.doc == nil { writer.message = "" } // the source has no place for the reason
            }
            writer.announce("Изменение не подтверждено")
        }
    }
}
