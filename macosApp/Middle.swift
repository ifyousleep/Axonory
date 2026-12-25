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
    let editor: Editor
    var column: FocusState<Column?>.Binding

    private var pick: Binding<Pick?> {
        let route = editor.session.place?.route // the list the click belongs to
        return .choice({ editor.session.place?.pick }) { next in
            guard let route, route == editor.session.place?.route else { return }
            editor.navigator.go(route, next)
        }
    }

    var body: some View {
        VStack(spacing: 0) {
            ProjectTabs(editor: editor)
            if editor.session.place?.project != nil || editor.session.moved != nil { ProjectNotes(editor: editor) }
            Group {
                if let failure = editor.session.failure, !editor.session.showsFiles {
                    unavailable(failure)
                } else if let reading = editor.session.reading, !editor.session.showsFiles, editor.session.place?.route != .trash {
                    ReadingView(reading: reading, checker: editor.checker)
                } else {
                    List(selection: pick) { rows }
                        // A row inserted at the top keeps the default height, so it must be the real one.
                        .environment(\.defaultMinListRowHeight, low ? 34 : 52)
                        // The same goes for a group title, so every place and every filter gets a list of its own.
                        .id([editor.session.place?.route, editor.session.tag] as [AnyHashable?])
                        .accessibilityLabel("Список")
                        .focused(column, equals: .list)
                        .onKeyPress(.return) { enter() }
                        .onDeleteCommand { if !editor.asking { editor.trash.ask(editor.trash.deletable) } }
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
                            if case .project = editor.session.place?.route, case .card(let id) = picks.first, let note = editor.session.board?.note(id: id) {
                                TaskItems(note: note, editor: editor)
                                Divider()
                                Button("Удалить задачу…") { editor.trash.ask(note.version) }.disabled(editor.busy || editor.projects.locks(note))
                            } else if editor.session.place?.opensText == true, case .card(let id) = picks.first, let note = editor.session.board?.note(id: id) {
                                NoteItems(note: note, editor: editor)
                                Divider()
                                Button(note.type == "project" ? "Удалить проект…" : "Удалить…") { editor.trash.ask(note.version) }
                                    .disabled(editor.busy || editor.projects.locks(note))
                            } else if editor.session.place?.route == .inbox, case .card(let id) = picks.first, let note = editor.session.board?.note(id: id) {
                                Button("Удалить запись…") { editor.trash.ask(note.version) }.disabled(editor.busy || editor.projects.locks(note))
                            } else if editor.session.place?.route == .trash, case .card(let id) = picks.first,
                                      let item = editor.session.trash?.first(where: { $0.version.noteId == id }) {
                                TrashItems(item: item, editor: editor)
                            }
                        } primaryAction: { _ = enter($0.first) }
                        .overlay {
                            if editor.session.place?.route == .inbox, editor.session.board?.blank == true { start }
                            else if editor.session.place?.route == .inbox, editor.session.board != nil, editor.session.lists.inbox.isEmpty { filed }
                            else if let text = empty { ContentUnavailableView(text.0, systemImage: text.1) }
                        }
                }
            }
        }
        .toolbar {
            ToolbarItemGroup {
                if editor.session.working {
                    Menu("Создать", systemImage: "plus") {
                        Creation(editor: editor)
                    }.help("Создать задачу, проект или заметку").disabled(editor.busy)
                    // A tray, because a pencil next to a plus reads as another way to create a note.
                    Button("Новая мысль", systemImage: "tray.and.arrow.down") { editor.inbox.composing = true }.help("Записать мысль в Inbox")
                }
            }
        }
    }

    /// Rows of files and of notes in a project are one line high.
    private var low: Bool {
        if case .notes = editor.session.place?.route { return true }
        return editor.session.showsFiles
    }

    /// An empty vault offers the first step instead of an empty list.
    private var start: some View {
        ContentUnavailableView {
            Label("Хранилище готово", systemImage: "checkmark.circle")
        } description: {
            if let url = editor.session.location { Text("Заметки сохраняются в папке \((url.path as NSString).abbreviatingWithTildeInPath)") }
        } actions: {
            VStack {
                Button("Создать первый проект") { editor.forms.propose(.project) }.buttonStyle(.borderedProminent)
                Button("Записать мысль") { editor.inbox.composing = true }
            }
        }.padding(.horizontal, 12)
    }

    private var filed: some View {
        ContentUnavailableView {
            Label("Все записи разобраны", systemImage: "tray")
        } description: {
            Text("Новую мысль можно записать из любого раздела.")
        } actions: {
            Button("Записать") { editor.inbox.composing = true }.buttonStyle(.borderedProminent)
        }
    }

    private var empty: (String, String)? {
        switch editor.session.place?.route {
        case .project where editor.session.listed.map({ $0.openTasks.isEmpty && $0.doneTasks.isEmpty }) == true:
            ("В проекте пока нет задач", "square.grid.2x2")
        case .trash where editor.session.trash == nil: ("Корзина не прочитана", "exclamationmark.triangle")
        case .trash where editor.session.trash?.isEmpty == true: ("Корзина пуста", "trash")
        case .folder where editor.session.files.isEmpty: ("В этой папке пока нет заметок", "folder")
        default: nil
        }
    }

    /// Return may follow an arrow before the disk has answered, and it means the new row.
    private func enter(_ picked: Pick? = nil) -> KeyPress.Result {
        guard !editor.busy else {
            editor.writer.afterwards { _ = enter(picked) }
            return .handled
        }
        switch picked ?? editor.session.place?.pick {
        case .folder(let path): editor.navigator.go(.folder(path), focus: .list)
        default:
            guard reachable else { return .ignored }
            column.wrappedValue = .detail
        }
        return .handled
    }

    /// The work area holds a text to edit: an open note or the title of a thought.
    private var reachable: Bool {
        if editor.writer.doc != nil { return true }
        guard case .card = editor.session.place?.pick else { return false }
        if editor.projects.task != nil { return editor.session.details?.obstacle == nil }
        return editor.session.place?.route == .inbox && !editor.projects.receivers.isEmpty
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
                        editor.navigator.go(.folder(Exact(Paths.shared.parent(path: path))), .note(Exact(path)), focus: .detail)
                    }.buttonStyle(.borderedProminent)
                }
                Button("Повторить чтение", action: editor.navigator.reload)
            }
        }
        .padding(.horizontal, 12)
    }

    /// What the rows look like is read here: SwiftUI makes them later, when the view no longer follows what it reads.
    @ViewBuilder private var rows: some View {
        let unsaved = editor.writer.clean ? nil : editor.writer.doc, vault = editor.session.vault ?? "", working = editor.session.working
        let open = editor.writer.doc.map { Exact($0.id.path) }, twins = editor.session.lists.twins
        switch editor.session.place?.route {
        case .inbox:
            ForEach(editor.session.lists.inbox, id: \.expected.noteId) { row in
                ThoughtRow(row: row).tag(Pick.card(row.expected.noteId))
            }
        case .project:
            if editor.session.listed != nil {
                // Only the groups with tasks: an empty one would leave its gap above the next.
                ForEach(editor.session.lists.tasks.filter { !$0.notes.isEmpty }, id: \.title) { tasks($0.title, $0.notes, twins) }
            }
        case .notes:
            if let board = editor.session.listed { notes(board, unsaved, vault) }
        case .loose:
            Section {
                ForEach(editor.session.lists.loose, id: \.note.version.noteId) { line($0, unsaved, vault) }
            } footer: {
                Text("Перетащите заметку на проект или выберите его в её меню. Файл останется на месте.").font(.callout).foregroundStyle(.secondary)
                    .lineLimit(nil).fixedSize(horizontal: false, vertical: true)
            }
        case .problems:
            ForEach(editor.session.lists.problems, id: \.path) { row in
                Button { editor.navigator.open(row) } label: { ProblemLine(row: row) }.buttonStyle(.plain)
                    .disabled(!row.opens).accessibilityHint(row.opens ? "Открыть файл" : "")
            }
        case .trash:
            ForEach(editor.session.trash ?? [], id: \.version.noteId) { TrashRow(item: $0).tag(Pick.card($0.version.noteId)) }
        case .folder(let folder):
            ForEach(editor.session.fileRows, id: \.item.key) { line in
                let item = line.item
                let path = Exact(Paths.shared.child(folder: folder.text, name: item.name))
                let row = FileLine(title: line.title, detail: line.detail, symbol: item.directory ? "folder" : "doc.text", folder: item.directory, draft: open == path ? unsaved != nil : item.hasDraft)
                Group {
                    if item.directory { row.modifier(Target<NoteDrag>(margin: 0) { editor.forms.drop($0, on: path) }) }
                    else if working { row.contentShape(Rectangle()).draggable(NoteDrag(vault: vault, path: path, id: item.note?.version.noteId)) }
                    else { row }
                }.tag(item.directory ? Pick.folder(path) : .note(path))
            }
        case nil: EmptyView()
        }
    }

    /// A row outside the folders. Only the open note is known to have a draft.
    private func line(_ row: NoteRow, _ unsaved: VaultCore.Document?, _ vault: String, _ symbol: String = "doc.text") -> some View {
        let id = row.note.version.noteId
        return NoteLine(row: row, draft: unsaved?.version?.noteId == id, symbol: symbol)
            .contentShape(Rectangle())
            .draggable(NoteDrag(vault: vault, path: Exact(row.note.path), id: id))
            .tag(Pick.card(id))
    }

    /// The description first, then the notes by folder. A single folder needs no name.
    @ViewBuilder private func notes(_ board: Backlog, _ unsaved: VaultCore.Document?, _ vault: String) -> some View {
        let tag = editor.session.tag.flatMap { board.tags.contains($0) ? $0 : nil }
        let groups = editor.session.lists.notes(tag)
        if tag == nil {
            ForEach(Session.about(board), id: \.version.noteId) {
                line(NoteRow(note: $0, title: "Описание проекта", detail: $0.path), unsaved, vault, "doc")
            }
        }
        ForEach(groups, id: \.folder) { group in
            Section("\(groups.count == 1 ? "Заметки" : TextsKt.folderTitle(folder: group.folder)) · \(group.rows.count)") {
                ForEach(group.rows, id: \.note.version.noteId) { line($0, unsaved, vault) }
            }
        }
        if groups.isEmpty {
            Section("Заметки · 0") {
                Button("Новая заметка…") { editor.forms.propose(.note) }.buttonStyle(.link)
                    .disabled(editor.busy || board.destination == nil)
            }
        }
    }

    private func tasks(_ title: String, _ notes: [KnowledgeNote], _ twins: Set<Exact>) -> some View {
        Section("\(title) · \(notes.count)") {
            ForEach(notes, id: \.version.noteId) { note in
                TaskLine(note: note, twin: twins.contains(Exact(note.displayTitle)), editor: editor).tag(Pick.card(note.version.noteId))
            }
        }
    }
}

