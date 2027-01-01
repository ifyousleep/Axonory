import SwiftUI
import VaultCore

extension Item {
    fileprivate var key: Exact { Exact(name) }
}

extension FolderRow {
    fileprivate var key: Exact { Exact(path) }
}

/// The contents of the sidebar choice.
struct Middle: View {
    let editor: Editor
    var column: FocusState<Column?>.Binding

    private var pick: Binding<Pick?> {
        let route = editor.session.place?.route  // the list the click belongs to
        let vault = editor.session.vault
        return .choice(
            {
                let current = editor.session.place?.pick
                if case .card(let id) = current, let backlog = editor.session.backlog, !backlog.visible.contains(id) { return nil }
                return current
            },
            { next in
                guard let route, route == editor.session.place?.route, vault == editor.session.vault else { return }
                // A filter or a collapsed section can hide the selection. The card stays open in the third column.
                if let backlog = editor.session.backlog {
                    if case .card(let id) = next, !backlog.visible.contains(id) { return }
                    if next == nil, case .card(let id) = editor.session.place?.pick, !backlog.visible.contains(id) { return }
                }
                editor.navigator.go(route, next)
            }
        )
    }

    var body: some View {
        let _ = editor.writer.refusals
        VStack(spacing: 0) {
            ProjectTabs(editor: editor)
            if let backlog = editor.session.backlog, backlog.rows.showFilters {
                BacklogControls(settings: backlog.settings, rows: backlog.rows)
            }
            if editor.session.place?.project != nil || editor.session.moved != nil { ProjectNotes(editor: editor) }
            Group {
                if let failure = editor.session.failure, !editor.session.showsFiles {
                    unavailable(failure)
                } else if let reading = editor.session.reading, !editor.session.showsFiles, editor.session.place?.route != .trash {
                    ReadingView(reading: reading, navigator: editor.navigator)
                } else {
                    List(selection: pick) { rows }
                        // A row inserted at the top keeps the default height, so it must be the real one.
                        .environment(\.defaultMinListRowHeight, low ? 34 : 52)
                        // The same goes for a group title, so every place and every filter gets a list of its own.
                        // Even the same project in another vault has unrelated rows and cached heights.
                        .id(
                            [
                                editor.session.vault, editor.session.place?.route, editor.session.tag,
                                editor.session.backlog.map { ObjectIdentifier($0.settings) },
                            ] as [AnyHashable?]
                        )
                        .accessibilityLabel("List")
                        .focused(column, equals: .list)
                        .onKeyPress(.return) { enter() }
                        .onKeyPress(keys: [.upArrow]) { press in
                            guard press.modifiers.contains(.command), case .shelf = editor.session.place?.route else { return .ignored }
                            editor.writer.afterwards { editor.navigator.leaveFolder() }
                            return .handled
                        }
                        .onDeleteCommand { if !editor.asking { editor.askDeletion() } }
                        .onKeyPress(keys: [.tab, "\u{19}"]) { press in  // Shift turns Tab into the second one
                            if press.modifiers == .shift {
                                column.wrappedValue = .sidebar
                                return .handled
                            }
                            guard press.modifiers.isEmpty, reachable else { return .ignored }
                            column.wrappedValue = .detail
                            return .handled
                        }
                        .contextMenu(forSelectionType: Pick.self) { picks in
                            if case .project = editor.session.place?.route, case .card(let id) = picks.first,
                                let note = editor.session.board?.note(id: id)
                            {
                                TaskItems(note: note, editor: editor)
                                Divider()
                                Button("Delete Task…") { editor.askDeletion(of: note.version) }.disabled(
                                    editor.held || editor.projects.locks(note))
                            } else if editor.session.place?.opensText == true, case .card(let id) = picks.first,
                                let note = editor.session.board?.note(id: id)
                            {
                                NoteItems(note: note, editor: editor)
                                Divider()
                                Button(note.kind == .project ? localized("Delete Project…") : localized("Delete…")) {
                                    editor.askDeletion(of: note.version)
                                }
                                .disabled(editor.held || editor.projects.locks(note))
                            } else if editor.session.place?.route == .inbox, case .card(let id) = picks.first,
                                let note = editor.session.board?.note(id: id)
                            {
                                Button("Delete Entry…") { editor.askDeletion(of: note.version) }.disabled(
                                    editor.held || editor.projects.locks(note))
                            } else if editor.session.place?.route == .trash, case .card(let id) = picks.first,
                                let item = editor.session.trash?.first(where: { $0.version.noteId == id })
                            {
                                TrashItems(item: item, trash: editor.trash, held: editor.held)
                            }
                        } primaryAction: {
                            _ = enter($0.first)
                        }
                        .overlay {
                            if editor.session.place?.route == .inbox, editor.session.board?.blank == true {
                                start
                            } else if editor.session.place?.route == .inbox, editor.session.board != nil, editor.session.lists.inbox.isEmpty
                            {
                                filed
                            } else if let text = empty {
                                ContentUnavailableView(text.0, systemImage: text.1)
                            }
                        }
                }
            }
        }
        // The sidebar may be hidden, this column never is.
        .safeAreaInset(edge: .bottom, spacing: 0) {
            VStack(spacing: 0) {
                FoundFiles(editor: editor)
                UnsavedNotes(editor: editor)
            }
        }
        .toolbar {
            ToolbarItemGroup {
                if editor.session.store != nil {
                    Button("Search", systemImage: "magnifyingglass") { editor.search.open() }
                        .help("Search Vault (⌘K)")
                        .disabled(editor.inbox.typing || editor.asking || editor.held)
                }
                if editor.session.working {
                    Menu("Create", systemImage: "plus") {
                        Creation(editor: editor)
                    }.help("Create a task, project, note, or folder").disabled(editor.held)
                    // A tray, because a pencil next to a plus reads as another way to create a note.
                    Button("New Thought", systemImage: "tray.and.arrow.down") { editor.inbox.composing = true }.help(
                        "Capture a thought to Inbox")
                }
            }
        }
    }

