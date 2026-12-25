import SwiftUI
import VaultCore

/// Where I am, what is here, what I work with. A choice on the left always fills the column to its right.
struct Shell: View {
    let editor: Editor
    @AppStorage("sidebar") private var sidebar = true
    @State private var columns = UserDefaults.standard.object(forKey: "sidebar") as? Bool == false
        ? NavigationSplitViewVisibility.doubleColumn : .all
    @State private var rule = SidebarRule()
    @State private var details = false
    @FocusState private var column: Column?

    private var title: String {
        switch editor.session.place?.route {
        case .inbox: "Inbox"
        case .problems: "Проблемы хранилища"
        case .trash: "Корзина"
        case .project(let name), .notes(let name): name.text
        case .loose: "Без проекта"
        case .folder(let folder): folder.text.isEmpty ? "Корень" : folder.text.components(separatedBy: "/").last!
        case nil: "Axonory"
        }
    }

    private var subtitle: String {
        if editor.session.failure != nil, !editor.session.showsFiles { return "Не прочитано" }
        if editor.session.reading != nil, !editor.session.showsFiles, editor.session.place?.route != .trash { return "Чтение" }
        switch editor.session.place?.route {
        case .inbox: return editor.session.lists.inbox.isEmpty ? "Нет записей" : "Записей: \(editor.session.lists.inbox.count)"
        case .problems: return "Заметок: \(editor.session.lists.problems.count)"
        case .trash: return "Записей: \(editor.session.trash?.count ?? 0)"
        case .project: return "Открытых: \(counted(0)) · готово: \(counted(1))"
        case .notes: return "Заметок: \(editor.session.listed?.filedCount ?? 0)"
        case .loose: return "Заметок: \(editor.session.lists.loose.count)"
        case .folder: return "Заметок: \(editor.session.files.filter { !$0.directory }.count)"
        case nil: return ""
        }
    }

    private func counted(_ group: Int) -> Int { editor.session.listed == nil ? 0 : editor.session.lists.tasks[group].notes.count }

