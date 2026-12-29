import SwiftUI
import VaultCore

/// Tasks and the projects that take them. The commands belong to the shared store.
@MainActor
final class ProjectController {
    let store: CardStore
    private let session: Session
    private let writer: Writer
    private var watch: Watch?

    init(_ session: Session) {
        (self.session, writer) = (session, session.writer)
        store = CardStore(window: session.window)
        watch = store.watch(
            state: { _ in },
            label: { [writer] in
                switch $0 {
                case is CardLabelSaved: writer.announce(localized("Change saved"))
                case let unsaved as CardLabelUnsaved:
                    if unsaved.blamed, writer.doc == nil { writer.message = "" }  // the source has no place for the reason
                    writer.announce(localized("Change Not Confirmed"))
                case let assigned as CardLabelAssigned:
                    writer.message = TextsKt.assignedText(project: assigned.project, bare: assigned.bare)
                case is CardLabelUnassigned: writer.message = TextsKt.NOT_ASSIGNED
                default: break
                }
            })
    }

    /// The window is gone.
    func end() {
        watch?.stop()
        store.close()
    }

    /// Projects with a single valid description. The core offers them and checks again.
    var receivers: [Exact] { session.lists.receivers }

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

    /// The card in the window, read or edited. Its task is unknown while a conflict keeps the lists from being read.
    var card: String? {
        guard case .project = session.place?.route, case .card(let id) = session.place?.pick else { return nil }
        return task != nil || session.place?.source == true && writer.doc != nil ? id : nil
    }

    /// A conflict is known only for the selected task. The core refuses the others.
    /// The text of an open card is no obstacle: it is saved before its property changes.
    func locks(_ note: KnowledgeNote) -> Bool {
        if card == note.version.noteId, let doc = writer.doc { return doc.conflict || writer.stuck || writer.unsaved != nil }
        return session.details?.id == note.version.noteId && session.details?.obstacle != nil
            || (writer.doc?.version?.noteId == note.version.noteId ? writer.locked : session.drafts.contains(note.version.noteId))
    }

    func set(_ note: KnowledgeNote, status: TaskStatus) { store.accept(intent: CardIntentStatus(note: note, status: status)) }
    func set(_ note: KnowledgeNote, priority: Priority?) { store.accept(intent: CardIntentUrgency(note: note, priority: priority)) }
    func undo() { store.accept(intent: CardIntentUndo.shared) }
    func toggle(_ note: KnowledgeNote) { set(note, status: note.status == .done ? .open : .done) }

    /// The same command for the card, the menus and a drop on a project. False when nothing can come of it.
    @discardableResult
    func assign(_ id: String, to project: Exact) -> Bool {
        guard !writer.busy, session.place != nil, session.state.assignable(id: id, project: project.text) else { return false }
        store.accept(intent: CardIntentAssign(id: id, project: project.text))
        return true
    }
}