    /// Rows of files and of notes in a project are one line high.
    private var low: Bool {
        switch editor.session.place?.route {
        case .notes, .shelf: true
        default: editor.session.showsFiles
        }
    }

    /// An empty vault offers the first step instead of an empty list.
    private var start: some View {
        ContentUnavailableView {
            Label("Vault Ready", systemImage: "checkmark.circle")
        } description: {
            if let url = editor.session.location {
                Text(localized("Notes are saved in %@", (url.path as NSString).abbreviatingWithTildeInPath))
            }
        } actions: {
            VStack {
                Button("Create First Project") { editor.forms.propose(.project) }.buttonStyle(.borderedProminent)
                Button("Write a Thought") { editor.inbox.composing = true }
            }
        }.padding(.horizontal, Space.m)
    }

    private var filed: some View {
        ContentUnavailableView {
            Label("All Caught Up", systemImage: "tray")
        } description: {
            Text("You can capture a new thought from any section.")
        } actions: {
            Button("Write") { editor.inbox.composing = true }.buttonStyle(.borderedProminent)
        }
    }

    private var empty: (String, String)? {
        switch editor.session.place?.route {
        case .project where editor.session.backlog?.rows.count == 0:
            (
                localized(editor.session.backlog?.rows.filter.active == true ? "No matching tasks" : "No tasks in this project yet"),
                "square.grid.2x2"
            )
        case .trash where editor.session.trash == nil: (localized("Could not read Trash"), "exclamationmark.triangle")
        case .trash where editor.session.trash?.isEmpty == true: (localized("Trash is empty"), "trash")
        case .folder where editor.session.files.isEmpty: (localized("No notes in this folder yet"), "folder")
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
        case .folder(let path): editor.navigator.open(folder: path)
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
            Label("Could not read list", systemImage: "exclamationmark.triangle")
        } description: {
            Text(failure.reason)
        } actions: {
            VStack {  // side by side they do not fit into the narrowest column
                if let path = failure.path {
                    Button("Open Note") {
                        editor.navigator.go(.folder(Exact(Paths.shared.parent(path: path))), .note(Exact(path)), focus: .detail)
                    }.buttonStyle(.borderedProminent)
                }
                Button("Retry", action: editor.navigator.reload)
            }
        }
        .padding(.horizontal, Space.m)
    }

