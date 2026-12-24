import SwiftUI
import VaultCore

@main
struct Axonory: App {
    @StateObject private var editor = Editor()

    var body: some Scene {
        Window("Axonory", id: "vault") {
            VaultView(editor: editor)
        }
        .defaultSize(width: 840, height: 540)
    }
}

private enum Selection { case restore, demo, sample, folder(URL), working(String) }

private func supportFolder() throws -> URL {
    try FileManager.default.url(for: .applicationSupportDirectory, in: .userDomainMask,
                                appropriateFor: nil, create: true)
        .appendingPathComponent(Bundle.main.bundleIdentifier!, isDirectory: true)
}

private func workingRoots() throws -> URL {
    let roots = try supportFolder().appendingPathComponent("Working")
    try FileManager.default.createDirectory(at: roots, withIntermediateDirectories: true,
                                            attributes: [.posixPermissions: 0o700])
    close(try directory(roots.path))
    return roots
}

private func workingIDs() throws -> [String] {
    let fs = FileManager.default, roots = try workingRoots()
    return try fs.contentsOfDirectory(atPath: roots.path).filter {
        UUID(uuidString: $0) != nil && fs.fileExists(atPath: roots.appendingPathComponent($0 + "/index").path)
    }.sorted()
}

private func connect(_ selection: Selection) throws -> (Browser, [Item], String) {
    let defaults = UserDefaults.standard
    let roots = try workingRoots()
    let drafts = try supportFolder().appendingPathComponent("Drafts")
    let fs = FileManager.default
    var report = ""
    let selected: String?
    switch selection {
    case .restore: selected = defaults.string(forKey: "working")
    case .folder, .sample: selected = UUID().uuidString.lowercased()
    case .working(let id): selected = id
    case .demo: selected = nil
    }
    let browser: Browser
    if let selected {
        guard UUID(uuidString: selected)?.uuidString.lowercased() == selected else { throw CocoaError(.fileReadUnknown) }
        let root = roots.appendingPathComponent(selected)
        var source: ImportSource?
        switch selection {
        case .folder(let folder): source = try LocalVault(root: folder, drafts: drafts)
        case .sample: source = Sample.shared
        default: break
        }
        if let source {
            try fs.createDirectory(at: root, withIntermediateDirectories: false, attributes: [.posixPermissions: 0o700])
            do {
                let vault = try WorkingVault(files: PrivateFiles(root))
                report = try vault.initialize(source: source).checked().report
                browser = WorkingBrowser(vault)
            } catch {
                // A vault that was not filled completely is unusable and must not keep a copy of the data.
                try? fs.removeItem(at: root)
                throw error
            }
        } else {
            browser = WorkingBrowser(try WorkingVault(files: PrivateFiles(root)))
        }
    } else {
        browser = try LocalVault(root: demoRoot(), drafts: drafts, demo: true)
    }
    let items = try browser.list("")
    defaults.set(selected, forKey: "working")
    return (browser, items, report)
}

private struct DraftError: Error {}

/** Only the newest draft waits for the disk. Older ones are replaced before they are written. */
private final class PendingDraft {
    typealias Value = (doc: VaultCore.Document, text: String, revision: Int)
    private let lock = NSLock()
    private var value: Value?
    func put(_ next: Value) { lock.withLock { value = next } }
    func take() -> Value? { lock.withLock { defer { value = nil }; return value } }
}

private final class Editor: ObservableObject {
    @Published var store: Browser?
    @Published var ids = [String]()
    @Published var folder = ""
    @Published var files = [Item]()
    @Published var doc: VaultCore.Document?
    @Published var draft = ""
    @Published var message = ""
    @Published var busy = false
    /// Typing stays possible while a save runs.
    @Published var saving = false
    /// The draft cannot be written, so leaving the editor needs an explicit choice.
    @Published var stuck = false
    /// Identity of the text view. A save keeps it, together with the cursor, focus and undo history.
    @Published var opened = 0
    private let pending = PendingDraft()
    private let queue = DispatchQueue(label: "vault", qos: .userInitiated)
    private var revision = 0

    init() {
        select(.restore)
        NotificationCenter.default.addObserver(forName: NSApplication.willTerminateNotification,
                                               object: nil, queue: nil) { [queue] _ in queue.sync {} }
    }

