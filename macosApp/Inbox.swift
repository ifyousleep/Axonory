import SwiftUI
import VaultCore

/// The first line speaks for the thought, the rest follows in a quieter voice.
struct ThoughtRow: View {
    let row: InboxRow

    var body: some View {
        let lines = row.text.components(separatedBy: .newlines)
            .map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
        VStack(alignment: .leading, spacing: 2) {
            Text(verbatim: lines.first ?? "Без текста").fontWeight(.medium).lineLimit(lines.count > 1 ? 1 : 2)
            if lines.count > 1 {
                Text(verbatim: lines.dropFirst().joined(separator: " ")).font(.callout)
                    .foregroundStyle(.secondary).lineLimit(1)
            }
        }
        .frame(maxHeight: 34) // two lines at most: all rows are equally high
        .padding(.vertical, 5).accessibilityElement(children: .combine)
    }
}

/// Turns one thought into a task or a note of a project.
struct ReviewCard: View {
    let row: InboxRow
    @ObservedObject var editor: Editor
    var column: FocusState<Column?>.Binding

    private var id: String { row.expected.noteId }
    private var review: Binding<Review> {
        Binding(get: { editor.inbox.review(id) }, set: { editor.inbox.reviews[id] = $0 })
    }
    private let kinds = [Classification.task, .note]
    private let priorities: [Priority?] = [nil, .high, .medium, .low]

    var body: some View {
        let task = review.wrappedValue.kind == .task
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                if let trouble = editor.session.trouble, trouble.id == id {
                    Notice(title: "Запись не разобрана", text: trouble.text) {
                        Button("Открыть исходник", action: editor.navigator.flip)
                    }
                }
                VStack(alignment: .leading, spacing: 8) {
                    Text(verbatim: row.text).font(.system(size: 15)).lineSpacing(4).textSelection(.enabled)
                    HStack(spacing: 12) {
                        Text(verbatim: row.expected.address.path).font(.callout).foregroundStyle(.secondary)
                            .lineLimit(1).truncationMode(.middle).textSelection(.enabled)
                        Spacer(minLength: 0)
                        Button("Показать в заметках") { editor.navigator.reveal(id) }.controlSize(.small).fixedSize()
                    }
                }
                if editor.projects.receivers.isEmpty {
                    Text("Нет проектов с описанием. Создайте проект, чтобы разобрать запись.").foregroundStyle(.secondary)
                } else {
                    form(task)
                    ViewThatFits(in: .horizontal) {
                        HStack(spacing: 12) { hint; Spacer(minLength: 12); button(task) }
                        VStack(alignment: .leading, spacing: 12) { hint; button(task) }
                    }
                }
            }
            .padding(24).frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private var hint: some View {
        Text("Запись уйдёт из Inbox. Её текст сохранится.").font(.callout).foregroundStyle(.secondary)
    }

    private func submit() { editor.inbox.triage(id) }

    private func button(_ task: Bool) -> some View {
        Button(task ? "Сделать задачей" : "Сделать заметкой") { submit() }
            .buttonStyle(.borderedProminent).disabled(editor.busy || editor.inbox.command(for: id) == nil)
    }

    private func form(_ task: Bool) -> some View {
        VStack(spacing: 0) {
            ChoiceRow(title: "Сделать", values: kinds, value: review.kind, submit: submit) {
                Picker("Сделать", selection: review.kind) {
                    Text("Задачей").tag(Classification.task)
                    Text("Заметкой").tag(Classification.note)
                }.pickerStyle(.segmented)
            }
            Divider()
            ChoiceRow(title: "Проект", values: editor.projects.receivers.map(Exact?.some), value: review.project, submit: submit) {
                Picker("Проект", selection: review.project) {
                    if review.wrappedValue.project == nil { Text("Выберите проект").tag(Exact?.none) }
                    ForEach(editor.projects.receivers, id: \.self) { Text(verbatim: $0.text).tag(Exact?.some($0)) }
                }
            }
            Divider()
            TextRow(title: "Заголовок", text: review.title, submit: submit).focused(column, equals: .detail)
            Divider()
            // Emptying the field returns to the suggested name.
            TextRow(title: "Имя файла", text: Binding(get: { editor.inbox.name(for: row) }, set: {
                review.wrappedValue.name = $0.isEmpty ? nil : $0
            }), prompt: "По заголовку", submit: submit)
            if let problem = editor.inbox.nameProblem(for: row) { Complaint(text: problem) }
            if task {
                Divider()
                ChoiceRow(title: "Приоритет", values: priorities, value: review.priority, submit: submit) {
                    Picker("Приоритет", selection: review.priority) {
                        Text("—").accessibilityLabel("Без изменения").tag(Priority?.none)
                        ForEach([Priority.high, .medium, .low], id: \.token) { Text($0.token).tag(Priority?.some($0)) }
                    }.pickerStyle(.segmented)
                }
            }
        }
        .grouped()
    }
}

/// The same choices in the menu bar.
struct ReviewMenu: View {
    @ObservedObject var editor: Editor

    private var id: String? {
        guard editor.session.place?.route == .inbox, editor.session.board != nil, case .card(let id) = editor.session.place?.pick else { return nil }
        return id
    }

    /// The task menu uses the same keys, so only one of the two menus may hold them.
    private func key(_ key: KeyEquivalent, _ modifiers: EventModifiers) -> KeyboardShortcut? {
        id == nil ? nil : KeyboardShortcut(key, modifiers: modifiers)
    }

    private func item<Value: Equatable>(_ title: String, _ field: WritableKeyPath<Review, Value>, _ value: Value) -> some View {
        Toggle(title, isOn: Binding(get: { id.map { editor.inbox.review($0)[keyPath: field] == value } ?? false }, set: { _ in
            guard let id else { return }
            var review = editor.inbox.review(id)
            review[keyPath: field] = value
            editor.inbox.reviews[id] = review
        }))
    }

    var body: some View {
        Group {
            item("Задачей", \.kind, .task)
            item("Заметкой", \.kind, .note)
            Divider()
            Menu("Проект") { ForEach(editor.projects.receivers, id: \.self) { item($0.text, \.project, $0) } }
                .disabled(editor.projects.receivers.isEmpty)
            Menu("Приоритет") {
                item("Без изменения", \.priority, nil)
                item("P1", \.priority, .high).keyboardShortcut(key("1", [.command, .control]))
                item("P2", \.priority, .medium).keyboardShortcut(key("2", [.command, .control]))
                item("P3", \.priority, .low).keyboardShortcut(key("3", [.command, .control]))
            }.disabled(id.map { editor.inbox.review($0).kind == .note } ?? true)
            Divider()
        }.disabled(id == nil)
        Button("Разобрать") { if let id { editor.inbox.triage(id) } }
            .disabled(editor.busy || editor.writer.locked || id.flatMap(editor.inbox.command) == nil)
        Button("Показать в заметках") { if let id { editor.navigator.reveal(id) } }
            .keyboardShortcut(key("j", [.command, .shift])).disabled(id == nil)
    }
}
