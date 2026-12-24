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
        Binding(get: { editor.review(id) }, set: { editor.reviews[id] = $0 })
    }
    private let kinds = [Classification.task, .note]
    private let priorities: [Priority?] = [nil, .high, .medium, .low]

    var body: some View {
        let task = review.wrappedValue.kind == .task
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                if let trouble = editor.trouble, trouble.id == id {
                    Notice(title: "Запись не разобрана", text: trouble.text) {}
                }
                VStack(alignment: .leading, spacing: 8) {
                    Text(verbatim: row.text).font(.system(size: 15)).lineSpacing(4).textSelection(.enabled)
                    HStack(spacing: 12) {
                        Text(verbatim: row.expected.address.path).font(.callout).foregroundStyle(.secondary)
                            .lineLimit(1).truncationMode(.middle).textSelection(.enabled)
                        Spacer(minLength: 0)
                        Button("Показать в заметках") { editor.reveal(id) }.controlSize(.small).fixedSize()
                    }
                }
                if editor.receivers.isEmpty {
                    Text("Нет проектов с описанием. Создайте проект, чтобы разобрать запись.").foregroundStyle(.secondary)
                } else {
                    form(task)
                    ViewThatFits(in: .horizontal) {
                        HStack(spacing: 12) { hint; Spacer(minLength: 12); submit(task) }
                        VStack(alignment: .leading, spacing: 12) { hint; submit(task) }
                    }
                }
            }
            .padding(24).frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private var hint: some View {
        Text("Запись уйдёт из Inbox. Текст и путь файла сохранятся.").font(.callout).foregroundStyle(.secondary)
    }

    private func submit(_ task: Bool) -> some View {
        Button(task ? "Сделать задачей" : "Сделать заметкой") { editor.triage(id) }
            .buttonStyle(.borderedProminent).disabled(editor.busy || editor.command(for: id) == nil)
    }

    private func form(_ task: Bool) -> some View {
        VStack(spacing: 0) {
            field("Сделать", kinds, review.kind) {
                Picker("Сделать", selection: review.kind) {
                    Text("Задачей").tag(Classification.task)
                    Text("Заметкой").tag(Classification.note)
                }.pickerStyle(.segmented)
            }
            Divider()
            field("Проект", editor.receivers.map(Exact?.some), review.project) {
                Picker("Проект", selection: review.project) {
                    if review.wrappedValue.project == nil { Text("Выберите проект").tag(Exact?.none) }
                    ForEach(editor.receivers, id: \.self) { Text(verbatim: $0.text).tag(Exact?.some($0)) }
                }
            }
            Divider()
            HStack {
                Text("Заголовок").accessibilityHidden(true)
                TextField("Заголовок", text: review.title, prompt: Text("Обязательно")).labelsHidden()
                    .textFieldStyle(.plain).multilineTextAlignment(.trailing)
                    .accessibilityLabel("Заголовок").focused(column, equals: .detail).onSubmit { editor.triage(id) }
            }.padding(.horizontal, 12).frame(minHeight: 38)
            if task {
                Divider()
                field("Приоритет", priorities, review.priority) {
                    Picker("Приоритет", selection: review.priority) {
                        Text("—").accessibilityLabel("Без изменения").tag(Priority?.none)
                        ForEach([Priority.high, .medium, .low], id: \.token) { Text($0.token).tag(Priority?.some($0)) }
                    }.pickerStyle(.segmented)
                }
            }
        }
        .background(.quaternary.opacity(0.5), in: RoundedRectangle(cornerRadius: 10))
    }

    /// Tab reaches every row even when the system lets it stop at text only. Arrows change the value.
    private func field<Value: Equatable, Control: View>(_ title: String, _ values: [Value], _ value: Binding<Value>,
                                                        @ViewBuilder control: () -> Control) -> some View {
        HStack {
            Text(title).accessibilityHidden(true)
            Spacer(minLength: 12)
            ViewThatFits(in: .horizontal) { // a long project name is shortened
                control().labelsHidden().fixedSize()
                control().labelsHidden()
            }
        }
        .padding(.horizontal, 12).frame(minHeight: 38).contentShape(Rectangle())
        .focusable(!NSApp.isFullKeyboardAccessEnabled, interactions: .edit)
        .onKeyPress(keys: [.leftArrow, .rightArrow, .upArrow, .downArrow]) { press in
            let step = press.key == .leftArrow || press.key == .upArrow ? -1 : 1
            let index = values.firstIndex(of: value.wrappedValue).map { $0 + step } ?? 0
            if values.indices.contains(index) { value.wrappedValue = values[index] }
            return .handled
        }
        .onKeyPress(.return) {
            editor.triage(id)
            return .handled
        }
    }
}

/// The same choices in the menu bar.
struct ReviewMenu: View {
    @ObservedObject var editor: Editor

    private var id: String? {
        guard editor.place?.route == .inbox, editor.board != nil, case .card(let id) = editor.place?.pick else { return nil }
        return id
    }

    private func item<Value: Equatable>(_ title: String, _ field: WritableKeyPath<Review, Value>, _ value: Value) -> some View {
        Toggle(title, isOn: Binding(get: { id.map { editor.review($0)[keyPath: field] == value } ?? false }, set: { _ in
            guard let id else { return }
            var review = editor.review(id)
            review[keyPath: field] = value
            editor.reviews[id] = review
        }))
    }

    var body: some View {
        Group {
            item("Задачей", \.kind, .task)
            item("Заметкой", \.kind, .note)
            Divider()
            Menu("Проект") { ForEach(editor.receivers, id: \.self) { item($0.text, \.project, $0) } }
                .disabled(editor.receivers.isEmpty)
            Menu("Приоритет") {
                item("Без изменения", \.priority, nil)
                item("P1", \.priority, .high).keyboardShortcut("1", modifiers: [.command, .control])
                item("P2", \.priority, .medium).keyboardShortcut("2", modifiers: [.command, .control])
                item("P3", \.priority, .low).keyboardShortcut("3", modifiers: [.command, .control])
            }.disabled(id.map { editor.review($0).kind == .note } ?? true)
            Divider()
        }.disabled(id == nil)
        Button("Разобрать") { if let id { editor.triage(id) } }
            .disabled(editor.busy || id.flatMap(editor.command) == nil)
        Button("Показать в заметках") { if let id { editor.reveal(id) } }
            .keyboardShortcut("j", modifiers: [.command, .shift]).disabled(id == nil)
    }
}