    /// What the rows look like is read here: SwiftUI makes them later, when the view no longer follows what it reads.
    @ViewBuilder private var rows: some View {
        let unsaved = editor.writer.clean ? nil : editor.writer.doc
        let vault = editor.session.vault ?? ""
        let working = editor.session.working
        let open = editor.writer.doc.map { Exact($0.id.path) }
        let drafts = editor.drafted
        let chosen: String? = if case .card(let id) = editor.session.place?.pick { id } else { nil }
        switch editor.session.place?.route {
        case .inbox:
            ForEach(editor.session.lists.inbox, id: \.expected.noteId) { row in
                ThoughtRow(row: row, draft: drafts.contains(row.expected.noteId), chosen: chosen == row.expected.noteId).tag(
                    Pick.card(row.expected.noteId))
            }
        case .project:
            if let backlog = editor.session.backlog {
                let look = TaskLook(
                    twins: editor.session.lists.twins, drafts: drafts, locked: editor.held ? nil : editor.projects.locked, chosen: chosen,
                    vault: vault)
                ForEach(backlog.sections, id: \.group.done) { section in tasks(section, backlog.settings, look) }
            }
        case .notes:
            if let board = editor.session.listed { notes(board, drafts, vault) }
        case .shelf(_, let folder, _):
            if let board = editor.session.listed { shelf(folder, board, drafts, vault) }
        case .loose:
            Section {
                ForEach(editor.session.lists.loose, id: \.note.version.noteId) { line($0, drafts, vault) }
            } footer: {
                Text("Drag a note onto a project or choose one from its menu. The file stays in place.").role(.caption).foregroundStyle(
                    .secondary
                )
                .lineLimit(nil).fixedSize(horizontal: false, vertical: true)
            }
        case .problems:
            ForEach(editor.session.lists.problems, id: \.path) { row in
                Button {
                    editor.navigator.open(row)
                } label: {
                    ProblemLine(row: row)
                }.buttonStyle(.plain)
                    .disabled(!row.opens).accessibilityHint(row.opens ? localized("Open file") : "")
            }
        case .trash:
            ForEach(editor.session.trash ?? [], id: \.version.noteId) { TrashRow(item: $0).tag(Pick.card($0.version.noteId)) }
        case .folder(let folder):
            ForEach(editor.session.fileRows, id: \.item.key) { line in
                let item = line.item
                let path = Exact(Paths.shared.child(folder: folder.text, name: item.name))
                let row = FileLine(
                    title: line.title, detail: line.detail, symbol: item.directory ? "folder" : "doc.text", folder: item.directory,
                    draft: open == path ? unsaved != nil : item.hasDraft, chosen: open == path)
                Group {
                    if item.directory {
                        row.modifier(Target<NoteDrag>(margin: 0) { editor.forms.drop($0, on: path) })
                    } else if working {
                        row.contentShape(Rectangle()).draggable(NoteDrag(vault: vault, path: path, id: item.note?.version.noteId))
                    } else {
                        row
                    }
                }.tag(item.directory ? Pick.folder(path) : .note(path))
            }
        case nil: EmptyView()
        }
    }

    /// A row outside the folders.
    private func line(_ row: NoteRow, _ drafts: Set<String>, _ vault: String, _ symbol: String = "doc.text") -> some View {
        let id = row.note.version.noteId
        return NoteLine(row: row, draft: drafts.contains(id), symbol: symbol)
            .contentShape(Rectangle())
            .draggable(NoteDrag(vault: vault, path: Exact(row.note.path), id: id))
            .tag(Pick.card(id))
    }

    /// The description and the folders first, then all notes in one list. A tag asks for notes wherever they lie.
    @ViewBuilder private func notes(_ board: Backlog, _ drafts: Set<String>, _ vault: String) -> some View {
        let tag = editor.session.tag.flatMap { board.tags.contains($0) ? $0 : nil }
        let notes = editor.session.lists.notes(tag)
        if tag == nil {
            ForEach(Session.about(board), id: \.version.noteId) {
                line(NoteRow(note: $0, title: localized("Project Description"), detail: $0.path), drafts, vault, "doc")
            }
            let folders = editor.session.lists.shelf(nil).folders
            if !folders.isEmpty || board.destination != nil { shelves(folders, board) }
        }
        filed(notes, board, drafts, vault)
    }

