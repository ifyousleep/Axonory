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

private enum Selection { case restore, demo, folder(URL) }

private func connect(_ selection: Selection) throws -> (LocalVault, [Item]) {
    let defaults = UserDefaults.standard
    let support = try FileManager.default.url(for: .applicationSupportDirectory, in: .userDomainMask,
                                              appropriateFor: nil, create: true)
        .appendingPathComponent("dev.secondbrain.prototype", isDirectory: true)
    var selected: URL?
    switch selection {
    case .restore:
        if let data = defaults.data(forKey: "folder") {
            var stale = false
            selected = try URL(resolvingBookmarkData: data, options: [.withoutUI, .withoutMounting],
                               relativeTo: nil, bookmarkDataIsStale: &stale)
        }
    case .folder(let url): selected = url
    case .demo: break
    }
    let root = try selected ?? demoRoot()
    let vault = try LocalVault(root: root, drafts: support.appendingPathComponent("Drafts"), demo: selected == nil)
    if case .restore = selection, selected != nil, defaults.string(forKey: "identity") != vault.identity {
        throw CocoaError(.fileReadNoPermission)
    }
    let items = try vault.list("")
    defaults.set(try selected?.bookmarkData(), forKey: "folder")
    defaults.set(vault.identity, forKey: "identity")
    return (vault, items)
}

private final class Editor: ObservableObject {
    @Published var store: LocalVault?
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
                    self.message = "Проверьте доступ к папке, UTF-8 и черновик. \(error.localizedDescription)"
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

    func choose() {
        guard !busy else { return }
        let panel = NSOpenPanel()
        panel.canChooseDirectories = true
        panel.canChooseFiles = false
        panel.allowsMultipleSelection = false
        panel.canCreateDirectories = false
        panel.prompt = "Выбрать"
        if panel.runModal() == .OK, let url = panel.url { select(.folder(url)) }
        else { message = "Выбор отменён" }
    }

    func select(_ selection: Selection) {
        var next: (LocalVault, [Item])?
        transition({ next = try connect(selection) }) {
            guard let next else { return }
            self.store = next.0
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

    var body: some View {
        NavigationSplitView {
            VStack(alignment: .leading) {
                Text(editor.store?.root.lastPathComponent ?? "SecondBrain").font(.headline)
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
                Button("Демо") { editor.select(.demo) }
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
                Button("Выбрать папку", action: editor.choose).keyboardShortcut("o")
                Button("Сохранить", action: editor.save).keyboardShortcut("s")
                    .disabled(editor.doc == nil || editor.draft.utf8.elementsEqual((editor.doc?.body ?? "").utf8))
            }
        }
        .disabled(editor.busy)
        .frame(minWidth: 650, minHeight: 370)
    }
}
