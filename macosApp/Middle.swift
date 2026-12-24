import SwiftUI
import VaultCore

private extension Item {
    var key: Exact { Exact(name) }
}

private extension TaskStatus {
    var caption: String {
        switch self {
        case .open: "Открыта"
        case .active: "В работе"
        case .blocked: "Заблокирована"
        default: "Готово"
        }
    }
    var symbol: String {
        switch self {
        case .open: "circle"
        case .active: "clock"
        case .blocked: "minus.circle"
        default: "checkmark.circle"
        }
    }
}

extension Color {
    /// Warnings and P1. The same pair as on Android.
    static let warning = Color(nsColor: NSColor(name: nil) {
        $0.bestMatch(from: [.aqua, .darkAqua]) == .darkAqua
            ? NSColor(srgbRed: 1, green: 0xB7 / 255, blue: 0x94 / 255, alpha: 1)
            : NSColor(srgbRed: 0x99 / 255, green: 0x40 / 255, blue: 0x1E / 255, alpha: 1)
    })
}

/// The contents of the sidebar choice.
struct Middle: View {
    @ObservedObject var editor: Editor
    @Binding var form: PathForm?
    var column: FocusState<Column?>.Binding

    private var pick: Binding<Pick?> {
        Binding(get: { editor.place?.pick }, set: { next in
            guard let route = editor.place?.route else { return }
            editor.go(route, next)
        })
    }

    var body: some View {
        Group {
            if let failure = editor.failure, !editor.showsFiles {
                unavailable(failure)
            } else {
                List(selection: pick) { rows }
                    .accessibilityLabel("Список")
                    .focused(column, equals: .list)
                    .onKeyPress(.return) { enter() }
                    .onKeyPress(keys: [.tab, "\u{19}"]) { press in // Shift turns Tab into the second one
                        if press.modifiers == .shift {
                            column.wrappedValue = .sidebar
                            return .handled
                        }
                        guard press.modifiers.isEmpty, reachable else { return .ignored }
                        column.wrappedValue = .detail
                        return .handled
                    }
                    .contextMenu(forSelectionType: Pick.self) { _ in } primaryAction: { _ in _ = enter() }
                    .overlay { if let text = empty { ContentUnavailableView(text.0, systemImage: text.1) } }
            }
        }
        .safeAreaInset(edge: .bottom, spacing: 0) {
            if editor.place?.route == .inbox, editor.board != nil { ThoughtForm(editor: editor, column: column) }
        }
        .toolbar {
            ToolbarItemGroup {
                if editor.working {
                    Menu("Создать", systemImage: "plus") {
                        Button("Новая заметка…") { form = .create(in: editor) }
                        ForEach(editor.actions, id: \.label) { action in
                            Button(action.label) { editor.run(action.command, opening: action.project) }
                        }
                    }.menuIndicator(.hidden).disabled(editor.busy)
                    Button("Новая мысль", systemImage: "square.and.pencil") { editor.go(.inbox, focus: .thought) }
                }
            }
        }
    }

    private var empty: (String, String)? {
        switch editor.place?.route {
        case .inbox where editor.board?.inbox.isEmpty == true: ("Все записи разобраны", "tray")
        case .project where editor.board.map({ $0.openTasks.isEmpty && $0.doneTasks.isEmpty }) == true:
            ("В проекте пока нет задач", "square.grid.2x2")
        case .folder where editor.files.isEmpty: ("В этой папке пока нет заметок", "folder")
        default: nil
        }
    }

    private func enter() -> KeyPress.Result {
        switch editor.place?.pick {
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
        return editor.place?.route == .inbox && editor.board?.destination != nil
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
                Text(verbatim: row.text.trimmingCharacters(in: .whitespacesAndNewlines)).lineLimit(3)
                    .padding(.vertical, 5).tag(Pick.card(row.expected.noteId))
            }
        case .project:
            if let board = editor.board {
                tasks("Открытые", board.openTasks, board)
                tasks("Готово", board.doneTasks, board)
            }
        case .problems:
            ForEach(editor.board?.problems ?? [], id: \.self) {
                Text(verbatim: $0).textSelection(.enabled).padding(.vertical, 5)
            }
        case .folder(let folder):
            ForEach(editor.files, id: \.key) { item in
                let path = Exact(Paths.shared.child(folder: folder.text, name: item.name))
                FileRow(item: item, draft: draft(item, path)).tag(item.directory ? Pick.folder(path) : .note(path))
            }
        case nil: EmptyView()
        }
    }

    /// The open note knows about its draft before the list is read again.
    private func draft(_ item: Item, _ path: Exact) -> Bool {
        guard let doc = editor.doc, Exact(doc.id.path) == path else { return item.hasDraft }
        return !editor.clean
    }

    @ViewBuilder private func tasks(_ title: String, _ rows: [TaskRow], _ board: Backlog) -> some View {
        let notes = rows.compactMap { board.note(id: $0.change.expected.noteId) }
        if !notes.isEmpty {
            Section("\(title) · \(notes.count)") {
                ForEach(notes, id: \.version.noteId) { note in
                    TaskLine(note: note, selected: editor.place?.pick == .card(note.version.noteId))
                        .tag(Pick.card(note.version.noteId))
                }
            }
        }
    }
}

private struct TaskLine: View {
    let note: KnowledgeNote
    let selected: Bool

    var body: some View {
        HStack(spacing: 10) {
            Image(systemName: note.status?.symbol ?? "circle").font(.system(size: 15))
                .foregroundStyle(.secondary).frame(width: 18).accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: note.title ?? note.version.address.name).fontWeight(.medium).lineLimit(1)
                Text(note.status?.caption ?? "").font(.callout).foregroundStyle(.secondary)
            }
            Spacer(minLength: 4)
            if let priority = note.priority {
                Text(priority.token).font(.callout.weight(.semibold))
                    .foregroundStyle(selected ? AnyShapeStyle(.primary)
                        : priority == .high ? AnyShapeStyle(Color.warning) : AnyShapeStyle(.secondary))
            }
        }
        .padding(.vertical, 5).accessibilityElement(children: .combine)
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

/// Stands in for the capture panel until the next stage.
private struct ThoughtForm: View {
    @ObservedObject var editor: Editor
    var column: FocusState<Column?>.Binding

    var body: some View {
        VStack(alignment: .trailing, spacing: 8) {
            Divider()
            TextEditor(text: $editor.thought).font(.body).autocorrectionDisabled().frame(height: 64)
                .focused(column, equals: .thought).accessibilityLabel("Новая мысль")
                .overlay(RoundedRectangle(cornerRadius: 6).strokeBorder(.separator))
            Button("В Inbox", action: editor.capture).keyboardShortcut(.return, modifiers: .command)
                .disabled(editor.busy || editor.thought.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
        }
        .padding([.horizontal, .bottom], 12).background(.bar)
    }
}
