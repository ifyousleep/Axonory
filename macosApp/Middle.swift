import SwiftUI
import VaultCore

private extension Item {
    var key: Exact { Exact(name) }
}

extension Color {
    /// Warnings and P1. The same pair as on Android, and a stronger one for increased contrast.
    static let warning = Color(nsColor: NSColor(name: nil) {
        let strong = NSWorkspace.shared.accessibilityDisplayShouldIncreaseContrast
        return $0.bestMatch(from: [.aqua, .darkAqua]) == .darkAqua
            ? NSColor(srgbRed: 1, green: (strong ? 0xD9 : 0xB7) / 255, blue: (strong ? 0xC7 : 0x94) / 255, alpha: 1)
            : NSColor(srgbRed: (strong ? 0x6E : 0x99) / 255, green: (strong ? 0x2A : 0x40) / 255, blue: (strong ? 0x10 : 0x1E) / 255, alpha: 1)
    })
}

/// The contents of the sidebar choice.
struct Middle: View {
    @ObservedObject var editor: Editor
    var column: FocusState<Column?>.Binding

    private var pick: Binding<Pick?> {
        let route = editor.place?.route // the list the click belongs to
        return .choice({ editor.place?.pick }) { next in
            guard let route, route == editor.place?.route else { return }
            editor.go(route, next)
        }
    }

    var body: some View {
        VStack(spacing: 0) {
            if case .project = editor.place?.route { ProjectNotes(editor: editor) }
            Group {
                if let failure = editor.failure, !editor.showsFiles {
                    unavailable(failure)
                } else {
                    List(selection: pick) { rows }
                        // A row inserted at the top keeps the default height, so it must be the real one.
                        .environment(\.defaultMinListRowHeight, editor.showsFiles ? 34 : 52)
                        // The same goes for a group title, so every place gets a list of its own.
                        .id(editor.place?.route)
                        .accessibilityLabel("Список")
                        .focused(column, equals: .list)
                        .onKeyPress(.return) { enter() }
                        .onDeleteCommand { if !editor.asking { editor.askDelete(editor.deletable) } }
                        .onKeyPress(keys: [.tab, "\u{19}"]) { press in // Shift turns Tab into the second one
                            if press.modifiers == .shift {
                                column.wrappedValue = .sidebar
                                return .handled
                            }
                            guard press.modifiers.isEmpty, reachable else { return .ignored }
                            column.wrappedValue = .detail
                            return .handled
                        }
                        .contextMenu(forSelectionType: Pick.self) { picks in
                            if case .project = editor.place?.route, case .card(let id) = picks.first, let note = editor.board?.note(id: id) {
                                TaskItems(note: note, editor: editor)
                                Divider()
                                Button("Удалить задачу…") { editor.askDelete(note.version) }.disabled(editor.busy || editor.locks(note))
                            } else if editor.place?.route == .inbox, case .card(let id) = picks.first, let note = editor.board?.note(id: id) {
                                Button("Удалить запись…") { editor.askDelete(note.version) }.disabled(editor.busy || editor.locks(note))
                            } else if editor.place?.route == .trash, case .card(let id) = picks.first,
                                      let item = editor.trash?.first(where: { $0.version.noteId == id }) {
                                TrashItems(item: item, editor: editor)
                            }
                        } primaryAction: { _ = enter($0.first) }
                        .overlay {
                            if editor.place?.route == .inbox, editor.board?.blank == true { start }
                            else if editor.place?.route == .inbox, editor.board?.inbox.isEmpty == true { filed }
                            else if let text = empty { ContentUnavailableView(text.0, systemImage: text.1) }
                        }
                }
            }
        }
        .toolbar {
            ToolbarItemGroup {
                if editor.working {
                    Menu("Создать", systemImage: "plus") {
                        Creation(editor: editor)
                    }.menuIndicator(.hidden).disabled(editor.busy)
                    Button("Новая мысль", systemImage: "square.and.pencil") { editor.composing = true }
                }
            }
        }
    }

    /// An empty vault offers the first step instead of an empty list.
    private var start: some View {
        ContentUnavailableView {
            Label("Хранилище готово", systemImage: "checkmark.circle")
        } description: {
            if let url = editor.location { Text("Заметки сохраняются в папке \((url.path as NSString).abbreviatingWithTildeInPath)") }
        } actions: {
            VStack {
                Button("Создать первый проект") { editor.propose(.project) }.buttonStyle(.borderedProminent)
                Button("Записать мысль") { editor.composing = true }
            }
        }.padding(.horizontal, 12)
    }

    private var filed: some View {
        ContentUnavailableView {
            Label("Все записи разобраны", systemImage: "tray")
        } description: {
            Text("Новую мысль можно записать из любого раздела.")
        } actions: {
            Button("Записать") { editor.composing = true }.buttonStyle(.borderedProminent)
        }
    }

    private var empty: (String, String)? {
        switch editor.place?.route {
        case .project where editor.board.map({ $0.openTasks.isEmpty && $0.doneTasks.isEmpty }) == true:
            ("В проекте пока нет задач", "square.grid.2x2")
        case .trash where editor.trash == nil: ("Корзина не прочитана", "exclamationmark.triangle")
        case .trash where editor.trash?.isEmpty == true: ("Корзина пуста", "trash")
        case .folder where editor.files.isEmpty: ("В этой папке пока нет заметок", "folder")
        default: nil
        }
    }

