import SwiftUI
import UniformTypeIdentifiers
import VaultCore

extension TaskStatus {
    static let all: [TaskStatus] = [.open, .active, .blocked, .done]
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

extension Priority {
    static let all: [Priority] = [.high, .medium, .low]
    var caption: String {
        switch self {
        case .high: "Высокий"
        case .medium: "Средний"
        default: "Низкий"
        }
    }
}

private extension KnowledgeNote {
    var name: String { title ?? version.address.name }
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

/// A file on its way to a folder of the same window.
struct NoteDrag: Codable, Transferable {
    let vault: String
    let path: Exact

    static var transferRepresentation: some TransferRepresentation {
        CodableRepresentation(contentType: UTType(exportedAs: "com.ifyou.axonory.note")).visibility(.ownProcess)
    }
}

/// Takes one kind of dragged rows. The target may be taller than the row, which stays as it was.
struct Target<Value: Transferable>: ViewModifier {
    let margin: CGFloat
    let drop: (Value) -> Bool
    @State private var aimed = false

    func body(content: Content) -> some View {
        content.frame(maxWidth: .infinity, alignment: .leading).padding(.vertical, margin).contentShape(Rectangle())
            .background(aimed ? AnyShapeStyle(.tint.opacity(0.25)) : AnyShapeStyle(.clear), in: RoundedRectangle(cornerRadius: 6))
            .dropDestination(for: Value.self) { values, _ in values.first.map(drop) ?? false } isTargeted: { aimed = $0 }
            .padding(.vertical, -margin)
    }
}

/// The status glyph opens the list of statuses. The rest of the row selects the task.
struct TaskLine: View {
    let note: KnowledgeNote
    /// Another task here has the same title, so the path tells them apart.
    let twin: Bool
    @ObservedObject var editor: Editor

    private var selected: Bool { editor.session.place?.pick == .card(note.version.noteId) }

    var body: some View {
        HStack(spacing: 10) {
            Menu { StatusItems(note: note, editor: editor) } label: {
                Image(systemName: note.status?.symbol ?? "circle").font(.system(size: 15))
                    .foregroundStyle(.secondary).frame(width: 18, height: 24).contentShape(Rectangle())
            }.menuStyle(.button).buttonStyle(.plain).menuIndicator(.hidden).disabled(editor.busy || editor.projects.locks(note))
            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: note.name).fontWeight(.medium).lineLimit(1)
                Text(verbatim: twin ? note.path : note.status?.caption ?? "").font(.callout).foregroundStyle(.secondary)
                    .lineLimit(1).truncationMode(.middle)
            }
            Spacer(minLength: 4)
            if let priority = note.priority {
                Text(priority.token).font(.callout.weight(.semibold))
                    .foregroundStyle(selected ? AnyShapeStyle(.primary)
                        : priority == .high ? AnyShapeStyle(Color.warning) : AnyShapeStyle(.secondary))
            }
        }
        .padding(.vertical, 5).contentShape(Rectangle())
        .draggable(TaskDrag(vault: editor.session.vault ?? "", id: note.version.noteId))
        .accessibilityElement(children: .ignore).accessibilityAddTraits(.isStaticText)
        .accessibilityLabel([note.name, twin ? note.path : nil, note.status?.caption, note.priority.map { $0.caption + " приоритет" }]
            .compactMap { $0 }.joined(separator: ", "))
        .accessibilityActions {
            ForEach(TaskStatus.all.filter { $0 != note.status }, id: \.token) { status in
                Button("Статус: " + status.caption) { editor.projects.set(note, status: status) }
            }
            ForEach(Priority.all.filter { $0 != note.priority }, id: \.token) { priority in
                Button("Приоритет: " + priority.caption) { editor.projects.set(note, priority: priority) }
            }
        }
    }
}

private struct StatusItems: View {
    let note: KnowledgeNote
    let editor: Editor

    var body: some View {
        ForEach(TaskStatus.all, id: \.token) { status in
            Toggle(status.caption, isOn: Binding(get: { note.status == status }, set: { _ in editor.projects.set(note, status: status) }))
        }
    }
}

/// The commands of one task, in the menu bar and in the context menu of its row.
struct TaskItems: View {
    let note: KnowledgeNote
    @ObservedObject var editor: Editor
    var shortcuts = false

    private func key(_ key: KeyEquivalent, _ modifiers: EventModifiers = .command) -> KeyboardShortcut? {
        shortcuts ? KeyboardShortcut(key, modifiers: modifiers) : nil
    }

    var body: some View {
        Group {
            Button(note.status == .done ? "Вернуть в открытые" : "Закрыть задачу") { editor.projects.toggle(note) }
                .keyboardShortcut(key("k"))
            Menu("Статус") { StatusItems(note: note, editor: editor) }
            Menu("Приоритет") {
                ForEach(Priority.all, id: \.token) { priority in
                    Toggle(priority.token + " · " + priority.caption, isOn: Binding(get: { note.priority == priority }, set: { _ in
                        editor.projects.set(note, priority: priority)
                    })).keyboardShortcut(key(KeyEquivalent(priority.token.last!), [.command, .control]))
                }
            }
            Menu("Проект") {
                ForEach(editor.projects.receivers, id: \.self) { project in
                    Toggle(project.text, isOn: Binding(get: { note.project.map(Exact.init) == project }, set: { _ in
                        editor.projects.assign(note.version.noteId, to: project)
                    }))
                }
            }.disabled(editor.projects.receivers.isEmpty)
        }.disabled(editor.busy || editor.projects.locks(note))
        Divider()
        Button("Показать в заметках") { editor.navigator.reveal(note.version.noteId) }
            .keyboardShortcut(key("j", [.command, .shift]))
    }
}

struct TaskMenu: View {
    @ObservedObject var editor: Editor

