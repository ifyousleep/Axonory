import SwiftUI
import UniformTypeIdentifiers
import VaultCore

extension TaskStatus {
    static var all: [TaskStatus] { [.open, .active, .blocked, .done] }
    var caption: String {
        switch self {
        case .open: localized("Open")
        case .active: localized("In Progress")
        case .blocked: localized("Blocked")
        default: localized("Done")
        }
    }
    /// The tasks that have the status, not one of them.
    var filter: String {
        switch self {
        case .open: localized("Open Tasks")
        case .blocked: localized("Blocked Tasks")
        default: caption
        }
    }
    var symbol: String {
        switch self {
        case .open: "circle"
        case .active: "circle.inset.filled"  // only where the impulse cannot be drawn
        case .blocked: "minus.circle"
        default: "checkmark.circle"
        }
    }
    /// The glyph and the word say the same without it. Android has the same meaning.
    var tint: Color {
        switch self {
        case .active: .accentColor
        case .blocked: .attention
        default: .secondary
        }
    }
}

extension Priority {
    static var all: [Priority] { [.urgent, .high, .medium, .low] }
    var caption: String {
        switch self {
        case .urgent: localized("Urgent")
        case .high: localized("High")
        case .medium: localized("Medium")
        default: localized("Low")
        }
    }
    /// P0 is filled, so it differs from P1 at a glance and does not look like a failure.
    var letter: AnyShapeStyle {
        switch self {
        case .urgent: AnyShapeStyle(Tint.first.color)
        case .high: AnyShapeStyle(Color.attention)
        case .medium: AnyShapeStyle(Color.accentColor)
        default: AnyShapeStyle(.secondary)
        }
    }
    var plate: AnyShapeStyle {
        switch self {
        case .urgent: AnyShapeStyle(Tint.firstPlate.color)
        case .high: AnyShapeStyle(Color.attentionSoft)
        case .medium: AnyShapeStyle(Color.accentColor.opacity(0.12))
        default: AnyShapeStyle(.quaternary)
        }
    }
    /// The same for a picture.
    var pair: (letter: NSColor, plate: NSColor) {
        switch self {
        case .urgent: (Tint.first.system, Tint.firstPlate.system)
        case .high: (Tint.attention.system, Tint.attentionSoft.system)
        case .medium: (.controlAccentColor, .controlAccentColor.withAlphaComponent(0.12))
        default: (.secondaryLabelColor, .quaternaryLabelColor)
        }
    }
}

/// A task on its way to a project of the same window.
struct TaskDrag: Codable, Transferable {
    let vault: String
    let id: String

    static var transferRepresentation: some TransferRepresentation {
        // The type is not public.data: such a drag would promise a file instead of carrying the value.
        CodableRepresentation(contentType: UTType(exportedAs: "com.ifyou.axonory.task")).visibility(.ownProcess)
    }
}

/// A file on its way to a folder or a project of the same window.
struct NoteDrag: Codable, Transferable {
    let vault: String
    let path: Exact
    /// Unknown for a file that could not be read. Such a file goes to folders only.
    var id: String?

    static var transferRepresentation: some TransferRepresentation {
        CodableRepresentation(contentType: UTType(exportedAs: "com.ifyou.axonory.note")).visibility(.ownProcess)
    }
}

/// A project takes tasks and notes alike.
struct ProjectDrop: Transferable {
    let vault: String
    let id: String?

    static var transferRepresentation: some TransferRepresentation {
        ProxyRepresentation(importing: { (task: TaskDrag) in ProjectDrop(vault: task.vault, id: task.id) })
        ProxyRepresentation(importing: { (note: NoteDrag) in ProjectDrop(vault: note.vault, id: note.id) })
    }
}

/// Takes one kind of dragged rows. The target may be taller than the row, which stays as it was.
struct Target<Value: Transferable>: ViewModifier {
    let margin: CGFloat
    let drop: (Value) -> Bool
    @State private var aimed = false

    func body(content: Content) -> some View {
        content.frame(maxWidth: .infinity, alignment: .leading).padding(.vertical, margin).contentShape(Rectangle())
            .background(aimed ? AnyShapeStyle(.tint.opacity(0.25)) : AnyShapeStyle(.clear), in: RoundedRectangle(cornerRadius: Radius.row))
            .dropDestination(for: Value.self) { values, _ in
                values.first.map(drop) ?? false
            } isTargeted: {
                aimed = $0
            }
            .padding(.vertical, -margin)
    }
}