    /// The column may appear together with the change, and SwiftUI drops the focus of a missing view.
    private func focus(_ next: Column, tries: Int = 5) {
        DispatchQueue.main.async { column = next }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.05) {
            if column == nil, editor.session.wanted == nil, tries > 1 { focus(next, tries: tries - 1) }
        }
    }

    var body: some View {
        Group {
            if editor.session.store == nil {
                Welcome(editor: editor)
            } else {
                NavigationSplitView(columnVisibility: $columns) {
                    Sidebar(editor: editor, details: $details)
                        .focused($column, equals: .sidebar)
                        .onKeyPress(keys: [.tab]) { press in
                            guard press.modifiers.isEmpty else { return .ignored }
                            editor.session.wanted = .list
                            return .handled
                        }
                        .navigationSplitViewColumnWidth(min: 200, ideal: 232, max: 300)
                } content: {
                    Middle(editor: editor, column: $column)
                        .navigationSplitViewColumnWidth(min: 260, ideal: 312, max: 420)
                } detail: {
                    Detail(editor: editor, column: $column)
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
        .onChange(of: editor.session.vault) {
            details = false
        }
        .onChange(of: editor.session.wanted, initial: true) { _, next in
            guard let next else { return }
            editor.session.wanted = nil
            let unread = next == .list && editor.session.failure != nil && !editor.session.showsFiles
            focus(unread ? .sidebar : next)
        }
        .onChange(of: editor.writer.clean, initial: true) {
            DispatchQueue.main.async { vaultWindow?.isDocumentEdited = !editor.writer.clean } // the dot in the red button
        }
        .sheet(item: editor.forms.bind(\.form)) { CreateSheet(editor: editor, shown: $0) }
        .modifier(Farewells(editor: editor))
        .alert("Сведения о хранилище", isPresented: $details) {
            Button("Скопировать ID") {
                NSPasteboard.general.clearContents()
                NSPasteboard.general.setString(editor.session.vault ?? "", forType: .string)
            }
            if let url = editor.session.location {
                Button("Показать в Finder") { NSWorkspace.shared.activateFileViewerSelecting([url]) }
            }
            Button("Закрыть", role: .cancel) {}
        } message: {
            Text(editor.session.location.map {
                "\($0.path)\n\nСохранённые заметки — обычные файлы в этой папке. Они останутся, если удалить Axonory. Чтобы вернуться к ним, выберите «Открыть хранилище…» и укажите эту же папку. Скрытая папка .axonory хранит ID и предыдущие версии, не удаляйте её. Несохранённые черновики есть только на этом Mac."
            } ?? "Хранилище лежит внутри данных приложения и исчезнет вместе с ними. Чтобы держать заметки в своей папке, выберите «Сохранить копию в папке…».")
            + Text("\n\nID: \(editor.session.vault ?? "")")
        }
    }
}

extension Session {
    var showsFiles: Bool { if case .folder = place?.route { true } else { false } }
}

/// The first launch, and every launch that finds no vault to open.
private struct Welcome: View {
    let editor: Editor

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                VStack(alignment: .leading, spacing: 4) {
                    Text("Где хранить заметки?").font(.largeTitle.weight(.semibold)).accessibilityAddTraits(.isHeader)
                    Text("Axonory работает с обычными файлами Markdown. Аккаунт не нужен.").foregroundStyle(.secondary)
                }.padding(.bottom, 8)
                if editor.writer.slow { Text("Подождите…").foregroundStyle(.secondary) } else if !editor.writer.message.isEmpty {
                    Label(editor.writer.message, systemImage: editor.writer.parted ? "checkmark" : "exclamationmark.triangle")
                        .foregroundStyle(editor.writer.parted ? Color.primary : Color.warning)
                        .textSelection(.enabled).fixedSize(horizontal: false, vertical: true)
                }
                card("Локальное хранилище", "folder", "Заметки лежат в папке, которую вы выберете на этом Mac.") {
                    HStack {
                        Button("Создать новое…") { editor.vaults.create() }.buttonStyle(.borderedProminent)
                        Button("Открыть существующее…") { editor.vaults.open() }
                    }.controlSize(.large).padding(.top, 6)
                    Text("Сохранённые заметки останутся в папке, даже если удалить Axonory. Чтобы вернуться к ним, нажмите «Открыть существующее…» и укажите ту же папку.")
                        .font(.callout).foregroundStyle(.secondary).padding(.top, 4)
                }
                card("Сначала посмотреть", "square.grid.2x2", "Пример появится внутри приложения. Удалить его можно в любой момент.") {
                    HStack {
                        Button("Создать пример") { editor.vaults.select(.sample) }
                        Button("Открыть демо") { editor.vaults.select(.demo) }
                        Button("Импортировать копию…") { editor.vaults.choose() }
                    }.fixedSize().padding(.top, 6)
                }
                if !editor.vaults.ids.isEmpty {
                    VStack(alignment: .leading, spacing: 8) {
                        Text("Уже на этом Mac").font(.headline).padding(.top, 8).accessibilityAddTraits(.isHeader)
                        ForEach(editor.vaults.ids, id: \.self) { id in
                            HStack {
                                Button(editor.vaults.name(id)) { editor.vaults.select(.working(id)) }.buttonStyle(.link)
                                Text(editor.vaults.links[id]?.shown ?? "внутри приложения").foregroundStyle(.secondary)
                                    .lineLimit(1).truncationMode(.middle)
                                Spacer(minLength: 8)
                                Button(editor.vaults.links[id] == nil ? "Удалить…" : "Отключить…") { editor.vaults.askRemoval(id) }
                                    .controlSize(.small).fixedSize()
                                    .accessibilityLabel((editor.vaults.links[id] == nil ? "Удалить " : "Отключить ") + editor.vaults.name(id))
                            }
                        }
                    }
                }
            }
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: 520, alignment: .leading).padding(32).frame(maxWidth: .infinity)
        }
        .defaultScrollAnchor(.center)
        .disabled(editor.busy)
    }

    private func card(_ title: String, _ symbol: String, _ text: String, @ViewBuilder actions: () -> some View) -> some View {
        HStack(alignment: .top, spacing: 14) {
            Image(systemName: symbol).font(.title2).foregroundStyle(.secondary).frame(width: 28).accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 4) {
                Text(title).font(.headline).frame(maxWidth: .infinity, alignment: .leading)
                Text(text).fixedSize(horizontal: false, vertical: true)
                actions()
            }
        }
        .padding(16)
        .background(Color(nsColor: .controlBackgroundColor), in: RoundedRectangle(cornerRadius: 10))
        .overlay { RoundedRectangle(cornerRadius: 10).strokeBorder(Color(nsColor: .separatorColor)) }
    }
}
