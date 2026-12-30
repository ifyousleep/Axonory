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
                    writer.succeed(TextsKt.assignedText(project: assigned.project, bare: assigned.bare))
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
    func locks(_ note: KnowledgeNote) -> Bool { locked.contains(note.version.noteId) }

    /// The same for a whole list, so that its rows do not ask one by one.
    var locked: Set<String> {
        var ids = session.drafts
        if let open = writer.doc?.version?.noteId { if writer.locked { ids.insert(open) } else { ids.remove(open) } }
        if let details = session.details, details.obstacle != nil { ids.insert(details.id) }
        if let card, let doc = writer.doc { if doc.conflict || writer.failing { ids.insert(card) } else { ids.remove(card) } }
        return ids
    }

    func set(_ note: KnowledgeNote, status: TaskStatus) { change(note, CardIntentStatus(note: note, status: status)) }
    func set(_ note: KnowledgeNote, priority: Priority?) { change(note, CardIntentUrgency(note: note, priority: priority)) }

    /// The store itself lines up the edits of cards. Another short step has to end first,
    /// and if it has brought a newer revision, the edit was meant for one that is gone.
    private func change(_ note: KnowledgeNote, _ intent: any CardIntent) {
        guard writer.busy, store.state.pending.isEmpty else { return store.accept(intent: intent) }
        writer.afterwards(.edit) { [self] in
            guard session.board?.note(id: note.version.noteId)?.version == note.version else { return writer.refuse() }
            store.accept(intent: intent)
        }
    }

    /// A shortcut means the selected task. After a quick arrow another one is still on its way, and this one is left alone.
    func act(on note: KnowledgeNote, _ step: @escaping () -> Void) {
        guard writer.busy, store.state.pending.isEmpty || writer.choosing else { return step() }
        writer.afterwards(.edit) { [self] in if task?.version.noteId == note.version.noteId { step() } else { writer.refuse() } }
    }
    func undo() {
        let altered = session.altered
        writer.command(
            "undo", fits: { [session] in altered != nil && session.altered === altered },
            { [store] in
                store.accept(intent: CardIntentUndo.shared)
            })
    }
    func toggle(_ note: KnowledgeNote) { set(note, status: note.status == .done ? .open : .done) }

    /// The same command for the card, the menus and a drop on a project. False when nothing can come of it.
    @discardableResult
    func assign(_ id: String, to project: Exact) -> Bool {
        // One move at a time: the next one was chosen without knowing where the first has taken the window.
        let moving = store.state.pending.values.filter { $0.project != nil }
        guard moving.isEmpty else {
            if !moving.contains(where: { $0.id == id && $0.project == project.text }) { writer.refuse() }
            return false
        }
        guard session.place != nil, session.state.assignable(id: id, project: project.text) else { return false }
        writer.afterwards { [self] in
            guard session.state.assignable(id: id, project: project.text) else { return writer.refuse() }
            store.accept(intent: CardIntentAssign(id: id, project: project.text))
        }
        return true
    }
}
