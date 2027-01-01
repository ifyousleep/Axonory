import VaultCore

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
    /// Reuse the projection while typing or folding. A new board gets a new Lists.
    private var tasks: BacklogDisplay?
    @MainActor func backlog(_ settings: BacklogSettings) -> BacklogDisplay? {
        guard let board else { return nil }
        let rows: BacklogRows
        if let tasks, tasks.settings === settings, tasks.rows.filter == settings.filter {
            if tasks.expanded == settings.expanded { return tasks }
            rows = tasks.rows
        } else {
            rows = BacklogRows(board: board, filter: settings.filter)
        }
        let made = BacklogDisplay(rows: rows, settings: settings)
        tasks = made
        return made
    }

    /// The path still distinguishes twins when a filter hides one of them.
    lazy var twins = Set(
        Dictionary(grouping: ((board?.openTasks ?? []) + (board?.doneTasks ?? [])).map { Exact($0.note.displayTitle) }, by: { $0 })
            .filter { $1.count > 1 }.keys)

    private var tagged = [String?: [NoteRow]]()
    /// All notes of the project in one list.
    func notes(_ tag: String?) -> [NoteRow] {
        if let known = tagged[tag] { return known }
        let made = TextsKt.projectRows(notes: board?.filed(tag: tag) ?? [], root: board?.folderRoot)
        tagged[tag] = made
        return made
    }

    private var shelves = [Exact?: (folders: [FolderRow], notes: [NoteRow])]()
    /// What lies in a folder of the project. The project itself has only folders here.
    func shelf(_ folder: Exact?) -> (folders: [FolderRow], notes: [NoteRow]) {
        if let known = shelves[folder] { return known }
        let notes = folder.flatMap { board?.filedIn(folder: $0.text) } ?? []
        let made = (board?.folderRows(folder: folder?.text) ?? [], TextsKt.noteRows(notes: notes))
        shelves[folder] = made
        return made
    }
}

/// Bridge each visible Kotlin list once. Group membership, order and counts come from VaultCore.
struct BacklogDisplay {
    struct SectionRows {
        let group: BacklogGroup
        let notes: [KnowledgeNote]
    }

    let rows: BacklogRows
    let settings: BacklogSettings
    let expanded: Bool
    let sections: [SectionRows]
    let visible: Set<String>

    @MainActor init(rows: BacklogRows, settings: BacklogSettings) {
        self.rows = rows
        self.settings = settings
        expanded = settings.expanded
        sections = rows.groups(doneExpanded: settings.expanded).map { SectionRows(group: $0, notes: $0.rows.map(\.note)) }
        visible = Set(sections.flatMap { $0.notes.map(\.version.noteId) })
    }
}