    private func perform<T>(_ work: @escaping () throws -> T, failed: @escaping () -> Void = {},
                            apply: @escaping (T) -> Void) {
        guard !busy else { return }
        busy = true
        message = ""
        revision += 1
        queue.async {
            let result = Result { try work() }
            DispatchQueue.main.async {
                self.busy = false
                self.saving = false
                switch result {
                case .success(let value): apply(value)
                case .failure(let error):
                    self.stuck = error is DraftError
                    if self.stuck {
                        self.message = "Черновик не записан. Сохраните текст отдельной заметкой или закройте без записи."
                    } else if (error as NSError).domain == "Vault" {
                        self.message = error.localizedDescription
                    } else if (error as? CocoaError)?.code == .fileWriteFileExists {
                        self.message = "Для экспорта выберите пустую папку."
                    } else {
                        self.message = "Проверьте доступ, имя, UTF-8 и черновик. Запись не подтверждена."
                    }
                    failed()
                }
            }
        }
    }

    private func transition(_ work: @escaping () throws -> Void, failed: @escaping () -> Void = {},
                            apply: @escaping () -> Void) {
        let old = doc, text = draft
        perform({
            guard old?.checkpoint(value: text) != false else { throw DraftError() }
            try work()
        }, failed: failed) { apply() }
    }

    private func show(_ next: VaultCore.Document?, _ text: String = "") {
        doc = next
        draft = next?.initial ?? ""
        message = text
        board = nil
        stuck = false
        opened += 1
    }

    func choose(export: Bool = false) {
        guard !busy else { return }
        let panel = NSOpenPanel()
        panel.canChooseDirectories = true
        panel.canChooseFiles = false
        panel.allowsMultipleSelection = false
        panel.canCreateDirectories = export
        panel.prompt = export ? "Экспорт в пустую папку" : "Импорт"
        if panel.runModal() == .OK, let url = panel.url {
            guard export else { select(.folder(url)); return }
            guard let working = store as? WorkingBrowser else { return }
            perform({
                let target = try LocalVault(root: url, drafts: supportFolder().appendingPathComponent("Drafts"))
                guard try target.childrenAt(folder: "").isEmpty else { throw CocoaError(.fileWriteFileExists) }
                return try working.vault.exportTo(target: target).checked().report
            }) { self.message = $0.isEmpty ? "Экспорт завершён" : "Экспорт завершён не полностью. " + $0 }
        }
        else { message = "Выбор отменён" }
    }

    @Published var actions: [BoardAction] = []
    @Published var board: Backlog?
    private var controller: BoardController?

    @Published var thought = ""
    func capture() {
        guard !busy, let controller else { return }
        backlog(board?.project, change: controller.capture(text: thought))
    }

    func backlog(_ project: String? = nil, change: WorkflowCommand? = nil) {
        guard let controller, let store else { return }
        let old = doc, text = draft, folder = folder
        perform({
            guard old?.checkpoint(value: text) != false else { throw DraftError() }
            let result = controller.show(project: project, change: change)
            return (result, result.board == nil ? nil : try? store.list(folder))
        }) { result, listing in
            self.show(nil, result.message)
            if result.captured, let sent = change as? Capture, self.thought.utf8.elementsEqual(sent.text.utf8) {
                self.thought = ""
            }
            self.board = result.board
            self.actions = result.actions
            if let listing { self.files = listing }
            else if result.board != nil { self.message = "Не удалось обновить список файлов." }
        }
    }

    func select(_ selection: Selection) {
        var next: (Browser, [Item], String)?
        var known: [String]?
        transition({
            known = try workingIDs()
            next = try connect(selection)
            known = try workingIDs()
        }, failed: {
            if let known { self.ids = known }
            if case .restore = selection {
                self.message = "Последнее хранилище не открылось. Выберите другое в меню «Хранилища»."
            }
        }) {
            guard let next else { return }
            self.thought = ""
            self.controller = (next.0 as? WorkingBrowser).map { BoardController(vault: $0.vault) }
            self.store = next.0
            self.ids = known ?? []
            self.files = next.1
            self.folder = ""
            self.show(nil, next.2)
        }
    }

    func browse(_ path: String, directory: Bool) {
        guard let store else { return }
        var files = [Item]()
        var opened: VaultCore.Document?
        transition({
            if !directory { opened = try store.open(path) }
            files = try store.list(directory ? path : Paths.shared.parent(path: path))
        }) {
            self.files = files
            self.folder = opened?.id.folder ?? path
            self.show(opened, opened?.notice ?? "")
        }
    }

    func edit(_ text: String, session: Int) {
        guard let doc, !busy || saving, session == opened, !text.utf8.elementsEqual(draft.utf8) else { return }
        draft = text
        if !saving { keepDraft(doc) } // otherwise the finished save does it
    }

    private func keepDraft(_ doc: VaultCore.Document) {
        revision += 1
        message = "Запись черновика…"
        pending.put((doc, draft, revision))
        queue.async { [pending] in
            guard let next = pending.take() else { return }
            let ok = next.doc.checkpoint(value: next.text)
            DispatchQueue.main.async {
                guard self.revision == next.revision else { return }
                if ok { self.stuck = false }
                self.message = ok ? (next.text.utf8.elementsEqual(next.doc.body.utf8) ? "" : "Черновик записан")
                    : "Ошибка черновика. Не закрывайте редактор."
            }
        }
    }

