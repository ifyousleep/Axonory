import SwiftUI
import VaultCore

/// The work area. Cards and the editor keep their former controls until their own stages.
struct Detail: View {
    @ObservedObject var editor: Editor
    @Binding var form: PathForm?
    var column: FocusState<Column?>.Binding

    var body: some View {
        content
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .disabled(!editor.idle)
            .safeAreaInset(edge: .bottom, spacing: 0) {
                if !status.isEmpty { VStack(alignment: .leading, spacing: 0) {
                    Divider()
                    Text(status).font(.callout).foregroundStyle(.secondary).textSelection(.enabled)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.horizontal, 24).padding(.vertical, 8)
                }.background(.bar) }
            }
            .accessibilityElement(children: .contain).accessibilityLabel("Рабочая область")
            .toolbar {
                ToolbarItem { Spacer() }
                if let doc = editor.doc {
                    ToolbarItem(placement: .primaryAction) {
                        Button("Сохранить", action: editor.save).disabled(!editor.canSave)
                    }
                    if editor.working {
                        ToolbarItem(placement: .primaryAction) {
                            Menu("Действия", systemImage: "ellipsis") {
                                Button(doc.source ? "Скрыть YAML" : "Править YAML", action: editor.toggleSource)
                                Button("Перенести…") { form = .move(in: editor) }
                            }.menuIndicator(.hidden).disabled(!editor.settledNote)
                        }
                    }
                }
            }
    }

    private var status: String {
        if editor.saving { return "Сохранение…" }
        if editor.slow { return "Подождите…" }
        if !editor.message.isEmpty { return editor.message }
        if editor.doc?.conflict == true { return "Конфликт. Выберите, какую версию оставить." }
        if editor.doc != nil { return editor.clean ? "Сохранено" : "Есть изменения" }
        return editor.vault == Place.demo ? "Демо. Чтобы работать с задачами, создайте пример или импортируйте папку." : ""
    }

    @ViewBuilder private var content: some View {
        if let doc = editor.doc {
            NoteView(editor: editor, doc: doc, column: column)
        } else if case .card(let id) = editor.place?.pick, let board = editor.board {
            if let row = board.inbox.first(where: { $0.expected.noteId == id }) {
                ThoughtCard(row: row, board: board, editor: editor, column: column).id(id)
            } else if let note = board.note(id: id),
                      let row = (board.openTasks + board.doneTasks).first(where: { $0.change.expected.noteId == id }) {
                TaskCard(note: note, row: row, editor: editor)
            }
        } else if editor.vault == Place.demo, editor.files.isEmpty == false {
            ContentUnavailableView {
                Label("Выберите заметку", systemImage: "doc.text")
            } actions: {
                Button("Создать пример задач") { editor.select(.sample) }
            }
        } else {
            switch editor.place?.route {
            case .inbox where editor.board?.inbox.isEmpty == false:
                ContentUnavailableView("Выберите запись", systemImage: "tray")
            case .project where editor.board.map({ $0.openTasks.isEmpty && $0.doneTasks.isEmpty }) == false:
                ContentUnavailableView("Выберите задачу", systemImage: "checkmark.circle")
            case .folder where editor.files.contains(where: { !$0.directory }):
                ContentUnavailableView("Выберите заметку", systemImage: "doc.text")
            default: Color.clear
            }
        }
    }
}

private struct NoteView: View {
    @ObservedObject var editor: Editor
    let doc: VaultCore.Document
    var column: FocusState<Column?>.Binding
    @State private var dropping = false

    var body: some View {
        let session = editor.opened
        VStack(alignment: .leading, spacing: 0) {
            Text(verbatim: doc.id.path).font(.callout).foregroundStyle(.secondary).textSelection(.enabled)
                .padding(.horizontal, 24).padding(.vertical, 9)
            Divider()
            if doc.conflict || editor.stuck {
                HStack {
                    if doc.conflict { Button("Взять версию с диска…") { dropping = true } }
                    if editor.working { Button("Сохранить мой текст отдельно") { editor.settle(keepMine: true, session: session) } }
                    if editor.stuck { Button("Закрыть без записи") { editor.discard() } }
                }.padding(.horizontal, 24).padding(.vertical, 8)
                Divider()
            }
            TextEditor(text: Binding(get: { editor.draft }, set: { editor.edit($0, session: session) }))
                .font(.system(.body, design: .monospaced)).autocorrectionDisabled()
                .scrollContentBackground(.hidden)
                .focused(column, equals: .detail).accessibilityLabel("Текст заметки")
                .padding(.horizontal, 19).padding(.top, 12)
                .id(session)
        }
        .background(Color(nsColor: .textBackgroundColor))
        .onChange(of: session) { dropping = false }
        .alert("Взять версию с диска?", isPresented: $dropping) {
            Button("Взять с диска", role: .destructive) { editor.settle(keepMine: false, session: session) }
            Button("Отмена", role: .cancel) {}
        } message: {
            Text("Ваш черновик этой заметки будет удалён. Чтобы оставить оба текста, сохраните свой отдельно.")
        }
    }
}

private struct TaskCard: View {
    let note: KnowledgeNote
    let row: TaskRow
    let editor: Editor

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text(verbatim: note.title ?? note.version.address.name).font(.title.weight(.semibold))
            Text(verbatim: note.path).font(.callout).foregroundStyle(.secondary).textSelection(.enabled)
            HStack {
                Button(note.status == .done ? "Вернуть в открытые" : "Закрыть задачу") { editor.run(row.change) }
                    .buttonStyle(.borderedProminent)
                Button("Показать в заметках") {
                    editor.go(.folder(Exact(Paths.shared.parent(path: note.path))), .note(Exact(note.path)), focus: .detail)
                }
            }
            Spacer()
        }.padding(24).frame(maxWidth: .infinity, alignment: .leading)
    }
}

private struct ThoughtCard: View {
    let row: InboxRow
    let board: Backlog
    let editor: Editor
    var column: FocusState<Column?>.Binding
    @State private var title = ""

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                Text(verbatim: row.text).textSelection(.enabled)
                Text(verbatim: row.expected.address.path).font(.callout).foregroundStyle(.secondary)
                Picker("Проект", selection: Binding(get: { board.project.map(Exact.init) },
                                                    set: { if let next = $0 { editor.receive(into: next.text) } })) {
                    if board.projects.isEmpty { Text("Нет проектов").tag(Exact?.none) }
                    ForEach(board.projects.map(Exact.init), id: \.self) { Text(verbatim: $0.text).tag(Exact?.some($0)) }
                }.frame(maxWidth: 360)
                if let project = board.destination {
                    TextField("Заголовок", text: $title).frame(maxWidth: 360).focused(column, equals: .detail)
                    HStack {
                        Button("Заметка") { submit(project, .note) }
                        Button("Задача") { submit(project, .task) }
                        ForEach([Priority.high, .medium, .low], id: \.token) { level in
                            Button("Задача " + level.token) { submit(project, .task, level) }
                        }
                    }.disabled(title.trimmingCharacters(in: .whitespaces).isEmpty)
                } else if let hint = board.destinationHint {
                    Text(hint).foregroundStyle(.secondary)
                }
            }.padding(24).frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private func submit(_ project: Version, _ kind: Classification, _ priority: Priority? = nil) {
        editor.run(Triage(expected: row.expected, project: project, kind: kind, title: title, priority: priority))
    }
}