    /// One folder among the notes of a project. Everything in it that belongs to other projects stays out.
    @ViewBuilder private func shelf(_ folder: Exact, _ board: Backlog, _ drafts: Set<String>, _ vault: String) -> some View {
        let (folders, notes) = editor.session.lists.shelf(folder)
        shelves(folders, board)
        filed(notes, board, drafts, vault)
    }

    private func shelves(_ rows: [FolderRow], _ board: Backlog) -> some View {
        Section {
            ForEach(rows, id: \.key) { row in
                FileLine(title: row.title, detail: TextsKt.notesCount(n: row.notes), symbol: "folder", folder: true, draft: false)
                    .tag(Pick.folder(row.key))
            }
        } header: {
            HStack {
                Text("Folders")
                Spacer(minLength: 4)
                Button("New Folder…", systemImage: "folder.badge.plus") { editor.forms.propose(.folder) }
                    .labelStyle(.iconOnly).buttonStyle(.borderless).help("New Folder…")
                    .disabled(editor.held || board.destination == nil)
            }
        }
    }

    private func filed(_ notes: [NoteRow], _ board: Backlog, _ drafts: Set<String>, _ vault: String) -> some View {
        Section("\(localized("Notes")) · \(notes.count)") {
            ForEach(notes, id: \.note.version.noteId) { line($0, drafts, vault) }
            if notes.isEmpty {
                Button("New Note…") { editor.forms.propose(.note) }.buttonStyle(.link)
                    .disabled(editor.held || board.destination == nil)
            }
        }
    }

    /// What the rows of a backlog have to know about the window.
    private struct TaskLook {
        let twins: Set<Exact>, drafts: Set<String>
        /// Nil while every row has to wait.
        let locked: Set<String>?
        let chosen: String?
        let vault: String
    }

    @ViewBuilder private func tasks(_ section: BacklogDisplay.SectionRows, _ settings: BacklogSettings, _ look: TaskLook) -> some View {
        let group = section.group
        let first = section.notes.first?.version.noteId
        let last = section.notes.last?.version.noteId
        let lines = ForEach(section.notes, id: \.version.noteId) { note in
            let id = note.version.noteId
            TaskLine(
                note: note, twin: look.twins.contains(Exact(note.displayTitle)), draft: look.drafts.contains(id),
                selected: look.chosen == id, locked: look.locked?.contains(id) ?? true, follows: first != id, leads: last != id,
                vault: look.vault,
                projects: editor.projects
            )
            .background(ScrollProbe(position: settings.position))
            .tag(Pick.card(note.version.noteId))
        }
        if group.done {
            let title = localized("Done") + " · " + String(group.count)
            Button {
                settings.expanded.toggle()
            } label: {
                HStack {
                    StatusGlyph(status: .done)
                    Text(title).font(.headline)
                    Spacer()
                    Image(systemName: settings.expanded ? "chevron.down" : "chevron.right").accessibilityHidden(true)
                }.contentShape(Rectangle())
            }
            .buttonStyle(.plain).selectionDisabled()
            .accessibilityValue(settings.expanded ? localized("Expanded") : localized("Collapsed"))
            .accessibilityAddTraits(.isHeader)
            .background(ScrollProbe(position: settings.position))
            lines
        } else {
            lines
        }
    }
}

/// Files that another program has put into the folder. They stand in a column, because a strip over the whole window
/// would lie on top of the columns: a split view does not make room for it.
private struct FoundFiles: View {
    let editor: Editor

    var body: some View {
        if let offer = editor.session.offer {
            VStack(spacing: 0) {
                Divider()
                ViewThatFits(in: .horizontal) {
                    HStack(spacing: Space.s) {
                        text(offer).fixedSize()
                        Spacer(minLength: Space.s)
                        choice(offer)
                    }
                    VStack(alignment: .leading, spacing: Space.s) {
                        text(offer).fixedSize(horizontal: false, vertical: true)
                        choice(offer)
                    }.frame(maxWidth: .infinity, alignment: .leading)
                }
                .padding(.horizontal, Space.l).padding(.vertical, Space.s)
            }.background(.bar)
        }
    }