/// The lists come only as a whole. Until then the files, a new thought and the other vaults are at hand.
private struct ReadingView: View {
    let reading: Reading
    let checker: Checker

    var body: some View {
        VStack(spacing: 12) {
            Text(TextsKt.readingText(done: Int32(reading.done), total: Int32(reading.total), stopped: reading.stopped))
                .foregroundStyle(.secondary).multilineTextAlignment(.center).monospacedDigit()
            if reading.total > 0 { ProgressView(value: Double(reading.done), total: Double(reading.total)) }
            else if !reading.stopped { ProgressView().controlSize(.small) }
            if reading.stopped { Button("Продолжить", action: checker.resume).buttonStyle(.borderedProminent) }
            else { Button("Остановить", action: checker.stop) }
        }
        .frame(maxWidth: 260).padding(20).frame(maxWidth: .infinity, maxHeight: .infinity)
    }
}

private struct ProblemLine: View {
    let row: ProblemRow

    var body: some View {
        HStack(spacing: 9) {
            Image(systemName: "exclamationmark.triangle").foregroundStyle(Color.warning).frame(width: 18).accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 1) {
                Text(verbatim: row.title).fontWeight(.medium).lineLimit(1)
                Text(verbatim: row.text).font(.callout).lineLimit(2).fixedSize(horizontal: false, vertical: true)
                Text(verbatim: row.path).font(.callout).foregroundStyle(.secondary).lineLimit(1).truncationMode(.middle)
            }
            Spacer(minLength: 4)
            if row.opens { Image(systemName: "chevron.right").font(.caption).foregroundStyle(.secondary).accessibilityHidden(true) }
        }
        .padding(.vertical, 5).contentShape(Rectangle()).help(row.path).accessibilityElement(children: .combine)
    }
}