    var body: some View {
        if let note = editor.projects.task {
            TaskItems(note: note, editor: editor, shortcuts: true)
        } else {
            Button("Закрыть задачу") {}.disabled(true)
        }
    }
}

/// Above the list: where a task has gone, or why the project cannot take new ones.
struct ProjectNotes: View {
    @ObservedObject var editor: Editor

    var body: some View {
        if let moved = editor.session.moved {
            strip {
                Text("Задача теперь в «\(moved.project.text)»").lineLimit(2)
                Spacer(minLength: 4)
                Button("Открыть") { editor.navigator.go(.project(moved.project), .card(moved.id), focus: .list) }
                Button("Скрыть", systemImage: "xmark") { editor.session.moved = nil }.labelStyle(.iconOnly).buttonStyle(.borderless)
            }
        } else if let board = editor.session.board, let name = editor.session.place?.project, board.destination == nil {
            strip {
                if board.hasDescription(name: name) {
                    Text(board.destinationHint ?? "").lineLimit(4) // a fixed height would push the window apart
                } else {
                    Text("Нет описания").help("Новые задачи можно добавлять только в проект с описанием")
                    Spacer(minLength: 4)
                    Button("Создать описание") { editor.forms.propose(.project, title: name) }.fixedSize()
                }
            }
        }
    }

    private func strip(@ViewBuilder _ content: () -> some View) -> some View {
        VStack(spacing: 0) {
            HStack(spacing: 8) { content() }.font(.callout).controlSize(.small)
                .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 16).padding(.vertical, 8)
            Divider()
        }.background(.bar)
    }
}

/// Properties of a task change at once, one command for one value.
struct TaskCard: View {
    let note: KnowledgeNote
    @ObservedObject var editor: Editor
    var column: FocusState<Column?>.Binding

    private var id: String { note.version.noteId }
    private var details: Details? { editor.session.details.flatMap { $0.id == id ? $0 : nil } }

    var body: some View {
        let locked = details?.obstacle != nil
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                ViewThatFits(in: .horizontal) {
                    HStack(alignment: .firstTextBaseline, spacing: 16) { title.lineLimit(1); Spacer(minLength: 0); toggle(locked) }
                    VStack(alignment: .leading, spacing: 10) { title; toggle(locked) }
                }
                HStack(spacing: 12) {
                    Text(verbatim: note.path).font(.callout).foregroundStyle(.secondary)
                        .lineLimit(1).truncationMode(.middle).textSelection(.enabled)
                    Spacer(minLength: 0)
                    Button("Показать в заметках") { editor.navigator.reveal(id) }.controlSize(.small).fixedSize()
                }
                if details?.obstacle == .draft {
                    Notice(title: "Есть несохранённый текст", text: "Сохраните правки в файле, чтобы менять свойства задачи.") {
                        Button("Открыть исходник", action: editor.navigator.flip)
                    }
                } else if details?.obstacle == .conflict {
                    Notice(title: "Файл изменён вне приложения", text: "Откройте его и выберите версию, чтобы менять свойства задачи.") {
                        Button("Открыть исходник", action: editor.navigator.flip)
                    }
                } else if let trouble = editor.session.trouble, trouble.id == id {
                    Notice(title: "Изменение не подтверждено", text: trouble.text) {}
                }
                properties.disabled(locked || editor.busy)
                VStack(alignment: .leading, spacing: 8) {
                    Text("Текст карточки").font(.headline).accessibilityAddTraits(.isHeader)
                    if let text = details?.text, !text.isEmpty {
                        Text(verbatim: text).font(.system(size: 15)).lineSpacing(4).textSelection(.enabled)
                    } else {
                        Text(details == nil ? "Текст не прочитан" : "Текста пока нет").foregroundStyle(.secondary)
                    }
                }
            }
            .padding(24).frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private var title: some View {
        Text(verbatim: note.name).font(.title.weight(.semibold)).textSelection(.enabled).accessibilityAddTraits(.isHeader)
    }

    private func toggle(_ locked: Bool) -> some View {
        Button(note.status == .done ? "Вернуть в открытые" : "Закрыть задачу") { editor.projects.toggle(note) }
            .buttonStyle(.borderedProminent).fixedSize().disabled(locked || editor.busy)
    }

    private var properties: some View {
        let priorities = Priority.all, projects = editor.projects.receivers, project = note.project.map(Exact.init)
        // A value outside the list stays visible until another one is chosen.
        let missing = project.map { !projects.contains($0) } ?? true
        let unreadable = !(note.property(key: "priority") is Property.Missing)
        return VStack(spacing: 0) {
            row("Статус", TaskStatus.all.map(\.caption), TaskStatus.all.firstIndex { $0 == note.status }) {
                editor.projects.set(note, status: TaskStatus.all[$0])
            }.focused(column, equals: .detail)
            Divider()
            row("Приоритет", priorities.map { $0.token + " · " + $0.caption } + (note.priority == nil ? [unreadable ? "Не распознан" : "Не задан"] : []),
                priorities.firstIndex { $0 == note.priority } ?? priorities.count) {
                if priorities.indices.contains($0) { editor.projects.set(note, priority: priorities[$0]) }
            }
            Divider()
            row("Проект", projects.map(\.text) + (missing ? [note.project ?? "Не задан"] : []),
                project.flatMap(projects.firstIndex) ?? projects.count) {
                if projects.indices.contains($0) { editor.projects.assign(id, to: projects[$0]) }
            }
        }.grouped()
    }

    private func row(_ title: String, _ values: [String], _ selected: Int?, _ choose: @escaping (Int) -> Void) -> some View {
        ValueRow(title: title) { PopUp(label: title, titles: values, selected: selected, choose: choose) }
    }
}
