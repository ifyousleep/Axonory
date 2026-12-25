import SwiftUI
import VaultCore

/// The text behind a task card. Properties wait while the file has something unresolved.
struct Details {
    enum Obstacle { case draft, conflict }
    let id: String
    let text: String
    let obstacle: Obstacle?
}

enum Column: Hashable { case sidebar, list, detail }

/// What the parts of the window share: the open vault, the place in it and the lists read from it.
/// The views only read it, the controllers change it.
final class Session: ObservableObject {
    let writer: Writer
    @Published private(set) var store: Browser?
    @Published private(set) var vault: String?
    private(set) var controller: BoardController?

    @Published var place: Place?
    /// The last place of every section.
    var last = [Int: Place]()
    @Published var files = [Item]()
    @Published var branches = [Exact: [Exact]]()
    @Published var expanded = Set<Exact>()
    @Published var board: Backlog?
    /// Why Inbox and projects cannot be read, and the note that stops them when it is known.
    @Published var failure: (reason: String, path: String?)?
    /// Why the vault refused the last command, when it is known.
    private(set) var refusal: String?
    @Published var details: Details?
    /// Nil until the trash is opened, and when it cannot be read.
    @Published var trash: [Trashed]?
    /// The task that has just left this list, and its new project.
    @Published var moved: (id: String, project: Exact)?
    /// Why the last command of a card was not confirmed.
    @Published var trouble: (id: String, text: String)?
    /// A column that should receive the keyboard once the window shows the new state.
    @Published var wanted: Column?

    init(_ writer: Writer) { self.writer = writer }

    var working: Bool { controller != nil }
    /// The open vault unless it is the demo.
    var own: WorkingBrowser? { store as? WorkingBrowser }
    /// The folder of the open vault. Nil for a private one.
    var location: URL? { own?.folder }

    /// An open note of a working vault without unsaved text or an unresolved conflict.
    var settledNote: Bool { working && !writer.busy && writer.clean && writer.doc != nil && writer.doc?.conflict != true }

    /// Another vault, or none. Nothing that belongs to one vault may reach the next.
    func enter(_ store: Browser?, _ vault: String?, _ controller: BoardController?) {
        (self.store, self.vault, self.controller) = (store, vault, controller)
        writer.vault = vault
        board = nil
        failure = nil
        trouble = nil
        moved = nil
        branches = [:]
        expanded = []
        last = [:]
    }

    func accept(_ result: BoardResult) {
        board = result.board
        refusal = result.refusal?.text
        failure = result.board == nil ? (result.message, result.problem?.path) : nil
    }

    func remember() {
        guard let place, let vault else { return }
        if place.route != .problems, place.route != .trash { last[Self.section(place.route)] = place }
        place.store(vault, in: .standard)
    }

    static func section(_ route: Route) -> Int {
        switch route {
        case .inbox, .problems, .trash: 1
        case .project: 2
        case .folder: 3
        }
    }

    /// A project or card may be gone after a command or an external change.
    func settled(_ place: Place) -> Place {
        guard let board else { return place }
        var place = place
        if case .project(let name) = place.route, !board.projects.contains(where: { Exact($0) == name }) {
            return Place(route: .inbox)
        }
        if case .problems = place.route, board.problems.isEmpty { return Place(route: .inbox) }
        if case .card(let id) = place.pick {
            let rows = place.route == .trash ? (trash ?? []).map(\.version.noteId) : place.route == .inbox ? board.inbox.map(\.expected.noteId)
                : (board.openTasks + board.doneTasks).map(\.change.expected.noteId)
            if !rows.contains(id) { (place.pick, place.source) = (nil, false) }
        }
        return place
    }

    /// An open source keeps its row while it is in the window.
    func held(_ place: Place) -> Place {
        let next = settled(place)
        return place.source && writer.doc != nil && next.pick == nil ? place : next
    }
}
