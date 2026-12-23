import SwiftUI
import VaultCore

@main
struct SecondBrain: App {
    var body: some Scene {
        Window("SecondBrain", id: "vault") {
            VaultView()
        }
        .defaultSize(width: 840, height: 540)
    }
}

struct VaultView: View {
    @State private var files: [URL] = []
    @State private var selected: URL?
    @State private var note: Note?
    @State private var draft = ""
    @State private var message = ""
    @State private var pending: URL?

    private var dirty: Bool {
        guard let note else { return false }
        return !draft.utf8.elementsEqual(note.body.utf8)
    }

    var body: some View {
        NavigationSplitView {
            List(selection: Binding(get: { selected }, set: { url in
                guard let url, url != selected else { return }
                if dirty { pending = url } else { load(url) }
            })) {
                Section("Тестовое хранилище") {
                    ForEach(files, id: \.self) { url in
                        Label(url.lastPathComponent, systemImage: DemoFile(url).hasDraft ? "doc.badge.ellipsis" : "doc.text").tag(url)
                    }
                }
            }
            .navigationSplitViewColumnWidth(min: 190, ideal: 225)
        } detail: {
            VStack(alignment: .leading) {
                if let selected {
                    TextEditor(text: Binding(get: { draft }, set: { edit($0, for: selected) }))
                        .font(.system(.body, design: .monospaced))
                        .autocorrectionDisabled()
                        .id(selected)
                } else {
                    ContentUnavailableView("Выберите заметку", systemImage: "doc.text")
                }
                Divider()
                Text(message.isEmpty ? (dirty ? "Есть несохранённые правки" : "Markdown") : message)
                    .font(.callout).foregroundStyle(.secondary).textSelection(.enabled)
            }
            .padding()
            .navigationTitle(selected?.lastPathComponent ?? "SecondBrain")
            .toolbar {
                Button("Сохранить", action: save)
                    .keyboardShortcut("s")
                    .disabled(!dirty)
            }
        }
        .frame(minWidth: 620, minHeight: 350)
        .onAppear {
            do { files = try demoFiles() }
            catch { message = error.localizedDescription }
        }
        .alert("Удалить черновик и открыть другую заметку?", isPresented: Binding(
            get: { pending != nil }, set: { if !$0 { pending = nil } }
        ), presenting: pending) { url in
            Button("Отбросить правки", role: .destructive) { load(url, discarding: true) }
            Button("Остаться", role: .cancel) {}
        }
    }

    private func edit(_ text: String, for url: URL) {
        guard url == selected, let note, !text.utf8.elementsEqual(draft.utf8) else { return }
        draft = text
        do {
            try DemoFile(url).persist(dirty ? note.checkpoint(draft: text) : nil)
            message = dirty ? "Черновик записан" : ""
        } catch { message = "Ошибка записи черновика. Сохраните заметку перед выходом." }
    }

    private func load(_ url: URL, discarding: Bool = false) {
        do {
            let session = try DemoFile(url).open()
            if discarding, let selected { try DemoFile(selected).persist(nil) }
            note = session.note
            draft = session.draft
            selected = url
            if session.damagedDraft {
                message = "Повреждённый черновик сохранён отдельно (.invalid). Открыт оригинал."
            } else if session.conflict {
                message = "Черновик восстановлен. Файл изменён, правки сохранятся отдельно."
            } else {
                message = session.recovered ? "Черновик восстановлен" : ""
            }
        } catch { message = error.localizedDescription }
    }

    private func save() {
        guard let selected, let note else { return }
        let file = DemoFile(selected)
        switch note.save(draft: draft, file: file) {
        case .saved: message = "Сохранено"
        case .conflict:
            do {
                let local = note.render(draft: draft)
                let copy = try file.conflictCopy(local)
                files.append(copy)
                self.note = Note(original: local)
                self.selected = copy
                message = "Конфликт. Открыта отдельная копия, исходный файл не изменён."
            } catch {
                message = "Конфликт. Не удалось создать копию. Правки остались в редакторе."
                return
            }
        default:
            message = "Ошибка записи. Правки остались в редакторе."
            return
        }
        if let saved = self.note { draft = saved.body }
        do { try file.persist(nil) }
        catch { message += " Не удалось удалить черновик." }
        if let updated = try? demoFiles() { files = updated }
    }
}