/// The status glyph opens the list of statuses. The rest of the row selects the task.
/// It knows only what it shows: a choice or a step elsewhere leaves the other rows of a long list alone.
struct TaskLine: View {
    let note: KnowledgeNote
    /// Another task here has the same title, so the path tells them apart.
    let twin: Bool
    let draft: Bool
    let selected: Bool
    /// Its status and priority cannot be changed now.
    let locked: Bool
    /// Another task of the same group stands above or below.
    let follows: Bool, leads: Bool
    let vault: String
    let projects: ProjectController

    var body: some View {
        HStack(spacing: Space.s) {
            Menu {
                StatusItems(note: note, projects: projects)
            } label: {
                StatusGlyph(status: note.status, chosen: selected).frame(width: 18, height: 24).contentShape(Rectangle())
            }.menuStyle(.button).buttonStyle(.plain).menuIndicator(.hidden).disabled(locked)
            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: note.displayTitle).role(.row).lineLimit(1).help(Text(verbatim: note.displayTitle))
                    .foregroundStyle(note.status == .done && !selected ? .secondary : .primary)
                // An open and a closed task are told by the glyph and by their place.
                let state = note.status == .active || note.status == .blocked ? note.status?.caption : nil
                let detail = [state, twin ? note.path : nil].compactMap { $0 }.joined(separator: " · ")
                if !detail.isEmpty {
                    let tint = selected || state == nil ? AnyShapeStyle(.secondary) : AnyShapeStyle(note.status?.tint ?? .secondary)
                    Text(verbatim: detail).role(.caption).foregroundStyle(tint)
                        .lineLimit(1).truncationMode(.middle)
                }
            }.frame(minHeight: 34)  // all rows are equally high, with one line or two
            Spacer(minLength: 4)
            if draft { DraftMark(chosen: selected) }
            if let priority = note.priority {
                PriorityBadge(priority: priority, chosen: selected)
            }
        }
        .padding(.vertical, Space.row)
        .background(alignment: .leading) { AxonLine(above: follows, below: leads, chosen: selected).frame(width: 18) }
        .contentShape(Rectangle())
        .draggable(TaskDrag(vault: vault, id: note.version.noteId))
        .accessibilityElement(children: .ignore).accessibilityAddTraits(.isStaticText)
        .accessibilityLabel(
            [
                note.displayTitle, draft ? localized("Unsaved Changes") : nil, twin ? note.path : nil, note.status?.caption,
                note.priority.map { localized("%@ priority", $0.caption) },
            ].compactMap { $0 }.joined(separator: ", ")
        )
        .accessibilityActions {
            if !locked {
                ForEach(TaskStatus.all.filter { $0 != note.status }, id: \.token) { status in
                    Button(localized("Status: %@", status.caption)) { projects.set(note, status: status) }
                }
                ForEach(Priority.all.filter { $0 != note.priority }, id: \.token) { priority in
                    Button(localized("Priority: %@", priority.caption)) { projects.set(note, priority: priority) }
                }
                if note.priority != nil {
                    Button("No Priority") { projects.set(note, priority: nil) }
                }
            }
        }
    }
}

private struct StatusItems: View {
    let note: KnowledgeNote
    let projects: ProjectController

    var body: some View {
        ForEach(TaskStatus.all, id: \.token) { status in
            Toggle(isOn: Binding(get: { note.status == status }, set: { _ in projects.set(note, status: status) })) {
                Choice(title: status.caption, sign: Glyph.of(status))
            }
        }
    }
}

/// The commands of one task, in the menu bar and in the context menu of its row.
struct TaskItems: View {
    let note: KnowledgeNote
    let editor: Editor
    var shortcuts = false

    private func key(_ key: KeyEquivalent, _ modifiers: EventModifiers = .command) -> KeyboardShortcut? {
        shortcuts ? KeyboardShortcut(key, modifiers: modifiers) : nil
    }