    /// Return may follow an arrow before the disk has answered, and it means the new row.
    private func enter(_ picked: Pick? = nil) -> KeyPress.Result {
        guard !editor.busy else {
            editor.afterwards { _ = enter(picked) }
            return .handled
        }
        switch picked ?? editor.place?.pick {
        case .folder(let path): editor.go(.folder(path), focus: .list)
        default:
            guard reachable else { return .ignored }
            column.wrappedValue = .detail
        }
        return .handled
    }

    /// The work area holds a text to edit: an open note or the title of a thought.
    private var reachable: Bool {
        if editor.doc != nil { return true }
        guard case .card = editor.place?.pick else { return false }
        if editor.task != nil { return editor.details?.obstacle == nil }
        return editor.place?.route == .inbox && !editor.receivers.isEmpty
    }

    private func unavailable(_ failure: (reason: String, path: String?)) -> some View {
        ContentUnavailableView {
            Label("Список не прочитан", systemImage: "exclamationmark.triangle")
        } description: {
            Text(failure.reason)
        } actions: {
            VStack { // side by side they do not fit into the narrowest column
                if let path = failure.path {
                    Button("Открыть заметку") {
                        editor.go(.folder(Exact(Paths.shared.parent(path: path))), .note(Exact(path)), focus: .detail)
                    }.buttonStyle(.borderedProminent)
                }
                Button("Повторить чтение", action: editor.reload)
            }
        }
        .padding(.horizontal, 12)
    }

    @ViewBuilder private var rows: some View {
        switch editor.place?.route {
        case .inbox:
            ForEach(editor.board?.inbox ?? [], id: \.expected.noteId) { row in
                ThoughtRow(row: row).tag(Pick.card(row.expected.noteId))
            }
        case .project:
            if let board = editor.board {
                // Only the groups with tasks: an empty one would leave its gap above the next.
                ForEach([("Открытые", board.openTasks), ("Готово", board.doneTasks)].filter { !$0.1.isEmpty }, id: \.0) {
                    tasks($0.0, $0.1, board)
                }
            }
        case .problems:
            ForEach(editor.board?.problems ?? [], id: \.self) {
                Text(verbatim: $0).textSelection(.enabled).padding(.vertical, 5)
            }
        case .trash:
            ForEach(editor.trash ?? [], id: \.version.noteId) { TrashRow(item: $0).tag(Pick.card($0.version.noteId)) }
        case .folder(let folder):
            ForEach(editor.files, id: \.key) { item in
                let path = Exact(Paths.shared.child(folder: folder.text, name: item.name))
                let row = FileRow(item: item, draft: draft(item, path))
                Group {
                    if item.directory { row.modifier(Target<NoteDrag>(margin: 0) { editor.drop($0, on: path) }) }
                    else if editor.working { row.contentShape(Rectangle()).draggable(NoteDrag(vault: editor.vault ?? "", path: path)) }
                    else { row }
                }.tag(item.directory ? Pick.folder(path) : .note(path))
            }
        case nil: EmptyView()
        }
    }

    /// The open note knows about its draft before the list is read again.
    private func draft(_ item: Item, _ path: Exact) -> Bool {
        guard let doc = editor.doc, Exact(doc.id.path) == path else { return item.hasDraft }
        return !editor.clean
    }

    private func tasks(_ title: String, _ rows: [TaskRow], _ board: Backlog) -> some View {
        let notes = rows.compactMap { board.note(id: $0.change.expected.noteId) }
        let titles = Dictionary(grouping: (board.openTasks + board.doneTasks)
            .compactMap { board.note(id: $0.change.expected.noteId)?.title }.map(Exact.init), by: { $0 })
        return Section("\(title) · \(notes.count)") {
            ForEach(notes, id: \.version.noteId) { note in
                TaskLine(note: note, twin: note.title.map { titles[Exact($0)]?.count ?? 0 > 1 } ?? false, editor: editor).tag(Pick.card(note.version.noteId))
            }
        }
    }
}

private struct FileRow: View {
    let item: Item
    let draft: Bool

    var body: some View {
        HStack(spacing: 9) {
            Image(systemName: item.directory ? "folder" : "doc.text").foregroundStyle(.secondary)
                .frame(width: 18).accessibilityHidden(true)
            Text(verbatim: item.name).lineLimit(1).truncationMode(.middle)
            Spacer(minLength: 4)
            if draft { Text("Черновик").font(.callout).foregroundStyle(.secondary) }
        }
        .padding(.vertical, 5).accessibilityElement(children: .combine)
        .accessibilityHint(item.directory ? "Папка" : "")
    }
}

/// The same forms in the toolbar and in the File menu.
struct Creation: View {
    @ObservedObject var editor: Editor
    var shortcuts = false

    var body: some View {
        Button("Новая задача…") { editor.propose(.task) }
            .keyboardShortcut(shortcuts ? KeyboardShortcut("n", modifiers: [.command, .shift]) : nil)
            .disabled(editor.receivers.isEmpty)
        Button("Новая заметка…") { editor.propose(.note) }
            .keyboardShortcut(shortcuts ? KeyboardShortcut("n", modifiers: [.command, .option]) : nil)
        Button("Новый проект…") { editor.propose(.project) }.disabled(editor.board == nil)
    }
}