    func changePath(_ path: String, move: Bool) {
        guard let working = store as? WorkingBrowser else { return }
        let version = doc?.version
        guard !move || version != nil else { return }
        var target: VaultCore.Document?
        var items = [Item]()
        transition({
            let result = move ? working.vault.rename(version: version!, path: path)
                : working.vault.create(path: path, text: "")
            target = try result.checked().document
            items = (try? working.list(Paths.shared.parent(path: path))) ?? []
        }) {
            guard let target else { return }
            self.files = items
            self.folder = target.id.folder
            self.show(target, "Готово")
        }
    }

    /// Switch between the text alone and the whole file with its header.
    func toggleSource() {
        guard let working = store as? WorkingBrowser, let doc else { return }
        var target: VaultCore.Document?
        transition({
            let path = doc.id.path
            target = try (doc.source ? working.vault.read(path: path) : working.vault.readSource(path: path))
                .checked().document
        }) {
            if let target { self.show(target, target.notice) }
        }
    }

    func settle(keepMine: Bool) {
        guard let doc, let store else { return }
        let text = draft
        perform({
            let result = keepMine ? doc.saveCopy(value: text) : doc.acceptDisk()
            return (result, try? store.list(doc.id.folder))
        }) { result, items in
            if let items { self.files = items }
            if result.success { self.show(result.removed ? nil : result.document) }
            self.message = result.message
        }
    }

    func discard() {
        guard !busy else { return }
        doc = nil
        browse(folder, directory: true)
    }

    func save() {
        guard let doc, let store, !busy else { return }
        let text = draft
        saving = true
        perform({
            let result = doc.save(value: text)
            return (result, try? store.list(doc.id.folder))
        }) { result, items in
            if result.success {
                self.doc = result.document
                self.stuck = false
                if self.draft.utf8.elementsEqual(text.utf8) { self.draft = result.document.initial }
            }
            if let items { self.files = items }
            self.message = result.message
            if let doc = self.doc, !self.draft.utf8.elementsEqual(text.utf8),
               !self.draft.utf8.elementsEqual(result.document.initial.utf8) { self.keepDraft(doc) }
        }
    }
}

private struct InboxItem: View {
    let row: InboxRow
    let board: Backlog
    let editor: Editor
    @State private var title = ""

    var body: some View {
        VStack(alignment: .leading) {
            Text(verbatim: row.expected.address.path).font(.caption).foregroundStyle(.secondary)
            Text(verbatim: row.text).textSelection(.enabled)
            if let project = board.destination {
                TextField("Заголовок · " + (board.project ?? ""), text: $title)
                HStack {
                    Button("Заметка") { submit(project, .note) }
                    Button("Задача") { submit(project, .task) }
                    ForEach([Priority.high, .medium, .low], id: \.token) { level in
                        Button("Задача " + level.token) { submit(project, .task, level) }
                    }
                }.buttonStyle(.borderless).disabled(title.isEmpty)
            }
        }
    }

    private func submit(_ project: Version, _ kind: Classification, _ priority: Priority? = nil) {
        editor.backlog(board.project, change: Triage(expected: row.expected, project: project,
                                                     kind: kind, title: title, priority: priority))
    }
}

private struct VaultView: View {
    @ObservedObject var editor: Editor
    @State private var changing = false
    @State private var moving = false
    @State private var dropping = false
    private var clean: Bool { editor.draft.utf8.elementsEqual((editor.doc?.body ?? "").utf8) }
    @State private var path = ""

    private func group(_ title: String, _ rows: [TaskRow], _ action: String, _ board: Backlog) -> some View {
        Section(title) {
            ForEach(rows, id: \.change.expected.noteId) { row in
                Button(action + " · " + row.label) { editor.backlog(board.project, change: row.change) }
            }
        }
    }