    private func act(_ step: @escaping () -> Void) {
        if shortcuts { editor.projects.act(on: note, step) } else { step() }
    }

    var body: some View {
        Group {
            Button(note.status == .done ? localized("Reopen") : localized("Close Task")) { act { editor.projects.toggle(note) } }
                .keyboardShortcut(key("k"))
            Menu("Status") { StatusItems(note: note, projects: editor.projects) }
            Menu("Priority") {
                ForEach(Priority.all, id: \.token) { priority in
                    Toggle(
                        isOn: Binding(
                            get: { note.priority == priority },
                            set: { _ in
                                act { editor.projects.set(note, priority: priority) }
                            })
                    ) {
                        Choice(title: priority.caption, sign: Glyph.of(priority))
                    }.keyboardShortcut(key(KeyEquivalent(priority.token.last!), [.command, .control]))
                }
                Divider()
                Toggle(isOn: Binding(get: { note.priority == nil }, set: { _ in editor.projects.set(note, priority: nil) })) {
                    Choice(title: localized("No Priority"), sign: Glyph.of(Priority?.none))
                }
            }
            Menu("Project") {
                ForEach(editor.projects.receivers, id: \.self) { project in
                    Toggle(
                        isOn: Binding(
                            get: { note.project.map(Exact.init) == project },
                            set: { _ in
                                editor.projects.assign(note.version.noteId, to: project)
                            })
                    ) {
                        Choice(title: project.text, sign: Glyph.of(project: project.text))
                    }
                }
            }.disabled(editor.projects.receivers.isEmpty)
        }.disabled(editor.held || editor.projects.locks(note))
        Divider()
        Button("Show in Files") { editor.navigator.reveal(note.version.noteId) }
            .keyboardShortcut(key("j", [.command, .shift]))
    }
}

struct TaskMenu: View {
    let editor: Editor

    var body: some View {
        if let note = editor.projects.task {
            TaskItems(note: note, editor: editor, shortcuts: true)
        } else {
            Button("Close Task") {}.disabled(true)
        }
    }
}

/// The two lists of a project.
struct ProjectTabs: View {
    let editor: Editor

    var body: some View {
        let _ = editor.writer.refusals
        if let project = editor.session.place?.project.map(Exact.init) {
            if let board = editor.session.listed { ProjectProgress(board: board, name: project.text) }
            Segments(
                label: localized("Project section"), titles: titles,
                selected: editor.session.place?.opensText == true ? 1 : 0, wide: true
            ) {
                editor.navigator.go($0 == 1 ? .notes(project) : .project(project))
            }
            .disabled(editor.held).padding(.horizontal, Space.l).padding(.vertical, Space.s)
        }
        if case .shelf(_, let folder, let top) = editor.session.place?.route {
            let up = ProjectFolder(path: folder.text, top: top.text).up
            HStack(spacing: Space.s) {
                Button(action: editor.navigator.leaveFolder) {
                    Label(up.map { Exact($0.path).name } ?? localized("Notes"), systemImage: "chevron.left").lineLimit(1)
                }
                .buttonStyle(.borderless).help("Enclosing Folder (⌘↑)").accessibilityHint("Enclosing Folder (⌘↑)").disabled(editor.held)
                Text(verbatim: folder.name).fontWeight(.medium).lineLimit(1).truncationMode(.middle).layoutPriority(1)
                    .accessibilityAddTraits(.isHeader).help(Text(verbatim: folder.text))
                Spacer(minLength: 0)
            }.padding(.horizontal, Space.l).padding(.bottom, Space.s)
        }
        if case .notes = editor.session.place?.route, let tags = editor.session.listed?.tags, !tags.isEmpty {
            HStack {
                Menu {
                    Toggle("All tags", isOn: Binding(get: { tag == nil }, set: { _ in editor.navigator.filter(nil) }))
                    Divider()
                    ForEach(tags, id: \.self) { name in
                        Toggle("#" + name, isOn: Binding(get: { tag == name }, set: { _ in editor.navigator.filter(name) }))
                    }
                } label: {
                    Label(tag.map { "#" + $0 } ?? localized("All tags"), systemImage: "line.3.horizontal.decrease")
                }
                .menuStyle(.button).buttonStyle(.borderless).fixedSize().accessibilityLabel(localized("Filter by tag"))
                .accessibilityValue(tag ?? localized("All tags"))
                Spacer(minLength: 0)
            }.role(.caption).padding(.horizontal, Space.l).padding(.bottom, Space.s)
        }
    }