    private func text(_ offer: FileOffer) -> some View {
        Text(verbatim: TextsKt.discoveredFiles(n: offer.count)).fontWeight(.medium)
    }

    private func choice(_ offer: FileOffer) -> some View {
        HStack(spacing: Space.s) {
            Button("Later") { editor.navigator.decideFiles(offer, add: false) }
            Button("Add") { editor.navigator.decideFiles(offer, add: true) }.buttonStyle(.borderedProminent)
        }.controlSize(.small).fixedSize().disabled(editor.held)
    }
}

/// The lists come only as a whole. Until then the files, a new thought and the other vaults are at hand.
private struct ReadingView: View {
    let reading: Reading
    let navigator: Navigator

    var body: some View {
        VStack(spacing: Space.m) {
            Text(TextsKt.readingText(done: Int32(reading.done), total: Int32(reading.total), stopped: reading.stopped))
                .foregroundStyle(.secondary).multilineTextAlignment(.center).monospacedDigit()
            if reading.total > 0 {
                ProgressView(value: Double(reading.done), total: Double(reading.total))
            } else if !reading.stopped {
                ProgressView().controlSize(.small)
            }
            if reading.stopped {
                Button("Continue", action: navigator.resume).buttonStyle(.borderedProminent)
            } else {
                Button("Stop", action: navigator.stop)
            }
        }
        .frame(maxWidth: 260).padding(Space.l).frame(maxWidth: .infinity, maxHeight: .infinity)
    }
}

private struct ProblemLine: View {
    let row: ProblemRow

    var body: some View {
        HStack(spacing: Space.s) {
            Image(systemName: "exclamationmark.triangle").foregroundStyle(Color.attention).frame(width: 18).accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 1) {
                Text(verbatim: row.title).role(.row).lineLimit(1)
                Text(verbatim: row.text).role(.caption).lineLimit(2).fixedSize(horizontal: false, vertical: true)
                Text(verbatim: row.path).role(.caption).foregroundStyle(.secondary).lineLimit(1).truncationMode(.middle)
            }
            Spacer(minLength: 4)
            if row.opens { Image(systemName: "chevron.right").font(.caption).foregroundStyle(.secondary).accessibilityHidden(true) }
        }
        .padding(.vertical, Space.row).contentShape(Rectangle()).help(row.path).accessibilityElement(children: .combine)
    }
}

struct FileLine: View {
    let title: String
    let detail: String?
    let symbol: String
    var folder = false
    let draft: Bool
    /// The colour of the selection leaves no room for another one.
    var chosen = true

    var body: some View {
        HStack(spacing: Space.s) {
            Image(systemName: symbol).foregroundStyle(.secondary)
                .frame(width: 18).accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 1) {
                Text(verbatim: title).lineLimit(1).truncationMode(folder ? .middle : .tail)
                if let detail {
                    Text(verbatim: detail).role(.caption).foregroundStyle(.secondary).lineLimit(1).truncationMode(.middle)
                }
            }
            Spacer(minLength: 4)
            if draft { DraftMark(chosen: chosen) }
        }
        .padding(.vertical, Space.row).accessibilityElement(children: .combine)
        .accessibilityHint(folder ? localized("Folder") : "")
    }
}

/// The same forms in the toolbar and in the File menu.
struct Creation: View {
    let editor: Editor
    var shortcuts = false

    var body: some View {
        Button("New Task…") { editor.forms.propose(.task) }
            .keyboardShortcut(shortcuts ? KeyboardShortcut("n", modifiers: [.command, .shift]) : nil)
            .disabled(editor.projects.receivers.isEmpty)
        Button("New Note…") { editor.forms.propose(.note) }
            .keyboardShortcut(shortcuts ? KeyboardShortcut("n", modifiers: [.command, .option]) : nil)
        Button("New Project…") { editor.forms.propose(.project) }.disabled(editor.session.board == nil)
        Button("New Folder…") { editor.forms.propose(.folder) }
    }
}
