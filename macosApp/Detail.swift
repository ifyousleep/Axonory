import SwiftUI
import VaultCore

/// The work area: a card, the text of a file or a hint what to choose.
struct Detail: View {
    @ObservedObject var editor: Editor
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
                if editor.working, editor.place?.route != .trash, case .card = editor.place?.pick, editor.board != nil || editor.doc != nil {
                    ToolbarItem {
                        Picker("Вид", selection: .choice({ editor.place?.source == true }, {
                            if $0 != editor.place?.source { editor.flip() }
                        })) {
                            Text(editor.place?.route == .inbox ? "Разбор" : "Карточка").tag(false)
                            Text("Исходник").tag(true)
                        }.pickerStyle(.segmented).disabled(!editor.flips)
                    }
                }
                if let doc = editor.doc {
                    ToolbarItem(placement: .primaryAction) {
                        Button("Сохранить", action: editor.save).disabled(!editor.canSave)
                    }
                    if editor.working {
                        ToolbarItem(placement: .primaryAction) {
                            Menu("Действия", systemImage: "ellipsis") {
                                Button(doc.source ? "Скрыть YAML" : "Править YAML", action: editor.toggleSource)
                                Button("Перенести…") { editor.move() }
                                Divider()
                                Button("Удалить…") { editor.askDelete(doc.version) }
                            }.menuIndicator(.hidden).disabled(!editor.settledNote)
                        }
                    }
                }
            }
    }

    private var status: String {
        if editor.slow, !editor.saving { return "Подождите…" }
        if !editor.message.isEmpty { return editor.message }
        return editor.doc == nil && editor.vault == Place.demo ? "Демо. Чтобы работать с задачами, создайте пример или импортируйте папку." : ""
    }

    @ViewBuilder private var content: some View {
        if let doc = editor.doc {
            NoteView(editor: editor, doc: doc, column: column)
        } else if editor.place?.route == .trash, case .card(let id) = editor.place?.pick {
            if let item = editor.trash?.first(where: { $0.version.noteId == id }) { TrashCard(item: item, editor: editor).id(id) }
        } else if case .card(let id) = editor.place?.pick, let board = editor.board {
            if let row = board.inbox.first(where: { $0.expected.noteId == id }) {
                ReviewCard(row: row, editor: editor, column: column).id(id)
            } else if let note = editor.task {
                TaskCard(note: note, editor: editor, column: column).id(id)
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
            case .trash where editor.trash?.isEmpty == false:
                ContentUnavailableView("Выберите запись", systemImage: "trash")
            case .folder where editor.files.contains(where: { !$0.directory }):
                ContentUnavailableView("Выберите заметку", systemImage: "doc.text")
            default: Color.clear
            }
        }
    }
}