    /// With what each list holds, as soon as that is known.
    private var titles: [String] {
        let names = [localized("Backlog"), localized("Notes")]
        guard let board = editor.session.listed else { return names }
        return zip(names, [board.openTasks.count, Int(board.filedCount)]).map { "\($0) · \($1)" }
    }

    private var tag: String? { editor.session.board.flatMap { board in editor.session.tag.flatMap { board.tags.contains($0) ? $0 : nil } } }
}

/// How far the project has come, above both of its lists.
private struct ProjectProgress: View {
    let board: Backlog
    let name: String

    var body: some View {
        let done = board.doneTasks.count
        let total = Int(board.totalTasks)
        HStack(spacing: Space.m) {
            ProjectPlate(name: name, size: 32)
            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: name).role(.name).lineLimit(1).accessibilityAddTraits(.isHeader).help(Text(verbatim: name))
                Text(verbatim: board.progressText).role(.caption).foregroundStyle(.secondary).monospacedDigit()
                if total > 0 {
                    // The line above says the same in words.
                    ProgressView(value: Double(done), total: Double(total)).controlSize(.small).accessibilityHidden(true)
                }
            }
        }.padding(.horizontal, Space.l).padding(.top, Space.s)
    }
}

/// A note of a project or without one. The rows of the folders look the same.
struct NoteLine: View {
    let row: NoteRow
    let draft: Bool
    var symbol = "doc.text"

    var body: some View {
        FileLine(title: row.title, detail: row.detail, symbol: symbol, draft: draft)
    }
}

/// The commands of one note, in the menus and in the context menu of its row.
struct NoteItems: View {
    let note: KnowledgeNote?
    let editor: Editor
    var shortcut = false

    var body: some View {
        let id = note?.version.noteId
        Menu("Note Project") {
            ForEach(editor.projects.receivers, id: \.self) { project in
                Toggle(
                    isOn: Binding(
                        get: { note?.project.map(Exact.init) == project },
                        set: { _ in
                            if let id { editor.projects.assign(id, to: project) }
                        })
                ) {
                    Choice(title: project.text, sign: Glyph.of(project: project.text))
                }
            }
            Divider()
            Button("New Project…") { editor.forms.propose(.project, assign: id) }
            if note?.bare == true { Text("A properties header will be added to the top of the file") }
        }.disabled(editor.projects.assignable(id) == nil || editor.held || note.map(editor.projects.locks) != false)
        Button("Show in Files") { if let id { editor.navigator.reveal(id) } }
            .keyboardShortcut(shortcut ? KeyboardShortcut("j", modifiers: [.command, .shift]) : nil)
            .disabled(id == nil || editor.held)
    }
}

/// Above the list: where a task or note has gone, or why the project cannot take new ones.
struct ProjectNotes: View {
    let editor: Editor