    var body: some View {
        NavigationSplitView {
            VStack(alignment: .leading) {
                Text(editor.store?.label ?? "Axonory").font(.headline)
                if !editor.folder.isEmpty {
                    Button("‹ Вверх") {
                        editor.browse(Paths.shared.parent(path: editor.folder), directory: true)
                    }
                }
                List(editor.files, id: \.name) { item in
                    Button {
                        editor.browse(Paths.shared.child(folder: editor.folder, name: item.name),
                                      directory: item.directory)
                    } label: {
                        Label(item.name, systemImage: item.directory ? "folder" :
                                item.hasDraft ? "doc.badge.ellipsis" : "doc.text")
                            .frame(maxWidth: .infinity, alignment: .leading).contentShape(Rectangle())
                    }.buttonStyle(.plain)
                }
                if editor.store is WorkingBrowser {
                    Button("Бэклог") { editor.backlog() }
                    Button("Создать") {
                        path = editor.folder.isEmpty ? "" : editor.folder + "/"
                        moving = false
                        changing = true
                    }
                    Button("Перенести") {
                        path = editor.doc?.id.path ?? ""
                        moving = true
                        changing = true
                    }.disabled(editor.doc == nil || !clean)
                    Button("Экспорт") { editor.choose(export: true) }.disabled(!clean)
                }
                if editor.store != nil && !(editor.store is WorkingBrowser) {
                    Button("Создать пример задач") { editor.select(.sample) }
                }
                Menu("Хранилища") {
                    Button("Демо") { editor.select(.demo) }
                    ForEach(editor.ids, id: \.self) { id in
                        Button("Рабочий · " + id.prefix(8)) { editor.select(.working(id)) }
                    }
                }
            }
            .padding()
            .navigationSplitViewColumnWidth(min: 190, ideal: 235)
        } detail: {
            VStack(alignment: .leading) {
                Text(editor.doc?.id.path ?? editor.folder).font(.headline).textSelection(.enabled)
                if let board = editor.board {
                    TextEditor(text: $editor.thought)
                        .autocorrectionDisabled().frame(height: 60).accessibilityLabel("Мысль")
                    Button("В Inbox", action: editor.capture).disabled(editor.thought.isEmpty)
                    List {
                        ForEach(editor.actions, id: \.label) { action in
                            Button(action.label) { editor.backlog(action.project, change: action.command) }
                        }
                        if board.projects.isEmpty { Text("Нет проектов с задачами") }
                        ForEach(board.projects.indices, id: \.self) { i in
                            Button(board.projects[i]) { editor.backlog(board.projects[i]) }
                                .disabled(board.project?.utf8.elementsEqual(board.projects[i].utf8) == true)
                        }
                        Section("Inbox · \(board.inbox.count)") {
                            if !board.inbox.isEmpty && board.destination == nil {
                                Text("Создайте или выберите проект с описанием для разбора")
                            }
                            ForEach(board.inbox, id: \.expected.revision) { row in
                                InboxItem(row: row, board: board, editor: editor)
                            }
                        }
                        ForEach(board.problems, id: \.self) { Text($0).foregroundStyle(.red) }
                        group("Открытые", board.openTasks, "Закрыть", board)
                        group("Готово", board.doneTasks, "Вернуть", board)
                    }.id(board.project)
                } else if let doc = editor.doc {
                    let session = editor.opened
                    if doc.conflict || editor.stuck {
                        HStack {
                            if doc.conflict { Button("Взять версию с диска") { dropping = true } }
                            if editor.store is WorkingBrowser {
                                Button("Сохранить мой текст отдельно") { editor.settle(keepMine: true) }
                            }
                            if editor.stuck { Button("Закрыть без записи") { editor.discard() } }
                        }
                    }
                    TextEditor(text: Binding(get: { editor.draft }, set: { editor.edit($0, session: session) }))
                        .font(.system(.body, design: .monospaced))
                        .autocorrectionDisabled()
                        .id(session)
                } else {
                    ContentUnavailableView("Выберите заметку", systemImage: "doc.text")
                }
                Divider()
                Text(editor.busy && !editor.saving ? "Подождите…" : editor.message.isEmpty ? "Markdown" : editor.message)
                    .font(.callout).foregroundStyle(.secondary).textSelection(.enabled)
            }
            .padding()
            .toolbar {
                Button("Импорт") { editor.choose() }.keyboardShortcut("o")
                Button("Сохранить", action: editor.save).keyboardShortcut("s")
                    .disabled(editor.doc == nil || clean)
                if let doc = editor.doc, editor.store is WorkingBrowser, !doc.conflict {
                    Button(doc.source ? "Скрыть свойства" : "Править свойства", action: editor.toggleSource)
                        .disabled(!clean)
                }
            }
        }
        .alert("Путь от корня с .md", isPresented: $changing) {
            TextField("Путь", text: $path)
            Button("Применить") { editor.changePath(path, move: moving) }
            Button("Отмена", role: .cancel) {}
        }
        .alert("Взять версию с диска?", isPresented: $dropping) {
            Button("Взять с диска", role: .destructive) { editor.settle(keepMine: false) }
            Button("Отмена", role: .cancel) {}
        } message: {
            Text("Ваш черновик этой заметки будет удалён. Чтобы оставить оба текста, сохраните свой отдельно.")
        }
        .disabled(editor.busy && !editor.saving)
        .frame(minWidth: 650, minHeight: 370)
    }
}
