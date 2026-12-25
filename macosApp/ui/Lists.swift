import VaultCore

/// The text behind a task card. Properties wait while the file has something unresolved.
struct Details {
    enum Obstacle { case draft, conflict }
    let id: String
    let text: String
    let obstacle: Obstacle?
}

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
