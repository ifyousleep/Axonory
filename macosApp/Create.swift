import SwiftUI
import VaultCore

/// One sheet for a new task, project or note and for moving a note.
struct CreateSheet: View {
    @ObservedObject var editor: Editor
    let shown: Form
    @FocusState private var typing: Bool

    private var form: Form { editor.form ?? shown }

    private func field<Value>(_ path: WritableKeyPath<Form, Value>) -> Binding<Value> {
        Binding(get: { form[keyPath: path] }, set: { editor.form?[keyPath: path] = $0 })
    }

    private var heading: String {
        switch form.kind {
        case .task: "Новая задача"
        case .project: "Новый проект"
        case .note: "Новая заметка"
        case .move: "Перенести заметку"
        }
    }

    private func submit() { editor.submit(form) }

    var body: some View {
        let problems = editor.problems(in: form)
        VStack(alignment: .leading, spacing: 14) {
            Text(heading).font(.headline).accessibilityAddTraits(.isHeader)
            if let reason = editor.refusedForm {
                Notice(title: "Не удалось", text: reason) {
                    if let note = editor.made(form) { Button("Открыть") { editor.open(note) } }
                }
            }
            if form.titled {
                VStack(spacing: 0) {
                    TextRow(title: "Название", text: field(\.title), submit: submit).focused($typing)
                    if let problem = problems.title { Complaint(text: problem) }
                    if form.task {
                        Divider()
                        if !editor.receivers.isEmpty || form.project != nil { project }
                        if let problem = problems.project { Complaint(text: problem).padding(.top, form.project == nil ? 8 : 0) }
                        Divider()
                        priority
                    }
                }.grouped()
            }
            VStack(spacing: 0) {
                folder
                Divider()
                file
                if let problem = problems.file { Complaint(text: problem) }
            }.grouped()
            if form.isMove {
                Text("Ссылки на эту заметку в других файлах не изменятся.").font(.callout).foregroundStyle(.secondary)
            }
            HStack {
                Spacer()
                Button("Отмена", role: .cancel) { editor.form = nil }.keyboardShortcut(.cancelAction)
                Button(form.isMove ? "Перенести" : "Создать", action: submit)
                    .keyboardShortcut(.defaultAction).disabled(!editor.ready(form))
            }
        }
        .padding(20).frame(width: 420)
        .disabled(editor.busy) // the answer belongs to what was sent
        .interactiveDismissDisabled(editor.busy)
        .onChange(of: editor.busy) { if !editor.busy { typing = true } }
        .onAppear { typing = true }
    }

    private var project: some View {
        // The chosen project stays in sight even if it no longer takes tasks.
        let names = editor.receivers + (form.project.map { editor.receivers.contains($0) ? [] : [$0] } ?? [])
        return ValueRow(title: "Проект") {
            PopUp(label: "Проект", titles: names.map(\.text) + (form.project == nil ? ["Выберите проект"] : []),
                  selected: form.project.map { names.firstIndex(of: $0) } ?? names.count) {
                if names.indices.contains($0) { editor.form?.project = names[$0] }
            }
        }
    }

    private var priority: some View {
        ValueRow(title: "Приоритет") {
            Segments(label: "Приоритет", titles: Priority.all.map(\.token),
                     selected: Priority.all.firstIndex { $0 == form.priority }) { editor.form?.priority = Priority.all[$0] }
        }
    }

    private var folder: some View {
        let known = editor.folders.contains(form.folder) ? editor.folders : editor.folders + [form.folder]
        return ValueRow(title: "Папка") {
            PopUp(label: "Папка", titles: known.map { $0.text.isEmpty ? "Корень" : $0.text },
                  selected: known.firstIndex(of: form.folder)) { if known.indices.contains($0) { editor.form?.folder = known[$0] } }
        }
    }

    /// Emptying the field returns to the suggested name.
    private var file: some View {
        let name = Binding(get: { form.name }, set: { editor.form?.custom = form.titled && $0.isEmpty ? nil : $0 })
        return Group {
            if form.titled { TextRow(title: "Имя файла", text: name, submit: submit) }
            else { TextRow(title: "Имя файла", text: name, submit: submit).focused($typing) }
        }
    }
}