    var body: some View {
        if let moved = editor.session.moved {
            let text = Text(verbatim: TextsKt.filedText(task: moved.task, project: moved.project.text, bare: moved.bare))
            let open = Button("Open It") {
                editor.navigator.go(moved.task ? .project(moved.project) : .notes(moved.project), .card(moved.id), focus: .list)
            }
            let hide = Button("Hide", systemImage: "xmark") { editor.navigator.hideMoved() }
                .labelStyle(.iconOnly).buttonStyle(.borderless)
            strip(done: true) {
                if editor.inbox.canUndo {
                    let undo = Button("Undo") { editor.inbox.undo() }.help("Return the entry to Inbox")
                        .disabled(editor.held || editor.writer.locked)
                    ViewThatFits(in: .horizontal) {  // a narrow list has no room for two buttons next to the text
                        HStack(spacing: Space.s) {
                            text.lineLimit(1)
                            Spacer(minLength: 4)
                            undo
                            open
                            hide
                        }
                        VStack(alignment: .leading, spacing: Space.xs) {
                            HStack(spacing: Space.s) {
                                text.lineLimit(2)
                                Spacer(minLength: 4)
                                hide
                            }
                            HStack(spacing: Space.s) {
                                undo
                                open
                            }
                        }
                    }
                } else {
                    text.lineLimit(2)
                    Spacer(minLength: 4)
                    open
                    hide
                }
            }
        } else if case .project = editor.session.place?.route, let change = editor.session.altered {
            strip(done: true) {
                Text(verbatim: change.note.displayTitle).lineLimit(1).help(Text(verbatim: change.note.displayTitle))
                Spacer(minLength: 4)
                Button("Undo") { editor.projects.undo() }.disabled(editor.held || editor.projects.locks(change.note))
                Button("Hide", systemImage: "xmark") { editor.navigator.hideMoved() }.labelStyle(.iconOnly).buttonStyle(.borderless)
            }
        } else if let board = editor.session.listed, let name = editor.session.place?.project, board.destination == nil {
            strip {
                if board.hasDescription(name: name) {
                    Text(board.destinationHint ?? "").lineLimit(4)  // a fixed height would push the window apart
                } else {
                    Text("No description").help("New tasks and notes can only be added to a project with a description")
                    Spacer(minLength: 4)
                    Button("Create Description") { editor.forms.propose(.project, title: name) }.fixedSize()
                }
            }
        }
    }

    private func strip(done: Bool = false, @ViewBuilder _ content: () -> some View) -> some View {
        VStack(spacing: 0) {
            HStack(spacing: Space.s) {
                if done { Image(systemName: Tone.done.symbol).foregroundStyle(.secondary).accessibilityHidden(true) }
                content()
            }.role(.caption).controlSize(.small)
                .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, Space.l).padding(.vertical, Space.s)
            Divider()
        }.background(.bar)
    }
}

/// A task as one place to work in: its properties stay above its text, which is read and edited below them.
/// Every property changes at once, one command for one value.
struct TaskCard: View {
    let id: String
    let editor: Editor
    var column: FocusState<Column?>.Binding
    @AppStorage("textSize") private var size = TextSize.normal
    /// A conflict keeps the lists from being read. The card still knows its title.
    @State private var known: KnowledgeNote?

    private var details: Details? { editor.session.details.flatMap { $0.id == id ? $0 : nil } }
    private var landing: Landing? { editor.session.landing.flatMap { $0.id == id ? $0 : nil } }

    var body: some View {
        let note = editor.projects.task
        VStack(alignment: .leading, spacing: 0) {
            head(note)
            Divider()
            if let doc = editor.writer.doc {
                NoteView(editor: editor, doc: doc, column: column, framed: true)
            } else if let note {
                notices(note)
                text(note)
            }
        }
        .background(Color.page)
        .onChange(of: note, initial: true) { _, next in if let next { known = next } }
    }

    // MARK: Title and properties

    private func head(_ note: KnowledgeNote?) -> some View {
        VStack(alignment: .leading, spacing: Space.m) {
            ViewThatFits(in: .horizontal) {
                HStack(alignment: .firstTextBaseline, spacing: Space.l) {
                    title(note).lineLimit(2)
                    Spacer(minLength: 0)
                    end(note)
                }
                VStack(alignment: .leading, spacing: Space.s) {
                    title(note).lineLimit(2)
                    end(note)
                }
            }
            if let note { properties(note).disabled(editor.held || editor.projects.locks(note)) }
        }
        .padding(.horizontal, Space.xl).padding(.vertical, Space.m).frame(maxWidth: .infinity, alignment: .leading)
    }

    private func title(_ note: KnowledgeNote?) -> some View {
        let name = (note ?? known)?.displayTitle ?? editor.writer.doc.map { TextsKt.fileTitle(name: $0.id.name) } ?? ""
        return Text(verbatim: name).role(.title).textSelection(.enabled).accessibilityAddTraits(.isHeader).help(Text(verbatim: name))
    }

