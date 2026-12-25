import SwiftUI
import VaultCore

/// The work area: a card, the text of a file or a hint what to choose.
struct Detail: View {
    let editor: Editor
    var column: FocusState<Column?>.Binding

    var body: some View {
        content
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .disabled(!editor.writer.idle)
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
                if editor.session.working, editor.session.place?.route != .trash, editor.session.place?.opensText != true, case .card = editor.session.place?.pick, editor.session.board != nil || editor.writer.doc != nil {
                    ToolbarItem {
                        Picker("Вид", selection: .choice({ editor.session.place?.source == true }, {
                            if $0 != editor.session.place?.source { editor.navigator.flip() }
                        })) {
                            Text(editor.session.place?.route == .inbox ? "Разбор" : "Карточка").tag(false)
                            Text("Исходник").tag(true)
                        }.pickerStyle(.segmented).disabled(!editor.navigator.flips)
                    }
                }
                if let doc = editor.writer.doc {
                    ToolbarItem(placement: .primaryAction) {
                        Button("Сохранить", action: editor.notes.save).disabled(!editor.writer.canSave)
                    }
                    if editor.session.working {
                        ToolbarItem(placement: .primaryAction) {
                            Menu("Действия", systemImage: "ellipsis") {
                                Button(doc.source ? "Скрыть свойства" : "Править свойства", action: editor.notes.toggleSource)
                                Button("Переименовать или перенести…") { editor.forms.move() }
                                if let id = doc.version?.noteId, !editor.session.showsFiles {
                                    Button("Показать в файлах") { editor.navigator.reveal(id) }
                                }
                                Divider()
                                Button("Удалить…") { editor.trash.ask(doc.version) }
                            }.menuIndicator(.hidden).disabled(!editor.session.settledNote)
                        }
                    }
                }
            }
    }

    private var status: String {
        if editor.writer.slow, !editor.writer.saving { return "Подождите…" }
        if !editor.writer.message.isEmpty { return editor.writer.message }
        return editor.writer.doc == nil && editor.session.vault == Place.demo ? "Демо. Чтобы работать с задачами, создайте пример или импортируйте папку." : ""
    }

    @ViewBuilder private var content: some View {
        if let doc = editor.writer.doc {
            NoteView(editor: editor, doc: doc, column: column)
        } else if editor.session.place?.route == .trash, case .card(let id) = editor.session.place?.pick {
            if let item = editor.session.trash?.first(where: { $0.version.noteId == id }) { TrashCard(item: item, trash: editor.trash, busy: editor.busy).id(id) }
        } else if case .card(let id) = editor.session.place?.pick, editor.session.board != nil {
            if let row = editor.session.lists.inbox.first(where: { $0.expected.noteId == id }) {
                ReviewCard(row: row, editor: editor, column: column).id(id)
            } else if let note = editor.projects.task {
                TaskCard(note: note, editor: editor, column: column).id(id)
            }
        } else if editor.session.vault == Place.demo, editor.session.files.isEmpty == false {
            ContentUnavailableView {
                Label("Выберите заметку", systemImage: "doc.text")
            } actions: {
                Button("Создать пример задач") { editor.vaults.select(.sample) }
            }
        } else {
            switch editor.session.place?.route {
            case .inbox where !editor.session.lists.inbox.isEmpty:
                ContentUnavailableView("Выберите запись", systemImage: "tray")
            case .project where editor.session.listed.map({ $0.openTasks.isEmpty && $0.doneTasks.isEmpty }) == false:
                ContentUnavailableView("Выберите задачу", systemImage: "checkmark.circle")
            case .notes, .loose: ContentUnavailableView("Выберите заметку", systemImage: "doc.text")
            case .trash where editor.session.trash?.isEmpty == false:
                ContentUnavailableView("Выберите запись", systemImage: "trash")
            case .folder where editor.session.files.contains(where: { !$0.directory }):
                ContentUnavailableView("Выберите заметку", systemImage: "doc.text")
            default: Color.clear
            }
        }
    }
}
