import SwiftUI
import VaultCore

extension Editor {
    var canSave: Bool { doc != nil && !busy && !clean && doc?.conflict != true }
    /// An open note of a working vault without unsaved text or an unresolved conflict.
    var settledNote: Bool { working && !busy && clean && doc != nil && doc?.conflict != true }
}

/// Where I am, what is here, what I work with. A choice on the left always fills the column to its right.
struct Shell: View {
    @ObservedObject var editor: Editor
    @Binding var form: PathForm?
    @AppStorage("sidebar") private var sidebar = true
    @State private var columns = UserDefaults.standard.object(forKey: "sidebar") as? Bool == false
        ? NavigationSplitViewVisibility.doubleColumn : .all
    @State private var rule = SidebarRule()
    @State private var details = false
    @FocusState private var column: Column?

    private var title: String {
        switch editor.place?.route {
        case .inbox: "Inbox"
        case .problems: "Проблемы хранилища"
        case .project(let name): name.text
        case .folder(let folder): folder.text.isEmpty ? "Корень" : folder.text.components(separatedBy: "/").last!
        case nil: "Axonory"
        }
    }

    private var subtitle: String {
        if editor.failure != nil, !editor.showsFiles { return "Не прочитано" }
        switch editor.place?.route {
        case .inbox: return editor.board?.inbox.isEmpty == false ? "Записей: \(editor.board!.inbox.count)" : "Нет записей"
        case .problems: return "Заметок: \(editor.board?.problems.count ?? 0)"
        case .project: return "Открытых: \(editor.board?.openTasks.count ?? 0) · готово: \(editor.board?.doneTasks.count ?? 0)"
        case .folder: return "Заметок: \(editor.files.filter { !$0.directory }.count)"
        case nil: return ""
        }
    }

    /// The column may appear together with the change, and SwiftUI drops the focus of a missing view.
    private func focus(_ next: Column, tries: Int = 5) {
        DispatchQueue.main.async { column = next }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.05) {
            if column == nil, editor.wanted == nil, tries > 1 { focus(next, tries: tries - 1) }
        }
    }

    var body: some View {
        Group {
            if editor.store == nil {
                NavigationSplitView {
                    Sidebar(editor: editor, details: $details)
                        .navigationSplitViewColumnWidth(min: 200, ideal: 232, max: 300)
                } detail: { Welcome(editor: editor) }
            } else {
                NavigationSplitView(columnVisibility: $columns) {
                    Sidebar(editor: editor, details: $details)
                        .focused($column, equals: .sidebar)
                        .onKeyPress(keys: [.tab]) { press in
                            guard press.modifiers.isEmpty else { return .ignored }
                            editor.wanted = .list
                            return .handled
                        }
                        .navigationSplitViewColumnWidth(min: 200, ideal: 232, max: 300)
                } content: {
                    Middle(editor: editor, form: $form, column: $column)
                        .navigationSplitViewColumnWidth(min: 260, ideal: 312, max: 420)
                } detail: {
                    Detail(editor: editor, form: $form, column: $column)
                        // All three columns fit into the narrowest window when the sidebar is called back.
                        .frame(minWidth: 300)
                        .onExitCommand { column = .list }
                }
                .navigationSubtitle(subtitle)
            }
        }
        .navigationTitle(title)
        .frame(minWidth: 760, minHeight: 428) // 480 with the title bar
        .background(GeometryReader { space in
            Color.clear.onChange(of: space.size.width, initial: true) { _, width in
                guard let visible = rule.resized(to: width, visible: columns == .all) else { return }
                columns = visible ? .all : .doubleColumn
            }
        })
        .onChange(of: columns) { _, next in if !rule.narrow { sidebar = next == .all } }
        .onChange(of: editor.vault) {
            form = nil
            details = false
        }
        .onChange(of: editor.wanted, initial: true) { _, next in
            guard let next else { return }
            editor.wanted = nil
            let unread = next == .list && editor.failure != nil && !editor.showsFiles
            focus(unread ? .sidebar : next)
        }
        .alert(form?.moving != nil ? "Перенести заметку" : "Новая заметка",
               isPresented: Binding(get: { form != nil }, set: { if !$0 { form = nil } }), presenting: form) { shown in
            TextField("Путь", text: Binding(get: { form?.path ?? "" }, set: { form?.path = $0 }))
            Button(shown.moving != nil ? "Перенести" : "Создать") {
                if let form { editor.changePath(form) }
            }
            Button("Отмена", role: .cancel) {}
        } message: { shown in
            Text(shown.moving != nil ? "Путь от корня с .md. Ссылки на эту заметку в других файлах автоматически не изменятся."
                : "Путь от корня с .md. Папка должна существовать.")
        }
        .alert("Сведения о хранилище", isPresented: $details) {
            Button("Скопировать ID") {
                NSPasteboard.general.clearContents()
                NSPasteboard.general.setString(editor.vault ?? "", forType: .string)
            }
            Button("Закрыть", role: .cancel) {}
        } message: {
            Text("ID: \(editor.vault ?? "")\n\nХранилище — отдельная копия на этом Mac. Исходная папка после импорта не меняется.")
        }
    }
}

extension Editor {
    var showsFiles: Bool { if case .folder = place?.route { true } else { false } }
}

private struct Welcome: View {
    @ObservedObject var editor: Editor

    var body: some View {
        ContentUnavailableView {
            Label("Выберите хранилище", systemImage: "square.3.layers.3d")
        } description: {
            Text("Импорт создаёт отдельную копию папки. Исходные файлы не меняются.")
            if editor.slow { Text("Подождите…") } else if !editor.message.isEmpty { Text(editor.message) }
        } actions: {
            Button("Импортировать папку…") { editor.choose() }.buttonStyle(.borderedProminent)
            Button("Открыть демо") { editor.select(.demo) }
        }
        .disabled(editor.busy)
    }
}