    @ViewBuilder private func end(_ note: KnowledgeNote?) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: Space.m) {  // the state comes and goes without moving the rest
            if let doc = editor.writer.doc { NoteState(writer: editor.writer, doc: doc).role(.caption) }
            if let note {
                Button(note.status == .done ? localized("Reopen") : localized("Close Task")) { editor.projects.toggle(note) }
                    .buttonStyle(.borderedProminent).controlSize(.large).fixedSize()
                    .disabled(editor.held || editor.projects.locks(note))
            }
        }
    }

    private func properties(_ note: KnowledgeNote) -> some View {
        let statuses = TaskStatus.all
        let priorities = Priority.all
        let projects = editor.projects.receivers
        let project = note.project.map(Exact.init)
        let missing = project.map { !projects.contains($0) } ?? true
        let unreadable = !(note.property(key: "priority") is Property.Missing)
        return Flow(spacing: Space.m) {
            field(localized("Status")) {
                PopUp(
                    label: localized("Status"),
                    titles: statuses.map(\.caption), signs: statuses.map(Glyph.of),
                    selected: note.status.flatMap(statuses.firstIndex)
                ) { editor.projects.set(note, status: statuses[$0]) }
            }
            field(localized("Priority")) {
                PopUp(
                    label: localized("Priority"),
                    titles: priorities.map(\.caption)
                        + [note.priority == nil && unreadable ? localized("Unrecognized") : localized("No Priority")],
                    signs: priorities.map { Glyph.of($0) } + [Glyph.of(Priority?.none)],
                    selected: note.priority.flatMap(priorities.firstIndex) ?? priorities.count
                ) { editor.projects.set(note, priority: $0 < priorities.count ? priorities[$0] : nil) }
            }
            field(localized("Project")) {
                PopUp(
                    label: localized("Project"),
                    titles: projects.map(\.text) + (missing ? [note.project ?? localized("Not set")] : []),
                    signs: projects.map { Glyph.of(project: $0.text) } + [note.project.map { Glyph.of(project: $0) }],
                    selected: project.flatMap(projects.firstIndex) ?? projects.count
                ) { if $0 < projects.count { editor.projects.assign(id, to: projects[$0]) } }
                .disabled(projects.isEmpty)
            }
        }
    }

    private func field(_ title: String, @ViewBuilder control: () -> some View) -> some View {
        HStack(spacing: Space.s) {
            Text(title).role(.caption).fontWeight(.medium).foregroundStyle(.secondary)
            control()
        }
    }

    // MARK: Text

    @ViewBuilder private func notices(_ note: KnowledgeNote) -> some View {
        Group {
            if details?.obstacle == .draft {
                DraftNotice(
                    note: note, text: localized("Save or discard them to change the status, priority, or project of this task."),
                    editor: editor)
            } else if details?.obstacle == .conflict {
                Notice(
                    title: localized("File Modified Outside App"),
                    text: localized("Open it and choose a version before changing task properties.")
                ) {
                    Button("Open Text", action: editor.navigator.flip)
                }
            } else if let trouble = editor.session.trouble, trouble.id == id {
                Notice(title: localized("Change Not Confirmed"), text: trouble.text, tone: .danger) {}
            }
        }
        .frame(maxWidth: PlainText.Field.width).padding(.horizontal, Space.xl).padding(.top, Space.m)
    }

    @ViewBuilder private func text(_ note: KnowledgeNote) -> some View {
        let path = Exact(note.path)
        if let details {
            PageText(
                details: details, label: localized("Description"),
                page: Page(size: size, source: false, mark: editor.notes.marks[path]) { mark in
                    // A view on its way out must not move the editor that takes its place, nor one that shows nothing of the text.
                    let shown = editor.projects.card == id && editor.session.place?.source != true && !details.tooLong
                    if shown { editor.notes.marks[path] = mark }
                },
                session: editor.notes.opened, offset: editor.session.offset, resumes: editor.session.edited, landing: landing,
                follow: editor.navigator.follow, landed: editor.navigator.landed
            ) {
                editor.navigator.focus(.list)
            }
            .focused(column, equals: .detail)
            .overlay(alignment: .topLeading) {
                if details.text.isEmpty {
                    let long = localized("This description is too long to read here. The editor shows all of it.")
                    Text(details.tooLong ? long : localized("No text yet"))
                        .foregroundStyle(.secondary).padding(.horizontal, Space.xl).padding(.top, 18).allowsHitTesting(false)
                }
            }
        } else {
            Text("Text not read").foregroundStyle(.secondary).padding(Space.xl)
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        }
    }
}