struct FileLine: View {
    let title: String
    let detail: String?
    let symbol: String
    var folder = false
    let draft: Bool

    var body: some View {
        HStack(spacing: 9) {
            Image(systemName: symbol).foregroundStyle(.secondary)
                .frame(width: 18).accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 1) {
                Text(verbatim: title).lineLimit(1).truncationMode(folder ? .middle : .tail)
                if let detail {
                    Text(verbatim: detail).font(.callout).foregroundStyle(.secondary).lineLimit(1).truncationMode(.middle)
                }
            }
            Spacer(minLength: 4)
            if draft { Text("Черновик").font(.callout).foregroundStyle(.secondary) }
        }
        .padding(.vertical, 5).accessibilityElement(children: .combine)
        .accessibilityHint(folder ? "Папка" : "")
    }
}

/// The same forms in the toolbar and in the File menu.
struct Creation: View {
    let editor: Editor
    var shortcuts = false

    var body: some View {
        Button("Новая задача…") { editor.forms.propose(.task) }
            .keyboardShortcut(shortcuts ? KeyboardShortcut("n", modifiers: [.command, .shift]) : nil)
            .disabled(editor.projects.receivers.isEmpty)
        Button("Новая заметка…") { editor.forms.propose(.note) }
            .keyboardShortcut(shortcuts ? KeyboardShortcut("n", modifiers: [.command, .option]) : nil)
        Button("Новый проект…") { editor.forms.propose(.project) }.disabled(editor.session.board == nil)
    }
}
