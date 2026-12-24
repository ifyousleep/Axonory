import SwiftUI
import VaultCore

@main
struct SecondBrain: App {
    @StateObject private var editor = Editor()

    var body: some Scene {
        Window("SecondBrain", id: "vault") {
            VaultView(editor: editor)
        }
        .defaultSize(width: 840, height: 540)
    }
}

private enum Selection { case restore, demo, folder(URL), working(String) }

private func supportFolder() throws -> URL {
    try FileManager.default.url(for: .applicationSupportDirectory, in: .userDomainMask,
                                appropriateFor: nil, create: true)
        .appendingPathComponent(Bundle.main.bundleIdentifier!, isDirectory: true)
}

private func connect(_ selection: Selection) throws -> (Browser, [Item], [String]) {
    let defaults = UserDefaults.standard
    let support = try supportFolder()
    let roots = support.appendingPathComponent("Working")
    let drafts = support.appendingPathComponent("Drafts")
    let fs = FileManager.default
    try fs.createDirectory(at: roots, withIntermediateDirectories: true, attributes: [.posixPermissions: 0o700])
    close(try directory(roots.path))
    let selected: String?
    switch selection {
    case .restore: selected = defaults.string(forKey: "working")
    case .folder: selected = UUID().uuidString.lowercased()
    case .working(let id): selected = id
    case .demo: selected = nil
    }
    let browser: Browser
    if let selected {
        guard UUID(uuidString: selected)?.uuidString.lowercased() == selected else { throw CocoaError(.fileReadUnknown) }
        let root = roots.appendingPathComponent(selected)
        if case .folder = selection {
            try fs.createDirectory(at: root, withIntermediateDirectories: false, attributes: [.posixPermissions: 0o700])
        }
        let vault = try WorkingVault(files: PrivateFiles(root))
        if case .folder(let source) = selection {
            _ = try vault.initialize(source: LocalVault(root: source, drafts: drafts)).checked()
        }
        browser = WorkingBrowser(vault)
    } else {
        browser = try LocalVault(root: demoRoot(), drafts: drafts, demo: true)
    }
    let items = try browser.list("")
    let ids = try fs.contentsOfDirectory(atPath: roots.path).filter {
        UUID(uuidString: $0) != nil && fs.fileExists(atPath: roots.appendingPathComponent($0 + "/index").path)
    }.sorted()
    defaults.set(selected, forKey: "working")
    return (browser, items, ids)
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
    private let queue = DispatchQueue(label: "vault", qos: .userInitiated)
    private var revision = 0

    init() { select(.restore) }

    private func perform<T>(_ work: @escaping () throws -> T, apply: @escaping (T) -> Void) {
        guard !busy else { return }
        busy = true
        message = ""
        revision += 1
        queue.async {
            let result = Result { try work() }
            DispatchQueue.main.async {
                self.busy = false
                switch result {
                case .success(let value): apply(value)
                case .failure(let error):
                    if (error as NSError).domain == "Vault" {
                        self.message = error.localizedDescription
                    } else if (error as? CocoaError)?.code == .fileWriteFileExists {
                        self.message = "Для экспорта выберите пустую папку."
                    } else {
                        self.message = "Проверьте доступ, имя, UTF-8 и черновик. Запись не подтверждена."
                    }
                }
            }
        }
    }

    private func transition(_ work: @escaping () throws -> Void, apply: @escaping () -> Void) {
        let old = doc, text = draft
        perform({
            guard old?.checkpoint(value: text) != false else { throw CocoaError(.fileWriteUnknown) }
            try work()
        }) { apply() }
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
                return try working.vault.exportTo(target: target).checked()
            }) { _ in self.message = "Экспорт завершён" }
        }
        else { message = "Выбор отменён" }
    }

    func select(_ selection: Selection) {
        var next: (Browser, [Item], [String])?
        transition({ next = try connect(selection) }) {
            guard let next else { return }
            self.store = next.0
            self.ids = next.2
            self.files = next.1
            self.folder = ""
            self.doc = nil
            self.draft = ""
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
            self.doc = opened
            self.draft = opened?.initial ?? ""
            self.message = opened?.notice ?? ""
        }
    }

    func edit(_ text: String, for current: VaultCore.Document) {
        guard !busy, current === doc, !text.utf8.elementsEqual(draft.utf8) else { return }
        draft = text
        revision += 1
        let version = revision
        message = "Запись черновика…"
        queue.async {
            let ok = current.checkpoint(value: text)
            DispatchQueue.main.async {
                guard self.revision == version else { return }
                self.message = ok ? (text.utf8.elementsEqual(current.body.utf8) ? "" : "Черновик записан")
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
            self.doc = target
            self.draft = target.initial
            self.message = "Готово"
        }
    }

    func save() {
        guard let doc, let store else { return }
        let text = draft
        perform({
            let result = doc.save(value: text)
            return (result, try? store.list(doc.id.folder))
        }) { result, items in
            if result.success {
                self.doc = result.document
                self.draft = result.document.initial
            }
            if let items { self.files = items }
            self.message = result.message
        }
    }
}

private struct VaultView: View {
    @ObservedObject var editor: Editor
    @State private var changing = false
    @State private var moving = false
    @State private var path = ""

    var body: some View {
        NavigationSplitView {
            VStack(alignment: .leading) {
                Text(editor.store?.label ?? "SecondBrain").font(.headline)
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
                    Button("Создать") {
                        path = editor.folder.isEmpty ? "" : editor.folder + "/"
                        moving = false
                        changing = true
                    }
                    Button("Перенести") {
                        path = editor.doc?.id.path ?? ""
                        moving = true
                        changing = true
                    }.disabled(editor.doc == nil || !editor.draft.utf8.elementsEqual((editor.doc?.body ?? "").utf8))
                    Button("Экспорт") { editor.choose(export: true) }
                        .disabled(!editor.draft.utf8.elementsEqual((editor.doc?.body ?? "").utf8))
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
                if let doc = editor.doc {
                    TextEditor(text: Binding(get: { editor.draft }, set: { editor.edit($0, for: doc) }))
                        .font(.system(.body, design: .monospaced))
                        .autocorrectionDisabled()
                        .id(ObjectIdentifier(doc))
                } else {
                    ContentUnavailableView("Выберите заметку", systemImage: "doc.text")
                }
                Divider()
                Text(editor.busy ? "Подождите…" : editor.message.isEmpty ? "Markdown" : editor.message)
                    .font(.callout).foregroundStyle(.secondary).textSelection(.enabled)
            }
            .padding()
            .toolbar {
                Button("Импорт") { editor.choose() }.keyboardShortcut("o")
                Button("Сохранить", action: editor.save).keyboardShortcut("s")
                    .disabled(editor.doc == nil || editor.draft.utf8.elementsEqual((editor.doc?.body ?? "").utf8))
            }
        }
        .alert("Путь от корня с .md", isPresented: $changing) {
            TextField("Путь", text: $path)
            Button("Применить") { editor.changePath(path, move: moving) }
            Button("Отмена", role: .cancel) {}
        }
        .disabled(editor.busy)
        .frame(minWidth: 650, minHeight: 370)
    }
}
