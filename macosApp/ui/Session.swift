import SwiftUI
import VaultCore

enum Column: Hashable { case sidebar, list, detail }

/// What the parts of the window share: the open vault, the place in it and the lists read from it.
/// It alone changes its state. The controllers ask it to, the views only read.
@Observable final class Session {
    let writer: Writer
    private(set) var store: Browser?
    private(set) var vault: String?
    private(set) var controller: BoardController?

    private(set) var place: Place?
    /// The last place of every section.
    @ObservationIgnored private(set) var last = [Int: Place]()
    private(set) var files = [Item]() { didSet { lines = nil } }
    private(set) var branches = [Exact: [Exact]]()
    private(set) var expanded = Set<Exact>()
    private(set) var board: Backlog? { didSet { if board !== oldValue { lists = Lists(board) } } }
    private(set) var lists = Lists(nil)
    @ObservationIgnored private var lines: [FileRow]?
    /// The rows of the open folder.
    var fileRows: [FileRow] {
        let files = files // read even when the rows are ready, so that a view learns about the next ones
        if let lines { return lines }
        let made = TextsKt.fileRows(items: files)
        lines = made
        return made
    }
    /// Set while the notes are read for the first time. There are no lists until all of them are.
    private(set) var reading: Reading?
    /// What was opened, until its notes are counted.
    @ObservationIgnored private var arrived: String?
    /// Asks for a look at the files behind the lists, and tells that the vault is another one. See Checker.
    @ObservationIgnored var look: () -> Void = {}
    @ObservationIgnored var entered: () -> Void = {}
    /// Why Inbox and projects cannot be read, and the note that stops them when it is known.
    private(set) var failure: (reason: String, path: String?)?
    /// Why the vault refused the last command, when it is known.
    private(set) var refusal: String?
    private(set) var details: Details?
    /// Nil until the trash is opened, and when it cannot be read.
    private(set) var trash: [Trashed]?
    /// The task or note that has just left this list, and its new project.
    /// Bare: the file had no properties before.
    private(set) var moved: (id: String, project: Exact, task: Bool, bare: Bool)?
    /// Projects that were left at their notes and open there again.
    private(set) var atNotes = Set<Exact>()
    /// Only the notes with this tag are listed.
    private(set) var tag: String?
    /// The folders are in the sidebar only while the user works with files.
    private(set) var browsing = false
    /// Why the last command of a card was not confirmed.
    private(set) var trouble: (id: String, text: String)?
    /// A column that should receive the keyboard once the window shows the new state.
    private(set) var wanted: Column?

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
        entered()
        reading = nil
        arrived = nil
        board = nil
        failure = nil
        trouble = nil
        moved = nil
        branches = [:]
        expanded = []
        last = [:]
        atNotes = []
        tag = nil
        browsing = false
        if store == nil { (place, files, details, trash) = (nil, [], nil, nil) }
    }

    /// What one step of the navigation has read.
    func take(_ screen: Screen) {
        details = screen.details
        trash = screen.trash
        if let result = screen.result { accept(result) }
        if let branches = screen.branches { self.branches = branches }
        files = screen.files
    }

    /// The open folder, read again.
    func list(_ items: [Item]) { files = items }

    func accept(_ result: BoardResult) {
        board = result.board
        refusal = result.refusal?.text
        failure = result.board == nil && !result.pending ? (result.message, result.problem?.path) : nil
        if !result.pending { reading = nil } else if reading == nil { reading = Reading() }
    }

    /// The next start returns to this place, too.
    func move(to next: Place) {
        place = next
        guard let vault else { return }
        if next.route != .problems, next.route != .trash, next.route != .loose { last[Self.section(next.route)] = next }
        next.store(vault, in: .standard)
    }

    /// The files have changed while nobody was waiting. The next start still tries the place that the user has chosen.
    func settle() { place = place.map(held) }

    /// The row is gone or cannot be shown.
    func unpick() { place?.pick = nil }

    /// How a list was left decides how it opens again.
    func visited(_ route: Route) {
        switch route {
        case .notes(let name): atNotes.insert(name)
        case .project(let name): atNotes.remove(name)
        case .folder(let folder):
            browsing = true
            expanded.formUnion(ancestors(folder.text).map(Exact.init))
        default: break
        }
    }

    func hideFiles() { browsing = false }
    func expand(_ folder: Exact, _ open: Bool) { if open { expanded.insert(folder) } else { expanded.remove(folder) } }
    func filter(_ tag: String?) { self.tag = tag }
    func focus(_ column: Column?) { wanted = column }

    /// The core has not confirmed the last command of this card.
    func explain(_ id: String, _ text: String) { trouble = (id, text) }
    func clearTrouble() { trouble = nil }
    func left(_ id: String, for project: Exact, task: Bool, bare: Bool) { moved = (id, project, task, bare) }
    func clearMoved() { moved = nil }

    func progress(_ next: Reading?) { reading = next }
    func pause(_ stopped: Bool) { reading?.stopped = stopped }
    /// A vault that has just been opened is named again once its notes are counted.
    func expect(_ opened: String) { if reading != nil { arrived = opened } }
    func takeArrived() -> String? {
        defer { arrived = nil }
        return arrived
    }

    static func section(_ route: Route) -> Int {
        switch route {
        case .inbox, .problems, .trash: 1
        case .project, .notes, .loose: 2
        case .folder: 3
        }
    }

    /// The board, if it is about the project in the window. A name that is gone would show the lists of another project.
    var listed: Backlog? {
        guard let name = place?.project else { return board }
        return board.flatMap { $0.project.map(Exact.init) == Exact(name) ? $0 : nil }
    }

    /// The rows of a list in their order. With a tag only those that it leaves in sight.
    static func rows(_ place: Place, _ board: Backlog, tag: String? = nil) -> [String] {
        switch place.route {
        case .inbox: board.inbox.map(\.expected.noteId)
        case .loose: board.loose.map(\.version.noteId)
        case .notes:
            if let tag, board.tags.contains(tag) { board.filed(tag: tag).flatMap(\.notes).map(\.version.noteId) }
            else { (about(board) + board.filed(tag: nil).flatMap(\.notes)).map(\.version.noteId) }
        default: (board.openTasks + board.doneTasks).map(\.change.expected.noteId)
        }
    }

    /// The descriptions of the project on the board. There should be one.
    static func about(_ board: Backlog) -> [KnowledgeNote] {
        board.projectNotes.filter { $0.project.map(Exact.init) == board.project.map(Exact.init) }
    }

    /// Where a project opens from the sidebar.
    func home(_ project: Exact) -> Route { atNotes.contains(project) ? .notes(project) : .project(project) }

    /// A project or card may be gone after a command or an external change.
    func settled(_ place: Place) -> Place {
        guard let board else { return place }
        var place = place
        if let name = place.project, !board.projects.contains(where: { Exact($0) == Exact(name) }) {
            return Place(route: .inbox)
        }
        if case .loose = place.route, board.loose.isEmpty { return Place(route: .inbox) }
        if case .problems = place.route, board.problems.isEmpty { return Place(route: .inbox) }
        if case .card(let id) = place.pick {
            let rows = place.route == .trash ? (trash ?? []).map(\.version.noteId) : Self.rows(place, board)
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
