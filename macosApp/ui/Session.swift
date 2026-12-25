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

/// The rows of a board, made when the window asks for them first. Kotlin copies a list with every access,
/// and the window looks at its rows with every key.
final class Lists {
    private let board: Backlog?
    init(_ board: Backlog?) { self.board = board }

    lazy var inbox = board?.inbox ?? []
    lazy var loose = TextsKt.looseRows(notes: board?.loose ?? [])
    lazy var projects = (board?.projects ?? []).map(Exact.init)
    lazy var problems = board?.problems ?? []
    lazy var receivers = (board?.destinations ?? []).compactMap { $0.project.map(Exact.init) }
    lazy var tasks: [(title: String, notes: [KnowledgeNote])] = [("Открытые", board?.openTasks ?? []), ("Готово", board?.doneTasks ?? [])].map { title, rows in
        (title, rows.compactMap { self.board?.note(id: $0.change.expected.noteId) })
    }
    /// Titles that several tasks have.
    lazy var twins = Set(Dictionary(grouping: tasks.flatMap(\.notes).map { Exact($0.displayTitle) }, by: { $0 }).filter { $1.count > 1 }.keys)

    private var groups = [String?: [(folder: String, rows: [NoteRow])]]()
    func notes(_ tag: String?) -> [(folder: String, rows: [NoteRow])] {
        if let known = groups[tag] { return known }
        let made = (board?.filed(tag: tag) ?? []).map { ($0.folder, TextsKt.noteRows(notes: $0.notes)) }
        groups[tag] = made
        return made
    }
}

/// What the parts of the window share: the open vault, the place in it and the lists read from it.
/// The views only read it, the controllers change it.
@Observable final class Session {
    let writer: Writer
    private(set) var store: Browser?
    private(set) var vault: String?
    private(set) var controller: BoardController?

    var place: Place?
    /// The last place of every section.
    @ObservationIgnored var last = [Int: Place]()
    var files = [Item]() { didSet { lines = nil } }
    var branches = [Exact: [Exact]]()
    var expanded = Set<Exact>()
    var board: Backlog? { didSet { if board !== oldValue { lists = Lists(board) } } }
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
    var reading: Reading?
    /// What was opened, until its notes are counted.
    @ObservationIgnored var arrived: String?
    /// Asks for a look at the files behind the lists, and tells that the vault is another one. See Checker.
    @ObservationIgnored var look: () -> Void = {}
    @ObservationIgnored var left: () -> Void = {}
    /// Why Inbox and projects cannot be read, and the note that stops them when it is known.
    var failure: (reason: String, path: String?)?
    /// Why the vault refused the last command, when it is known.
    private(set) var refusal: String?
    var details: Details?
    /// Nil until the trash is opened, and when it cannot be read.
    var trash: [Trashed]?
    /// The task or note that has just left this list, and its new project.
    /// Bare: the file had no properties before.
    var moved: (id: String, project: Exact, task: Bool, bare: Bool)?
    /// Projects that were left at their notes and open there again.
    var atNotes = Set<Exact>()
    /// Only the notes with this tag are listed.
    var tag: String?
    /// The folders are in the sidebar only while the user works with files.
    var browsing = false
    /// Why the last command of a card was not confirmed.
    var trouble: (id: String, text: String)?
    /// A column that should receive the keyboard once the window shows the new state.
    var wanted: Column?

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
        left()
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
    }

    func accept(_ result: BoardResult) {
        board = result.board
        refusal = result.refusal?.text
        failure = result.board == nil && !result.pending ? (result.message, result.problem?.path) : nil
        if !result.pending { reading = nil } else if reading == nil { reading = Reading() }
    }

    func remember() {
        guard let place, let vault else { return }
        if place.route != .problems, place.route != .trash, place.route != .loose { last[Self.section(place.route)] = place }
        place.store(vault, in: .standard)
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
